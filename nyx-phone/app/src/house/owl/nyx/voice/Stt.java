package house.owl.nyx.voice;

import android.content.Context;
import android.os.Debug;
import android.os.SystemClock;
import android.util.Log;

import com.k2fsa.sherpa.onnx.OfflineModelConfig;
import com.k2fsa.sherpa.onnx.OfflineMoonshineModelConfig;
import com.k2fsa.sherpa.onnx.OfflineRecognizer;
import com.k2fsa.sherpa.onnx.OfflineRecognizerConfig;
import com.k2fsa.sherpa.onnx.OfflineStream;

import java.io.File;
import java.util.Locale;

/**
 * Speech to text: Moonshine Base (quantized, sherpa-onnx's offline recognizer, the bake-off's pick), loaded once
 * and kept warm, run on each VAD segment of a turn. The model is pushed to files/models/stt/moonshine-base/ (see
 * native/fetch.sh models); without it she still wakes and listens, she just can't make out the words.
 */
public final class Stt {
    public static final String TAG = "NyxStt";
    static final String DIR = "models/stt/moonshine-base";
    private static final int THREADS = 4;
    /** Silence added before and after each segment (ms): Moonshine is touchy about speech cut tight at the edges. */
    private volatile int padMs = 250;

    public static final class Result {
        public final String text, error;
        public final double audioS;
        public final long ms;

        Result(String text, double audioS, long ms, String error) {
            this.text = text;
            this.audioS = audioS;
            this.ms = ms;
            this.error = error;
        }
    }

    private static volatile Stt instance;

    private final File dir;
    private volatile OfflineRecognizer rec;
    private volatile String state = "off", error = "";
    private volatile long loadMs, runs, totalMs, lastMs;
    private volatile double totalAudioS, lastAudioS;
    private volatile String lastText = "";
    private volatile long pssBeforeKb, pssAfterKb;

    private Stt(Context c) {
        dir = new File(house.owl.nyx.Site.files(c), DIR);
    }

    public static synchronized Stt get(Context c) {
        if (instance == null) instance = new Stt(c.getApplicationContext());
        return instance;
    }

    public static Stt get() {
        return instance;
    }

    /** Loads the model in the background (once); a no-op if it's loaded or loading. */
    public synchronized void load() {
        if (state.equals("ready") || state.equals("loading")) return;
        state = "loading";
        new Thread(this::doLoad, "nyx-stt-load").start();
    }

    private void doLoad() {
        File enc = new File(dir, "encoder_model.ort"), dec = new File(dir, "decoder_model_merged.ort"),
                tok = new File(dir, "tokens.txt");
        if (!enc.isFile() || !dec.isFile() || !tok.isFile()) {
            error = "no model in files/" + DIR;
            state = "missing";
            Log.w(TAG, error);
            return;
        }
        long t0 = SystemClock.elapsedRealtime();
        pssBeforeKb = Debug.getPss();
        try {
            OfflineMoonshineModelConfig moon = OfflineMoonshineModelConfig.builder()
                    .setEncoder(enc.getPath()).setMergedDecoder(dec.getPath()).build();
            OfflineModelConfig model = OfflineModelConfig.builder().setMoonshine(moon).setTokens(tok.getPath())
                    .setNumThreads(THREADS).setProvider("cpu").build();
            OfflineRecognizer r = new OfflineRecognizer(OfflineRecognizerConfig.builder().setOfflineModelConfig(model)
                    .setDecodingMethod("greedy_search").build());
            // one silent second through it, so the first real turn isn't the one paying for ONNX Runtime's warm-up
            run(r, new float[16000]);
            rec = r;
            loadMs = SystemClock.elapsedRealtime() - t0;
            pssAfterKb = Debug.getPss();
            state = "ready";
            error = "";
            Log.i(TAG, "Moonshine Base ready in " + loadMs + " ms, +" + (pssAfterKb - pssBeforeKb) / 1024 + " MB PSS");
        } catch (Throwable e) {
            error = String.valueOf(e);
            state = "error";
            Log.e(TAG, "Moonshine didn't load", e);
        }
    }

    private static String run(OfflineRecognizer r, float[] samples) {
        OfflineStream s = r.createStream();
        try {
            s.acceptWaveform(samples, Ears.RATE);
            r.decode(s);
            return r.getResult(s).getText();
        } finally {
            s.release();
        }
    }

    /** On the caller's thread (not the capture thread): about a quarter of a second for a short sentence. */
    public Result transcribe(float[] samples) {
        double audioS = samples.length / (double) Ears.RATE;
        OfflineRecognizer r = rec;
        if (r == null) return new Result("", audioS, 0, state.equals("loading") ? "still loading" : error);
        long t0 = SystemClock.elapsedRealtime();
        float[] in = samples;
        int pad = padMs * Ears.RATE / 1000;
        if (pad > 0) {
            in = new float[samples.length + 2 * pad];
            System.arraycopy(samples, 0, in, pad, samples.length);
        }
        String text;
        synchronized (this) {
            text = run(r, in).trim();
        }
        long ms = SystemClock.elapsedRealtime() - t0;
        runs++;
        totalMs += ms;
        totalAudioS += audioS;
        lastMs = ms;
        lastAudioS = audioS;
        lastText = text;
        Log.i(TAG, String.format(Locale.US, "%.2f s of speech in %d ms: %s", audioS, ms, text));
        return new Result(text, audioS, ms, null);
    }

    public void setPadMs(int ms) {
        padMs = Math.max(0, Math.min(2000, ms));
    }

    public String status() {
        return String.format(Locale.US, "{\"model\":\"moonshine-base-int8\",\"state\":\"%s\",\"error\":%s,"
                        + "\"load_ms\":%d,\"pss_mb\":%d,\"threads\":%d,\"pad_ms\":%d,\"runs\":%d,\"mean_ms\":%d,\"mean_audio_s\":%.2f,"
                        + "\"last_ms\":%d,\"last_audio_s\":%.2f,\"last_text\":%s}",
                state, house.owl.nyx.Json.str(error), loadMs, (pssAfterKb - pssBeforeKb) / 1024, THREADS, padMs, runs,
                runs > 0 ? totalMs / runs : 0, runs > 0 ? totalAudioS / runs : 0, lastMs, lastAudioS,
                house.owl.nyx.Json.str(lastText));
    }

    public String brief() {
        return String.format(Locale.US, "{\"state\":\"%s\",\"runs\":%d}", state, runs);
    }
}
