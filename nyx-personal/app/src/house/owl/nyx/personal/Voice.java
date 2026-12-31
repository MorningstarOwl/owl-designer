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

    private static boolean loading;

    /**
     * The voice engine is native code: on a phone it can't run on, it takes the whole app down. After three times in a row she
     * stops trying and answers in writing, until you say "try again" on the page of her voice.
     */
    static boolean broken(Context c) {
        return !loading && c.getSharedPreferences("voice", 0).getInt("fell", 0) >= 3;
    }

    /** In a method of its own: written inside `say`, d8 made code of it that Android refuses to run. */
    private static boolean usable(Context c) {
        if (broken(c)) return false;
        return Health.voice(c);
    }

    static void again(Context c) {
        c.getSharedPreferences("voice", 0).edit().remove("fell").apply();
    }

    /** Still standing after loading: that try doesn't count. */
    private static void loaded(Context app, Tts t, long since) {
        if (!t.ready() && SystemClock.elapsedRealtime() - since < 60_000) {
            main.postDelayed(() -> loaded(app, t, since), 500);
            return;
        }
        loading = false;
        again(app);
    }

    static void warm(Context c) {
        Tts.carried = true;
        house.owl.nyx.voice.TextNorm.unknown = house.owl.nyx.brain.Names::say;
        Tts t = Tts.get(models(c));
        if (!t.ready() && Health.voice(c)) {
            if (broken(c)) return;
            if (!loading) {
                loading = true;
                android.content.SharedPreferences p = c.getSharedPreferences("voice", 0);
                p.edit().putInt("fell", p.getInt("fell", 0) + 1).commit();                // on the disk before anything can go wrong
                loaded(c.getApplicationContext(), t, SystemClock.elapsedRealtime());
            }
        }
        t.load();
        main.removeCallbacks(rest);
        main.postDelayed(rest, KEEP_MS);
    }

    static void say(Context c, String text, long asked, Runnable then) {
        say(c, text, asked, () -> {
        }, then);
    }

    /** Says it: `started` when the first sound plays, `then` after the last, both on the main thread, unless something newer was said or she was stopped. */
    static void say(Context c, String text, long asked, Runnable started, Runnable then) {
        Voices.trial(null);
        said(c, text, asked, started, then);
    }

    /** In a voice you haven't chosen (yet), or null: the one she has. */
    static void rehearse(Context c, String text, Voices.One in, Runnable then) {
        Voices.trial(in);
        said(c, text, SystemClock.elapsedRealtime(), () -> {
        }, then);
    }

    private static void said(Context c, String text, long asked, Runnable started, Runnable then) {
        warm(c);
        Tts t = Tts.get();
        int mine = turn.incrementAndGet();
        t.stop();
        Context app = c.getApplicationContext();
        one.execute(() -> {
            long t0 = SystemClock.elapsedRealtime();
            boolean there = usable(app);             // else there is nothing to wait for
            while (there && !t.ready() && !t.far() && turn.get() == mine && SystemClock.elapsedRealtime() - t0 < WAIT_MS) SystemClock.sleep(30);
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
