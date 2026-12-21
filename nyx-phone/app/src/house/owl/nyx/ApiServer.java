package house.owl.nyx;

import android.content.Context;
import android.os.SystemClock;
import android.util.Log;

import java.io.BufferedInputStream;
import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.HashMap;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;

/**
 * Nyx's HTTP API on the LAN (port 8370).
 *
 *   GET  /health                    open: read-only facts for the owlhouse checks
 *   POST /announce                  body = {"message": "..."} (at most 300 characters): she says it as soon as she is
 *                                   free (waits up to 30 s, then a caption). Its own token, "Authorization: Bearer
 *                                   <announce token>" (~/.config/nyx-phone/announce.token, compiled in), held by Home
 *                                   Assistant: it can make her speak and nothing else, unlike the admin token.
 *
 * Everything under /admin needs "Authorization: Bearer <token>" (the token is baked in at build time from
 * ~/.config/nyx-phone/api.token on the build machine). It lets the house manage the phone without adb:
 *
 *   GET    /admin/info              build, storage, paths
 *   POST   /admin/install           body = an APK signed with Nyx's key; installed silently (device owner)
 *   GET    /admin/install/status    the last install's result
 *   PUT    /admin/files/<path>      body = file, written under the app's files dir (models etc.); answers its sha256
 *   GET    /admin/files[/<dir>]     list
 *   DELETE /admin/files/<path>
 *   POST   /admin/exec?timeout=S    body = a shell command, run as the app (cwd = files dir); answers code + output
 *   GET    /admin/logcat?lines=N    the app's own log
 *   GET    /admin/screenshot        PNG of Nyx's window
 *   POST   /admin/dev?cmd=...       unlock | lock | apply | reboot | release (give up device ownership) |
 *                                   wifi&arg=on|off [S] (off comes back on by itself after S s, default 900)
 *   POST   /admin/face?cmd=..&arg=  test the face (FaceView.command)
 *   POST   /admin/voice?cmd=..&arg= the voice loop: status | ears on|off (her face listens while she hears
 *                                   speech) | wake [cutoff X | barge X | rewind MS | trace | trace get] | listen (as if woken) | tap (a quick tap) |
 *                                   stt [load | pad MS] | turns [N] | say TEXT (in her voice) |
 *                                   tts [load | gain X | threads N | prepare TEXT] | parrot on|off (she says back what she hears) |
 *                                   llm TEXT (ask the brain; the answer as a caption) |
 *                                   forget (the conversation) | restart [cpu] (the brain: on the NPU, or the CPU)
 *   GET    /admin/voice/record?s=N  the next N seconds of the microphone, as a WAV
 *   POST   /admin/voice/inject      body = a 16 kHz mono WAV, heard in place of the microphone (tests)
 */
final class ApiServer extends Thread {
    private static final int MAX_EXEC_OUTPUT = 2 * 1024 * 1024;
    private final Context ctx;
    private final int port;
    private final ExecutorService pool = Executors.newFixedThreadPool(4);
    private final long started = SystemClock.elapsedRealtime();
    private volatile ServerSocket server;

    ApiServer(Context ctx, int port) {
        super("nyx-api");
        this.ctx = ctx.getApplicationContext();
        this.port = port;
        setDaemon(true);
    }

    void shutdown() {
        try {
            if (server != null) server.close();
        } catch (IOException ignored) {
        }
        pool.shutdownNow();
    }

    @Override
    public void run() {
        while (!isInterrupted()) {
            try (ServerSocket s = new ServerSocket()) {
                server = s;
                s.setReuseAddress(true);
                s.bind(new InetSocketAddress(port));
                while (!s.isClosed()) {
                    Socket c = s.accept();
                    pool.execute(() -> serve(c));
                }
            } catch (Exception e) {
                if (server != null && server.isClosed() && pool.isShutdown()) return;
                Log.e(Owner.TAG, "api server stopped; retrying", e);
                SystemClock.sleep(5000);
            }
        }
    }

    // ---- HTTP plumbing ----------------------------------------------------------------------------------------

    static final class Req {
        String method = "";
        String path = "";
        final Map<String, String> query = new HashMap<>();
        final Map<String, String> headers = new HashMap<>();
        long length;
        InputStream body;
    }

    static final class Res {
        int code = 200;
        String type = "application/json";
        byte[] body = new byte[0];

        static Res json(int code, String json) {
            Res r = new Res();
            r.code = code;
            r.body = json.getBytes(StandardCharsets.UTF_8);
            return r;
        }

        static Res text(int code, String text) {
            Res r = json(code, text);
            r.type = "text/plain; charset=utf-8";
            return r;
        }
    }

    private void serve(Socket c) {
        try (Socket sock = c) {
            sock.setSoTimeout(120_000);
            InputStream in = new BufferedInputStream(sock.getInputStream(), 1 << 16);
            Req q = parse(in);
            Res r;
            if (q == null) {
                r = Res.json(400, "{\"error\":\"bad request\"}");
            } else {
                try {
                    r = route(q);
                } catch (Exception e) {
                    Log.w(Owner.TAG, "api error on " + q.path, e);
                    r = Res.json(500, "{\"error\":" + Json.str(String.valueOf(e)) + "}");
                }
            }
            OutputStream out = sock.getOutputStream();
            out.write(("HTTP/1.1 " + r.code + " " + reason(r.code) + "\r\nContent-Type: " + r.type
                    + "\r\nContent-Length: " + r.body.length + "\r\nConnection: close\r\n\r\n")
                    .getBytes(StandardCharsets.US_ASCII));
            out.write(r.body);
            out.flush();
        } catch (Exception e) {
            Log.w(Owner.TAG, "api connection failed", e);
        }
    }

    private static String reason(int code) {
        switch (code) {
            case 200: return "OK";
            case 202: return "Accepted";
            case 400: return "Bad Request";
            case 401: return "Unauthorized";
            case 404: return "Not Found";
            default: return "Error";
        }
    }

    private static String readLine(InputStream in) throws IOException {
        ByteArrayOutputStream b = new ByteArrayOutputStream();
        int ch;
        while ((ch = in.read()) != -1) {
            if (ch == '\n') break;
            if (ch != '\r') b.write(ch);
            if (b.size() > 8192) throw new IOException("header line too long");
        }
        if (ch == -1 && b.size() == 0) return null;
        return b.toString("ISO-8859-1");
    }

    private static Req parse(InputStream in) throws IOException {
        String line = readLine(in);
        if (line == null) return null;
        String[] parts = line.split(" ");
        if (parts.length < 2) return null;
        Req q = new Req();
        q.method = parts[0];
        String target = parts[1];
        int qi = target.indexOf('?');
        q.path = URLDecoder.decode(qi < 0 ? target : target.substring(0, qi), "UTF-8");
        if (qi >= 0) {
            for (String kv : target.substring(qi + 1).split("&")) {
                int e = kv.indexOf('=');
                if (e > 0) q.query.put(URLDecoder.decode(kv.substring(0, e), "UTF-8"),
                        URLDecoder.decode(kv.substring(e + 1), "UTF-8"));
            }
        }
        String h;
        while ((h = readLine(in)) != null && !h.isEmpty()) {
            int colon = h.indexOf(':');
            if (colon > 0) q.headers.put(h.substring(0, colon).trim().toLowerCase(Locale.US), h.substring(colon + 1).trim());
        }
        String cl = q.headers.get("content-length");
        q.length = cl == null ? 0 : Long.parseLong(cl);
        q.body = new LimitedInput(in, q.length);
        return q;
    }

    /** The request body: exactly Content-Length bytes. */
    static final class LimitedInput extends InputStream {
        private final InputStream in;
        private long left;

        LimitedInput(InputStream in, long n) {
            this.in = in;
            this.left = n;
        }

        @Override
        public int read() throws IOException {
            if (left <= 0) return -1;
            int b = in.read();
            if (b >= 0) left--;
            return b;
        }

        @Override
        public int read(byte[] buf, int off, int len) throws IOException {
            if (left <= 0) return -1;
            int n = in.read(buf, off, (int) Math.min(len, left));
            if (n > 0) left -= n;
            return n;
        }
    }

    private static byte[] readAll(InputStream in, int max) throws IOException {
        ByteArrayOutputStream b = new ByteArrayOutputStream();
        byte[] buf = new byte[8192];
        int n;
        while ((n = in.read(buf)) > 0) {
            if (b.size() + n > max) throw new IOException("body too large");
            b.write(buf, 0, n);
        }
        return b.toByteArray();
    }

    /** POST /announce: the house's one way to make her speak (Home Assistant's announcements). */
    private Res announce(Req q) throws Exception {
        if (!bearer(q, Secrets.ANNOUNCE_TOKEN)) return Res.json(401, "{\"error\":\"unauthorized\"}");
        if (!q.method.equals("POST")) return Res.json(405, "{\"error\":\"POST a JSON body {\\\"message\\\": ...}\"}");
        if (q.length <= 0 || q.length > 4096) return Res.json(400, "{\"error\":\"a JSON body of at most 4 KB\"}");
        String msg;
        try {
            msg = new org.json.JSONObject(new String(readAll(q.body, 4096), StandardCharsets.UTF_8))
                    .optString("message", "").replaceAll("\\s+", " ").trim();
        } catch (org.json.JSONException e) {
            return Res.json(400, "{\"error\":\"not JSON\"}");
        }
        if (msg.isEmpty() || msg.length() > 300) return Res.json(400, "{\"error\":\"message: 1 to 300 characters\"}");
        house.owl.nyx.voice.Conductor c = house.owl.nyx.voice.Conductor.get();
        if (c == null) announceNoConductor(msg);
        else c.announceWhenFree(msg, 30_000);
        android.util.Log.i("nyx", "announce from " + q.headers.getOrDefault("user-agent", "?") + ": " + msg);
        return Res.json(202, "{\"queued\":" + Json.str(msg) + "}");
    }

    /**
     * An announcement with the voice loop not running (the app not in front, as after a boot or a service
     * restart): she still says it, straight through her voice, instead of the old 503 that dropped it. The model
     * may still be loading, so this waits up to 30 s for it (as announceWhenFree does) and shows a caption if it
     * never becomes ready. Audio out only: no microphone, no wake word.
     */
    private void announceNoConductor(String msg) {
        house.owl.nyx.voice.Tts tts = house.owl.nyx.voice.Tts.get(ctx);
        Thread t = new Thread(() -> {
            long until = System.currentTimeMillis() + 30_000;
            while (true) {
                if (tts.ready()) {
                    tts.clearStop();
                    tts.speakPlain(msg, new house.owl.nyx.voice.Tts.Listener() {
                        @Override
                        public void onStart(long ms) {
                            caption(msg);
                        }
                    });
                    return;
                }
                if (System.currentTimeMillis() > until) {
                    caption(msg);
                    return;
                }
                try {
                    Thread.sleep(250);
                } catch (InterruptedException e) {
                    return;
                }
            }
        }, "nyx-announce");
        t.setDaemon(true);
        t.start();
    }

    /** Her caption for what she says (the face stage text); same as the Conductor caption. */
    private void caption(String text) {
        try {
            house.owl.nyx.face.FaceView.command("say", text);
        } catch (InterruptedException ignored) {
        }
    }

    private boolean authorized(Req q) {
        return bearer(q, Secrets.API_TOKEN);
    }

    private static boolean bearer(Req q, String token) {
        String h = q.headers.get("authorization");
        if (h == null || !h.startsWith("Bearer ")) return false;
        byte[] got = h.substring(7).trim().getBytes(StandardCharsets.UTF_8);
        byte[] want = token.getBytes(StandardCharsets.UTF_8);
        return want.length >= 16 && MessageDigest.isEqual(got, want);
    }

    // ---- routes -----------------------------------------------------------------------------------------------

    private Res route(Req q) throws Exception {
        if (q.path.equals("/health") || q.path.equals("/")) {
            return Res.json(200, Health.json(ctx, started));
        }
        if (q.path.equals("/announce")) return announce(q);
        if (!q.path.startsWith("/admin/")) return Res.json(404, "{\"error\":\"not found\"}");
        if (!authorized(q)) return Res.json(401, "{\"error\":\"unauthorized\"}");

        String p = q.path.substring("/admin".length());
        String m = q.method;
        if (m.equals("GET") && p.equals("/info")) return Res.json(200, info());
        if (m.equals("POST") && p.equals("/install")) return install(q);
        if (m.equals("GET") && p.equals("/install/status")) return Res.json(200, Installer.lastResult(ctx));
        if (p.equals("/files") || p.startsWith("/files/")) return files(q, p.substring("/files".length()));
        if (m.equals("POST") && p.equals("/exec")) return exec(q);
        if (m.equals("GET") && p.equals("/logcat")) return logcat(q);
        if (m.equals("GET") && p.equals("/screenshot")) return screenshot();
        if (m.equals("POST") && p.equals("/dev")) return dev(q);
        if (m.equals("POST") && p.equals("/voice")) return Res.json(200, voice(q));
        if (m.equals("POST") && p.equals("/brain")) return Res.json(200, house.owl.nyx.brain.Admin.handle(ctx,
                q.query.getOrDefault("cmd", "status"), q.query.getOrDefault("arg", "")));
        if (m.equals("GET") && p.equals("/voice/record")) return record(q);
        if (m.equals("POST") && p.equals("/voice/inject")) {
            house.owl.nyx.voice.Ears e = house.owl.nyx.voice.Ears.get();
            if (e == null || q.length <= 0 || q.length > 32L * 1024 * 1024) return Res.json(400, "{\"error\":\"need her ears and a WAV\"}");
            ByteArrayOutputStream buf = new ByteArrayOutputStream();
            byte[] chunk = new byte[65536];
            long left = q.length;
            while (left > 0) {
                int n = q.body.read(chunk, 0, (int) Math.min(chunk.length, left));
                if (n < 0) break;
                buf.write(chunk, 0, n);
                left -= n;
            }
            double s = e.inject(buf.toByteArray());
            if (s < 0) return Res.json(400, "{\"error\":\"a 16 kHz mono 16-bit WAV, please\"}");
            return Res.json(200, String.format(Locale.US, "{\"seconds\":%.2f}", s));
        }
        if (m.equals("POST") && p.equals("/face")) {
            return Res.json(200, house.owl.nyx.face.FaceView.command(q.query.getOrDefault("cmd", ""),
                    q.query.get("arg")));
        }
        return Res.json(404, "{\"error\":\"not found\"}");
    }

    private Res record(Req q) throws Exception {
        house.owl.nyx.voice.Ears e = house.owl.nyx.voice.Ears.get();
        int s = Integer.parseInt(q.query.getOrDefault("s", "5"));
        byte[] wav = e == null ? null : e.record(s);
        if (wav == null) return Res.json(409, "{\"error\":\"her ears are off\"}");
        Res r = new Res();
        r.type = "audio/wav";
        r.body = wav;
        return r;
    }

    private String voice(Req q) throws Exception {
        house.owl.nyx.voice.Brain b = house.owl.nyx.voice.Brain.get();
        house.owl.nyx.voice.Ears ears = house.owl.nyx.voice.Ears.get();
        if (b == null) return "{\"error\":\"the brain isn't running\"}";
        String arg = q.query.getOrDefault("arg", "");
        switch (q.query.getOrDefault("cmd", "status")) {
            case "status":
                house.owl.nyx.voice.WakeWord ww = house.owl.nyx.voice.WakeWord.get();
                house.owl.nyx.voice.Conductor cc = house.owl.nyx.voice.Conductor.get();
                house.owl.nyx.voice.Stt stt = house.owl.nyx.voice.Stt.get();
                house.owl.nyx.voice.Tts tts = house.owl.nyx.voice.Tts.get();
                return "{\"brain\":" + b.status() + ",\"ears\":" + (ears == null ? "null" : ears.status())
                        + ",\"wake\":" + (ww == null ? "null" : ww.status())
                        + ",\"stt\":" + (stt == null ? "null" : stt.status())
                        + ",\"tts\":" + (tts == null ? "null" : tts.status())
                        + ",\"conductor\":" + (cc == null ? "null" : cc.status()) + "}";
            case "wake": {
                house.owl.nyx.voice.WakeWord w = house.owl.nyx.voice.WakeWord.get();
                if (w == null) return "{\"error\":\"the wake word isn't running\"}";
                if (arg.startsWith("cutoff ")) w.setCutoff(Double.parseDouble(arg.substring(7).trim()));
                else if (arg.startsWith("barge ") && house.owl.nyx.voice.Conductor.get() != null)
                    house.owl.nyx.voice.Conductor.get().setBargeCutoff(Double.parseDouble(arg.substring(6).trim()));
                else if (arg.startsWith("rewind ") && house.owl.nyx.voice.Conductor.get() != null)
                    house.owl.nyx.voice.Conductor.get().setRewindMs(Integer.parseInt(arg.substring(7).trim()));
                else if (arg.equals("trace")) w.traceNextInjection();
                else if (arg.equals("trace get")) return "{\"probabilities\":" + w.traceJson() + "}";
                return "{\"wake\":" + w.status() + "}";
            }
            case "stt": {
                house.owl.nyx.voice.Stt st = house.owl.nyx.voice.Stt.get(ctx);
                if (arg.equals("load")) st.load();
                else if (arg.startsWith("pad ")) st.setPadMs(Integer.parseInt(arg.substring(4).trim()));
                return "{\"stt\":" + st.status() + "}";
            }
            case "say": {
                if (arg.isEmpty()) return "{\"error\":\"arg = what to say\"}";
                house.owl.nyx.voice.Conductor c = house.owl.nyx.voice.Conductor.get();
                if (c == null) return "{\"error\":\"the conductor isn't running\"}";
                house.owl.nyx.voice.Tts.Said s = c.say(arg);
                if (s == null && house.owl.nyx.voice.Tts.get(ctx).ready())
                    return "{\"error\":\"she's busy\",\"conductor\":" + c.status() + "}";
                if (s == null) return "{\"error\":\"her voice isn't loaded\",\"tts\":"
                        + house.owl.nyx.voice.Tts.get(ctx).status() + "}";
                return "{\"said\":" + house.owl.nyx.voice.Tts.get(ctx).status() + "}";
            }
            case "tts": {
                house.owl.nyx.voice.Tts ts = house.owl.nyx.voice.Tts.get(ctx);
                if (arg.equals("load")) ts.load();
                else if (arg.startsWith("gain ")) ts.setGain(Float.parseFloat(arg.substring(5).trim()));
                else if (arg.startsWith("threads ")) ts.setThreads(Integer.parseInt(arg.substring(8).trim()));
                else if (arg.equals("save")) return "{\"saved\":" + Json.str(ts.saveLast()) + "}";
                else if (arg.equals("fillers save")) return "{\"saved\":" + Json.str(ts.saveFillers()) + "}";
                else if (arg.startsWith("fillers ")) ts.setFillers(arg.endsWith(" on"));
                else if (arg.startsWith("config ")) {          // config THREADS PROVIDER MODEL_FILE
                    String[] c = arg.substring(7).trim().split("\\s+");
                    ts.reconfigure(Integer.parseInt(c[0]), c[1], c[2]);
                }
                else if (arg.startsWith("prepare ")) return "{\"spoken\":" + Json.str(ts.prepare(arg.substring(8), null)) + "}";
                return "{\"tts\":" + ts.status() + "}";
            }
            case "acks": {
                house.owl.nyx.voice.Conductor c = house.owl.nyx.voice.Conductor.get();
                if (c == null) return "{\"error\":\"the conductor isn't running\"}";
                c.setAcks(arg.equals("on"));
                return "{\"conductor\":" + c.status() + "}";
            }
            case "parrot": {
                house.owl.nyx.voice.Conductor c = house.owl.nyx.voice.Conductor.get();
                if (c == null) return "{\"error\":\"the conductor isn't running\"}";
                c.setParrot(arg.equals("on"));
                return "{\"conductor\":" + c.status() + "}";
            }
            case "turns": {
                house.owl.nyx.voice.Conductor c = house.owl.nyx.voice.Conductor.get();
                int n = arg.isEmpty() ? 10 : Integer.parseInt(arg.trim());
                return "{\"turns\":" + (c == null ? "[]" : c.recentTurns(n)) + "}";
            }
            case "listen": {
                house.owl.nyx.voice.Conductor c = house.owl.nyx.voice.Conductor.get();
                if (c == null) return "{\"error\":\"the conductor isn't running\"}";
                c.listenNow();
                return "{\"ok\":true}";
            }
            case "tap": {                      // a quick tap on her face, as the touchscreen sends it
                house.owl.nyx.voice.Conductor c = house.owl.nyx.voice.Conductor.get();
                if (c == null) return "{\"error\":\"the conductor isn't running\"}";
                c.tap();
                return "{\"ok\":true,\"conductor\":" + c.status() + "}";
            }
            case "ears":
                if (ears == null) return "{\"error\":\"her ears haven't started\"}";
                if (arg.startsWith("source ") || arg.startsWith("mode ")) {
                    String[] kv = arg.split(" ", 2);
                    String bad = ears.configure(kv[0], kv[1].trim());
                    if (bad != null) return "{\"error\":" + Json.str(kv[0] + " = " + bad) + "}";
                    Thread.sleep(1500);
                } else if (arg.equals("restart")) {
                    ears.restart();
                    Thread.sleep(1500);
                } else ears.vadTest(arg.equals("on"));
                return "{\"ears\":" + ears.status() + "}";
            case "forget":
                b.forget();
                return "{\"ok\":true}";
            case "restart":
                b.restart(arg.equals("cpu"));
                return "{\"ok\":true}";
            case "llm": {
                if (arg.isEmpty()) return "{\"error\":\"arg = what to ask\"}";
                house.owl.nyx.face.FaceView.command("state", "processing");
                house.owl.nyx.voice.Brain.Turn t = b.say(arg, 80, null, null);
                house.owl.nyx.face.FaceView.command("state", "wake");
                // she says it (M4); with no voice loaded it's a caption, as before
                house.owl.nyx.voice.Conductor cv = house.owl.nyx.voice.Conductor.get();
                house.owl.nyx.voice.Tts.Said said = t.error == null && cv != null ? cv.say(t.text.trim(), arg) : null;
                if (t.error == null && said == null) house.owl.nyx.face.FaceView.command("say", t.text.trim());
                return String.format(Locale.US, "{\"text\":%s,\"error\":%s,\"device\":\"%s\",\"first_token_ms\":%d,"
                                + "\"total_ms\":%d,\"prompt_n\":%d,\"cache_n\":%d,\"predicted_n\":%d,"
                                + "\"prompt_per_s\":%.0f,\"predicted_per_s\":%.1f,\"tts\":%s}",
                        Json.str(t.text.trim()), t.error == null ? "null" : Json.str(t.error), t.device, t.firstTokenMs,
                        t.totalMs, t.promptN, t.cacheN, t.predictedN, t.promptPerS, t.predictedPerS,
                        said == null ? "null" : house.owl.nyx.voice.Tts.get(ctx).status());
            }
            default:
                return "{\"error\":\"cmd = status, ears, wake, listen, stt, tts, say, acks, parrot, turns, llm, forget or restart\"}";
        }
    }

    private String info() {
        File files = ctx.getFilesDir();
        return "{\"package\":" + Json.str(ctx.getPackageName())
                + ",\"files_dir\":" + Json.str(files.getAbsolutePath())
                + ",\"native_lib_dir\":" + Json.str(ctx.getApplicationInfo().nativeLibraryDir)
                + ",\"free_mb\":" + (files.getUsableSpace() >> 20)
                + ",\"build\":" + Json.str(android.os.Build.DISPLAY)
                + ",\"sdk\":" + android.os.Build.VERSION.SDK_INT
                + ",\"device_owner\":" + Owner.isOwner(ctx) + "}";
    }

    private Res install(Req q) throws Exception {
        if (q.length <= 0 || q.length > 512L * 1024 * 1024) return Res.json(400, "{\"error\":\"need an APK body\"}");
        File apk = new File(ctx.getCacheDir(), "update.apk");
        copy(q.body, apk, null);
        int session = Installer.install(ctx, apk);
        return Res.json(202, "{\"session\":" + session + ",\"note\":\"installing; an update of Nyx restarts her\"}");
    }

    private File resolve(String rel) throws IOException {
        File base = ctx.getFilesDir().getCanonicalFile();
        File f = new File(base, rel.startsWith("/") ? rel.substring(1) : rel).getCanonicalFile();
        if (!f.getPath().equals(base.getPath()) && !f.getPath().startsWith(base.getPath() + File.separator)) {
            throw new IOException("path outside the files dir");
        }
        return f;
    }

    private Res files(Req q, String rel) throws Exception {
        File f = resolve(rel);
        switch (q.method) {
            case "PUT": {
                File parent = f.getParentFile();
                if (parent != null && !parent.isDirectory() && !parent.mkdirs()) throw new IOException("mkdir failed");
                File tmp = new File(f.getPath() + ".part");
                MessageDigest sha = MessageDigest.getInstance("SHA-256");
                long n = copy(q.body, tmp, sha);
                if (n != q.length) throw new IOException("short body: " + n + " of " + q.length);
                if (!tmp.renameTo(f)) throw new IOException("rename failed");
                if (q.query.containsKey("exec")) f.setExecutable(true, true);
                return Res.json(200, "{\"path\":" + Json.str(f.getPath()) + ",\"bytes\":" + n
                        + ",\"sha256\":" + Json.str(hex(sha.digest())) + "}");
            }
            case "DELETE":
                return Res.json(200, "{\"deleted\":" + deleteTree(f) + "}");
            case "GET": {
                if (!f.exists()) return Res.json(404, "{\"error\":\"no such file\"}");
                StringBuilder b = new StringBuilder("[");
                File[] list = f.isDirectory() ? f.listFiles() : new File[] {f};
                if (list != null) {
                    for (File e : list) {
                        if (b.length() > 1) b.append(',');
                        b.append("{\"name\":").append(Json.str(e.getName())).append(",\"dir\":").append(e.isDirectory())
                                .append(",\"bytes\":").append(e.length()).append('}');
                    }
                }
                return Res.json(200, b.append(']').toString());
            }
            default:
                return Res.json(400, "{\"error\":\"GET, PUT or DELETE\"}");
        }
    }

    private static boolean deleteTree(File f) {
        File[] kids = f.listFiles();
        if (kids != null) for (File k : kids) deleteTree(k);
        return f.delete();
    }

    private static long copy(InputStream in, File to, MessageDigest sha) throws IOException {
        long n = 0;
        byte[] buf = new byte[1 << 20];
        try (FileOutputStream out = new FileOutputStream(to)) {
            int r;
            while ((r = in.read(buf)) > 0) {
                out.write(buf, 0, r);
                if (sha != null) sha.update(buf, 0, r);
                n += r;
            }
            out.getFD().sync();
        }
        return n;
    }

    private static String hex(byte[] b) {
        StringBuilder s = new StringBuilder();
        for (byte x : b) s.append(String.format(Locale.US, "%02x", x));
        return s.toString();
    }

    private Res exec(Req q) throws Exception {
        String cmd = new String(readAll(q.body, 64 * 1024), StandardCharsets.UTF_8);
        long timeout = Math.min(Long.parseLong(q.query.getOrDefault("timeout", "120")), 3 * 3600);
        ProcessBuilder pb = new ProcessBuilder("/system/bin/sh", "-c", cmd);
        pb.directory(ctx.getFilesDir());
        pb.redirectErrorStream(true);
        String lib = ctx.getApplicationInfo().nativeLibraryDir;
        pb.environment().put("LD_LIBRARY_PATH", lib);
        pb.environment().put("NYX_LIB", lib);
        pb.environment().put("NYX_FILES", ctx.getFilesDir().getAbsolutePath());
        pb.environment().put("HOME", ctx.getFilesDir().getAbsolutePath());
        pb.environment().put("TMPDIR", ctx.getCacheDir().getAbsolutePath());
        long t0 = SystemClock.elapsedRealtime();
        Process pr = pb.start();
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        Thread reader = new Thread(() -> {
            byte[] buf = new byte[8192];
            int n;
            try (InputStream s = pr.getInputStream()) {
                while ((n = s.read(buf)) > 0) {
                    synchronized (out) {
                        if (out.size() < MAX_EXEC_OUTPUT) out.write(buf, 0, Math.min(n, MAX_EXEC_OUTPUT - out.size()));
                    }
                }
            } catch (IOException ignored) {
            }
        });
        reader.start();
        boolean done = pr.waitFor(timeout, TimeUnit.SECONDS);
        if (!done) pr.destroyForcibly();
        reader.join(2000);
        String text;
        synchronized (out) {
            text = out.toString("UTF-8");
        }
        return Res.json(200, "{\"code\":" + (done ? pr.exitValue() : -1) + ",\"timed_out\":" + !done
                + ",\"ms\":" + (SystemClock.elapsedRealtime() - t0) + ",\"output\":" + Json.str(text) + "}");
    }

    private Res logcat(Req q) throws Exception {
        int lines = Math.min(Integer.parseInt(q.query.getOrDefault("lines", "300")), 20000);
        Process pr = new ProcessBuilder("logcat", "-d", "-t", String.valueOf(lines)).redirectErrorStream(true).start();
        byte[] b = readAll(pr.getInputStream(), 8 * 1024 * 1024);
        pr.waitFor(10, TimeUnit.SECONDS);
        Res r = new Res();
        r.type = "text/plain; charset=utf-8";
        r.body = b;
        return r;
    }

    private Res screenshot() throws Exception {
        byte[] png = HomeActivity.capturePng(4000);
        if (png == null) return Res.json(404, "{\"error\":\"Nyx's window isn't showing\"}");
        Res r = new Res();
        r.type = "image/png";
        r.body = png;
        return r;
    }

    /** Brings Wi-Fi back after `dev wifi off S`; null while none is due. */
    private static volatile java.util.concurrent.ScheduledFuture<?> wifiBack;
    private static final java.util.concurrent.ScheduledExecutorService wifiTimer =
            Executors.newSingleThreadScheduledExecutor();

    /**
     * `dev wifi` (status) | `on` | `off [S]`: as device owner she may switch Wi-Fi. Off always comes back on by itself
     * after S seconds (default 900, at most 3600), since this API goes dark with it: the offline test (M8) reaches
     * her over USB meanwhile (`adb forward tcp:8370 tcp:8370`, NYX_HOST=127.0.0.1), and `adb shell svc wifi enable`
     * is the back door.
     */
    @SuppressWarnings("deprecation")
    private Res wifi(String arg) {
        android.net.wifi.WifiManager wm = ctx.getSystemService(android.net.wifi.WifiManager.class);
        String[] a = arg.trim().split("\\s+");
        boolean ok = true;
        if (a[0].equals("off")) {
            int secs = 900;
            if (a.length > 1) secs = Math.max(10, Math.min(3600, Integer.parseInt(a[1])));
            if (wifiBack != null) wifiBack.cancel(false);
            wifiBack = wifiTimer.schedule(() -> {
                Log.i(Owner.TAG, "wifi back on, as `dev wifi off` set");
                wm.setWifiEnabled(true);
                wifiBack = null;
            }, secs, TimeUnit.SECONDS);
            Log.i(Owner.TAG, "wifi off for " + secs + " s");
            ok = wm.setWifiEnabled(false);
        } else if (a[0].equals("on")) {
            if (wifiBack != null) wifiBack.cancel(false);
            wifiBack = null;
            ok = wm.setWifiEnabled(true);
        } else if (!a[0].isEmpty()) {
            return Res.json(400, "{\"error\":\"arg = on, off [SECONDS] or nothing (status)\"}");
        }
        java.util.concurrent.ScheduledFuture<?> back = wifiBack;
        return Res.json(200, String.format(Locale.US, "{\"ok\":%b,\"enabled\":%b,\"back_on_in_s\":%d}", ok,
                wm.isWifiEnabled(), back == null ? -1 : back.getDelay(TimeUnit.SECONDS)));
    }

    private Res dev(Req q) {
        String cmd = q.query.getOrDefault("cmd", "");
        switch (cmd) {
            case "unlock":
            case "lock":
                DevReceiver.run(ctx, cmd);
                return Res.json(200, "{\"ok\":true}");
            case "apply":
                Owner.apply(ctx);
                return Res.json(200, "{\"ok\":true}");
            case "reboot":
                Owner.reboot(ctx);
                return Res.json(202, "{\"ok\":true}");
            case "release":
                return Res.json(200, "{\"released\":" + Owner.release(ctx) + "}");
            case "wifi":
                return wifi(q.query.getOrDefault("arg", ""));
            default:
                return Res.json(400, "{\"error\":\"cmd = unlock, lock, apply, reboot, release or wifi\"}");
        }
    }
}
