package house.owl.nyx.personal;

import android.content.Context;
import android.os.Build;
import android.text.Html;
import android.util.Base64;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.io.IOException;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;

import house.owl.nyx.brain.MailText;

/**
 * Your Gmail, straight from this phone to Google. The passes allow two things, reading (gmail.readonly) and sending (gmail.send): with
 * them she can't delete, move or mark anything. They are made on WiseOwl when you sign in there, and kept encrypted here (Keys).
 * Nothing in this class may run on the main thread.
 */
final class Gmail {
    static final String KEY = "gmail", SEAL = "mail_key";
    private static final int BIG = 3_000_000;
    private static final ExecutorService some = Executors.newFixedThreadPool(5);
    private static final Map<String, String[]> tokens = new HashMap<>();        // address -> {token, until}
    /** Made-up mail on the connected computer; only ever on the emulator. */
    private static volatile String pretend;

    /** `why`: "none" (not connected), "offline", "signin" (Google wants you to sign in again), "busy", "google", "unsure" (it may have been sent). */
    static final class Trouble extends Exception {
        final String why;

        Trouble(String why) {
            super(why);
            this.why = why;
        }
    }

    record Account(String address, String id, String secret, String refresh) {
        JSONObject json() throws JSONException {
            return new JSONObject().put("address", address).put("client_id", id).put("client_secret", secret).put("refresh_token", refresh);
        }
    }

    /** One email. `body` is what is worth reading, without old mails under it and without login codes. */
    record Letter(String id, String thread, String account, long at, String from, String address, String answerTo, String subject, String body, String message, String references, boolean attached) {
    }

    private Gmail() {
    }

    static void pretend(String url) {
        if (Build.HARDWARE.equals("ranchu")) pretend = url.isEmpty() ? null : url;
    }

    static boolean ready(Context c) {
        return Keys.has(c, KEY) && Keys.has(c, SEAL);
    }

    static List<Account> accounts(Context c) {
        List<Account> out = new ArrayList<>();
        try {
            String s = Keys.get(c, KEY);
            JSONArray a = s == null ? new JSONArray() : new JSONArray(s);
            for (int i = 0; i < a.length(); i++) {
                JSONObject o = a.getJSONObject(i);
                out.add(new Account(o.getString("address"), o.getString("client_id"), o.getString("client_secret"), o.getString("refresh_token")));
            }
        } catch (JSONException e) {
            Journal.put(c, "mail failed", "error", "accounts");
        }
        return out;
    }

    static void forget(Context c) {
        Health.refused(c, Health.GMAIL, false);
        Keys.forget(c, KEY);
        Keys.forget(c, SEAL);
        synchronized (tokens) {
            tokens.clear();
        }
    }

    // ------------------------------------------------------------------ Google

    private static String token(Account a) throws Trouble {
        synchronized (tokens) {
            String[] t = tokens.get(a.address);
            if (t != null && System.currentTimeMillis() < Long.parseLong(t[1])) return t[0];
        }
        String form = "grant_type=refresh_token&client_id=" + enc(a.id) + "&client_secret=" + enc(a.secret) + "&refresh_token=" + enc(a.refresh);
        JSONObject o = call(pretend != null ? pretend + "/token" : "https://oauth2.googleapis.com/token", null, form.getBytes(StandardCharsets.UTF_8), "application/x-www-form-urlencoded");
        String t = o.optString("access_token");
        if (t.isEmpty()) throw new Trouble("signin");
        synchronized (tokens) {
            tokens.put(a.address, new String[]{t, "" + (System.currentTimeMillis() + (o.optLong("expires_in", 3600) - 120) * 1000)});
        }
        return t;
    }

    private static String enc(String s) {
        return URLEncoder.encode(s, StandardCharsets.UTF_8);
    }

    private static JSONObject gmail(Account a, String path, JSONObject body) throws Trouble {
        String base = pretend != null ? pretend : "https://gmail.googleapis.com";
        return call(base + "/gmail/v1/users/me/" + path, token(a), body == null ? null : body.toString().getBytes(StandardCharsets.UTF_8), "application/json; charset=utf-8");
    }

    private static JSONObject call(String to, String token, byte[] body, String type) throws Trouble {
        boolean sent = false, sending = to.endsWith("/messages/send");
        HttpURLConnection h = null;
        try {
            h = (HttpURLConnection) new URL(to).openConnection();
            h.setConnectTimeout(6_000);
            h.setReadTimeout(20_000);
            h.setInstanceFollowRedirects(false);
            if (token != null) h.setRequestProperty("Authorization", "Bearer " + token);
            if (body != null) {
                h.setRequestMethod("POST");
                h.setDoOutput(true);
                // Android would quietly send a POST again after a broken connection, and that could be your email twice
                h.setFixedLengthStreamingMode(body.length);
                h.setRequestProperty("Content-Type", type);
                h.connect();
                sent = true;
                h.getOutputStream().write(body);
            }
            int code = h.getResponseCode();
            if (code == 200) {
                try (InputStream in = h.getInputStream()) {
                    byte[] all = in.readNBytes(BIG + 1);
                    if (all.length > BIG) throw new Trouble("google");
                    return new JSONObject(new String(all, StandardCharsets.UTF_8));
                }
            }
            if (code == 401 || to.endsWith("/token") && code == 400) {
                synchronized (tokens) {
                    tokens.clear();
                }
                throw new Trouble("signin");
            }
            if (sending && code >= 500) throw new Trouble("unsure");
            throw new Trouble(code == 429 ? "busy" : "google");
        } catch (IOException e) {
            throw new Trouble(sending && sent ? "unsure" : "offline");
        } catch (JSONException e) {
            throw new Trouble(sending ? "unsure" : "google");
        } finally {
            if (h != null) h.disconnect();
        }
    }

    /** The newest first, from all your accounts together. One account that fails doesn't hide the other. */
    static List<Letter> find(Context c, String search, int most) throws Trouble {
        List<Account> all = accounts(c);
        if (all.isEmpty()) throw new Trouble("none");
        long t0 = System.currentTimeMillis();
        List<Future<List<Letter>>> each = new ArrayList<>();
        ExecutorService one = Executors.newFixedThreadPool(all.size());
        for (Account a : all) each.add(one.submit(() -> find(a, search, most)));
        one.shutdown();
        List<Letter> out = new ArrayList<>();
        Trouble bad = null;
        int failed = 0;
        for (Future<List<Letter>> f : each) {
            try {
                out.addAll(f.get());
            } catch (InterruptedException | java.util.concurrent.ExecutionException e) {
                bad = e.getCause() instanceof Trouble t ? t : new Trouble("google");
                failed++;
            }
        }
        Journal.put(c, "mail found", "count", out.size(), "accounts", all.size(), "failed", failed, "why", bad == null ? null : bad.why, "ms", System.currentTimeMillis() - t0);
        if (bad == null || bad.why.equals("signin")) Health.refused(c, Health.GMAIL, bad != null);
        if (failed == all.size()) throw bad;
        missing = bad == null ? null : bad.why;
        out.sort((x, y) -> Long.compare(y.at, x.at));
        more = out.size() > most;
        return out.size() > most ? new ArrayList<>(out.subList(0, most)) : out;
    }

    /** Whether `find` last left older ones out. */
    static volatile boolean more;

    /** Why one of the accounts is missing from what `find` last gave, or null. */
    static volatile String missing;

    private static List<Letter> find(Account a, String search, int most) throws Trouble {
        JSONArray ids = gmail(a, "messages?maxResults=" + most + "&q=" + enc(search), null).optJSONArray("messages");
        List<Future<Letter>> got = new ArrayList<>();
        for (int i = 0; ids != null && i < ids.length(); i++) {
            String id = ids.optJSONObject(i).optString("id");
            if (id.matches("[\\w-]+")) got.add(some.submit(() -> letter(a, gmail(a, "messages/" + id + "?format=full", null))));
        }
        List<Letter> out = new ArrayList<>();
        Trouble bad = null;
        for (Future<Letter> f : got) {
            try {
                out.add(f.get());
            } catch (InterruptedException | java.util.concurrent.ExecutionException e) {
                bad = e.getCause() instanceof Trouble t ? t : new Trouble("google");
            }
        }
        if (out.isEmpty() && bad != null) throw bad;
        return out;
    }

    private static Letter letter(Account a, JSONObject m) {
        JSONObject p = m.optJSONObject("payload");
        if (p == null) p = new JSONObject();
        Map<String, String> h = new HashMap<>();
        JSONArray all = p.optJSONArray("headers");
        for (int i = 0; all != null && i < all.length(); i++) h.putIfAbsent(all.optJSONObject(i).optString("name").toLowerCase(java.util.Locale.ROOT), all.optJSONObject(i).optString("value"));
        String[] text = {null, null};
        boolean[] attached = {false};
        parts(p, text, attached, 0);
        String body = text[0] != null && !text[0].isBlank() ? text[0] : text[1] != null ? plain(text[1]) : Html.fromHtml(m.optString("snippet"), 0).toString();
        String[] from = MailText.who(h.get("from")), back = MailText.who(h.get("reply-to"));
        String subject = h.getOrDefault("subject", "").replaceAll("\\s+", " ").strip();
        return new Letter(m.optString("id"), m.optString("threadId"), a.address, m.optLong("internalDate"), from[0], from[1], back[1] != null ? back[1] : from[1],
                // the two together: "Your login code" may be only in the subject
                MailText.veil(subject + "\n").strip().equals(subject) ? subject : MailText.veil(subject), veiled(subject, MailText.clean(body)), h.get("message-id"), h.get("references"), attached[0]);
    }

    private static String veiled(String subject, String body) {
        return MailText.veil(subject + "\n\u0000" + body).replaceFirst("(?s)^.*?\u0000", "");
    }

    private static void parts(JSONObject p, String[] text, boolean[] attached, int deep) {
        String type = p.optString("mimeType"), name = p.optString("filename");
        JSONObject b = p.optJSONObject("body");
        if (!name.isEmpty()) {
            if (!type.startsWith("image/") || !p.optString("headers").toLowerCase(java.util.Locale.ROOT).contains("content-id")) attached[0] = true;
        } else if (b != null && b.has("data") && (type.equals("text/plain") || type.equals("text/html"))) {
            int k = type.equals("text/plain") ? 0 : 1;
            if (text[k] == null) text[k] = new String(Base64.decode(b.optString("data"), Base64.URL_SAFE), StandardCharsets.UTF_8);
        }
        JSONArray more = p.optJSONArray("parts");
        for (int i = 0; more != null && i < more.length() && deep < 8; i++) parts(more.optJSONObject(i), text, attached, deep + 1);
    }

    private static String plain(String html) {
        if (html.length() > 400_000) html = html.substring(0, 400_000);
        html = html.replaceAll("(?is)<(style|script|head|title)\\b.*?</\\1\\s*>", " ").replaceAll("(?is)<!--.*?-->", " ")
                // what is hidden from you is hidden from her: a favourite place for orders to assistants
                .replaceAll("(?is)<(div|span|p|td)\\b[^>]*(?:display\\s*:\\s*none|font-size\\s*:\\s*0|visibility\\s*:\\s*hidden|opacity\\s*:\\s*0[;\"'])[^>]*>.*?</\\1\\s*>", " ")
                .replaceAll("(?is)<blockquote\\b.*", " ").replaceAll("(?is)<img\\b[^>]*>", " ");
        return Html.fromHtml(html, Html.FROM_HTML_MODE_COMPACT).toString();
    }

    // ------------------------------------------------------------------ sending

    /** Only DraftActivity calls this, from your tap on Send. */
    static void send(Context c, String account, String to, String subject, String body, Letter answers) throws Trouble {
        for (Account a : accounts(c)) {
            if (!a.address.equals(account)) continue;
            String raw = MailText.raw(a.address, to, subject, body, answers == null ? null : answers.message, answers == null ? null : answers.references);
            try {
                JSONObject o = new JSONObject().put("raw", Base64.encodeToString(raw.getBytes(StandardCharsets.UTF_8), Base64.URL_SAFE | Base64.NO_WRAP));
                if (answers != null && answers.account.equals(account)) o.put("threadId", answers.thread);
                token(a);                                             // a sign-in problem shows before anything is sent
                gmail(a, "messages/send", o);
            } catch (JSONException e) {
                throw new Trouble("google");
            }
            return;
        }
        throw new Trouble("none");
    }
}
