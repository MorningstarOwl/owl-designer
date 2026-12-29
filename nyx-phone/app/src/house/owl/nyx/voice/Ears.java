package house.owl.nyx.voice;

import android.Manifest;
import android.content.Context;
import android.content.pm.PackageManager;
import android.media.AudioFormat;
import android.media.AudioManager;
import android.media.AudioRecord;
import android.media.MediaRecorder;
import android.media.audiofx.AcousticEchoCanceler;
import android.media.audiofx.AutomaticGainControl;
import android.media.audiofx.NoiseSuppressor;
import android.os.Process;
import android.os.SystemClock;
import android.util.Log;

import com.k2fsa.sherpa.onnx.SileroVadModelConfig;
import com.k2fsa.sherpa.onnx.SpeechSegment;
import com.k2fsa.sherpa.onnx.Vad;
import com.k2fsa.sherpa.onnx.VadModelConfig;

import java.io.File;
import java.io.FileOutputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import org.json.JSONObject;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.util.ArrayDeque;
import java.util.Locale;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * Her ears: the microphone, always on while she's up (the wake word will need every frame).
 *
 * AudioRecord with source VOICE_COMMUNICATION at 16 kHz mono, which engages the platform's echo canceller and
 * noise suppressor (the effects are also attached explicitly where the phone offers them; automatic gain stays
 * off, since it fights the echo canceller). Frames of 10 ms go to listeners (the wake word, the VAD) and into a
 * 30 s ring for `voice record`.
 *
 * Silero VAD (sherpa-onnx) runs only while someone needs it: the conductor after a wake, or the `ears on` test,
 * where her face shows "listening" while speech is heard. It ends an utterance after 400 ms of silence.
 */
public final class Ears {
    public static final String TAG = "NyxEars";
    public static final int RATE = 16_000;
    public static final int FRAME = 160;                    // 10 ms
    static final String VAD_MODEL = "models/vad/silero_vad_v5.onnx";
    private static final int RING_S = 30;

    /** Gets every 10 ms frame, on the capture thread: keep it quick. */
    public interface Listener {
        void onFrame(short[] pcm, long frameIndex);
    }

    /** A finished utterance from the VAD. */
    public interface SegmentListener {
        void onSegment(Segment s);
    }

    public static final class Segment {
        public long startSample, endSample, poppedAtSample, poppedAtMs;
        public float[] samples;

        public double durationS() {
            return (endSample - startSample) / (double) RATE;
        }

        /** How long after the last speech the VAD said so (its silence tail plus processing). */
        public long endpointLagMs() {
            return (poppedAtSample - endSample) * 1000 / RATE;
        }
    }

    private static volatile Ears instance;

    private final Context ctx;
    private final CopyOnWriteArrayList<Listener> listeners = new CopyOnWriteArrayList<>();
    private final CopyOnWriteArrayList<SegmentListener> segmentListeners = new CopyOnWriteArrayList<>();
    private final short[] ring = new short[RATE * RING_S];
    private final ExecutorService side = Executors.newSingleThreadExecutor();
    private final ArrayDeque<String> recentSegments = new ArrayDeque<>();
    private volatile Thread thread;
    private volatile boolean running;
    private volatile String state = "off";                  // off, no-permission, running, failed
    private volatile String error = "";
    private volatile String effects = "";
    // VOICE_RECOGNITION: flat, no gain control, no noise gate. VOICE_COMMUNICATION is a call path on this phone:
    // outside a call it gates the room to exact zeros (and swallowed a test clip), so it isn't the default.
    private volatile String source = "VOICE_RECOGNITION", mode = "normal";   // files/ears.json
    private final ArrayDeque<short[]> injected = new ArrayDeque<>();          // `voice inject`: heard instead of the mic
    private volatile long injectedFrames;
    private final java.util.Set<short[]> injectStarts =
            java.util.Collections.newSetFromMap(new java.util.IdentityHashMap<>());
    /** The frame index where the latest injected clip began (tests reset their state there). */
    public volatile long injectStartFrame = -1;
    private volatile long samples, startedAt, overruns;
    private volatile double levelDb = -120, peakDb = -120;
    private long ringPos;

    // the VAD, while wanted
    private Vad vad;
    private volatile int vadUsers;
    /** Set when the VAD goes from nobody to somebody: it starts clean, with nothing left over from last time. */
    private volatile boolean vadFresh = true;
    private long vadBase;
    /** Where a fresh VAD starts: this capture frame (from the ring), or -1 for the current one. */
    private volatile long vadFromFrame = -1;
    private long captureFrame;
    private volatile boolean vadTest, speaking;
    private volatile long vadNanos, vadSamples, segmentsSeen;

    private Ears(Context c) {
        ctx = c.getApplicationContext();
    }

    public static synchronized Ears get(Context c) {
        if (instance == null) instance = new Ears(c);
        return instance;
    }

    public static Ears get() {
        return instance;
    }

    // ------------------------------------------------------------------ capture

    public synchronized void start() {
        if (running) return;
        if (ctx.checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
            state = "no-permission";
            Log.w(TAG, "no RECORD_AUDIO permission yet");
            return;
        }
        Thread old = thread;
        if (old != null && old.isAlive()) return;
        running = true;
        thread = new Thread(this::capture, "nyx-ears");
        thread.start();
    }

    public synchronized void stop() {
        running = false;
    }

    /** Which source and audio mode to capture with (files/ears.json; `voice ears source|mode X`). */
    private void loadConfig() {
        try {
            JSONObject j = new JSONObject(new String(Files.readAllBytes(
                    new File(ctx.getFilesDir(), "ears.json").toPath()), StandardCharsets.UTF_8));
            source = j.optString("source", source);
            mode = j.optString("mode", mode);
        } catch (Exception ignored) {
        }
    }

    /** Changes source or mode, keeps it in files/ears.json and restarts the capture. */
    public String configure(String key, String value) throws Exception {
        if (key.equals("source")) {
            if (sourceId(value) < 0) return "VOICE_COMMUNICATION, VOICE_RECOGNITION, MIC, CAMCORDER or UNPROCESSED";
            source = value;
        } else if (key.equals("mode")) {
            if (!value.equals("normal") && !value.equals("communication")) return "normal or communication";
            mode = value;
        } else return "source or mode";
        try (FileOutputStream o = new FileOutputStream(new File(ctx.getFilesDir(), "ears.json"))) {
            o.write(new JSONObject().put("source", source).put("mode", mode).toString().getBytes(StandardCharsets.UTF_8));
        }
        restart();
        return null;
    }

    public void restart() {
        stop();
        Thread t;
        for (int i = 0; i < 40 && (t = thread) != null && t.isAlive(); i++) SystemClock.sleep(50);
        SystemClock.sleep(200);
        start();
    }

    private static int sourceId(String s) {
        switch (s) {
            case "VOICE_COMMUNICATION": return MediaRecorder.AudioSource.VOICE_COMMUNICATION;
            case "VOICE_RECOGNITION": return MediaRecorder.AudioSource.VOICE_RECOGNITION;
            case "MIC": return MediaRecorder.AudioSource.MIC;
            case "CAMCORDER": return MediaRecorder.AudioSource.CAMCORDER;
            case "UNPROCESSED": return MediaRecorder.AudioSource.UNPROCESSED;
            default: return -1;
        }
    }

    private void capture() {
        Process.setThreadPriority(Process.THREAD_PRIORITY_URGENT_AUDIO);
        loadConfig();
        AudioManager am = ctx.getSystemService(AudioManager.class);
        try {
            am.setMode(mode.equals("communication") ? AudioManager.MODE_IN_COMMUNICATION : AudioManager.MODE_NORMAL);
        } catch (RuntimeException e) {
            Log.w(TAG, "could not set the audio mode", e);
        }
        int min = AudioRecord.getMinBufferSize(RATE, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT);
        AudioRecord rec = null;
        AcousticEchoCanceler aec = null;
        NoiseSuppressor ns = null;
        try {
            rec = new AudioRecord.Builder()
                    .setAudioSource(sourceId(source))
                    .setAudioFormat(new AudioFormat.Builder().setSampleRate(RATE)
                            .setChannelMask(AudioFormat.CHANNEL_IN_MONO)
                            .setEncoding(AudioFormat.ENCODING_PCM_16BIT).build())
                    .setBufferSizeInBytes(Math.max(min, RATE * 2 / 5))      // 200 ms
                    .build();
            if (rec.getState() != AudioRecord.STATE_INITIALIZED) throw new IllegalStateException("AudioRecord not initialized");
            int session = rec.getAudioSessionId();
            StringBuilder fx = new StringBuilder();
            if (AcousticEchoCanceler.isAvailable()) {
                aec = AcousticEchoCanceler.create(session);
                if (aec != null) aec.setEnabled(true);
                fx.append("aec=").append(aec != null && aec.getEnabled() ? "on" : "failed");
            } else fx.append("aec=unavailable");
            if (NoiseSuppressor.isAvailable()) {
                ns = NoiseSuppressor.create(session);
                if (ns != null) ns.setEnabled(true);
                fx.append(" ns=").append(ns != null && ns.getEnabled() ? "on" : "failed");
            } else fx.append(" ns=unavailable");
            if (AutomaticGainControl.isAvailable()) {
                AutomaticGainControl agc = AutomaticGainControl.create(session);
                if (agc != null) {
                    fx.append(" agc=").append(agc.getEnabled() ? "on(default)" : "off");
                    agc.release();
                }
            } else fx.append(" agc=unavailable");
            effects = fx.toString();
            rec.startRecording();
            startedAt = SystemClock.elapsedRealtime();
            samples = 0;
            state = "running";
            error = "";
            Log.i(TAG, "listening: 16 kHz mono, " + source + ", mode " + mode + ", " + effects + ", buffer " + min + " B min");
            short[] buf = new short[FRAME];
            long frame = 0;
            while (running) {
                int got = 0;
                while (got < FRAME && running) {
                    int n = rec.read(buf, got, FRAME - got, AudioRecord.READ_BLOCKING);
                    if (n < 0) throw new IllegalStateException("read error " + n);
                    got += n;
                }
                if (!running) break;
                synchronized (injected) {
                    short[] in = injected.pollFirst();
                    if (in != null) {
                        if (injectStarts.remove(in)) injectStartFrame = frame;
                        System.arraycopy(in, 0, buf, 0, FRAME);
                        injectedFrames++;
                    }
                }
                samples += FRAME;
                level(buf);
                synchronized (ring) {
                    int at = (int) (ringPos % ring.length);
                    int first = Math.min(FRAME, ring.length - at);
                    System.arraycopy(buf, 0, ring, at, first);
                    if (first < FRAME) System.arraycopy(buf, first, ring, 0, FRAME - first);
                    ringPos += FRAME;
                }
                for (Listener l : listeners) {
                    try {
                        l.onFrame(buf, frame);
                    } catch (RuntimeException e) {
                        Log.e(TAG, "listener failed", e);
                    }
                }
                if (vadUsers > 0) vad(buf, frame);
                frame++;
                captureFrame = frame;
            }
            state = "off";
        } catch (Exception e) {
            state = "failed";
            error = e.toString();
            Log.e(TAG, "the microphone failed", e);
        } finally {
            if (rec != null) {
                try {
                    rec.stop();
                } catch (RuntimeException ignored) {
                }
                rec.release();
            }
            if (aec != null) aec.release();
            if (ns != null) ns.release();
            running = false;
        }
    }

    private void level(short[] b) {
        double sum = 0;
        int peak = 0;
        for (short s : b) {
            sum += s * (double) s;
            peak = Math.max(peak, Math.abs(s));
        }
        double db = 10 * Math.log10(sum / b.length / (32768.0 * 32768.0) + 1e-12);
        levelDb = levelDb * 0.9 + db * 0.1;
        double p = 20 * Math.log10(peak / 32768.0 + 1e-9);
        peakDb = Math.max(p, peakDb - 0.05);                    // a slowly falling peak
    }

    /** The capture frame where the VAD last heard speech begin (-1: not yet). */
    public volatile long speechOnFrame = -1;

    /** The VAD hears speech right now. */
    public boolean speaking() {
        return speaking;
    }

    public void addListener(Listener l) {
        listeners.add(l);
    }

    public void removeListener(Listener l) {
        listeners.remove(l);
    }

    // ------------------------------------------------------------------ the VAD

    /** Someone wants utterances (counted: the VAD runs while anyone does). */
    public synchronized void wantVad(SegmentListener l) {
        wantVad(l, -1);
    }

    /**
     * As wantVad(l), but if the VAD starts fresh it begins at capture frame `fromFrame` (up to the ring's 30 s back),
     * so speech that began before the call isn't lost: a command said right on the heels of "Hey Nyx".
     */
    public synchronized void wantVad(SegmentListener l, long fromFrame) {
        if (l != null && segmentListeners.contains(l)) return;      // already counted
        if (l != null) segmentListeners.add(l);
        if (vadUsers++ == 0) {
            vadFromFrame = fromFrame;
            vadFresh = true;
        }
    }

    /** The index of the frame being captured now (as passed to Listener.onFrame). */
    public long frame() {
        return captureFrame;
    }

    /** Safe to call more than once for the same listener. */
    public synchronized void doneVad(SegmentListener l) {
        if (l != null && !segmentListeners.remove(l)) return;
        vadUsers = Math.max(0, vadUsers - 1);
    }

    /** The `ears on` test: the face shows "listening" while she hears speech. */
    public void vadTest(boolean on) {
        if (on == vadTest) return;
        vadTest = on;
        if (on) wantVad(null);
        else {
            doneVad(null);
            face("wake");
        }
    }

    /** Real audio kept before the VAD's start of speech (it trims its own pre-roll while it waits). */
    private static final int PRE_ROLL = RATE * 3 / 10;

    /**
     * The segment's audio out of the ring, with up to PRE_ROLL samples before where the VAD says speech began, but
     * never from before this listen started (vadBase: the wake's rewind, or the tap). Sherpa's VAD only keeps
     * ~0.3 s before the moment it detects speech, and once it has waited a second or so the soft start of a first
     * word ("wh-") falls off: "What time is it?" was heard as "Time is it." On the capture thread, where `fed` is
     * this frame's length: the ring already holds it, and the VAD has seen everything up to it.
     */
    private float[] withPreRoll(float[] vadSamples0, Segment seg, int fed) {
        long newest = vadSamples + fed;                       // VAD time of the sample after this frame's last
        long from = Math.max(vadBase, seg.startSample - PRE_ROLL);
        long back = newest - from;                            // how far behind the ring's head the audio starts
        int n = (int) (seg.endSample - from);
        if (back <= 0 || n <= 0 || back > ring.length - RATE || n > back) return vadSamples0;
        float[] out = new float[n];
        synchronized (ring) {
            long at = ringPos - back;
            for (int i = 0; i < n; i++) out[i] = ring[(int) ((at + i) % ring.length)] / 32768f;
        }
        seg.startSample = from;
        return out;
    }

    private void vad(short[] pcm, long frame) {
        if (vad == null) {
            File model = new File(house.owl.nyx.Site.files(ctx), VAD_MODEL);
            if (!model.isFile()) {
                error = "no VAD model at " + model;
                vadUsers = 0;
                return;
            }
            SileroVadModelConfig silero = SileroVadModelConfig.builder()
                    .setModel(model.getPath())
                    .setThreshold(0.5f)
                    .setMinSilenceDuration(0.4f)
                    .setMinSpeechDuration(0.25f)
                    .setMaxSpeechDuration(15f)
                    .setWindowSize(512)
                    .build();
            vad = new Vad(VadModelConfig.builder().setSileroVadModelConfig(silero).setSampleRate(RATE)
                    .setNumThreads(1).setDebug(false).build());
            Log.i(TAG, "VAD loaded");
        }
        long t0 = System.nanoTime();
        if (vadFresh) {
            vadFresh = false;
            vad.reset();                 // drops any half-heard speech from the last turn
            // rewind: the frames from vadFromFrame up to (not including) this one, out of the ring
            long back = vadFromFrame < 0 ? 0 : Math.max(0, Math.min(frame - vadFromFrame, (long) RATE * (RING_S - 1) / FRAME));
            vadBase = vadSamples - back * FRAME;        // sherpa counts samples from its reset
            if (back > 0) {
                float[] past = new float[(int) back * FRAME];
                synchronized (ring) {
                    long from = ringPos - FRAME - past.length;        // the ring already holds this frame
                    for (int i = 0; i < past.length; i++) past[i] = ring[(int) ((from + i) % ring.length)] / 32768f;
                }
                vad.acceptWaveform(past);
            }
            if (speaking) {
                speaking = false;
                if (vadTest) face("wake");
            }
        }
        float[] f = new float[pcm.length];
        for (int i = 0; i < pcm.length; i++) f[i] = pcm[i] / 32768f;
        vad.acceptWaveform(f);
        boolean now = vad.isSpeechDetected();
        while (!vad.empty()) {
            SpeechSegment s = vad.front();
            vad.pop();
            Segment seg = new Segment();
            seg.startSample = vadBase + s.getStart();
            seg.endSample = seg.startSample + s.getSamples().length;
            seg.samples = withPreRoll(s.getSamples(), seg, pcm.length);
            seg.poppedAtSample = vadSamples + pcm.length;
            seg.poppedAtMs = SystemClock.elapsedRealtime();
            segmentsSeen++;
            String line = String.format(Locale.US, "{\"start_s\":%.2f,\"duration_s\":%.2f,\"endpoint_lag_ms\":%d}",
                    seg.startSample / (double) RATE, seg.durationS(), seg.endpointLagMs());
            synchronized (recentSegments) {
                recentSegments.addLast(line);
                while (recentSegments.size() > 10) recentSegments.removeFirst();
            }
            Log.i(TAG, "utterance " + line);
            for (SegmentListener l : segmentListeners) {
                try {
                    l.onSegment(seg);
                } catch (RuntimeException e) {
                    Log.e(TAG, "segment listener failed", e);
                }
            }
        }
        vadNanos += System.nanoTime() - t0;
        vadSamples += pcm.length;
        if (now != speaking) {
            speaking = now;
            if (now) speechOnFrame = frame;
            if (vadTest) face(now ? "listening" : "wake");
        }
    }

    private void face(String st) {
        side.execute(() -> {
            try {
                house.owl.nyx.face.FaceView.command("state", st);
            } catch (InterruptedException ignored) {
            }
        });
    }

    // ------------------------------------------------------------------ tests and facts

    /**
     * Plays a 16 kHz mono 16-bit WAV into her ears in place of the microphone, at the microphone's own pace (for
     * repeatable tests of the VAD, the wake word and STT). Returns its length in seconds, or -1 if it isn't that.
     */
    public double inject(byte[] wav) {
        ByteBuffer b = ByteBuffer.wrap(wav).order(ByteOrder.LITTLE_ENDIAN);
        if (wav.length < 44 || b.getInt(0) != 0x46464952) return -1;                // "RIFF"
        int pos = 12, rate = 0, ch = 0, bits = 0, dataAt = -1, dataLen = 0;
        while (pos + 8 <= wav.length) {
            int id = b.getInt(pos), len = b.getInt(pos + 4);
            if (id == 0x20746d66) {                                                   // "fmt "
                ch = b.getShort(pos + 10);
                rate = b.getInt(pos + 12);
                bits = b.getShort(pos + 22);
            } else if (id == 0x61746164) {                                            // "data"
                dataAt = pos + 8;
                dataLen = Math.min(len, wav.length - dataAt);
                break;
            }
            pos += 8 + len + (len & 1);
        }
        if (rate != RATE || ch != 1 || bits != 16 || dataAt < 0) return -1;
        int n = dataLen / 2;
        synchronized (injected) {
            for (int i = 0; i < n; i += FRAME) {
                short[] f = new short[FRAME];
                for (int k = 0; k < FRAME && i + k < n; k++) f[k] = b.getShort(dataAt + 2 * (i + k));
                if (i == 0) injectStarts.add(f);
                injected.addLast(f);
            }
        }
        return n / (double) RATE;
    }

    /** Waits s seconds, then returns what the microphone heard in them as a 16-bit WAV. */
    public byte[] record(int s) throws InterruptedException {
        s = Math.max(1, Math.min(RING_S, s));
        if (!running) return null;
        Thread.sleep(s * 1000L + 50);
        int n = s * RATE;
        short[] out = new short[n];
        synchronized (ring) {
            long from = ringPos - n;
            for (int i = 0; i < n; i++) out[i] = ring[(int) (Math.floorMod(from + i, (long) ring.length))];
        }
        return wav(out, RATE);
    }

    static byte[] wav(short[] pcm, int rate) {
        ByteBuffer b = ByteBuffer.allocate(44 + pcm.length * 2).order(ByteOrder.LITTLE_ENDIAN);
        b.put("RIFF".getBytes()).putInt(36 + pcm.length * 2).put("WAVE".getBytes())
                .put("fmt ".getBytes()).putInt(16).putShort((short) 1).putShort((short) 1).putInt(rate)
                .putInt(rate * 2).putShort((short) 2).putShort((short) 16)
                .put("data".getBytes()).putInt(pcm.length * 2);
        for (short v : pcm) b.putShort(v);
        return b.array();
    }

    public String status() {
        long ms = startedAt > 0 ? SystemClock.elapsedRealtime() - startedAt : 0;
        double rate = ms > 0 ? samples * 1000.0 / ms : 0;
        double vadCpu = vadSamples > 0 ? vadNanos / 1e9 / (vadSamples / (double) RATE) * 100 : 0;
        StringBuilder segs = new StringBuilder("[");
        synchronized (recentSegments) {
            for (String s : recentSegments) segs.append(segs.length() > 1 ? "," : "").append(s);
        }
        segs.append(']');
        return String.format(Locale.US, "{\"state\":\"%s\",\"source\":\"%s\",\"mode\":\"%s\",\"effects\":%s,\"seconds\":%.1f,\"rate_hz\":%.0f,"
                        + "\"level_db\":%.1f,\"peak_db\":%.1f,\"injected_s\":%.1f,\"vad\":{\"on\":%b,\"test\":%b,\"speaking\":%b,"
                        + "\"cpu_pct_of_core\":%.2f,\"utterances\":%d,\"recent\":%s},\"error\":%s}",
                state, source, mode, house.owl.nyx.Json.str(effects), samples / (double) RATE, rate, levelDb, peakDb, injectedFrames * FRAME / (double) RATE,
                vadUsers > 0, vadTest, speaking, vadCpu, segmentsSeen, segs, house.owl.nyx.Json.str(error));
    }

    public String brief() {
        return String.format(Locale.US, "{\"state\":\"%s\",\"seconds\":%d}", state, samples / RATE);
    }
}
