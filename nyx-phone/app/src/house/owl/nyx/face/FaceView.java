package house.owl.nyx.face;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.RectF;
import android.graphics.Typeface;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.text.Layout;
import android.text.StaticLayout;
import android.text.TextPaint;
import android.util.Log;
import android.view.DisplayCutout;
import android.view.MotionEvent;
import android.view.View;
import android.view.WindowInsets;

import org.json.JSONObject;

import java.io.File;
import java.lang.ref.WeakReference;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.Locale;
import java.util.function.Consumer;

/**
 * Nyx's face on the phone: owl-avatar's director, art, effects and ribbon, laid out for a tall screen.
 *
 *   ┌───────────── width ─────────────┐
 *   │ (camera cutout)                 │
 *   │ ribbon: weather · time · mood   │  44 avatar px
 *   │ stage: captions                 │
 *   │ ┌─────────────────────────────┐ │
 *   │ │ Nyx head to toe, 1080x1920, │ │  drawn in a 480-wide space scaled to the width
 *   │ │ standing on the bottom edge │ │
 *   └─┴─────────────────────────────┴─┘
 *
 * Her full-body picture stands on the bottom edge; the stage is the room between the ribbon and her head (a long
 * caption grows down over her).
 * The night dims it, for the AMOLED's sake (no drift: her idle moves and scenes keep the picture changing).
 *
 * Until the voice loop exists (Phase 3) the assistant's state is local: "wake", or what a test sets (command()).
 */
public final class FaceView extends View {
    private static final int BG = 0xFF333F4F;                 // the frames' own background (51, 63, 79)
    private static final double TAP_GAP_S = 1.5;
    private static final Object[][] DEMO = {{"wake", 6}, {"listening", 3}, {"processing", 3}, {"responding", 5},
            {"wake", 4}, {"idle", 4}, {"error", 1}, {"wake", 4}, {"night", 6}, {"offline", 5}};
    private static volatile WeakReference<FaceView> shown = new WeakReference<>(null);

    private final Handler h = new Handler(Looper.getMainLooper());
    private Director director;
    private Rig rig;
    private Ribbon ribbon;
    private Weather weather;
    private Director.Pose pose;
    private String lastKey, lastMood, lastScene;
    private boolean running;
    private String failure;

    private String state = "wake", error = "";
    private boolean ok = true;
    private Double demoT0;
    private double lastTap = -1e9;
    /** Her words on the stage (null: none); `heard` is yours above them, quieter (null: none). */
    private String caption, heard;
    private double captionAt, captionUntil;
    /** A press this long is her playful reaction (the old tap); a quicker tap goes to the conversation. */
    private static final long LONG_PRESS_MS = 550;
    private long downAt;
    /** Where the press began: the top-left escape corner (HomeActivity's 7 taps) never talks to her. */
    private float downX, downY;
    private boolean pressHandled;
    private final Runnable longPress = this::longPressed;

    /**
     * Tap to talk (Phase 3 M7): the voice loop's conductor sets this; it gets every quick tap and returns false if it
     * didn't want it (no voice loop yet), in which case the tap is her playful reaction as before.
     */
    public static volatile java.util.function.BooleanSupplier talkTap;
    /** The 3D lab (a test: a sample 3D character in a web view over the face); HomeActivity sets it. */
    public static volatile java.util.function.Function<String, String> labHook;
    private String ribbonKey;
    private Consumer<Float> brightness;
    private Float lastBrightness;

    private final Paint fill = new Paint();
    private final TextPaint capText = new TextPaint(Paint.ANTI_ALIAS_FLAG);
    private final Paint capBox = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final RectF screen = new RectF(), logical = new RectF(), box = new RectF();

    private final Runnable tick = this::tick;

    public FaceView(Context c) {
        super(c);
        fill.setColor(BG);
        capText.setColor(0xFF3A3150);
        capText.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
        capBox.setColor(0xF0FFF4FA);
        try {
            JSONObject cfg = config(c);
            Avatar a = Avatar.load(c.getAssets());
            rig = new Rig(c.getAssets(), a);
            weather = new Weather(c);
            weather.start();
            director = new Director(a, Director.Night.parse(cfg.optString("night", "22:00-07:00")), null,
                    weather::kind, sc -> rig.hasFrames(sc.frames()), rig::hasOutfit);
            ribbon = new Ribbon(cfg.optBoolean("clock24", false));
        } catch (Exception e) {
            failure = e.getClass().getSimpleName() + ": " + e.getMessage();
            Log.e(Rig.TAG, "face failed to load", e);
        }
    }

    /** files/face.json: {"night": "22:00-07:00" or "off", "clock24": false}; optional. */
    private static JSONObject config(Context c) {
        try {
            File f = new File(c.getFilesDir(), "face.json");
            if (f.isFile()) return new JSONObject(new String(Files.readAllBytes(f.toPath()), StandardCharsets.UTF_8));
        } catch (Exception e) {
            Log.w(Rig.TAG, "face.json: " + e.getMessage());
        }
        return new JSONObject();
    }

    /** Called with the window brightness to use (0..1), or -1 for the system's own. */
    public void onBrightness(Consumer<Float> b) {
        brightness = b;
    }

    private static double now() {
        return System.currentTimeMillis() / 1000.0;
    }

    public void resume() {
        if (running) return;
        running = true;
        shown = new WeakReference<>(this);
        h.post(tick);
    }

    public void pause() {
        running = false;
        h.removeCallbacks(tick);
    }

    // ------------------------------------------------------------------ the assistant's state (local for now)
    private String[] snapshot(double now) {         // {state or null, ok, error}
        if (demoT0 == null) return new String[]{state, String.valueOf(ok), error};
        double total = 0;
        for (Object[] d : DEMO) total += (int) d[1];
        double t = (now - demoT0) % total;
        String name = "wake";
        for (Object[] d : DEMO) {
            if (t < (int) d[1]) {
                name = (String) d[0];
                break;
            }
            t -= (int) d[1];
        }
        switch (name) {
            case "offline":
                return new String[]{null, "false", ""};
            case "error":
                return new String[]{"wake", "true", "stt-no-text-recognized: " + demoT0.longValue()};
            case "night":
                return new String[]{"wake", "true", ""};
            default:
                return new String[]{name, "true", ""};
        }
    }

    private void tick() {
        if (!running) return;
        int fps = 1;
        if (director != null) {
            double now = now();
            String[] s = snapshot(now);
            pose = director.pose(now, s[0], s[0] != null && Boolean.parseBoolean(s[1]), s[2]);
            if (!pose.mood.equals(lastMood)) {
                Log.i(Rig.TAG, "mood " + pose.mood + " (assistant " + (s[0] == null ? "unreachable" : s[0]) + ")");
                lastMood = pose.mood;
            }
            if (!java.util.Objects.equals(pose.scene, lastScene)) {
                Log.i(Rig.TAG, "scene " + (pose.scene == null ? "none" : pose.scene) + " (outfit " + pose.outfit + ")");
                lastScene = pose.scene;
            }
            if (pose.twirl != null) rig.prepare(director.twirlTo);
            rig.useOutfit(pose.outfit);
            String rk = (long) (now / 60) + "|" + weather.condition() + "|" + weather.temperature() + "|"
                    + weather.mood() + "|" + (director.night != null && director.night.at(now));
            boolean capMoving = (caption != null || heard != null) && now < captionUntil + 0.6;
            boolean busy = rig.busy(pose) || capMoving;
            String key = pose.key();
            if (!key.equals(lastKey) || busy || !rk.equals(ribbonKey)) {
                lastKey = key;
                ribbonKey = rk;
                invalidate();
            }
            if ((caption != null || heard != null) && now >= captionUntil + 0.6) {
                caption = null;
                heard = null;
            }
            fps = rig.fading() || pose.twirl != null || rig.moving() ? 30 : busy ? 20 : pose.fps;
            float b = pose.asleep ? 0.01f : pose.dim > 0.01f ? Math.max(0.02f, 0.5f * (1 - 0.7f * pose.dim)) : -1f;
            if (brightness != null && (lastBrightness == null || Math.abs(lastBrightness - b) > 0.005f)) {
                lastBrightness = b;
                brightness.accept(b);
            }
        } else {
            invalidate();
        }
        h.postDelayed(tick, 1000 / Math.max(1, fps));
    }

    // ------------------------------------------------------------------ drawing
    private int topInset() {
        WindowInsets wi = getRootWindowInsets();
        DisplayCutout dc = wi == null ? null : wi.getDisplayCutout();
        return dc == null ? 0 : dc.getSafeInsetTop();
    }

    private final long[] drawn = new long[32];         // when the last frames were drawn (ms), for status
    private int drawnN;
    private long drawMs;

    @Override
    protected void onDraw(Canvas c) {
        long t0 = SystemClock.uptimeMillis();
        drawn[drawnN++ % drawn.length] = t0;
        try {
            paint(c);
        } finally {
            drawMs = SystemClock.uptimeMillis() - t0;
        }
    }

    /** Frames drawn in the last second. */
    private int fpsNow() {
        long now = SystemClock.uptimeMillis();
        int n = 0;
        for (long t : drawn) if (now - t < 1000) n++;
        return n;
    }

    private void paint(Canvas c) {
        int w = getWidth(), hgt = getHeight();
        c.drawRect(0, 0, w, hgt, fill);
        screen.set(0, 0, w, hgt);
        if (director == null || pose == null) {
            capText.setTextSize(w * 0.04f);
            capText.setColor(0xFFFFFFFF);
            c.drawText(failure != null ? failure : "…", w * 0.05f, hgt * 0.5f, capText);
            return;
        }
        double now = now();
        float s = w / Rig.W;
        float x0 = 0, y0 = hgt - Rig.H * s;

        c.save();
        c.translate(x0, y0);
        c.scale(s, s);
        logical.set(-x0 / s, -y0 / s, (w - x0) / s, (hgt - y0) / s);
        rig.draw(c, pose, now, logical);
        c.restore();

        int top = topInset();
        float ribbonTop = top;
        c.save();
        c.translate(0, ribbonTop);
        c.scale(s, s);
        ribbon.draw(c, now, weather.condition(), weather.temperature(), weather.mood(),
                director.night != null && director.night.at(now));
        c.restore();

        drawCaption(c, now, w, ribbonTop + Ribbon.H * s, y0 + rig.headTop() * s);
        rig.dim(c, pose.dim, screen);
    }

    /** The stage: what she's saying, in a soft bubble between the ribbon and her head; fades in and out. */
    private void drawCaption(Canvas c, double now, int w, float top, float bottom) {
        if (caption == null && heard == null) return;
        double a = Math.min(1.0, Math.min((now - captionAt) / 0.3, (captionUntil + 0.6 - now) / 0.6));
        if (a <= 0) return;
        capText.setColor(0xFF3A3150);
        capText.setTextSize(w * 0.052f);
        int tw = (int) (w * 0.78f);
        // yours (smaller, italic, faded) over hers; the span carries its own alpha, so it fades with the box
        android.text.SpannableStringBuilder text = new android.text.SpannableStringBuilder();
        if (heard != null) {
            text.append(heard);
            int n = text.length();
            text.setSpan(new android.text.style.RelativeSizeSpan(0.8f), 0, n, 0);
            text.setSpan(new android.text.style.StyleSpan(Typeface.ITALIC), 0, n, 0);
            text.setSpan(new android.text.style.ForegroundColorSpan(((int) (0x99 * a) << 24) | 0x3A3150), 0, n, 0);
            if (caption != null) text.append("\n");
        }
        if (caption != null) text.append(caption);
        StaticLayout lay = StaticLayout.Builder.obtain(text, 0, text.length(), capText, tw)
                .setAlignment(Layout.Alignment.ALIGN_CENTER).setMaxLines(8)
                .setEllipsize(android.text.TextUtils.TruncateAt.END).build();
        float pad = w * 0.045f, bh = lay.getHeight() + 2 * pad;
        float cy = top + (bottom - top) * 0.5f;
        box.set((w - tw) / 2f - pad, cy - bh / 2, (w + tw) / 2f + pad, cy + bh / 2);
        int alpha = (int) (255 * a);
        capBox.setAlpha((int) (0xF0 * a));
        c.drawRoundRect(box, w * 0.05f, w * 0.05f, capBox);
        capText.setAlpha(alpha);
        c.save();
        c.translate(box.left + pad, box.top + pad);
        lay.draw(c);
        c.restore();
    }

    // ------------------------------------------------------------------ touch and tests
    @Override
    public boolean onTouchEvent(MotionEvent e) {
        if (director == null) return true;
        switch (e.getActionMasked()) {
            case MotionEvent.ACTION_DOWN:
                Log.i(Rig.TAG, String.format(Locale.US, "touch at %.0f,%.0f (pressure %.2f, size %.2f, tool %d)",
                        e.getX(), e.getY(), e.getPressure(), e.getSize(), e.getToolType(0)));
                downAt = SystemClock.uptimeMillis();
                downX = e.getX();
                downY = e.getY();
                pressHandled = false;
                h.postDelayed(longPress, LONG_PRESS_MS);
                return true;
            case MotionEvent.ACTION_UP:
                h.removeCallbacks(longPress);
                if (!pressHandled) {
                    pressHandled = true;
                    quickTap();
                }
                return true;
            case MotionEvent.ACTION_CANCEL:
                h.removeCallbacks(longPress);
                pressHandled = true;
                return true;
            default:
                return true;
        }
    }

    /** A quick tap: talk to her, stop her, or cancel her listening (the conductor decides by its state). */
    private void quickTap() {
        double now = now();
        java.util.function.BooleanSupplier t = talkTap;
        float corner = getWidth() * 0.18f;                  // as HomeActivity's escape corner
        boolean inCorner = downX < corner && downY < corner;
        if (t != null && !inCorner && t.getAsBoolean()) {
            Log.i(Rig.TAG, "tap → voice");
            return;
        }
        playful(now);
    }

    /** Held: her playful reaction, as a tap was before tap-to-talk. */
    private void longPressed() {
        pressHandled = true;
        playful(now());
    }

    private void playful(double now) {
        if (now - lastTap < TAP_GAP_S) return;
        lastTap = now;
        String st = snapshot(now)[0];
        if (st != null && (st.equals("listening") || st.equals("processing") || st.equals("responding"))) return;
        director.tapped(now);
        lastKey = null;
    }

    /** Her words alone, replacing the stage (an announcement, `voice say`). */
    private void say(String text) {
        double now = now();
        if (!showing(now)) captionAt = now;
        heard = null;
        caption = text;
        captionUntil = now + Math.max(3.0, 0.45 * text.split("\\s+").length + 1.5);
    }

    private boolean showing(double now) {
        return (caption != null || heard != null) && now < captionUntil + 0.6;
    }

    /** Your words, quieter, at the top of a fresh stage: they stay while she thinks (until capdone or 30 s). */
    private void heard(String text) {
        double now = now();
        if (!showing(now)) captionAt = now;
        heard = text;
        caption = null;
        captionUntil = now + 30;
    }

    /** One more sentence of hers, as its audio starts: added under what's there. */
    private void says(String text) {
        double now = now();
        if (!showing(now)) {
            captionAt = now;
            heard = null;
            caption = null;
        }
        caption = caption == null ? text : caption + " " + text;
        captionUntil = Math.max(now + 0.4 * text.split("\\s+").length + 3.0, Math.min(captionUntil, now + 30));
    }

    /** The turn is over: the stage stays a few seconds more, then fades. */
    private void capDone() {
        double now = now();
        if (showing(now)) captionUntil = Math.min(captionUntil, now + 3.0);
    }

    /**
     * A test from the admin API (any thread): state=wake|idle|listening|processing|responding|offline,
     * demo=on|off, tap, oops, twirl[=outfit], next, scene=NAME, night=on|off|auto, say=TEXT (hers, alone),
     * heard=TEXT (yours, quieter), says=TEXT (one more of hers), capdone, error[=WHY], lab=on [QUERY]|off|stats|CMD
     * (the 3D lab, a test: HomeActivity). Returns a short JSON answer.
     */
    public static String command(String cmd, String arg) throws InterruptedException {
        FaceView v = shown.get();
        if (v == null || v.director == null) return "{\"error\":\"the face isn't running\"}";
        String[] out = {null};
        java.util.concurrent.CountDownLatch done = new java.util.concurrent.CountDownLatch(1);
        v.h.post(() -> {
            try {
                out[0] = v.run(cmd, arg == null ? "" : arg);
            } catch (RuntimeException e) {
                out[0] = "{\"error\":" + house.owl.nyx.Json.str(e.toString()) + "}";
            }
            done.countDown();
        });
        done.await(3, java.util.concurrent.TimeUnit.SECONDS);
        return out[0] != null ? out[0] : "{\"error\":\"timed out\"}";
    }

    private String run(String cmd, String arg) {
        double now = now();
        switch (cmd) {
            case "state":
                demoT0 = null;
                ok = !arg.equals("offline");
                state = ok ? arg : null;
                error = "";
                break;
            case "error":
                error = (arg.isEmpty() ? "test" : arg) + ": " + (long) now;     // a new value: her oops face
                break;
            case "demo":
                demoT0 = arg.equals("off") ? null : now;
                if (demoT0 == null) {
                    state = "wake";
                    ok = true;
                }
                break;
            case "tap":
                director.tapped(now);
                break;
            case "oops":
                director.oops(now);
                break;
            case "twirl":
                director.twirl(now, arg.isEmpty() ? null : arg);
                break;
            case "next":
                director.nextScene(now);
                break;
            case "scene":
                if (!director.sceneNames().contains(arg)) return "{\"error\":\"no scene " + arg + "\"}";
                director.startScene(arg, now);
                break;
            case "night":
                if (director.night == null) return "{\"error\":\"night hours are off\"}";
                director.night.force = arg.equals("on") ? Boolean.TRUE : arg.equals("off") ? Boolean.FALSE : null;
                break;
            case "say":
                say(arg);
                break;
            case "heard":
                heard(arg);
                break;
            case "says":
                says(arg);
                break;
            case "capdone":
                capDone();
                break;
            case "status":
                break;
            case "lab": {
                java.util.function.Function<String, String> l = labHook;
                return l == null ? "{\"error\":\"no lab\"}" : l.apply(arg);
            }
            default:
                return "{\"error\":\"cmd = state, error, demo, tap, oops, twirl, next, scene, night, say, heard, says, capdone, lab or status\"}";
        }
        lastKey = null;
        Director.Pose p = pose;
        Physics ph = rig.physics;
        return String.format(Locale.US, "{\"ok\":true,\"mood\":%s,\"scene\":%s,\"outfit\":%s,\"frame\":%s,"
                        + "\"soft\":{\"chest\":[%.1f,%.1f],\"hair\":[%.1f,%.1f],\"hoop_deg\":%.1f},"
                        + "\"fps\":%d,\"draw_ms\":%d}",
                house.owl.nyx.Json.str(p == null ? "" : p.mood), house.owl.nyx.Json.str(p == null || p.scene == null ? "" : p.scene),
                house.owl.nyx.Json.str(rig.outfit), house.owl.nyx.Json.str(p == null || p.frame == null ? "" : p.frame),
                ph.chest.x, ph.chest.y, ph.hair.x, ph.hair.y, Math.toDegrees(ph.theta), fpsNow(), drawMs);
    }

    public void release() {
        pause();
        if (weather != null) weather.finish();
    }
}
