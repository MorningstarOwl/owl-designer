package house.owl.nyx.voice;

/**
 * The microWakeWord audio front end (TensorFlow Lite Micro's microfrontend with pymicro-features' settings), in
 * libnyxwake.so: built by native/fetch.sh from pymicro-features' own sources and native/wake/nyxwake.cc, so the
 * features are the ones hey_nyx was trained on.
 */
final class WakeFrontend implements AutoCloseable {
    static {
        System.loadLibrary("nyxwake");
    }

    private long h = create();

    /** One 10 ms frame (160 samples) in; 40 features out. Returns 40, or 0 while the first 30 ms window fills. */
    int process(short[] pcm, float[] out) {
        return process(h, pcm, out);
    }

    void reset() {
        reset(h);
    }

    @Override
    public void close() {
        destroy(h);
        h = 0;
    }

    private static native long create();

    private static native void destroy(long h);

    private static native void reset(long h);

    private static native int process(long h, short[] pcm, float[] out);
}
