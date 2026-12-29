package house.owl.nyx.personal;

import android.content.Context;
import android.net.LocalSocket;
import android.net.LocalSocketAddress;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.util.Log;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.BufferedReader;
import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.Iterator;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

import house.owl.nyx.brain.Move;
import house.owl.nyx.brain.Picked;
import house.owl.nyx.brain.Style;

/**
 * The model on the phone (Qwen3.5-2B on the NPU, llama.cpp's llama-server as a child process, as in the bedroom Nyx's
 * Brain). It answers what no rule knows: it picks one of the same actions, or just talks. It listens on a file socket
 * in the app's own folder, so the app needs no internet permission, and it leaves memory after a quiet while.
 */
final class Mind {
    /** What came back: an action, or words, or neither when it isn't available. */
    record Answer(Move move, String text, String error) {
    }

    interface Done {
        void got(Answer a);
    }

    private static final long KEEP_MS = 5 * 60_000, READY_MS = 30_000;
    private static final int TURNS = 4;
    private static Mind me;

    private final ExecutorService one = Executors.newSingleThreadExecutor();
    private final Handler main = new Handler(Looper.getMainLooper());
    private final Context app;
    private final File sock, model;
    private final List<JSONObject> history = new ArrayList<>();
    private long lastTurn;
    private String system;
    private boolean calm;
    private JSONObject router;
    private JSONArray tools;
    private Process proc;
    private volatile boolean up;
    private String device = "HTP0";
    private final Runnable rest = () -> this.one.execute(this::stop);

    private Mind(Context c) {
        app = c.getApplicationContext();
        sock = new File(app.getFilesDir(), "mind.sock");
        model = new File(app.getExternalFilesDir(null), "models/llm/qwen3.5-2b-q4_0.gguf");
    }

    static synchronized Mind get(Context c) {
        if (me == null) me = new Mind(c);
        return me;
    }

    boolean there() {
        return model.canRead();
    }

    void ask(String words, boolean note, Done done) {
        ask(words, note, false, done);
    }

    /** Asks it one thing; the answer comes on the main thread. With `note` off, the exchange is forgotten (tests). With `only`, it looks for an action and leaves the talking to Hermes. */
    void ask(String words, boolean note, boolean only, Done done) {
        main.removeCallbacks(rest);
        one.execute(() -> {
            Answer a;
            long t0 = SystemClock.elapsedRealtime();
            long[] took = new long[2];
            try {
                boolean cold = start();
                took[0] = SystemClock.elapsedRealtime() - t0;
                a = turn(words, note, only, took);
                Journal.put(app, "model answered", "device", device, "cold", cold, "load_ms", took[0], "ms", SystemClock.elapsedRealtime() - t0 - took[0],
                        "read_tokens", took[1], "tool", a.move == null ? null : a.move.tool, "talk", a.text != null);
            } catch (Exception e) {
                Log.w(Journal.TAG, "the model didn't answer", e);
                Journal.put(app, "model failed", "error", e.getClass().getSimpleName(), "device", device, "ms", SystemClock.elapsedRealtime() - t0);
                stop();
                a = new Answer(null, null, e.toString());
            }
            Answer got = a;
            main.post(() -> done.got(got));
            main.removeCallbacks(rest);
            main.postDelayed(rest, KEEP_MS);
        });
    }

    /** Gets it ready ahead of a question. */
    void warm() {
        main.removeCallbacks(rest);
        one.execute(() -> {
            try {
                if (start()) turn("hi", false, false, new long[2]);
            } catch (Exception e) {
                Log.w(Journal.TAG, "the model didn't start", e);
            }
            main.removeCallbacks(rest);
            main.postDelayed(rest, KEEP_MS);
        });
    }

    // ------------------------------------------------------------------ the process

    /** True when it had to be loaded. */
    private boolean start() throws Exception {
        if (proc != null && proc.isAlive()) return false;
        if (!there()) throw new IOException("no model on the phone");
        if (system == null) {
            system = asset("brain/prompt.txt").replace("{me}", me());
            router = new JSONObject().put("role", "system").put("content", asset("brain/route.txt"));
            tools = new JSONArray(asset("brain/tools.json"));
        }
        if (launch()) return true;
        if (device.equals("HTP0")) {
            Journal.put(app, "the NPU didn't start, using the CPU");
            device = "CPU";
            if (launch()) return true;
        }
        throw new IOException("llama-server didn't start");
    }

    private boolean launch() throws Exception {
        //noinspection ResultOfMethodCallIgnored
        sock.delete();
        String lib = app.getApplicationInfo().nativeLibraryDir;
        List<String> cmd = new ArrayList<>(List.of(lib + "/libllama-server.so", "-m", model.getPath(), "--jinja", "-c", "6144", "-np", "2",
                "--host", sock.getPath(), "--no-webui"));
        cmd.addAll(device.equals("CPU") ? List.of("-dev", "none", "-ngl", "0", "-t", "5")
                : List.of("-dev", "HTP0", "-ngl", "99", "-ub", "128", "-ot", "token_embd.weight=CPU", "-t", "4"));
        ProcessBuilder pb = new ProcessBuilder(cmd).directory(app.getFilesDir()).redirectErrorStream(true);
        // /vendor/lib64 has the NPU's library, but also an older libc++ than Android 17's own libraries need: system first
        pb.environment().put("LD_LIBRARY_PATH", lib + ":/system/lib64:/vendor/lib64");
        pb.environment().put("ADSP_LIBRARY_PATH", lib);
        up = false;
        Process p = proc = pb.start();
        Thread t = new Thread(() -> drain(p.getInputStream()), "nyx-mind-log");
        t.setDaemon(true);
        t.start();
        long t0 = SystemClock.elapsedRealtime();
        while (p.isAlive() && SystemClock.elapsedRealtime() - t0 < READY_MS) {
            if (sock.exists()) {
                try {
                    if (http("GET", "/health", null).contains("ok")) return up = true;
                } catch (IOException ignored) {              // still loading
                }
            }
            SystemClock.sleep(60);
        }
        stop();
        return false;
    }

    /** Its start-up lines go to logcat; once it is ready only errors do, and none of them hold what was asked. */
    private void drain(InputStream in) {
        try (BufferedReader r = new BufferedReader(new InputStreamReader(in, StandardCharsets.UTF_8))) {
            for (String s; (s = r.readLine()) != null; ) if (!up || s.contains("error") || s.contains("failed")) Log.i("NyxMind", s);
        } catch (IOException ignored) {
        }
    }

    private void stop() {
        if (proc != null) proc.destroy();
        proc = null;
    }

    // ------------------------------------------------------------------ one turn

    /** First which action (it has to pick one, "talk" included); only then, for talk, her words. */
    private Answer turn(String words, boolean note, boolean only, long[] took) throws Exception {
        JSONObject you = new JSONObject().put("role", "user").put("content", words);
        // "my grandma passed away" asks for nothing: it took that for something she can't do
        boolean grave = Style.grave(words);
        JSONObject msg = grave ? new JSONObject() : complete(new JSONObject().put("id_slot", 0).put("messages", new JSONArray().put(router).put(you)).put("tools", tools)
                .put("tool_choice", "required").put("parallel_tool_calls", false).put("max_tokens", 90).put("temperature", 0), took);
        JSONArray calls = msg.optJSONArray("tool_calls");
        if (calls != null && calls.length() > 0) {
            JSONObject f = calls.getJSONObject(0).getJSONObject("function");
            Move move = Picked.move(f.getString("name"), map(new JSONObject(f.optString("arguments", "{}"))), words);
            // "I'm so tired of laundry" neither, so with Hermes there it may answer
            if (move != null && !move.tool.equals("chat") && !(only && move.tool.equals("not_yet") && !Picked.cant(move.str("what")))) return new Answer(move, null, null);
        }
        if (only) return new Answer(null, null, null);
        if (SystemClock.elapsedRealtime() - lastTurn > KEEP_MS) history.clear();
        // something sad stays sad for as long as you talk about it
        calm = grave || calm && note && !history.isEmpty();
        JSONArray m = new JSONArray().put(new JSONObject().put("role", "system").put("content", system.replace("{style}", Style.forPhone(Manner.now(app), calm))));
        if (note) for (JSONObject h : history) m.put(h);
        // the first answer to it is not left to a model this small
        msg = grave ? new JSONObject().put("content", Style.kind(words)) : complete(new JSONObject().put("id_slot", 1).put("messages", m.put(you)).put("max_tokens", 90).put("temperature", 0.7).put("top_p", 0.9), took);
        String text = msg.isNull("content") ? "" : msg.optString("content").replaceAll("(?s)<think>.*?</think>|</?think>", "").replaceAll("[*_#`]", "").strip();
        if (!grave) text = short_(text);
        if (text.isEmpty()) return new Answer(null, null, "no words");
        if (note) {
            history.add(you);
            history.add(new JSONObject().put("role", "assistant").put("content", text));
            while (history.size() > 2 * TURNS) history.remove(0);
            lastTurn = SystemClock.elapsedRealtime();
        }
        return new Answer(null, text, null);
    }

    /** Three whole sentences at most: it runs on, and it is cut off at 90 tokens. */
    static String short_(String t) {
        java.util.regex.Matcher m = java.util.regex.Pattern.compile("[.!?…]+[\"”']?(?=\\s|$)").matcher(t);
        int end = 0;
        for (int n = 0; n < 3 && m.find(); n++) end = m.end();
        return end == 0 ? t : t.substring(0, end);
    }

    private JSONObject complete(JSONObject body, long[] took) throws Exception {
        body.put("cache_prompt", true).put("chat_template_kwargs", new JSONObject().put("enable_thinking", false));
        JSONObject r = new JSONObject(http("POST", "/v1/chat/completions", body.toString()));
        JSONObject timings = r.optJSONObject("timings");
        if (timings != null) took[1] += timings.optLong("prompt_n");
        return r.getJSONArray("choices").getJSONObject(0).getJSONObject("message");
    }

    private static Map<String, Object> map(JSONObject o) {
        Map<String, Object> out = new HashMap<>();
        for (Iterator<String> k = o.keys(); k.hasNext(); ) {
            String key = k.next();
            if (!o.isNull(key)) out.put(key, o.opt(key));
        }
        return out;
    }

    private String http(String method, String path, String body) throws IOException {
        byte[] b = body == null ? new byte[0] : body.getBytes(StandardCharsets.UTF_8);
        try (LocalSocket s = new LocalSocket(LocalSocket.SOCKET_STREAM)) {
            s.connect(new LocalSocketAddress(sock.getPath(), LocalSocketAddress.Namespace.FILESYSTEM));
            s.setSoTimeout(45_000);
            OutputStream o = s.getOutputStream();
            o.write((method + " " + path + " HTTP/1.1\r\nHost: nyx\r\nConnection: close\r\nContent-Type: application/json\r\nContent-Length: "
                    + b.length + "\r\n\r\n").getBytes(StandardCharsets.US_ASCII));
            o.write(b);
            o.flush();
            String all = new String(s.getInputStream().readAllBytes(), StandardCharsets.UTF_8);
            int cut = all.indexOf("\r\n\r\n");
            if (cut < 0 || !all.startsWith("HTTP/1.1 200")) throw new IOException("answered " + all.substring(0, Math.min(12, all.length())));
            return all.substring(cut + 4);
        }
    }

    /** Your first name, from the Gmail file; without it she says "the owner". */
    private String me() {
        String me = app.getSharedPreferences("mail", 0).getString("me", "").strip();
        return me.isEmpty() ? "the owner" : me.split("\\s+")[0];
    }

    private String asset(String name) throws IOException {
        try (InputStream in = app.getAssets().open(name)) {
            return new String(in.readAllBytes(), StandardCharsets.UTF_8).trim();
        }
    }
}
