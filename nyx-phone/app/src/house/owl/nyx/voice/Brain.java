package house.owl.nyx.voice;

import android.content.Context;
import android.os.SystemClock;
import android.util.Base64;
import android.util.Log;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.BufferedReader;
import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.security.SecureRandom;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * The local brain: llama.cpp's llama-server (Snapdragon build, Hexagon NPU backend) running as a child process,
 * started and watched from here. It listens on 127.0.0.1:8371 only, with a key made fresh each start.
 *
 * Why a child process and not JNI: it is the binary and the flags the Phase 1 bake-off measured; it brings
 * grammar-constrained tool calls and prompt caching for Phase 4; and when the NPU's FastRPC session crashes, it
 * takes down only this process, not her face.
 *
 * An app's executables run in the linker's default namespace, which can't see vendor libraries: the libraries'
 * dir and /vendor/lib64 (libOpenCL, libcdsprpc) both go on LD_LIBRARY_PATH; ADSP_LIBRARY_PATH points the DSP at
 * libggml-htp-v73.so. If the NPU won't start, it falls back to the CPU and says so (status()).
 */
public final class Brain {
    public static final String TAG = "NyxBrain";
    static final int PORT = 8371;
    static final String MODEL = "models/llm/qwen3.5-2b-q4_0.gguf";
    private static final long READY_TIMEOUT_MS = 90_000;
    private static final long[] BACKOFF_MS = {2_000, 5_000, 15_000, 60_000};
    private static final int HISTORY_TURNS = 6;
    private static final long FORGET_AFTER_MS = 5 * 60_000;

    private static volatile Brain instance;

    private final Context ctx;
    private final File files;
    private final String key;
    private final String written;                       // her prompt as it is in the file
    private volatile String persona;                   // with how she talks now (Site.persona)
    /** The tools the model may call (Phase 4: assets/brain/tools.json, a pushed files/brain/tools.json wins), or null. */
    private final JSONArray tools;
    private volatile Process proc;
    private volatile int pid = -1;
    private volatile String state = "off";             // off, starting, ready, failed
    private volatile String device = "HTP0";           // HTP0 (the NPU) or CPU
    private volatile String lastError = "";
    private volatile long loadMs = -1, warmMs = -1;
    private volatile int restarts;
    private volatile boolean stopping;
    private final Object lock = new Object();
    private final List<String[]> history = new ArrayList<>();   // {role, content}
    private long lastTurnAt;

    private Brain(Context c) {
        ctx = c.getApplicationContext();
        files = ctx.getFilesDir();
        byte[] r = new byte[24];
        new SecureRandom().nextBytes(r);
        key = Base64.encodeToString(r, Base64.URL_SAFE | Base64.NO_WRAP | Base64.NO_PADDING);
        written = readPersona();
        persona = styled();
        tools = readTools();
    }

    /** Starts the brain once per process (idempotent). */
    public static synchronized void start(Context c) {
        if (instance != null) return;
        instance = new Brain(c);
        Thread t = new Thread(instance::supervise, "nyx-brain");
        t.setDaemon(true);
        t.start();
    }

    public static Brain get() {
        return instance;
    }

    // ------------------------------------------------------------------ the process

    private void supervise() {
        killStale();
        int failures = 0;
        while (!stopping) {
            long t0 = SystemClock.elapsedRealtime();
            boolean ready = launch();
            if (ready) {
                failures = 0;
                warm();
            }
            Process p = proc;
            if (p != null) {
                try {
                    p.waitFor();
                } catch (InterruptedException e) {
                    return;
                }
                Log.w(TAG, "llama-server exited with " + p.exitValue() + " after "
                        + (SystemClock.elapsedRealtime() - t0) / 1000 + " s");
            }
            if (stopping) break;
            state = "failed";
            restarts++;
            failures++;
            // An NPU that dies before it is ready, or twice in a row, is given up on until the next restart.
            if ("HTP0".equals(device) && (!ready || failures >= 2)) {
                Log.w(TAG, "the NPU didn't hold; falling back to the CPU");
                device = "CPU";
            }
            SystemClock.sleep(BACKOFF_MS[Math.min(failures - 1, BACKOFF_MS.length - 1)]);
        }
    }

    /** Starts llama-server and waits for it to listen. True when it is ready. */
    private boolean launch() {
        state = "starting";
        File model = new File(house.owl.nyx.Site.files(ctx), MODEL);
        if (!model.isFile()) {
            lastError = "no model at " + model;
            Log.e(TAG, lastError);
            proc = null;
            return false;
        }
        String lib = ctx.getApplicationInfo().nativeLibraryDir;
        List<String> cmd = new ArrayList<>(List.of(lib + "/libllama-server.so",
                "-m", model.getPath(), "--jinja", "-c", "4096", "-np", "1",
                "--host", "127.0.0.1", "--port", String.valueOf(PORT), "--api-key", key, "--no-webui"));
        if ("HTP0".equals(device)) {
            // the bake-off's settings for the Hexagon backend (llama.cpp issue #26123)
            cmd.addAll(List.of("-dev", "HTP0", "-ngl", "99", "-ub", "128", "-ot", "token_embd.weight=CPU", "-t", "4"));
        } else {
            cmd.addAll(List.of("-dev", "none", "-ngl", "0", "-t", "5"));
        }
        ProcessBuilder pb = new ProcessBuilder(cmd).directory(files).redirectErrorStream(true);
        pb.environment().put("LD_LIBRARY_PATH", lib + ":/vendor/lib64");
        pb.environment().put("ADSP_LIBRARY_PATH", lib);
        long t0 = SystemClock.elapsedRealtime();
        AtomicBoolean listening = new AtomicBoolean();
        try {
            proc = pb.start();
        } catch (IOException e) {
            lastError = "could not start llama-server: " + e.getMessage();
            Log.e(TAG, lastError);
            proc = null;
            return false;
        }
        pid = pidOf(proc);
        writePid(pid);
        Log.i(TAG, "llama-server started on " + device + " (pid " + pid + ")");
        Process p = proc;
        Thread reader = new Thread(() -> pump(p.getInputStream(), listening), "nyx-brain-log");
        reader.setDaemon(true);
        reader.start();
        while (!listening.get() && p.isAlive()) {
            if (SystemClock.elapsedRealtime() - t0 > READY_TIMEOUT_MS) {
                lastError = "llama-server not ready after " + READY_TIMEOUT_MS / 1000 + " s";
                Log.e(TAG, lastError);
                p.destroyForcibly();
                return false;
            }
            SystemClock.sleep(50);
        }
        if (!listening.get()) {
            if (lastError.isEmpty()) lastError = "llama-server exited while loading";
            return false;
        }
        loadMs = SystemClock.elapsedRealtime() - t0;
        state = "ready";
        lastError = "";
        Log.i(TAG, "brain ready on " + device + " in " + loadMs + " ms");
        return true;
    }

    /** Copies the server's output into files/logs/llm.log (kept short) and spots readiness and errors. */
    private void pump(InputStream in, AtomicBoolean listening) {
        File dir = new File(files, "logs");
        //noinspection ResultOfMethodCallIgnored
        dir.mkdirs();
        try (BufferedReader r = new BufferedReader(new InputStreamReader(in, StandardCharsets.UTF_8));
             OutputStream log = new FileOutputStream(new File(dir, "llm.log"))) {
            long written = 0;
            String line;
            while ((line = r.readLine()) != null) {
                if (line.contains("server is listening") || line.contains("listening on http")) listening.set(true);
                if (line.contains("failed") || line.contains("error")) lastError = line.trim();
                if (written < 2_000_000) {
                    byte[] b = (line + "\n").getBytes(StandardCharsets.UTF_8);
                    log.write(b);
                    written += b.length;
                }
            }
        } catch (IOException ignored) {
        }
    }

    /** The written prompt, its "Personality" part replaced by how she talks now. What she loves stays hers in every style. */
    private String styled() {
        return styled(written, house.owl.nyx.Site.persona(ctx));
    }

    static String styled(String written, String now) {
        int a = written.indexOf("Personality:"), b = a < 0 ? -1 : written.indexOf("\n\n", a);
        if (now == null || b < 0) return written;
        int loves = written.indexOf("You love ", a);
        return written.substring(0, a) + now + (loves < 0 || loves > b ? "" : " " + written.substring(loves, b)) + written.substring(b);
    }

    /** How she talks has changed: what was said is forgotten, and the new prompt is read in now, not at the next question. */
    public void restyle() {
        forget();
        String now = styled();
        if (now.equals(persona)) return;
        persona = now;
        if (!"ready".equals(state)) return;
        Thread t = new Thread(this::warm, "nyx-brain-restyle");
        t.setDaemon(true);
        t.start();
    }

    /** Reads the persona once more so its prefix sits in the KV cache before the first real question. */
    private void warm() {
        long t0 = SystemClock.elapsedRealtime();
        List<String[]> m = new ArrayList<>();
        m.add(new String[]{"system", persona});
        m.add(new String[]{"user", "Hi."});
        Turn t = complete(m, 1, null, null);
        warmMs = SystemClock.elapsedRealtime() - t0;
        Log.i(TAG, "persona prefilled in " + warmMs + " ms" + (t.error != null ? " (" + t.error + ")" : ""));
    }

    /** Leftover servers from an earlier process of ours (a crash or an update) hold the port and NPU memory. */
    private void killStale() {
        File pf = new File(files, "llm.pid");
        try {
            int old = Integer.parseInt(new String(Files.readAllBytes(pf.toPath())).trim());
            String cmdline = new String(Files.readAllBytes(new File("/proc/" + old + "/cmdline").toPath()));
            if (cmdline.contains("libllama-server.so")) {
                android.os.Process.killProcess(old);
                Log.i(TAG, "stopped a leftover llama-server (pid " + old + ")");
                SystemClock.sleep(500);
            }
        } catch (Exception ignored) {
        }
    }

    private void writePid(int p) {
        try (OutputStream o = new FileOutputStream(new File(files, "llm.pid"))) {
            o.write(String.valueOf(p).getBytes(StandardCharsets.US_ASCII));
        } catch (IOException ignored) {
        }
    }

    private static int pidOf(Process p) {
        try {   // java.lang.UNIXProcess keeps it in a private field "pid"
            java.lang.reflect.Field f = p.getClass().getDeclaredField("pid");
            f.setAccessible(true);
            return f.getInt(p);
        } catch (Exception e) {
            return -1;
        }
    }

    /** Restart on the NPU, or on the CPU (to test the fallback). */
    public void restart(boolean cpu) {
        device = cpu ? "CPU" : "HTP0";
        state = "starting";     // until the new server listens (the old one still answers for a moment)
        Process p = proc;
        if (p == null) return;
        p.destroy();
        new Thread(() -> {                      // it may be busy, and then it doesn't listen to that
            SystemClock.sleep(3000);
            if (p.isAlive()) p.destroyForcibly();
        }, "nyx-brain-stop").start();
    }

    /** The app that had the phone before had the NPU and the port as well, until it was gone just now. */
    public static void alone() {
        Brain b = instance;
        if (b != null && b.device.equals("CPU")) b.restart(false);
    }

    // ------------------------------------------------------------------ talking

    /** What one answer took. Times in ms from sending the request. */
    public static final class Turn {
        public String text = "", error;
        public long firstTokenMs = -1, totalMs = -1;
        public int promptN = -1, cacheN = -1, predictedN = -1;
        public double promptPerS = -1, predictedPerS = -1;
        public String device;
        /** The model's tool calls: {name, arguments JSON}. */
        public final List<String[]> toolCalls = new ArrayList<>();
    }

    public interface Listener {
        void onText(String delta);
    }

    /**
     * One turn of conversation: the persona, the recent turns (forgotten after 5 quiet minutes) and this question.
     * Streams the answer to the listener as it is written; cancel stops it.
     */
    public Turn say(String user, int maxTokens, Listener l, AtomicBoolean cancel) {
        return say(user, maxTokens, l, cancel, true);
    }

    /**
     * As say(user, ...); with record false the turn isn't added to the history, and the caller adds what she really
     * said with addHistory() (the conductor stops her after two sentences, mid-stream).
     */
    public Turn say(String user, int maxTokens, Listener l, AtomicBoolean cancel, boolean record) {
        List<String[]> m = new ArrayList<>();
        synchronized (lock) {
            long now = SystemClock.elapsedRealtime();
            if (now - lastTurnAt > FORGET_AFTER_MS) history.clear();
            m.add(new String[]{"system", persona});
            m.addAll(history);
        }
        m.add(new String[]{"user", user});
        Turn t = complete(m, maxTokens, l, cancel);
        if (record && t.error == null && !t.text.isEmpty()) addHistory(user, t.text.trim());
        return t;
    }

    /** One exchange into the recent turns (kept for 5 quiet minutes, the last 6). */
    public void addHistory(String user, String reply) {
        if (reply == null || reply.isEmpty()) return;
        synchronized (lock) {
            if (SystemClock.elapsedRealtime() - lastTurnAt > FORGET_AFTER_MS) history.clear();
            history.add(new String[]{"user", user});
            history.add(new String[]{"assistant", reply});
            while (history.size() > 2 * HISTORY_TURNS) history.remove(0);
            lastTurnAt = SystemClock.elapsedRealtime();
        }
    }

    /** The last n exchanges (within 5 quiet minutes), oldest first: {user, her reply}. */
    public List<String[]> recent(int n) {
        List<String[]> out = new ArrayList<>();
        synchronized (lock) {
            if (SystemClock.elapsedRealtime() - lastTurnAt > FORGET_AFTER_MS) return out;
            for (int i = Math.max(0, history.size() - 2 * n); i + 1 < history.size(); i += 2)
                out.add(new String[]{history.get(i)[1], history.get(i + 1)[1]});
        }
        return out;
    }

    public void forget() {
        synchronized (lock) {
            history.clear();
        }
    }

    private Turn complete(List<String[]> messages, int maxTokens, Listener l, AtomicBoolean cancel) {
        Turn t = new Turn();
        t.device = device;
        if (!"ready".equals(state) && !"starting".equals(state)) {
            t.error = "brain " + state + (lastError.isEmpty() ? "" : ": " + lastError);
            return t;
        }
        long t0 = SystemClock.elapsedRealtime();
        HttpURLConnection c = null;
        StringBuilder text = new StringBuilder();
        try {
            JSONArray msgs = new JSONArray();
            for (String[] m : messages) msgs.put(new JSONObject().put("role", m[0]).put("content", m[1]));
            JSONObject body = new JSONObject()
                    .put("messages", msgs)
                    .put("max_tokens", maxTokens)
                    .put("temperature", 0.7)
                    .put("top_p", 0.9)
                    .put("stream", true)
                    .put("cache_prompt", true)
                    .put("chat_template_kwargs", new JSONObject().put("enable_thinking", false));
            if (tools != null) body.put("tools", tools).put("tool_choice", "auto").put("parallel_tool_calls", false);
            c = (HttpURLConnection) new URL("http://127.0.0.1:" + PORT + "/v1/chat/completions").openConnection();
            c.setRequestMethod("POST");
            c.setDoOutput(true);
            c.setConnectTimeout(2000);
            c.setReadTimeout(60_000);
            c.setRequestProperty("Content-Type", "application/json");
            c.setRequestProperty("Authorization", "Bearer " + key);
            try (OutputStream o = c.getOutputStream()) {
                o.write(body.toString().getBytes(StandardCharsets.UTF_8));
            }
            int code = c.getResponseCode();
            if (code != 200) {
                t.error = "llama-server answered " + code;
                return t;
            }
            try (BufferedReader r = new BufferedReader(new InputStreamReader(c.getInputStream(), StandardCharsets.UTF_8))) {
                String line;
                while ((line = r.readLine()) != null) {
                    if (cancel != null && cancel.get()) {
                        t.error = "cancelled";
                        break;
                    }
                    if (!line.startsWith("data: ")) continue;
                    String data = line.substring(6).trim();
                    if (data.equals("[DONE]")) break;
                    JSONObject j = new JSONObject(data);
                    JSONArray ch = j.optJSONArray("choices");
                    if (ch != null && ch.length() > 0) {
                        JSONObject d = ch.getJSONObject(0).optJSONObject("delta");
                        JSONArray tc = d == null ? null : d.optJSONArray("tool_calls");
                        if (tc != null) for (int k = 0; k < tc.length(); k++) {
                            JSONObject c1 = tc.getJSONObject(k);
                            int idx = c1.optInt("index", k);
                            while (t.toolCalls.size() <= idx) t.toolCalls.add(new String[]{"", ""});
                            JSONObject fn = c1.optJSONObject("function");
                            if (fn != null) {
                                String[] cur = t.toolCalls.get(idx);
                                if (fn.has("name") && !fn.isNull("name")) cur[0] += fn.getString("name");
                                if (fn.has("arguments") && !fn.isNull("arguments")) cur[1] += fn.getString("arguments");
                            }
                            if (t.firstTokenMs < 0) t.firstTokenMs = SystemClock.elapsedRealtime() - t0;
                        }
                        String piece = d == null ? null : d.optString("content", null);
                        // with thinking off, Qwen now and then still writes a stray think tag: never say it
                        if (piece != null) piece = piece.replace("<think>", "").replace("</think>", "");
                        if (piece != null && !piece.isEmpty() && !"null".equals(piece)) {
                            if (t.firstTokenMs < 0) t.firstTokenMs = SystemClock.elapsedRealtime() - t0;
                            text.append(piece);
                            if (l != null) l.onText(piece);
                        }
                    }
                    JSONObject tm = j.optJSONObject("timings");
                    if (tm != null) {
                        t.promptN = tm.optInt("prompt_n", -1);
                        t.cacheN = tm.optInt("cache_n", -1);
                        t.predictedN = tm.optInt("predicted_n", -1);
                        t.promptPerS = tm.optDouble("prompt_per_second", -1);
                        t.predictedPerS = tm.optDouble("predicted_per_second", -1);
                    }
                }
            }
        } catch (Exception e) {
            t.error = e.toString();
        } finally {
            if (c != null) c.disconnect();
        }
        t.text = text.toString();
        t.totalMs = SystemClock.elapsedRealtime() - t0;
        return t;
    }

    // ------------------------------------------------------------------ facts

    public String status() {
        return String.format(Locale.US, "{\"state\":\"%s\",\"device\":\"%s\",\"pid\":%d,\"load_ms\":%d,"
                        + "\"warm_ms\":%d,\"restarts\":%d,\"rss_mb\":%d,\"pss_mb\":%d,\"error\":%s}",
                state, device, pid, loadMs, warmMs, restarts, memMb("VmRSS:", "status"),
                memMb("Pss:", "smaps_rollup"), house.owl.nyx.Json.str(lastError));
    }

    /** For /health: short. */
    public String brief() {
        return String.format(Locale.US, "{\"state\":\"%s\",\"device\":\"%s\"}", state, device);
    }

    private int memMb(String field, String file) {
        if (pid <= 0) return -1;
        try {
            for (String line : Files.readAllLines(new File("/proc/" + pid + "/" + file).toPath())) {
                if (line.startsWith(field)) return Integer.parseInt(line.replaceAll("[^0-9]", "")) / 1024;
            }
        } catch (Exception ignored) {
        }
        return -1;
    }

    /** A small file of hers: a pushed files/NAME wins over the APK's assets/NAME; null if neither is there. */
    private String readSmall(String name) {
        File custom = new File(files, name);
        try {
            if (custom.isFile()) return new String(Files.readAllBytes(custom.toPath()), StandardCharsets.UTF_8).trim();
            try (InputStream in = ctx.getAssets().open(name.replaceFirst("^brain/", house.owl.nyx.Site.BRAIN + "/"))) {
                return new String(in.readAllBytes(), StandardCharsets.UTF_8).trim();
            }
        } catch (IOException e) {
            return null;
        }
    }

    private JSONArray readTools() {
        String s = readSmall("brain/tools.json");
        if (s == null) return null;
        try {
            return new JSONArray(s);
        } catch (Exception e) {
            Log.e(TAG, "bad brain/tools.json", e);
            return null;
        }
    }

    /** Phase 4's prompt (brain/prompt.txt: her persona and when to use her tools), else Phase 3's persona. */
    private String readPersona() {
        String p4 = readSmall("brain/prompt.txt");
        if (p4 != null) return p4;
        File custom = new File(files, "voice/persona.txt");      // a pushed override wins
        try {
            if (custom.isFile()) return new String(Files.readAllBytes(custom.toPath()), StandardCharsets.UTF_8).trim();
            try (InputStream in = ctx.getAssets().open("voice/persona.txt")) {
                return new String(in.readAllBytes(), StandardCharsets.UTF_8).trim();
            }
        } catch (IOException e) {
            Log.e(TAG, "no persona", e);
            return "You are Nyx, a playful, warm house assistant. Answer in one or two short sentences.";
        }
    }
}
