package house.owl.nyx.personal;

import android.app.ActivityManager;
import android.app.DownloadManager;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.database.Cursor;
import android.net.ConnectivityManager;
import android.net.NetworkCapabilities;
import android.net.Uri;
import android.os.StatFs;

import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.file.Files;
import java.nio.file.StandardCopyOption;
import java.security.GeneralSecurityException;
import java.security.MessageDigest;
import java.util.List;
import java.util.zip.GZIPInputStream;

/**
 * Her voice and her small model, for a phone that never saw the computer: from Hugging Face, one fixed version of each file, and each is
 * checked by its fingerprint before it is used. Android's own download service does the carrying, so it goes on while the app is closed
 * and picks up after a break. Nothing about you goes along; the site sees an ordinary download.
 */
public final class Fetch extends BroadcastReceiver {
    static final String VOICE = "voice", MIND = "mind";

    /** `from` under https://huggingface.co/, `to` under the app's own models folder. */
    private record Part(String what, String from, String to, long size, String sha) {
    }

    private static final String KOKORO = "csukuangfj/kokoro-multi-lang-v1_0/resolve/8da34122463e59320677a45b8b86ff182ba07c82/", TTS = "tts/kokoro/", MODEL = TTS + "model.fp32.onnx", VOICES = TTS + "voices.bin";
    /** The voice model comes last in place: with it there, the rest is too (Health.voice). */
    private static final List<Part> PARTS = List.of(
            new Part(VOICE, KOKORO + "tokens.txt", TTS + "tokens.txt", 687, "6ebb6bb288f20f3ae8d004d3c2ca27697da27c037d75e81a60e2a6a663f95425"),
            new Part(VOICE, KOKORO + "lexicon-us-en.txt", TTS + "lexicon-us-en.txt", 5_956_885, "7daaab53a181be9885b853a8582bf1838186317e5dadacbcef9c426d6fa0da14"),
            new Part(VOICE, KOKORO + "voices.bin", VOICES, 28_200_960, "1c5a5b983d3d50d8586d437a51f3faa2da7919ce76a013c081e65671a3447c29"),
            new Part(VOICE, KOKORO + "model.onnx", MODEL, 325_560_556, "b40f62b166ac8164b0627ef48a0b358eda0985e272fb03ef5252e7206305da11"),
            new Part(MIND, "unsloth/Qwen3.5-2B-GGUF/resolve/f6d5376be1edb4d416d56da11e5397a961aca8ae/Qwen3.5-2B-Q4_0.gguf", "llm/qwen3.5-2b-q4_0.gguf", 1_214_873_856, "cd70221bebaee0503e0f6717e174250cd7825aa88438b3aabec9ad55731d9bb1"));
    /** Her own voice is two of Kokoro's, half and half (nyx-phone/tools/voice-blends.py): made here, and this is what the file must be then. */
    private static final int HEART = 3, XIAOYI = 48, HERS = 5, ONE = 510 * 256 * 4;
    private static final String MIXED = "c3fb78299968af583d7fa358484daab6685bef36ee216496a13d5c7629ec3015";

    /** `why`: null while all goes well, else "wifi", "offline", "space", "broken" or "failed". `checking`: it is here, and being looked over. */
    record State(boolean there, boolean going, boolean checking, long have, long all, String why) {
    }

    private static volatile String site = "https://huggingface.co/";
    private static volatile boolean checking;

    /** A made-up site, in the emulator only. */
    static void pretend(String url) {
        if (android.os.Build.HARDWARE.equals("ranchu")) site = url;
    }

    private static SharedPreferences prefs(Context c) {
        return c.getSharedPreferences("fetch", 0);
    }

    private static File file(Context c, String to) {
        return new File(c.getExternalFilesDir(null), "models/" + to);
    }

    /** Where it lands before it has been checked: another name each time, for Android may still be clearing away the last try. */
    private static File raw(Context c, Part p) {
        return new File(c.getExternalFilesDir(null), "fetch/" + prefs(c).getInt("try " + p.what, 0) + "-" + p.to.replace('/', '-'));
    }

    private static DownloadManager service(Context c) {
        return c.getSystemService(DownloadManager.class);
    }

    static long size(String what) {
        long n = 0;
        for (Part p : PARTS) if (p.what.equals(what)) n += p.size;
        return n;
    }

    static boolean there(Context c, String what) {
        return what.equals(VOICE) ? Health.voice(c) : Mind.get(c).there();
    }

    /** Is this phone up to the small model? It needs about 2 GB to itself. */
    static boolean roomy(Context c) {
        ActivityManager.MemoryInfo m = new ActivityManager.MemoryInfo();
        c.getSystemService(ActivityManager.class).getMemoryInfo(m);
        return m.totalMem > 7_000_000_000L;
    }

    // ------------------------------------------------------------------ starting and stopping

    /** `mobile`: also over mobile data. Null when it is on its way, else "space" or "failed". */
    static String start(Context c, String what, boolean mobile) {
        Voice.folder(c);
        stop(c, what);
        prefs(c).edit().putInt("try " + what, prefs(c).getInt("try " + what, 0) + 1).commit();
        long need = 0;
        for (Part p : PARTS) if (p.what.equals(what) && !file(c, p.to).isFile()) need += p.size;
        // the service keeps its own copy of nothing, but her voices are written once more
        if (new StatFs(c.getExternalFilesDir(null).getPath()).getAvailableBytes() < need + 300_000_000L) return "space";
        SharedPreferences.Editor e = prefs(c).edit().putBoolean("mobile " + what, mobile);
        //noinspection ResultOfMethodCallIgnored
        new File(c.getExternalFilesDir(null), "fetch").mkdirs();
        try {
            for (Part p : PARTS) {
                if (!p.what.equals(what) || file(c, p.to).isFile()) continue;
                DownloadManager.Request r = new DownloadManager.Request(Uri.parse(site + p.from))
                        .setTitle(what.equals(VOICE) ? "Nyx's voice" : "Nyx's small model").addRequestHeader("User-Agent", "Nyx")
                        .setAllowedOverMetered(mobile).setAllowedOverRoaming(false)
                        .setDestinationInExternalFilesDir(c, null, "fetch/" + raw(c, p).getName());
                e.putLong(p.to, service(c).enqueue(r));
            }
        } catch (RuntimeException x) {
            Journal.put(c, "download not started", "what", what, "error", x.getClass().getSimpleName());
            e.apply();
            stop(c, what);
            return "failed";
        }
        e.remove("bad " + what).apply();
        Journal.put(c, "download started", "what", what, "mobile", mobile);
        return null;
    }

    static void stop(Context c, String what) {
        SharedPreferences.Editor e = prefs(c).edit().remove("bad " + what);
        for (Part p : PARTS) {
            if (!p.what.equals(what)) continue;
            long id = prefs(c).getLong(p.to, -1);
            if (id >= 0) service(c).remove(id);
            e.remove(p.to);
            //noinspection ResultOfMethodCallIgnored
            raw(c, p).delete();
        }
        e.commit();
    }

    // ------------------------------------------------------------------ how it stands

    static State state(Context c, String what) {
        long all = size(what), have = 0;
        if (there(c, what)) return new State(true, false, false, all, all, null);
        boolean going = false, done = false, runs = false;
        String why = prefs(c).getString("bad " + what, null);
        for (Part p : PARTS) {
            if (!p.what.equals(what)) continue;
            if (file(c, p.to).isFile()) {
                have += p.size;
                continue;
            }
            long id = prefs(c).getLong(p.to, -1);
            if (id < 0) continue;
            try (Cursor q = service(c).query(new DownloadManager.Query().setFilterById(id))) {
                if (q == null || !q.moveToFirst()) {                // cancelled from its notification
                    if (why == null) why = "failed";
                    continue;
                }
                int s = q.getInt(q.getColumnIndexOrThrow(DownloadManager.COLUMN_STATUS)), r = q.getInt(q.getColumnIndexOrThrow(DownloadManager.COLUMN_REASON));
                have += Math.max(0, q.getLong(q.getColumnIndexOrThrow(DownloadManager.COLUMN_BYTES_DOWNLOADED_SO_FAR)));
                if (s == DownloadManager.STATUS_SUCCESSFUL) done = true;
                else if (s == DownloadManager.STATUS_FAILED) why = r == DownloadManager.ERROR_INSUFFICIENT_SPACE ? "space" : "failed";
                else {
                    going = true;
                    runs |= s == DownloadManager.STATUS_RUNNING;
                }
            }
        }
        boolean stuck = why != null && why.matches("space|failed|broken");
        if (done && !stuck) settle(c, null);
        if (going && !runs && !stuck) why = waits(c, prefs(c).getBoolean("mobile " + what, false));
        return new State(false, !stuck && (going || done), !stuck && done && !going, have, all, why);
    }

    /** Android only says that it waits, not for what. */
    private static String waits(Context c, boolean mobile) {
        ConnectivityManager m = c.getSystemService(ConnectivityManager.class);
        NetworkCapabilities n = m.getNetworkCapabilities(m.getActiveNetwork());
        if (n == null || !n.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED)) return "offline";
        return !mobile && !n.hasCapability(NetworkCapabilities.NET_CAPABILITY_NOT_METERED) ? "wifi" : null;
    }

    // ------------------------------------------------------------------ what came

    /** Android says so for each file, also when the app is closed. */
    @Override
    public void onReceive(Context c, Intent i) {
        if (!DownloadManager.ACTION_DOWNLOAD_COMPLETE.equals(i.getAction())) return;
        PendingResult wait = goAsync();
        settle(c.getApplicationContext(), wait::finish);
    }

    /** Checks what has come and puts it in its place, one at a time, off the main thread. */
    private static void settle(Context at, Runnable then) {
        Context c = at.getApplicationContext();
        synchronized (Fetch.class) {
            if (checking && then == null) return;                // the page asks every second
            checking = true;
        }
        Hermes.background(() -> {
            try {
                synchronized (PARTS) {
                    for (Part p : PARTS) place(c, p);
                }
            } finally {
                checking = false;
                if (then != null) then.run();
            }
        });
    }

    private static void place(Context c, Part p) {
        long id = prefs(c).getLong(p.to, -1);
        if (id < 0) return;
        try (Cursor q = service(c).query(new DownloadManager.Query().setFilterById(id))) {
            if (q == null || !q.moveToFirst() || q.getInt(q.getColumnIndexOrThrow(DownloadManager.COLUMN_STATUS)) != DownloadManager.STATUS_SUCCESSFUL) return;
        }
        File raw = raw(c, p), to = file(c, p.to);
        try {
            if (p.to.equals(MODEL)) {
                for (Part o : PARTS) if (o.what.equals(VOICE) && o != p && !file(c, o.to).isFile()) return;          // its turn comes with the last of them
                words(c);
            }
            if (raw.length() != p.size || !p.sha.equals(sha(raw))) throw new IOException("not the file it should be");
            if (p.to.equals(VOICES)) mix(raw);
            //noinspection ResultOfMethodCallIgnored
            to.getParentFile().mkdirs();
            Files.move(raw.toPath(), to.toPath(), StandardCopyOption.REPLACE_EXISTING);
            prefs(c).edit().remove(p.to).commit();
            service(c).remove(id);                               // the file has moved: this only clears its line in the list
            Journal.put(c, "download in place", "file", to.getName());
        } catch (IOException | GeneralSecurityException | RuntimeException e) {
            Journal.put(c, "download not used", "file", to.getName(), "error", e.getClass().getSimpleName());
            stop(c, p.what);
            prefs(c).edit().putString("bad " + p.what, "broken").commit();
        }
    }

    /** The words Kokoro's own dictionary lacks, which come with the app. */
    private static void words(Context c) throws IOException {
        File to = file(c, TTS + "lexicon-nyx.txt"), part = new File(to.getPath() + ".part");
        try (InputStream in = new GZIPInputStream(c.getAssets().open("voice/lexicon-nyx.z")); OutputStream out = new FileOutputStream(part)) {
            in.transferTo(out);
        }
        Files.move(part.toPath(), to.toPath(), StandardCopyOption.REPLACE_EXISTING);
    }

    private static void mix(File f) throws IOException, GeneralSecurityException {
        byte[] all = Files.readAllBytes(f.toPath());
        ByteBuffer b = ByteBuffer.wrap(all).order(ByteOrder.LITTLE_ENDIAN);
        for (int k = 0; k < ONE; k += 4) b.putFloat(HERS * ONE + k, (float) (((double) b.getFloat(HEART * ONE + k) + b.getFloat(XIAOYI * ONE + k)) / 2));
        if (!MIXED.equals(hex(MessageDigest.getInstance("SHA-256").digest(all)))) throw new IOException("the mix came out wrong");
        Files.write(f.toPath(), all);
    }

    private static String sha(File f) throws IOException, GeneralSecurityException {
        MessageDigest d = MessageDigest.getInstance("SHA-256");
        byte[] b = new byte[1 << 20];
        try (InputStream in = new FileInputStream(f)) {
            for (int n; (n = in.read(b)) > 0; ) d.update(b, 0, n);
        }
        return hex(d.digest());
    }

    private static String hex(byte[] b) {
        StringBuilder s = new StringBuilder();
        for (byte x : b) s.append(String.format("%02x", x));
        return s.toString();
    }
}
