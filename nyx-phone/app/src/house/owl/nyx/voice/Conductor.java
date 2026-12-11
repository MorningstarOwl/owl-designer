package house.owl.nyx.voice;

import android.content.Context;
import android.os.SystemClock;
import android.os.VibrationEffect;
import android.os.Vibrator;
import android.util.Log;

import house.owl.nyx.face.FaceView;

import java.util.Locale;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;

/**
 * One turn at a time: idle → (wake) → listening → ... → idle. It grows a milestone at a time (plan.md, "Phase 3
 * plan"): so far a wake ("Hey Nyx") turns her to listen, with a short buzz, until the VAD hears the end of what was
 * said, or 6 s pass without speech; then she's idle again. STT, the brain and her voice come next.
 */
public final class Conductor implements WakeWord.Listener, Ears.SegmentListener {
    public static final String TAG = "NyxConductor";
    private static final long NO_SPEECH_MS = 6_000, MAX_LISTEN_MS = 16_000;

    private static volatile Conductor instance;

    private final Context ctx;
    private final ScheduledExecutorService worker = Executors.newSingleThreadScheduledExecutor();
    private volatile String state = "idle";
    private volatile long listenSince, turns;
    private volatile String lastTurn = "{}";

    private Conductor(Context c) {
        ctx = c.getApplicationContext();
    }

    public static synchronized Conductor start(Context c) {
        if (instance != null) return instance;
        instance = new Conductor(c);
        WakeWord w = WakeWord.start(c);
        if (w != null) w.addListener(instance);
        return instance;
    }

    public static Conductor get() {
        return instance;
    }

    @Override
    public void onWake(double p) {
        worker.execute(() -> listen("wake", p));
    }

    /** A tap, or a test: listen without the wake word. */
    public void listenNow() {
        worker.execute(() -> listen("tap", 1));
    }

    private void listen(String why, double p) {
        if (!state.equals("idle")) return;
        state = "listening";
        listenSince = SystemClock.elapsedRealtime();
        buzz();
        face("listening");
        Ears ears = Ears.get(ctx);
        ears.wantVad(this);
        Log.i(TAG, String.format(Locale.US, "listening (%s %.3f)", why, p));
        long since = listenSince;
        worker.schedule(() -> timeout(since), 250, TimeUnit.MILLISECONDS);
    }

    /** Gives up if nobody speaks within 6 s, or after 16 s in all. */
    private void timeout(long since) {
        if (!state.equals("listening") || listenSince != since) return;
        long t = SystemClock.elapsedRealtime() - since;
        Ears ears = Ears.get(ctx);
        if ((t > NO_SPEECH_MS && !ears.speaking()) || t > MAX_LISTEN_MS) {
            Log.i(TAG, "nothing said; idle again");
            finish("{\"heard\":false}");
            return;
        }
        worker.schedule(() -> timeout(since), 250, TimeUnit.MILLISECONDS);
    }

    @Override
    public void onSegment(Ears.Segment s) {
        worker.execute(() -> {
            if (!state.equals("listening")) return;
            String turn = String.format(Locale.US, "{\"heard\":true,\"speech_s\":%.2f,\"endpoint_lag_ms\":%d}",
                    s.durationS(), s.endpointLagMs());
            Log.i(TAG, "heard " + turn);
            finish(turn);
        });
    }

    private void finish(String turn) {
        Ears.get(ctx).doneVad(this);
        lastTurn = turn;
        turns++;
        state = "idle";
        face("wake");
    }

    private void buzz() {
        try {
            Vibrator v = ctx.getSystemService(Vibrator.class);
            if (v != null) v.vibrate(VibrationEffect.createOneShot(40, 120));
        } catch (RuntimeException ignored) {
        }
    }

    private void face(String st) {
        try {
            FaceView.command("state", st);
        } catch (InterruptedException ignored) {
        }
    }

    public String status() {
        return String.format(Locale.US, "{\"state\":\"%s\",\"turns\":%d,\"last\":%s}", state, turns, lastTurn);
    }
}
