package house.owl.nyx.brain;

import android.content.Context;
import android.net.ConnectivityManager;
import android.net.Network;
import android.net.NetworkCapabilities;
import android.os.SystemClock;
import android.util.Log;

import house.owl.nyx.Site;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.BufferedReader;
import java.io.File;
import java.io.FileWriter;
import java.io.InputStreamReader;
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
 * Her big brain (plan.md §3 tier 3; docs/remote-brain.md R2–R4): the `nyx-bedroom` Hermes profile on WiseOwl
 * (DeepSeek, Home Assistant, the web), streamed back into her voice.
 *
 * One route, the home network (Site.hermes has the address and the profile's key). She never leaves
 * the bedroom, so the tunnel (nyx.schumannmedia.net) isn't hers any more: it belongs to the carried phone's Nyx,
 * profile `nyx-phone`. If it fails she says plainly that she can't reach her big brain. She never makes up an answer.
 *
 * Every question starts with the room she stands in (files/brain.json "room"), as Hermes gets it from the other Nyx:
 * "[room: Master Bedroom] …". Her SOUL is shared, so nothing else tells Hermes where she is.
 *
 * The key is pushed to files/secrets/hermes.key and never logged. One Hermes session per conversation: X-Hermes-Session-Id is sent back
 * while she's talked to within 5 minutes. Every escalation goes to files/escalations.jsonl: what was sent, by
 * which route, how long it took, and what came back.
 */
public final class BigBrain {
    static final String TAG = "NyxBigBrain";
    static final int CONNECT_MS = 3000;
    /** Hermes may look things up before it writes (web, HA): it gets this long for its first word. */
    static final long FIRST_TOKEN_MS = 45_000, TOTAL_MS = 90_000;     // the news took it 21 s and more (2026-12-29)
    static final long SESSION_IDLE_MS = 5 * 60_000;

    private static volatile BigBrain instance;
    private final Context ctx;
    private final ScheduledExecutorService watchdog = Executors.newSingleThreadScheduledExecutor();
    private String session;
    private long sessionAt;
    /** Something was wrong in this conversation: she stays calm and kind until it ends. */
    private boolean calm;
    /** Routes to try, in order (files/brain.json "big_routes" overrides, for tests: ["lan"], []). */
    private volatile List<String> routes = new ArrayList<>(List.of("lan"));
    /** The big brain answers whatever the rules and the phone's tools don't (brain.json "big_primary", default on). */
    public volatile boolean primary = true;

    /** Where she stands, or "" (brain.json "room"). */
    private String room = "";

    private BigBrain(Context c) {
        ctx = c.getApplicationContext();
        read();
    }

    private long stamp;

    /** brain.json, again when it changes. */
    private synchronized void read() {
        long at = new File(ctx.getFilesDir(), "brain.json").lastModified();
        if (at == stamp) return;
        stamp = at;
        try {
            File f = new File(ctx.getFilesDir(), "brain.json");
            if (f.isFile()) {
                JSONObject o = new JSONObject(new String(Files.readAllBytes(f.toPath()), StandardCharsets.UTF_8));
                primary = o.optBoolean("big_primary", true);
                room = o.optString("room", "").strip();
                JSONArray a = o.optJSONArray("big_routes");
                if (a != null) {
                    List<String> r = new ArrayList<>();
                    for (int i = 0; i < a.length(); i++) if (a.getString(i).equals("lan")) r.add("lan");
                    routes = r;
                }
            }
        } catch (Exception e) {
            Log.w(TAG, "bad brain.json", e);
        }
    }

    public static synchronized BigBrain get(Context c) {
        if (instance == null) instance = new BigBrain(c);
        else instance.read();
        return instance;
    }

    /** For tests: which routes to try ("lan", "none"). */
    public void setRoutes(String csv) {
        List<String> r = new ArrayList<>();
        for (String s : csv.split(",")) if (s.trim().equals("lan")) r.add("lan");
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
        return Site.hermes(ctx);
    }

    /**
     * Asks Hermes, streaming the answer to `l` as it comes. `context` (or null) is a short note of what was said
     * before on the phone and what she remembers that bears on it; it goes in front of the question.
     */
    public Result ask(String question, String why, String context, Listener l, AtomicBoolean cancel) {
        Result r = new Result();
        long t0 = SystemClock.elapsedRealtime();
        String content = context == null || context.isBlank() ? question : context + "\n\nNow: " + question;
        if (!room.isEmpty()) content = "[room: " + room + "] " + content;
        r.sentChars = content.length();
        if (!configured()) {
            r.error = "no credentials in files/secrets";
        } else if (!online()) {
            r.error = "no network";
        } else {
            for (String route : routes) {
                r.tried.add(route);
                r.error = null;
                stream(route, content, house.owl.nyx.Site.grave(question), l, cancel, r, t0);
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

    private void stream(String route, String content, boolean grave, Listener l, AtomicBoolean cancel, Result r, long t0) {
        java.util.concurrent.atomic.AtomicReference<Site.Talk> open = new java.util.concurrent.atomic.AtomicReference<>();
        Runnable cut = () -> {
            Site.Talk t = open.get();
            if (t != null) t.close();
        };
        ScheduledFuture<?> dog = null, hangUp = null;
        try {
            String had, tone;
            synchronized (this) {
                had = session != null && System.currentTimeMillis() - sessionAt < SESSION_IDLE_MS ? session : null;
                calm = grave || had != null && calm;
                tone = Site.tone(ctx, calm);
            }
            JSONArray say = new JSONArray();
            if (tone != null) say.put(new JSONObject().put("role", "system").put("content", tone));      // Hermes puts it after its own character, for this answer only
            JSONObject body = new JSONObject().put("model", Site.agent(ctx)).put("stream", true)
                    .put("messages", say.put(new JSONObject().put("role", "user").put("content", content)));
            AtomicBoolean gotFirst = new AtomicBoolean();
            dog = watchdog.schedule(() -> {
                if (!gotFirst.get()) cut.run();           // no first word in time: give up this route
            }, FIRST_TOKEN_MS, TimeUnit.MILLISECONDS);
            ScheduledFuture<?> cap = watchdog.schedule(cut, TOTAL_MS, TimeUnit.MILLISECONDS);
            // a barge-in cancels at once, even while Hermes is still looking something up (no line to read yet)
            if (cancel != null) hangUp = watchdog.scheduleWithFixedDelay(() -> {
                if (cancel.get()) cut.run();
            }, 100, 100, TimeUnit.MILLISECONDS);
            // keepalives come every 10 s once it streams
            Site.Talk c = Site.hermes(ctx, body.toString(), had, CONNECT_MS, (int) FIRST_TOKEN_MS + 5000, open::set);
            int code = c.code();
            r.connectMs = SystemClock.elapsedRealtime() - t0;
            if (code != 200) {
                // 401: the key; 404: no such profile
                r.error = route + " answered " + code;
                cap.cancel(false);
                return;
            }
            String sid = c.header("X-Hermes-Session-Id");
            if (sid != null && !sid.isEmpty()) {
                r.session = sid;
                synchronized (this) {
                    session = sid;
                    sessionAt = System.currentTimeMillis();
                }
            }
            StringBuilder text = new StringBuilder();
            try (BufferedReader in = new BufferedReader(new InputStreamReader(c.in(), StandardCharsets.UTF_8))) {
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
            cut.run();
        }
    }

    /** A new conversation: the next escalation starts a new Hermes session. */
    public synchronized void newSession() {
        session = null;
        calm = false;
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
                    .put("to", r.route.equals("lan") ? "Hermes " + Site.agent(ctx) + " at home" : "nobody")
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
