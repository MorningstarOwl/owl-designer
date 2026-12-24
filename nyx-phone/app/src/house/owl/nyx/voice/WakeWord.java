package house.owl.nyx.voice;

import android.content.Context;
import android.os.SystemClock;
import android.util.Log;

import org.json.JSONObject;
import org.tensorflow.lite.Interpreter;
import org.tensorflow.lite.Tensor;

import java.io.InputStream;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.CopyOnWriteArrayList;

/**
 * "Hey Nyx": the house's own microWakeWord model (owl-designer wake-words/hey_nyx, the same files the satellites
 * run), scored the way pymicro-wakeword and the Voice PE do it.
 *
 * Every 10 ms frame from her ears goes through the front end (40 features); every `stride` feature frames (the
 * model's input, 3 = 30 ms) are quantized to the model's int8 input and run through the streaming model, which
 * keeps its own state between calls. The mean of the last `sliding_window_size` probabilities (5) above
 * `probability_cutoff` (0.95, from hey_nyx.json) is a wake; then 2 s of refractory, as the house's tests score it.
 *
 * While a timer or alarm rings, its music comes out of the speaker next to the microphone and few wakes reach 0.95 (a
 * voice a metre off: 3 to 36 %). Then RING_CUTOFF is enough, and from HINT_CUTOFF she may have been called: onHint. The
 * music by itself scores 0.14 at most.
 */
public final class WakeWord implements Ears.Listener {
    public static final String TAG = "NyxWake";
    private static final long REFRACTORY_MS = 2000;
    static final double RING_CUTOFF = 0.6, HINT_CUTOFF = 0.2;

    public interface Listener {
        /** On the capture thread: hand work off. `frame`: the capture frame the wake fired on. */
        void onWake(double probability, long frame);

        /** Something rings, and that may have been her name. Same thread and frame as onWake, which may still follow. */
        default void onHint(double probability, long frame) {
        }
    }

    private static volatile WakeWord instance;

    private final Context ctx;
    private final CopyOnWriteArrayList<Listener> listeners = new CopyOnWriteArrayList<>();
    private final WakeFrontend frontend = new WakeFrontend();
    private final float[] features = new float[40];
    private ByteBuffer model;
    private Interpreter interp;
    private ByteBuffer in, out;
    private int stride, filled;
    private float inScale, outScale;
    private int inZero, outZero;
    private boolean outUnsigned;
    private final double[] window;
    private int windowN, windowAt;
    private final String phrase;
    private volatile double cutoff;
    private final double modelCutoff;

    // facts
    private volatile long wakes, inferences, inferNanos, lastWakeAt;
    private volatile double lastWakeP, maxRecent;
    private volatile long maxRecentAt;
    private long refractoryUntil, hintAgainAt;
    private volatile boolean tracing;
    private final List<Float> trace = new ArrayList<>();
    private volatile boolean armed;

    private WakeWord(Context c) throws Exception {
        ctx = c.getApplicationContext();
        JSONObject j = new JSONObject(asset("voice/wake/hey_nyx.json"));
        JSONObject micro = j.getJSONObject("micro");
        phrase = j.optString("wake_word", "Hey Nyx");
        modelCutoff = micro.getDouble("probability_cutoff");
        cutoff = modelCutoff;
        window = new double[micro.optInt("sliding_window_size", 5)];
        byte[] m = assetBytes("voice/wake/" + j.getString("model"));
        model = ByteBuffer.allocateDirect(m.length).order(ByteOrder.nativeOrder());
        model.put(m).rewind();
        load();
        Log.i(TAG, phrase + ": stride " + stride + ", cutoff " + cutoff + ", window " + window.length
                + ", input scale " + inScale + " zero " + inZero);
    }

    /** Starts listening for "Hey Nyx" on her ears (once per process). */
    public static synchronized WakeWord start(Context c) {
        if (instance != null) return instance;
        try {
            instance = new WakeWord(c);
            Ears.get(c).addListener(instance);
        } catch (Exception e) {
            Log.e(TAG, "the wake word didn't load", e);
        }
        return instance;
    }

    public static WakeWord get() {
        return instance;
    }

    public void addListener(Listener l) {
        listeners.add(l);
    }

    /** A fresh model state (pymicro-wakeword reloads the model to reset it, so does this). */
    private void load() {
        if (interp != null) interp.close();
        interp = new Interpreter(model, new Interpreter.Options().setNumThreads(1));
        Tensor ti = interp.getInputTensor(0), to = interp.getOutputTensor(0);
        stride = ti.shape()[1];
        inScale = ti.quantizationParams().getScale();
        inZero = ti.quantizationParams().getZeroPoint();
        outScale = to.quantizationParams().getScale();
        outZero = to.quantizationParams().getZeroPoint();
        outUnsigned = to.dataType() == org.tensorflow.lite.DataType.UINT8;
        in = ByteBuffer.allocateDirect(ti.numBytes()).order(ByteOrder.nativeOrder());
        out = ByteBuffer.allocateDirect(to.numBytes()).order(ByteOrder.nativeOrder());
        filled = 0;
        windowN = 0;
        windowAt = 0;
    }

    @Override
    public void onFrame(short[] pcm, long frameIndex) {
        if (armed && Ears.get() != null && Ears.get().injectStartFrame == frameIndex) {
            armed = false;                             // a traced injection starts here: begin from scratch
            frontend.reset();
            load();
            synchronized (trace) {
                trace.clear();
            }
            tracing = true;
        }
        if (frontend.process(pcm, features) != 40) return;
        for (int i = 0; i < 40; i++) {
            // round half to even like numpy (pymicro-wakeword); clamp like the Voice PE and TFLite's quantizer
            // (pymicro-wakeword wraps values above 26.0 around instead)
            int q = (int) Math.rint(features[i] / inScale + inZero);
            in.put(filled * 40 + i, (byte) Math.max(-128, Math.min(127, q)));
        }
        if (++filled < stride) return;
        filled = 0;
        long t0 = System.nanoTime();
        in.rewind();
        out.rewind();
        interp.run(in, out);
        inferNanos += System.nanoTime() - t0;
        inferences++;
        int raw = outUnsigned ? out.get(0) & 0xff : out.get(0);
        double p = (raw - outZero) * (double) outScale;
        if (tracing) synchronized (trace) {
            trace.add((float) p);
            if (trace.size() >= 20_000) tracing = false;      // 10 minutes at most
        }
        window[windowAt] = p;
        windowAt = (windowAt + 1) % window.length;
        if (windowN < window.length) {
            windowN++;
            return;
        }
        double mean = 0;
        for (double v : window) mean += v;
        mean /= window.length;
        long now = SystemClock.elapsedRealtime();
        if (mean > maxRecent || now - maxRecentAt > 10_000) {
            maxRecent = mean;
            maxRecentAt = now;
        }
        boolean ringing = house.owl.nyx.brain.Timers.ringingNow;
        if (ringing && mean > HINT_CUTOFF && now >= refractoryUntil && now >= hintAgainAt) {
            hintAgainAt = now + 1000;
            Log.i(TAG, String.format(Locale.US, "%s? (%.3f, ringing)", phrase, mean));
            for (Listener l : listeners) {
                try {
                    l.onHint(mean, frameIndex);
                } catch (RuntimeException e) {
                    Log.e(TAG, "wake listener failed", e);
                }
            }
        }
        if (mean > (ringing ? Math.min(cutoff, RING_CUTOFF) : cutoff) && now >= refractoryUntil) {
            refractoryUntil = now + REFRACTORY_MS;
            wakes++;
            lastWakeAt = System.currentTimeMillis();
            lastWakeP = mean;
            Log.i(TAG, String.format(Locale.US, "%s (%.3f)", phrase, mean));
            for (Listener l : listeners) {
                try {
                    l.onWake(mean, frameIndex);
                } catch (RuntimeException e) {
                    Log.e(TAG, "wake listener failed", e);
                }
            }
        }
    }

    // ------------------------------------------------------------------ tests and facts

    /** Collect every raw probability from the start of the next injected clip (fresh state), to compare. */
    public void traceNextInjection() {
        tracing = false;
        armed = true;
    }

    /** The traced probabilities (and tracing stops). */
    public String traceJson() {
        tracing = false;
        StringBuilder b = new StringBuilder("[");
        synchronized (trace) {
            for (int i = 0; i < trace.size(); i++) b.append(i > 0 ? "," : "").append(String.format(Locale.US, "%.5f", trace.get(i)));
        }
        return b.append(']').toString();
    }

    public void setCutoff(double c) {
        cutoff = c > 0 ? c : modelCutoff;
    }

    public String status() {
        return String.format(Locale.US, "{\"phrase\":%s,\"cutoff\":%.3f,\"stride\":%d,\"wakes\":%d,\"last_wake\":%d,"
                        + "\"last_p\":%.3f,\"max_mean_10s\":%.3f,\"inferences\":%d,\"infer_us\":%.0f,\"tracing\":%b}",
                house.owl.nyx.Json.str(phrase), cutoff, stride, wakes, lastWakeAt, lastWakeP,
                SystemClock.elapsedRealtime() - maxRecentAt < 10_000 ? maxRecent : 0.0, inferences,
                inferences > 0 ? inferNanos / 1e3 / inferences : 0.0, tracing);
    }

    public String brief() {
        return String.format(Locale.US, "{\"wakes\":%d,\"last_wake\":%d}", wakes, lastWakeAt);
    }

    private String asset(String name) throws Exception {
        return new String(assetBytes(name), StandardCharsets.UTF_8);
    }

    private byte[] assetBytes(String name) throws Exception {
        try (InputStream s = ctx.getAssets().open(name)) {
            return s.readAllBytes();
        }
    }
}
