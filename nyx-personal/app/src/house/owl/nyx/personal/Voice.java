package house.owl.nyx.personal;

import android.content.Context;
import android.content.ContextWrapper;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;

import java.io.File;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicInteger;

import house.owl.nyx.voice.Tts;

/**
 * Her voice, borrowed from the bedroom Nyx (Tts: Kokoro on the phone). It loads when she is called and goes away after
 * a quiet while, because it is far too big to keep on a phone that has other things to do.
 */
final class Voice {
    private static final long KEEP_MS = 10 * 60_000, WAIT_MS = 8_000;
    private static final ExecutorService one = Executors.newSingleThreadExecutor();
    private static final Handler main = new Handler(Looper.getMainLooper());
    private static final AtomicInteger turn = new AtomicInteger();
    private static final Runnable rest = () -> {
        Tts t = Tts.get();
        if (t != null) one.execute(t::unload);
    };

    private Voice() {
    }

    /** Her models are pushed over USB to the app's own folder on shared storage, where adb can put them. */
    static Context models(Context c) {
        Context app = c.getApplicationContext();
        return new ContextWrapper(app) {
            @Override
            public Context getApplicationContext() {
                return this;
            }

            @Override
            public File getFilesDir() {
                return app.getExternalFilesDir(null);
            }
        };
    }

    /** The folder has to be the app's own: one that adb made can't be read by the app. */
    static File folder(Context c) {
        File f = new File(c.getExternalFilesDir(null), "models/tts/kokoro");
        //noinspection ResultOfMethodCallIgnored
        f.mkdirs();
        //noinspection ResultOfMethodCallIgnored
        new File(c.getExternalFilesDir(null), "models/llm").mkdirs();
        return f;
    }

    static void warm(Context c) {
        Tts.carried = true;
        house.owl.nyx.voice.TextNorm.unknown = house.owl.nyx.brain.Names::say;
        Tts.get(models(c)).load();
        main.removeCallbacks(rest);
        main.postDelayed(rest, KEEP_MS);
    }

    static void say(Context c, String text, long asked, Runnable then) {
        say(c, text, asked, () -> {
        }, then);
    }

    /** Says it: `started` when the first sound plays, `then` after the last, both on the main thread, unless something newer was said or she was stopped. */
    static void say(Context c, String text, long asked, Runnable started, Runnable then) {
        warm(c);
        Tts t = Tts.get();
        int mine = turn.incrementAndGet();
        t.stop();
        Context app = c.getApplicationContext();
        one.execute(() -> {
            long t0 = SystemClock.elapsedRealtime();
            boolean there = new File(folder(app), "model.fp32.onnx").canRead();             // else there is nothing to wait for
            while (there && !t.ready() && turn.get() == mine && SystemClock.elapsedRealtime() - t0 < WAIT_MS) SystemClock.sleep(30);
            if (turn.get() != mine) return;
            long waited = SystemClock.elapsedRealtime() - t0;
            Tts.Said said = t.speakPlain(text, new Tts.Listener() {
                @Override
                public void onStart(long ms) {
                    talking = true;
                    main.post(() -> {
                        if (turn.get() == mine) started.run();
                    });
                    Journal.put(app, "first sound", "ms_after_words", SystemClock.elapsedRealtime() - asked, "voice_wait_ms", waited);
                }
            });
            talking = false;
            if (said == null) Journal.put(app, "no voice", "status", t.status());
            if (turn.get() == mine) main.post(() -> {
                if (turn.get() == mine) then.run();
            });
        });
    }

    // ------------------------------------------------------------------ when she speaks

    static final String ALOUD = "aloud", RINGER = "ringer", WRITTEN = "written";

    static String when(Context c) {
        return c.getSharedPreferences("voice", 0).getString("when", ALOUD);
    }

    static void when(Context c, String s) {
        c.getSharedPreferences("voice", 0).edit().putString("when", s).apply();
    }

    /** She answers in writing now, though you talked to her. Not asked in the car. */
    static boolean hushed(Context c) {
        return switch (when(c)) {
            case WRITTEN -> true;
            case RINGER -> c.getSystemService(android.media.AudioManager.class).getRingerMode() != android.media.AudioManager.RINGER_MODE_NORMAL && !WakeService.connected(c);
            default -> false;
        };
    }

    private static volatile boolean talking;

    static boolean talking() {
        return talking;
    }

    static void stop() {
        turn.incrementAndGet();
        Tts t = Tts.get();
        if (t != null) t.stop();
    }
}
