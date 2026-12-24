package house.owl.nyx.voice;

import android.content.Context;

import org.json.JSONObject;
import org.tensorflow.lite.Interpreter;
import org.tensorflow.lite.Tensor;

import java.io.InputStream;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.charset.StandardCharsets;

/**
 * nyx-phone's WakeWord scoring without the rest of that app: the same front end, model and cut-off, so the battery
 * test costs what the real detector would. In this package because WakeFrontend and its native half live here.
 */
public final class ProbeWake implements AutoCloseable {
    private final WakeFrontend front = new WakeFrontend();
    private final float[] features = new float[40];
    private final Interpreter net;
    private final ByteBuffer in, out;
    private final int stride, inZero, outZero;
    private final float inScale, outScale;
    private final boolean unsigned;
    private final double cutoff;
    private final double[] window;
    private int filled, seen, quiet;

    public ProbeWake(Context c) throws Exception {
        JSONObject j = new JSONObject(new String(asset(c, "hey_nyx.json"), StandardCharsets.UTF_8)).getJSONObject("micro");
        cutoff = j.getDouble("probability_cutoff");
        window = new double[j.getInt("sliding_window_size")];
        byte[] m = asset(c, "hey_nyx.tflite");
        ByteBuffer model = ByteBuffer.allocateDirect(m.length).order(ByteOrder.nativeOrder());
        model.put(m).rewind();
        net = new Interpreter(model, new Interpreter.Options().setNumThreads(1));
        Tensor ti = net.getInputTensor(0), to = net.getOutputTensor(0);
        stride = ti.shape()[1];
        inScale = ti.quantizationParams().getScale();
        inZero = ti.quantizationParams().getZeroPoint();
        outScale = to.quantizationParams().getScale();
        outZero = to.quantizationParams().getZeroPoint();
        unsigned = to.dataType() == org.tensorflow.lite.DataType.UINT8;
        in = ByteBuffer.allocateDirect(ti.numBytes()).order(ByteOrder.nativeOrder());
        out = ByteBuffer.allocateDirect(to.numBytes()).order(ByteOrder.nativeOrder());
    }

    /** One 10 ms frame. True when it was "Hey Nyx". */
    public boolean frame(short[] pcm) {
        if (quiet > 0) quiet--;
        if (front.process(pcm, features) != 40) return false;
        for (int i = 0; i < 40; i++) {
            int q = (int) Math.rint(features[i] / inScale + inZero);
            in.put(filled * 40 + i, (byte) Math.max(-128, Math.min(127, q)));
        }
        if (++filled < stride) return false;
        filled = 0;
        in.rewind();
        out.rewind();
        net.run(in, out);
        int raw = unsigned ? out.get(0) & 0xff : out.get(0);
        window[seen++ % window.length] = (raw - outZero) * (double) outScale;
        if (seen <= window.length || quiet > 0) return false;
        double sum = 0;
        for (double v : window) sum += v;
        if (sum / window.length <= cutoff) return false;
        quiet = 200;                                   // 2 s, as in WakeWord
        return true;
    }

    private static byte[] asset(Context c, String name) throws Exception {
        try (InputStream s = c.getAssets().open("wake/" + name)) {
            return s.readAllBytes();
        }
    }

    @Override
    public void close() {
        net.close();
        front.close();
    }
}
