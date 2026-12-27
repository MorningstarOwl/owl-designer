package house.owl.nyx.brain;

import android.content.Context;
import android.media.AudioAttributes;
import android.media.AudioFormat;
import android.media.AudioManager;
import android.media.AudioTrack;

/**
 * The built-in alarm sound (0.8.57): four rising bell notes and a rest, worked out here, so it needs no file, no voice
 * and no native library. It plays when files/alarm.mp3 is missing or won't play, and it's all the spare bell has (Bell).
 */
final class Chime {
    private static final int RATE = 24_000;
    private static final double[] NOTES = {523.25, 659.26, 783.99, 1046.50};
    private static final double STEP_S = 0.28, LOOP_S = 2.6;

    private final AudioTrack track;

    private Chime(AudioTrack t) {
        track = t;
    }

    /** Starts it, over and over until stop(), with the alarm volume set to `level` of its range. */
    static Chime start(Context c, float level) {
        loud(c, level);
        short[] pcm = pcm();
        AudioTrack t = new AudioTrack.Builder()
                .setAudioAttributes(new AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_ALARM)
                        .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION).build())
                .setAudioFormat(new AudioFormat.Builder().setSampleRate(RATE).setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                        .setChannelMask(AudioFormat.CHANNEL_OUT_MONO).build())
                .setTransferMode(AudioTrack.MODE_STATIC).setBufferSizeInBytes(pcm.length * 2).build();
        t.write(pcm, 0, pcm.length);
        t.setLoopPoints(0, pcm.length, -1);
        t.play();
        return new Chime(t);
    }

    static void loud(Context c, float level) {
        AudioManager am = c.getSystemService(AudioManager.class);
        int max = am.getStreamMaxVolume(AudioManager.STREAM_ALARM);
        am.setStreamVolume(AudioManager.STREAM_ALARM, Math.max(1, Math.round(max * level)), 0);
    }

    void volume(float v) {
        track.setVolume(v);
    }

    void stop() {
        try {
            track.stop();
        } catch (IllegalStateException ignored) {
        }
        track.release();
    }

    static short[] pcm() {
        double[] mix = new double[(int) (RATE * LOOP_S)];
        for (int n = 0; n < NOTES.length; n++) {
            int from = (int) (n * STEP_S * RATE);
            for (int i = from; i < mix.length; i++) {
                double t = (i - from) / (double) RATE, w = 2 * Math.PI * NOTES[n] * t;
                double bell = Math.sin(w) + 0.35 * Math.sin(2 * w) + 0.15 * Math.sin(3 * w);
                mix[i] += bell * Math.exp(-3.2 * t) * Math.min(1, t / 0.005);
            }
        }
        double peak = 0;
        for (double d : mix) peak = Math.max(peak, Math.abs(d));
        short[] out = new short[mix.length];
        int fade = RATE / 50;
        for (int i = 0; i < out.length; i++) {
            double end = Math.min(1, (out.length - i) / (double) fade);     // no click where the loop closes
            out[i] = (short) (mix[i] / peak * 0.9 * end * Short.MAX_VALUE);
        }
        return out;
    }
}
