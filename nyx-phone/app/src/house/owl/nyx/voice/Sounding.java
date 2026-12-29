package house.owl.nyx.voice;

import java.util.Arrays;

/**
 * What can be heard of her at this moment, so her face can follow it: she looks like she's talking only while there
 * is talking to hear. Tts adds each piece as it goes to the speaker, then asks with the speaker's own position.
 * No Android in here: tests/face.sh plays whole answers through it.
 */
final class Sounding {
    enum Now {
        /** Nothing to hear, and more is to come: she's thinking. What it is before her first sound, too. */
        WAITING,
        /** Her "Mm.": lips closed. */
        HUM,
        /** Her "Okay." while she goes on thinking. */
        ASIDE,
        /** Her words. */
        TALKING,
        /** A breath between her words. */
        PAUSE
    }

    /** Quiet this long closes her mouth: longer than the stops inside words. */
    static final int CLOSE_MS = 120;
    /** With nothing left to play and more to come, quiet this long means she's thinking again. */
    static final int THINK_MS = 600;
    private static final float QUIET = 0.01f;          // as Tts.trimmed's
    private static final int SLACK = 1024;             // samples (40 ms): the speaker's position moves in steps

    private final int rate, win;                       // a mark for every 20 ms
    private byte[] marks = new byte[512];              // 0 quiet, or the Now it sounds like
    private volatile float[] levels = new float[512];  // how loud each mark is (its RMS)
    private float loudest = 0.05f;                     // the loudest mark yet
    private long total;                                // samples added
    private volatile long seen, seenAt;                // heard so far, and when that was looked at (ms)
    private long voiceAt;                              // when there was last something to hear (ms)
    private Now now = Now.WAITING;

    Sounding(int rate) {
        this.rate = rate;
        this.win = rate / 50;
    }

    /** `pcm` plays next, after what was added before; its sound counts as `as`. */
    void add(float[] pcm, Now as) {
        int need = (int) ((total + pcm.length) / win) + 1;
        if (need > marks.length) {
            marks = Arrays.copyOf(marks, need * 2);
            levels = Arrays.copyOf(levels, need * 2);
        }
        for (int a = 0; a < pcm.length; ) {
            int w = (int) ((total + a) / win), b = (int) Math.min(pcm.length, (w + 1L) * win - total);
            double sum = 0;
            for (int i = a; i < b; i++) sum += pcm[i] * pcm[i];
            float rms = (float) Math.sqrt(sum / (b - a));
            if (rms > QUIET) marks[w] = (byte) as.ordinal();
            levels[w] = Math.max(levels[w], rms);
            loudest = Math.max(loudest, rms);
            a = b;
        }
        total += pcm.length;
    }

    /** `head`: samples the speaker has played; `more`: her answer isn't all here yet. */
    Now at(long head, long ms, boolean more) {
        head = Math.min(head, total);
        byte heard = 0;                                // the last sound since the last look
        for (long w = seen / win; w * win < head; w++) if (marks[(int) w] != 0) heard = marks[(int) w];
        boolean moved = head > seen;
        if (moved || seenAt == 0) seenAt = ms;
        seen = Math.max(seen, head);
        if (moved && heard != 0) {
            now = Now.values()[heard];
            voiceAt = ms;
        } else if (now == Now.TALKING) {
            if (ms - voiceAt > CLOSE_MS) now = Now.PAUSE;
        } else if (now == Now.HUM || now == Now.ASIDE) {
            if (ms - voiceAt > CLOSE_MS) now = Now.WAITING;
        }
        if (now == Now.PAUSE && more && head >= total - SLACK && ms - voiceAt > THINK_MS) now = Now.WAITING;
        return now;
    }

    /**
     * How loud she is at `ms`, 0..1 of her loudest so far: for her mouth, between the looks at() takes (from another
     * thread). The speaker goes on from where it was last seen, but not for long.
     */
    float loud(long ms) {
        long at = seen + Math.max(0, Math.min(120, ms - seenAt)) * rate / 1000;
        float[] l = levels;
        int w = (int) (at / win);
        return w >= l.length ? 0 : Math.min(1, l[w] / loudest);
    }

    @Override
    public String toString() {
        return now + " " + seen * 1000 / rate + "/" + total * 1000 / rate + " ms";
    }
}
