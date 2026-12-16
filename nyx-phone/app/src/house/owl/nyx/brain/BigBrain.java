package house.owl.nyx.brain;

import android.content.Context;
import android.net.ConnectivityManager;
import android.net.Network;
import android.net.NetworkCapabilities;
import android.os.SystemClock;
import android.util.Log;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.BufferedReader;
import java.io.File;
import java.io.FileWriter;
import java.io.InputStreamReader;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * Her big brain (plan.md §3 tier 3; docs/remote-brain.md R2–R4): the `nyx-phone` Hermes profile on WiseOwl
 * (DeepSeek, Home Assistant, the web), streamed back into her voice.
 *
 * Routes, in order:
 * 1. the tunnel, https://nyx.schumannmedia.net/p/nyx-phone/v1/… (Cloudflare Access service token + the profile's
 *    key): the same path at home and away;
 * 2. the LAN, http://192.168.1.212:8642/p/nyx-phone/v1/… (the key alone), if the tunnel fails before any answer;
 * 3. a direct cloud model: not set up (plan.md §10 decision 3 is the user's);
 * 4. none: she says plainly that she can't reach her big brain. She never makes up an answer.
 *
 * Credentials are pushed to files/secrets/ (hermes.key; cf-access.env with CF_ACCESS_CLIENT_ID and
 * CF_ACCESS_CLIENT_SECRET) and never logged. One Hermes session per conversation: X-Hermes-Session-Id is sent back
 * while she's talked to within 5 minutes. Every escalation goes to files/escalations.jsonl: what was sent, by
 * which route, how long it took, and what came back.
 */
public final class BigBrain {
    static final String TAG = "NyxBigBrain";
    static final String TUNNEL = "https://nyx.schumannmedia.net/p/nyx-phone/v1/chat/completions";
    static final String LAN = "http://192.168.1.212:8642/p/nyx-phone/v1/chat/completions";
    static final int CONNECT_MS = 3000;
    /** Hermes may look things up before it writes (web, HA): it gets this long for its first word. */
    static final long FIRST_TOKEN_MS = 20_000, TOTAL_MS = 60_000;
    static final long SESSION_IDLE_MS = 5 * 60_000;

    private static volatile BigBrain instance;
    private final Context ctx;
    private final ScheduledExecutorService watchdog = Executors.newSingleThreadScheduledExecutor();
    private String session;
    private long sessionAt;
    /** Routes to try, in order (files/brain.json "big_routes" overrides, for tests: ["lan"], ["tunnel"], []). */
    private volatile List<String> routes = new ArrayList<>(List.of("tunnel", "lan"));
    /** The big brain answers whatever the rules and the phone's tools don't (brain.json "big_primary", default on). */
    public volatile boolean primary = true;

    private BigBrain(Context c) {
        ctx = c.getApplicationContext();
        try {
            File f = new File(ctx.getFilesDir(), "brain.json");
            if (f.isFile()) {
                JSONObject o = new JSONObject(new String(Files.readAllBytes(f.toPath()), StandardCharsets.UTF_8));
                primary = o.optBoolean("big_primary", true);
                JSONArray a = o.optJSONArray("big_routes");
                if (a != null) {
                    List<String> r = new ArrayList<>();
                    for (int i = 0; i < a.length(); i++) r.add(a.getString(i));
                    routes = r;
                }
            }
        } catch (Exception e) {
            Log.w(TAG, "bad brain.json", e);
        }
    }

    public static synchronized BigBrain get(Context c) {
        if (instance == null) instance = new BigBrain(c);
        return instance;
    }

    /** For tests: which routes to try ("tunnel,lan", "lan", "none"). */
    public void setRoutes(String csv) {
        List<String> r = new ArrayList<>();
        for (String s : csv.split(",")) if (s.trim().equals("tunnel") || s.trim().equals("lan")) r.add(s.trim());
        routes = r;
    }

    public List<String> routes() {
        return routes;
    }

    public interface Listener {
        void onText(String piece);
    }

    /** One escalation's facts. */
    public static final class Result {
        public String route = "none", error, session, text = "";
        public long connectMs = -1, firstTokenMs = -1, totalMs = -1;
        public int sentChars;
        public final List<String> tried = new ArrayList<>();

        public boolean answered() {
            return !text.isBlank();
        }
    }

    /** Is there a network at all? (No: she says so at once, without trying.) */
    public boolean online() {
        ConnectivityManager cm = ctx.getSystemService(ConnectivityManager.class);
        Network n = cm.getActiveNetwork();
        NetworkCapabilities nc = n == null ? null : cm.getNetworkCapabilities(n);
        return nc != null && nc.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET);
    }

    public boolean configured() {
        return new File(ctx.getFilesDir(), "secrets/hermes.key").isFile();
    }

    /**
     * Asks Hermes, streaming the answer to `l` as it comes. `context` (or null) is a short note of what was said
     * before on the phone and what she remembers that bears on it; it goes in front of the question.
     */
    public Result ask(String question, String why, String context, Listener l, AtomicBoolean cancel) {
        Result r = new Result();
        long t0 = SystemClock.elapsedRealtime();
        String content = context == null || context.isBlank() ? question : context + "\n\nNow: " + question;
        r.sentChars = content.length();
        if (!configured()) {
            r.error = "no credentials in files/secrets";
        } else if (!online()) {
            r.error = "no network";
        } else {
            for (String route : routes) {
                r.tried.add(route);
                r.error = null;
                stream(route, content, l, cancel, r, t0);
                if (r.answered() || (cancel != null && cancel.get())) {
                    r.route = route;
                    break;
                }
                Log.w(TAG, route + " failed: " + r.error);
            }
        }
        r.totalMs = SystemClock.elapsedRealtime() - t0;
        if (!r.answered()) r.route = "none";
        log(question, why, context, r);
        return r;
    }

    private void stream(String route, String content, Listener l, AtomicBoolean cancel, Result r, long t0) {
        HttpURLConnection c = null;
        ScheduledFuture<?> dog = null, hangUp = null;
        try {
            String key = new String(Files.readAllBytes(new File(ctx.getFilesDir(), "secrets/hermes.key").toPath()),
                    StandardCharsets.UTF_8).trim();
            JSONObject body = new JSONObject().put("model", "nyx-phone").put("stream", true)
                    .put("messages", new JSONArray().put(new JSONObject().put("role", "user").put("content", content)));
            c = (HttpURLConnection) new URL(route.equals("tunnel") ? TUNNEL : LAN).openConnection();
            c.setRequestMethod("POST");
            c.setDoOutput(true);
            c.setConnectTimeout(CONNECT_MS);
            c.setReadTimeout((int) FIRST_TOKEN_MS + 5000);       // keepalives come every 10 s once it streams
            c.setRequestProperty("Content-Type", "application/json");
            c.setRequestProperty("Accept", "text/event-stream");
            c.setRequestProperty("Authorization", "Bearer " + key);
            if (route.equals("tunnel")) {
                for (String line : Files.readAllLines(new File(ctx.getFilesDir(), "secrets/cf-access.env").toPath())) {
                    int eq = line.indexOf('=');
                    if (eq < 0) continue;
                    String k = line.substring(0, eq).trim(), v = line.substring(eq + 1).trim().replaceAll("^\"|\"$", "");
                    if (k.equals("CF_ACCESS_CLIENT_ID")) c.setRequestProperty("CF-Access-Client-Id", v);
                    if (k.equals("CF_ACCESS_CLIENT_SECRET")) c.setRequestProperty("CF-Access-Client-Secret", v);
                }
            }
            synchronized (this) {
                if (session != null && System.currentTimeMillis() - sessionAt < SESSION_IDLE_MS)
                    c.setRequestProperty("X-Hermes-Session-Id", session);
            }
            final HttpURLConnection conn = c;
            AtomicBoolean gotFirst = new AtomicBoolean();
            dog = watchdog.schedule(() -> {
                if (!gotFirst.get()) conn.disconnect();           // no first word in time: give up this route
            }, FIRST_TOKEN_MS, TimeUnit.MILLISECONDS);
            ScheduledFuture<?> cap = watchdog.schedule(conn::disconnect, TOTAL_MS, TimeUnit.MILLISECONDS);
            // a barge-in cancels at once, even while Hermes is still looking something up (no line to read yet)
            if (cancel != null) hangUp = watchdog.scheduleWithFixedDelay(() -> {
                if (cancel.get()) conn.disconnect();
            }, 100, 100, TimeUnit.MILLISECONDS);
            try (OutputStream o = c.getOutputStream()) {
                o.write(body.toString().getBytes(StandardCharsets.UTF_8));
            }
            int code = c.getResponseCode();
            r.connectMs = SystemClock.elapsedRealtime() - t0;
            if (code != 200) {
                // a 302 means Cloudflare Access didn't take the service token; 401 the key
                r.error = route + " answered " + code;
                cap.cancel(false);
                return;
            }
            String sid = c.getHeaderField("X-Hermes-Session-Id");
            if (sid != null && !sid.isEmpty()) {
                r.session = sid;
                synchronized (this) {
                    session = sid;
                    sessionAt = System.currentTimeMillis();
                }
            }
            StringBuilder text = new StringBuilder();
            try (BufferedReader in = new BufferedReader(new InputStreamReader(c.getInputStream(), StandardCharsets.UTF_8))) {
                String line;
                while ((line = in.readLine()) != null) {
                    if (cancel != null && cancel.get()) break;
                    if (!line.startsWith("data: ")) continue;          // ": keepalive" comments, blank lines
                    String data = line.substring(6).trim();
                    if (data.equals("[DONE]")) break;
                    JSONObject j = new JSONObject(data);
                    JSONArray ch = j.optJSONArray("choices");
                    if (ch == null || ch.length() == 0) continue;
                    JSONObject d = ch.getJSONObject(0).optJSONObject("delta");
                    String piece = d == null || d.isNull("content") ? null : d.optString("content", null);
                    if (piece == null || piece.isEmpty()) continue;   // the model's reasoning_content isn't for her to say
                    if (r.firstTokenMs < 0) {
                        r.firstTokenMs = SystemClock.elapsedRealtime() - t0;
                        gotFirst.set(true);
                    }
                    text.append(piece);
                    if (l != null) l.onText(piece);
                }
            } finally {
                cap.cancel(false);
            }
            r.text = text.toString().trim();
            synchronized (this) {
                sessionAt = System.currentTimeMillis();
            }
            if (r.text.isEmpty() && r.error == null) r.error = route + ": no answer" + (gotFirst.get() ? "" : " in time");
        } catch (Exception e) {
            r.error = route + ": " + e.getClass().getSimpleName() + (e.getMessage() == null ? "" : " " + e.getMessage());
        } finally {
            if (dog != null) dog.cancel(false);
            if (hangUp != null) hangUp.cancel(false);
            if (c != null) c.disconnect();
        }
    }

    /** A new conversation: the next escalation starts a new Hermes session. */
    public synchronized void newSession() {
        session = null;
    }

    // ------------------------------------------------------------------ the escalation log

    private File logFile() {
        return new File(ctx.getFilesDir(), "escalations.jsonl");
    }

    private synchronized void log(String question, String why, String context, Result r) {
        try {
            JSONObject j = new JSONObject()
                    .put("at", System.currentTimeMillis())
                    .put("question", question)
                    .put("why", why == null ? "" : why)
                    .put("context", context == null ? "" : context)
                    .put("sent_chars", r.sentChars)
                    .put("to", r.route.equals("tunnel") ? "Hermes nyx-phone via nyx.schumannmedia.net"
                            : r.route.equals("lan") ? "Hermes nyx-phone on the LAN (192.168.1.212)" : "nobody")
                    .put("route", r.route)
                    .put("tried", new JSONArray(r.tried))
                    .put("session", r.session == null ? JSONObject.NULL : r.session)
                    .put("connect_ms", r.connectMs)
                    .put("first_token_ms", r.firstTokenMs)
                    .put("total_ms", r.totalMs)
                    .put("error", r.error == null ? JSONObject.NULL : r.error)
                    .put("answer", r.text.length() > 600 ? r.text.substring(0, 600) + "…" : r.text);
            File f = logFile();
            try (FileWriter w = new FileWriter(f, StandardCharsets.UTF_8, true)) {
                w.write(j + "\n");
            }
            List<String> lines = Files.readAllLines(f.toPath(), StandardCharsets.UTF_8);
            if (lines.size() > 1000) Files.write(f.toPath(), lines.subList(lines.size() - 500, lines.size()), StandardCharsets.UTF_8);
            Log.i(TAG, String.format(Locale.US, "%s in %d ms (first word %d ms)%s", r.route, r.totalMs, r.firstTokenMs,
                    r.error == null ? "" : ": " + r.error));
        } catch (Exception e) {
            Log.w(TAG, "couldn't log the escalation", e);
        }
    }

    /** The last n escalations, as a JSON array. */
    public synchronized String recent(int n) {
        try {
            File f = logFile();
            if (!f.isFile()) return "[]";
            List<String> lines = Files.readAllLines(f.toPath(), StandardCharsets.UTF_8);
            return "[" + String.join(",", lines.subList(Math.max(0, lines.size() - n), lines.size())) + "]";
        } catch (Exception e) {
            return "[]";
        }
    }
}
