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
import android.view.Choreographer;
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

    /** Landscape's waist-up camera, in Rig's 480-wide art space: the top 1000 of the 1080x1920 picture. */
    static final float WAIST_BOTTOM = 1000 * Rig.K;
    /** Runtime kill switch, from files/face.json {"landscape": false}; true by default. */
    public static volatile boolean landscapeAllowed = true;

    /** Alarm clock mode's kill switch, from files/face.json {"clock": false}; true by default. */
    public static volatile boolean clockAllowed = true;

    /** The phone panel's live state. All callbacks are on the main thread. */
    public interface PanelBridge {
        default void night(float dim) {}
        default void caption(String heard, String caption) {}
        default void status(String clock, String weather, String mood, boolean night) {}
        default void alarmsChanged() {}
        /** Clock mode's own tick, once a second or more. */
        default void clockTick(double now) {}
        /** She started listening in clock mode: the glittery edge. */
        default void listening() {}
    }

    private final Handler h = new Handler(Looper.getMainLooper());
    private Director director;
    private Rig rig;
    private Ribbon ribbon;
    private final NeonBorder neon = new NeonBorder();     // "I'm listening" (0.8.40)
    private Weather weather;
    private Director.Pose pose;
    private Avatar avatar;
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
    /** Music Assistant over her face (0.8.37): open|close|status|js CODE|result. HomeActivity sets it. */
    public static volatile java.util.function.Function<String, String> musicHook;
    /** Test/orientation hook: HomeActivity owns the activity's requested orientation. */
    public static volatile java.util.function.Function<String, String> layoutHook;
    /** Clock mode: on|off|full|split|status (HomeActivity). */
    public static volatile java.util.function.Function<String, String> clockHook;
    /** Test hook for the landscape panel's pages (HomeActivity). */
    public static volatile java.util.function.Function<String, String> panelHook;
    private String ribbonKey;
    private Consumer<Float> brightness;
    private Float lastBrightness;

    private final Paint fill = new Paint();
    private final TextPaint capText = new TextPaint(Paint.ANTI_ALIAS_FLAG);
    private final Paint capBox = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final RectF screen = new RectF(), logical = new RectF(), box = new RectF();

    private final Runnable tick = this::tick;
    private final Choreographer.FrameCallback onFrame = this::frameDue;

    // the emote button (bottom right) and its menu: scenes to play on demand (scenes.EMOTES)
    private final Paint uiFill = new Paint(Paint.ANTI_ALIAS_FLAG), uiRing = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final TextPaint uiText = new TextPaint(Paint.ANTI_ALIAS_FLAG);
    private final RectF uiBtn = new RectF();
    /** The music button, left of the emote button: opens Music Assistant (HomeActivity). */
    private final RectF uiMusic = new RectF();
    private final java.util.List<RectF> uiItems = new java.util.ArrayList<>();
    private final java.util.List<String> uiNames = new java.util.ArrayList<>();      // each item's scene ("": stop)
    private java.util.List<String[]> emotes;          // {scene, label}: the ones whose pictures are here
    private boolean menuOpen;
    /** Her alarms: the corner button, the alarm screen, the ringing card (AlarmUi). */
    private AlarmUi alarms;
    private boolean alarmDown;
    private double menuAt = -1e9, menuTouched;
    private int uiDown = UI_NONE;                     // what a press began on: none, the button, an item, outside
    private static final int UI_NONE = -3, UI_BUTTON = -2, UI_OUTSIDE = -1, UI_MUSIC = -4;
    private static final double MENU_FADE_S = 0.2, MENU_IDLE_S = 10;
    /** Landscape: the waist-up camera and the panel's live state. */
    private boolean waistUp;
    private PanelBridge panelBridge;
    private float lastPanelDim = -1;
    private String lastPanelStatus = "", lastPanelCaption = "";
    private boolean clock24;
    /** Clock mode: the clock on screen instead of her (null: she is), and whether the menu is beside it. */
    private ClockFace clockFace;
    private boolean clockMenu;
    /** The clock's window brightness in the dark, and in the night hours with a light on. */
    private float clockDark = 0.02f, clockEvening = 0.10f;
    private static final float CLOCK_MENU = 0.12f;
    /** The room's light, dimming her on top of the clock's night hours (null: files/face.json says no). */
    private Ambient ambient;

    public FaceView(Context c) {
        super(c);
        fill.setColor(BG);
        capText.setColor(0xFF3A3150);
        capText.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
        capBox.setColor(0xF0FFF4FA);
        try {
            JSONObject cfg = config(c);
            landscapeAllowed = cfg.optBoolean("landscape", true);
            clock24 = cfg.optBoolean("clock24", false);
            clockAllowed = cfg.optBoolean("clock", true);
            clockDark = (float) Math.max(0.005, Math.min(1, cfg.optDouble("clock_dark", clockDark)));
            clockEvening = (float) Math.max(clockDark, Math.min(1, cfg.optDouble("clock_evening", clockEvening)));
            Avatar a = Avatar.load(c.getAssets());
            avatar = a;
            rig = new Rig(c.getAssets(), a);
            // the animated scenes: files/clips (`nyx clips push`); face.json {"clips": false} keeps her in stills
            if (cfg.optBoolean("clips", true)) a.useClips(rig.loadClips(new File(c.getFilesDir(), "clips")));
            // her moves in a conversation: files/clips/moves (`nyx moves push`); face.json {"moves": false} leaves them out
            if (cfg.optBoolean("moves", true)) rig.loadMoves(new File(c.getFilesDir(), "clips"));
            weather = new Weather(c);
            weather.start();
            // the room's light (v0.8.49): files/face.json {"ambient": false} leaves her dimming to the clock alone
            if (cfg.optBoolean("ambient", true)) ambient = new Ambient();
            director = new Director(a, Director.Night.parse(cfg.optString("night", "22:00-07:00")), null,
                    weather::kind, sc -> rig.hasFrames(sc.frames()), rig::hasOutfit);
            director.ambient = ambient;
            director.look(Director.GOTH.equals(looks(c).getString("set", "")), 0, true);
            director.loud = house.owl.nyx.voice.Tts::loudness;
            ribbon = new Ribbon(clock24);
            Runnable again = () -> h.post(() -> {
                lastKey = null;
                invalidate();
                if (alarms != null && alarms.ringing()) closeMusic("alarm");      // the ringing card must show
                PanelBridge b = panelBridge;
                if (b != null) b.alarmsChanged();
            });
            alarms = new AlarmUi(c, cfg.optBoolean("clock24", false), again);
            house.owl.nyx.brain.Timers.get(c).setWatcher(again::run);
        } catch (Exception e) {
            failure = e.getClass().getSimpleName() + ": " + e.getMessage();
            Log.e(Rig.TAG, "face failed to load", e);
        }
    }

    /** Which of her looks: the same setting as on the phone you carry ("nyx" or "goth"; personal/Face). */
    private static android.content.SharedPreferences looks(Context c) {
        return c.getSharedPreferences("look", 0);
    }

    /** There are pictures of her gothic look, so there is something to choose. */
    public boolean twoLooks() {
        return rig != null && rig.hasOutfit(Director.GOTH);
    }

    public boolean goth() {
        return director != null && director.goth();
    }

    /** Her gothic look, or her usual one; kept. False if she can't. On the main thread. */
    public boolean look(boolean goth) {
        if (director == null || !director.look(goth, now(), false)) return false;
        looks(getContext()).edit().putString("set", goth ? Director.GOTH : "nyx").apply();
        emotes = null;                                       // the other look's scenes
        lastKey = null;
        invalidate();
        Log.i(Rig.TAG, "look: " + (goth ? "gothic" : "usual"));
        return true;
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

    /** Landscape: put the same face in the left pane's waist-up camera. */
    public void setWaistUp(boolean on) {
        if (waistUp == on) return;
        waistUp = on;
        lastPanelDim = -1;
        lastPanelStatus = "";
        lastPanelCaption = "";
        if (panelBridge != null && !on) panelBridge.night(0);
        lastKey = null;
        invalidate();
    }

    public boolean waistUp() {
        return waistUp;
    }

    /** The app's own bar over the bottom of the picture, this high: it has the corner buttons' work. 0: none. */
    public void setBar(int px) {
        bar = px;
        uiBtn.setEmpty();
        uiMusic.setEmpty();
        invalidate();
    }

    private int bar;
    private boolean screenOpen;

    /** Her alarm screen, over the whole picture (upright). */
    public void openAlarms(String tab) {
        if (alarms == null) return;
        alarms.show(tab, now());
        invalidate();
        tickNow();
    }

    public void closeAlarms() {
        if (alarms != null && alarms.open) alarms.show(false, now());
    }

    /** "6:30 AM", or null with none set. */
    public String nextAlarm() {
        return alarms == null ? null : alarms.nextAlarm();
    }

    /** The room's light, for HomeActivity's sensor to feed; null when files/face.json turns it off. */
    public Ambient ambient() {
        return ambient;
    }

    public void setPanelBridge(PanelBridge b) {
        panelBridge = b;
        lastPanelDim = -1;
        lastPanelStatus = "";
        lastPanelCaption = "";
        invalidate();
    }

    AlarmUi alarmUi() {
        return alarms;
    }

    /**
     * Clock mode: `v` is on screen instead of her (null: she's back). Her tick runs on for the captions, the alarms, the
     * neon border and the dimming, but nothing of hers is posed, decoded or drawn meanwhile.
     */
    public void setClock(ClockFace v) {
        if (clockFace == v) return;
        clockFace = v;
        if (alarms != null) {
            alarms.show(false, now());
            alarms.setSkin(v != null);
        }
        if (menuOpen) openMenu(false, now());
        lastBrightness = null;
        lastPanelDim = -1;
        lastPanelStatus = "";
        lastPanelCaption = "";
        lastKey = null;
        invalidate();
        tickNow();
    }

    private void stopTick() {
        h.removeCallbacks(tick);
        Choreographer.getInstance().removeFrameCallback(onFrame);
    }

    /** The next tick now, not at the end of the current wait. */
    private void tickNow() {
        if (!running) return;
        stopTick();
        h.post(tick);
    }

    /** She's listening, thinking or talking, or an alarm rings: not the moment to change the screen. */
    public boolean engaged() {
        return talking(now()) || alarms != null && (alarms.ringing() || alarms.held());
    }

    boolean clockShown() {
        return clockFace != null;
    }

    /** The menu came up beside the clock, or went: it needs a little more light. */
    public void setClockMenu(boolean open) {
        clockMenu = open;
        if (!open && alarms != null && clockFace != null) alarms.show(false, now());
        if (clockFace != null) tickNow();
    }

    /** She's wanted back: awake, even in the night hours. */
    public void greet() {
        if (director != null) director.tapped(now());
    }

    /** An alarm page is in use (AlarmUi.held). */
    public boolean alarmsHeld() {
        return alarms != null && alarms.held();
    }

    public boolean clock24() {
        return clock24;
    }

    /** How dark it is for the clock: 0 day, 1 the night hours with a light on, 2 a dark room. */
    int clockLevel() {
        Ambient a = ambient;
        if (a != null && (a.black(SystemClock.elapsedRealtime()) || a.dark())) return 2;
        boolean night = director != null && director.night != null && director.night.at(now());
        return !night ? 0 : a != null && a.enabled && a.present() ? 1 : 2;
    }

    /** The quiet line under the time: the date, the next alarm, a timer or the stopwatch while they run. */
    String clockLine(double now) {
        StringBuilder b = new StringBuilder(ClockFace.date());
        if (alarms != null) {
            String next = alarms.nextAlarm(), timer = alarms.nextTimer(now), watch = alarms.stopwatch(now);
            if (next != null) b.append(alarms.snoozing() ? "  ·  snoozing to " : "  ·  alarm ").append(next);
            if (timer != null) b.append("  ·  timer ").append(timer);
            if (watch != null) b.append("  ·  stopwatch ").append(watch);
        }
        return b.toString();
    }

    /** What's being said, for the clock ("": nothing). */
    CharSequence clockCaption(double now) {
        return showing(now) ? ClockFace.words(heard, caption, clockLevel()) : "";
    }

    boolean neonActive(double now) {
        return neon.active(now);
    }

    void drawNeon(Canvas c, double now, int w, int hgt) {
        neon.draw(c, now, w, hgt, clockFace == null ? 0 : cornerRadius(clockFace));
    }

    /** Re-read files/face.json's landscape kill switch. */
    public void reloadLandscapeAllowed() {
        landscapeAllowed = config(getContext()).optBoolean("landscape", true);
    }

    /** The emote menu's choices for the landscape panel: {scene, label}. */
    public java.util.List<String[]> emoteChoices() {
        return new java.util.ArrayList<>(emotes());
    }

    public String playingEmote() {
        return director == null || director.emote == null ? "" : director.emote;
    }

    /** Play an emote chosen in the landscape panel. Must be called on the main thread. */
    public boolean playEmote(String name) {
        if (director == null) return false;
        boolean ok = director.emote(name, now());
        Log.i(Rig.TAG, "emote " + name + (ok ? "" : ": can't"));
        lastKey = null;
        invalidate();
        return ok;
    }

    public void stopEmote() {
        if (director == null) return;
        director.stopEmote(now());
        lastKey = null;
        invalidate();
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
        stopTick();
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

    /** Clock mode's tick: everything of the usual one but her. Returns the ticks a second it wants. */
    private int clockTick(ClockFace clock) {
        double now = now();
        PanelBridge b = panelBridge;
        if (alarms.tick(now) && b != null) b.alarmsChanged();
        if ((caption != null || heard != null) && now >= captionUntil + 0.6) {
            caption = null;
            heard = null;
        }
        int level = clockLevel();
        float lit = level == 2 ? clockDark : level == 1 ? clockEvening : -1f;
        if (alarms.ringing()) lit = -1f;                                       // a ringing alarm: full brightness
        else if (lit >= 0 && (clockMenu || talking(now) || showing(now))) lit = Math.max(lit, CLOCK_MENU);
        light(lit);
        if (b != null) {
            if (lastPanelDim != 0) {
                lastPanelDim = 0;
                b.night(0);                                                    // its colours are dark already
            }
            String key = (long) (now / 60) + "|" + weather.condition() + "|" + weather.temperature();
            if (!key.equals(lastPanelStatus)) {
                lastPanelStatus = key;
                panelStatus(b, now, "");
            }
            notifyCaption(b);
            b.clockTick(now);
        }
        return clock.tick(now);
    }

    /** The window's brightness (0..1, or -1 for the system's own), passed on when it changes. */
    private void light(float b) {
        if (brightness != null && (lastBrightness == null || Math.abs(lastBrightness - b) > 0.005f)) {
            lastBrightness = b;
            brightness.accept(b);
        }
    }

    private void panelStatus(PanelBridge bridge, double now, String mood) {
        java.util.Calendar cal = Director.calendar(now);
        int hh = cal.get(java.util.Calendar.HOUR_OF_DAY), mm = cal.get(java.util.Calendar.MINUTE);
        String clock = clock24 ? String.format(Locale.US, "%02d:%02d", hh, mm)
                : String.format(Locale.US, "%d:%02d", hh % 12 == 0 ? 12 : hh % 12, mm);
        String wc = weather.condition();
        Double t = weather.temperature();
        String weatherLine = t == null ? (wc == null ? "" : wc)
                : (wc == null ? "" : wc + " · ") + Math.round(t) + "°";
        bridge.status(clock, weatherLine.trim(), mood, director.night != null && director.night.at(now));
    }

    private void tick() {
        if (!running) return;
        int fps = 1;
        if (director != null && clockFace != null) {
            fps = clockTick(clockFace);
        } else if (director != null) {
            double now = now();
            String[] s = snapshot(now);
            pose = director.pose(now, s[0], s[0] != null && Boolean.parseBoolean(s[1]), s[2]);
            if (menuOpen && now - menuTouched > MENU_IDLE_S) openMenu(false, now);   // left open: it goes
            if (alarms.tick(now) && panelBridge != null) panelBridge.alarmsChanged();   // the panel's page goes too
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
                    + weather.mood() + "|" + (director.night != null && director.night.at(now)) + "|" + alarms.key(now);
            boolean capMoving = (caption != null || heard != null) && now < captionUntil + 0.6;
            boolean busy = rig.busy(pose) || capMoving || menuMoving(now) || alarms.busy() || neon.active(now);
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
            fps = rig.fading() || pose.twirl != null || rig.moving() || neon.active(now) ? 30 : busy ? 20 : pose.fps;
            float b = pose.asleep ? 0.01f : pose.dim > 0.01f ? Math.max(0.02f, 0.5f * (1 - 0.7f * pose.dim)) : -1f;
            if (alarms.ringing()) b = -1f;                                     // a ringing alarm: full brightness
            else if (alarms.open) b = Math.max(b < 0 ? 1f : b, 0.25f);
            else if (alarms.counting() && b >= 0) b = Math.max(b, 0.2f);       // a timer's countdown stays readable
            if (alarms.counting()) fps = Math.max(fps, 4);                     // every second of it
            if (Avatar.isClip(pose.frame)) fps = Math.max(fps, 48);            // a clip's 24 frames a second, on time
            light(b);
            PanelBridge bridge = panelBridge;
            if (bridge != null) {
                float dim = waistUp || bar > 0 ? pose.dim : 0f;
                if (Math.abs(dim - lastPanelDim) > 0.005f) {
                    lastPanelDim = dim;
                    bridge.night(dim);
                }
                if (waistUp) {
                    if (!rk.equals(lastPanelStatus)) {
                        lastPanelStatus = rk;
                        panelStatus(bridge, now, pose.mood);
                    }
                    notifyCaption(bridge);
                }
            }
        } else {
            invalidate();
        }
        // a clip: with the screen, so its frames last evenly; else by the clock
        if (fps >= 48) Choreographer.getInstance().postFrameCallback(onFrame);
        else h.postDelayed(tick, 1000 / Math.max(1, fps));
    }

    private long frameAt;

    /** The screen is about to draw: look (at most some 60 times a second, on a screen that draws 120). */
    private void frameDue(long nanos) {
        if (running && nanos - frameAt < 14_000_000L) {
            Choreographer.getInstance().postFrameCallback(onFrame);
            return;
        }
        frameAt = nanos;
        tick();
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
        if (waistUp) {
            paintWaistUp(c, w, hgt, now);
            return;
        }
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
        if (bar == 0) {
            drawMusic(c, now, w, hgt);
            drawEmotes(c, now, w, hgt);
        }
        WindowInsets wi = getRootWindowInsets();
        int bottom = wi == null ? 0 : wi.getInsets(WindowInsets.Type.systemBars()).bottom;
        alarms.draw(c, now, w, hgt, bottom, bar, pose.dim > 0.3f);
        neon.draw(c, now, w, hgt, cornerRadius());
    }

    /** Landscape left pane: the same art and effects, viewed through a waist-up camera. */
    private void paintWaistUp(Canvas c, int w, int h, double now) {
        float cw = Rig.W, ch = WAIST_BOTTOM;
        float s = Math.min(w / cw, h / ch);
        float x0 = (w - cw * s) / 2f, y0 = (h - ch * s) / 2f;
        c.save();
        c.translate(x0, y0);
        c.scale(s, s);
        logical.set(-x0 / s, -y0 / s, (w - x0) / s, (h - y0) / s);
        rig.draw(c, pose, now, logical);
        c.restore();
        // The right panel is dimmed by HomeActivity's window-level night overlay; this is her listening edge.
        neon.draw(c, now, w, h, cornerRadius());
    }

    /** The display's rounded corners (px), for the neon border. */
    private int cornerRadius() {
        return cornerRadius(this);
    }

    private static int cornerRadius(View v) {
        WindowInsets wi = v.getRootWindowInsets();
        android.view.RoundedCorner rc = wi == null ? null : wi.getRoundedCorner(android.view.RoundedCorner.POSITION_TOP_LEFT);
        return rc == null ? 0 : rc.getRadius();
    }

    // ------------------------------------------------------------------ the emote button
    /** The scenes the menu offers: scenes.EMOTES whose pictures (and outfit) the phone has. */
    private java.util.List<String[]> emotes() {
        if (emotes == null) {
            emotes = new java.util.ArrayList<>();
            for (String[] e : avatar.emotes) {
                Avatar.Scene sc = avatar.byName.get(e[0]);
                if (director.mine(sc) && rig.hasOutfit(sc.outfit)) emotes.add(e);
            }
        }
        return emotes;
    }

    /** The button shows unless she's asleep, in a conversation, or there's nothing to choose. */
    private boolean emoteButton(double now) {
        if (pose == null || pose.asleep || emotes().isEmpty() && !twoLooks()) return false;
        return !talking(now);
    }

    private boolean talking(double now) {
        String st = snapshot(now)[0];
        return st != null && (st.equals("listening") || st.equals("processing") || st.equals("responding"));
    }

    // ------------------------------------------------------------------ the music button (0.8.37)
    /** Shows as the emote button does: not while she's asleep or in a conversation. */
    private void drawMusic(Canvas c, double now, int w, int hgt) {
        if (musicHook == null || pose == null || pose.asleep || talking(now)) {
            uiMusic.setEmpty();
            return;
        }
        WindowInsets wi = getRootWindowInsets();
        int bottom = wi == null ? 0 : wi.getInsets(WindowInsets.Type.systemBars()).bottom;
        float r = w * 0.068f, cx = w - w * 0.105f - r * 2 - w * 0.05f, cy = hgt - bottom - w * 0.105f;
        uiMusic.set(cx - r * 1.3f, cy - r * 1.3f, cx + r * 1.3f, cy + r * 1.3f);
        int night = pose.dim > 0.3f ? 150 : 255;
        uiFill.setColor(0xFFFFF4FA);
        uiFill.setAlpha(night * 4 / 5);
        uiFill.setShadowLayer(w * 0.012f, 0, w * 0.004f, 0x55000000);
        c.drawCircle(cx, cy, r, uiFill);
        uiRing.setStyle(Paint.Style.STROKE);
        uiRing.setStrokeWidth(w * 0.005f);
        uiRing.setColor(0xFFE8B4D0);
        uiRing.setAlpha(night);
        c.drawCircle(cx, cy, r, uiRing);
        uiText.setTextAlign(Paint.Align.CENTER);
        uiText.setTextSize(r * 0.95f);
        uiText.setColor(0xFF3A3150);
        uiText.setAlpha(night);
        Paint.FontMetrics fm = uiText.getFontMetrics();
        c.drawText("\uD83C\uDFB5", cx, cy - (fm.ascent + fm.descent) / 2, uiText);       // 🎵
    }

    /** Her face comes back over Music Assistant (a conversation, a ringing alarm). */
    private static void closeMusic(String why) {
        java.util.function.Function<String, String> m = musicHook;
        if (m != null && m.apply("status").contains("\"open\":true")) {
            Log.i(Rig.TAG, "music closed: " + why);
            m.apply("close");
        }
    }

    private static final String LOOK_ITEM = "@look";         // among the menu's scenes: her other look

    public String lookLabel() {
        return goth() ? "Colorful look" : "Gothic look";
    }

    private void openMenu(boolean open, double now) {
        if (open != menuOpen) menuAt = now;
        menuOpen = open;
        menuTouched = now;
        lastKey = null;
        invalidate();
    }

    private boolean menuMoving(double now) {
        return now - menuAt < MENU_FADE_S + 0.05;
    }

    private void drawEmotes(Canvas c, double now, int w, int hgt) {
        uiItems.clear();
        uiNames.clear();
        if (!emoteButton(now)) {
            if (menuOpen) menuOpen = false;
            uiBtn.setEmpty();
            return;
        }
        WindowInsets wi = getRootWindowInsets();
        int bottom = wi == null ? 0 : wi.getInsets(WindowInsets.Type.systemBars()).bottom;
        float r = w * 0.068f, cx = w - w * 0.105f, cy = hgt - bottom - w * 0.105f;
        uiBtn.set(cx - r * 1.3f, cy - r * 1.3f, cx + r * 1.3f, cy + r * 1.3f);    // a little bigger to touch
        int night = pose.dim > 0.3f ? 150 : 255;
        uiFill.setColor(0xFFFFF4FA);
        uiFill.setAlpha(menuOpen ? night : night * 4 / 5);
        uiFill.setShadowLayer(w * 0.012f, 0, w * 0.004f, 0x55000000);
        c.drawCircle(cx, cy, r, uiFill);
        uiRing.setStyle(Paint.Style.STROKE);
        uiRing.setStrokeWidth(w * 0.005f);
        uiRing.setColor(director.emote != null || menuOpen ? 0xFFE07AB0 : 0xFFE8B4D0);
        uiRing.setAlpha(night);
        c.drawCircle(cx, cy, r, uiRing);
        uiText.setTextAlign(Paint.Align.CENTER);
        uiText.setTextSize(r * 0.95f);
        uiText.setColor(0xFF3A3150);
        uiText.setAlpha(night);
        String icon = menuOpen ? "\u2715" : "\uD83D\uDC83";                    // ✕ or 💃
        Paint.FontMetrics fm = uiText.getFontMetrics();
        c.drawText(icon, cx, cy - (fm.ascent + fm.descent) / 2, uiText);

        double k = Math.min(1, (now - menuAt) / MENU_FADE_S);
        double a = menuOpen ? k : 1 - k;
        if (a <= 0) return;
        java.util.List<String[]> items = new java.util.ArrayList<>(emotes());
        if (twoLooks()) items.add(new String[]{LOOK_ITEM, lookLabel()});
        if (director.emote != null) items.add(0, new String[]{"", "Stop"});
        float ph = w * 0.105f, gap = w * 0.022f, pw = w * 0.5f, right = cx + r, y = cy - r - gap * 1.5f;
        float lift = (float) ((1 - a) * w * 0.04f);
        uiText.setTextAlign(Paint.Align.LEFT);
        uiText.setTextSize(w * 0.046f);
        fm = uiText.getFontMetrics();
        for (int i = items.size() - 1; i >= 0; i--) {
            String[] e = items.get(i);
            RectF box = new RectF(right - pw, y - ph + lift, right, y + lift);
            boolean on = e[0].equals(director.emote);
            uiFill.setColor(on ? 0xFFF7C6DE : e[0].isEmpty() ? 0xFFEDE6F2 : 0xFFFFF4FA);
            uiFill.setAlpha((int) (night * 0.94 * a));
            c.drawRoundRect(box, ph / 2, ph / 2, uiFill);
            uiText.setAlpha((int) (night * a));
            String label = (on ? "\u266A  " : e[0].isEmpty() ? "\u25A0  " : "") + e[1];       // ♪ playing, ■ stop
            c.drawText(label, box.left + ph * 0.45f, box.centerY() - (fm.ascent + fm.descent) / 2, uiText);
            if (menuOpen) {
                uiItems.add(0, box);
                uiNames.add(0, e[0]);
            }
            y -= ph + gap;
        }
    }

    /** What a touch at (x, y) is on: the button, a menu item (its index), outside the open menu, or none of it. */
    private int uiAt(float x, float y) {
        if (!uiBtn.isEmpty() && uiBtn.contains(x, y)) return UI_BUTTON;
        if (!uiMusic.isEmpty() && uiMusic.contains(x, y)) return UI_MUSIC;
        for (int i = 0; i < uiItems.size(); i++) if (uiItems.get(i).contains(x, y)) return i;
        return menuOpen ? UI_OUTSIDE : UI_NONE;
    }

    private void uiTapped(int what) {
        double now = now();
        if (what == UI_BUTTON) {
            openMenu(!menuOpen, now);
        } else if (what == UI_MUSIC) {
            if (menuOpen) openMenu(false, now);
            java.util.function.Function<String, String> m = musicHook;
            Log.i(Rig.TAG, "music button: " + (m == null ? "no music here" : m.apply("open")));
        } else if (what >= 0 && what < uiNames.size()) {
            String name = uiNames.get(what);
            if (name.isEmpty()) {
                director.stopEmote(now);
                Log.i(Rig.TAG, "emote stopped");
            } else if (name.equals(LOOK_ITEM)) {
                look(!goth());
            } else {
                Log.i(Rig.TAG, "emote " + name + (director.emote(name, now) ? "" : ": can't"));
            }
            openMenu(false, now);
        } else {
            openMenu(false, now);                       // a tap beside the open menu just closes it
        }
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
                alarmDown = alarms.down(e.getX(), e.getY());
                if (alarmDown) {
                    if (menuOpen) openMenu(false, now());
                    return true;                            // the alarm button, screen or ringing card
                }
                uiDown = uiAt(e.getX(), e.getY());
                if (uiDown != UI_NONE) return true;         // the emote button or its menu: not a tap on her
                Log.i(Rig.TAG, String.format(Locale.US, "touch at %.0f,%.0f (pressure %.2f, size %.2f, tool %d)",
                        e.getX(), e.getY(), e.getPressure(), e.getSize(), e.getToolType(0)));
                downAt = SystemClock.uptimeMillis();
                downX = e.getX();
                downY = e.getY();
                pressHandled = false;
                h.postDelayed(longPress, LONG_PRESS_MS);
                return true;
            case MotionEvent.ACTION_UP:
                if (alarmDown) {
                    alarmDown = false;
                    alarms.up(e.getX(), e.getY(), now());
                    return true;
                }
                if (uiDown != UI_NONE) {
                    int what = uiDown;
                    uiDown = UI_NONE;
                    if (what == UI_OUTSIDE || what == uiAt(e.getX(), e.getY())) uiTapped(what);
                    return true;
                }
                h.removeCallbacks(longPress);
                if (!pressHandled) {
                    pressHandled = true;
                    quickTap();
                }
                return true;
            case MotionEvent.ACTION_CANCEL:
                alarmDown = false;
                uiDown = UI_NONE;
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
        notifyCaption();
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
        notifyCaption();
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
        notifyCaption();
    }

    /** The turn is over: the stage stays a few seconds more, then fades. */
    private void capDone() {
        double now = now();
        if (showing(now)) captionUntil = Math.min(captionUntil, now + 3.0);
        notifyCaption();
    }

    private void notifyCaption() {
        if (clockFace != null) tickNow();
        PanelBridge b = panelBridge;
        if (b != null) notifyCaption(b);
    }

    private void notifyCaption(PanelBridge b) {
        String key = (heard == null ? "" : heard) + "\u0000" + (caption == null ? "" : caption);
        if (key.equals(lastPanelCaption)) return;
        lastPanelCaption = key;
        b.caption(heard, caption);
    }

    /**
     * A test from the admin API (any thread): state=wake|idle|listening|processing|responding|offline,
     * demo=on|off, tap, oops, twirl[=outfit], look[=goth|nyx|other], next, scene=NAME, emote[=NAME|menu|close|stop], alarms=open|close, night=on|off|auto, ambient[=LUX|auto], say=TEXT (hers, alone),
     * heard=TEXT (yours, quieter), says=TEXT (one more of hers), capdone, error[=WHY], lab=on [QUERY]|off|stats|CMD,
     * music=open|close|status|js CODE|result (Music Assistant: HomeActivity)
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

    /** She is the executive officer now: no winks, no hearts. */
    public static void formal(boolean on) {
        Director.formal = on;
    }

    /** As command(), without waiting for it: from the thread that feeds the speaker. In order with command()'s. */
    public static void post(String cmd, String arg) {
        FaceView v = shown.get();
        if (v == null || v.director == null) return;
        v.h.post(() -> {
            try {
                v.run(cmd, arg);
            } catch (RuntimeException e) {
                Log.w(Rig.TAG, cmd + " " + arg, e);
            }
        });
    }

    /**
     * A question with a slow answer, on her face alone (`face turn`): no sound, no brain. {ms, command, argument}.
     * "Okay" at 2.4 s, "one sec" at 5 s, the answer from 8 s with a breath in it.
     */
    private static final Object[][] TURN = {{0, "state", "listening"}, {2000, "state", "processing"},
            {2400, "mouth", "on"}, {2800, "mouth", "off"}, {5000, "state", "responding"}, {5900, "mouth", "off"},
            {6400, "state", "processing"}, {8000, "state", "responding"}, {9600, "mouth", "off"}, {9900, "mouth", "on"},
            {11500, "state", "wake"}};
    private final Object turnKey = new Object();

    private String run(String cmd, String arg) {
        double now = now();
        switch (cmd) {
            case "state":
                demoT0 = null;
                ok = !arg.equals("offline");
                state = ok ? arg : null;
                error = "";
                director.mouth("responding".equals(state) ? "on" : "off", now);
                if ("listening".equals(state)) neon.start(now);
                else neon.stop(now);
                if (clockFace != null) {                          // now: the clock's own tick is a second long
                    if ("listening".equals(state) && panelBridge != null) panelBridge.listening();
                    tickNow();
                }
                if (talking(now)) closeMusic("conversation");      // her face for the conversation
                break;
            case "error":
                error = (arg.isEmpty() ? "test" : arg) + ": " + (long) now;     // a new value: her oops face
                break;
            case "mouth":                           // on, off, done: what can be heard of her (Conductor)
                director.mouth(arg, now);
                break;
            case "cut":                             // the turn was stopped or called off: no happy face after it
                director.cut();                     // first: with the clock showing, the state is drawn at once
                run("state", "wake");
                break;
            case "turn":
                h.removeCallbacksAndMessages(turnKey);
                if (arg.equals("off")) return run("state", "wake");
                for (Object[] s : TURN) {
                    h.postDelayed(() -> run((String) s[1], (String) s[2]), turnKey, (int) s[0]);
                }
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
            case "look": {                          // look goth|nyx|other, or nothing: which she has
                boolean was = goth(), want = arg.isEmpty() ? was : arg.equals("other") ? !was : arg.equals(Director.GOTH);
                boolean there = !want || twoLooks();
                boolean changed = there && want != was && look(want);
                return "{\"look\":\"" + (goth() ? Director.GOTH : "nyx") + "\",\"there\":" + (arg.equals("other") ? twoLooks() : there) + ",\"changed\":" + changed + "}";
            }
            case "night":
                if (director.night == null) return "{\"error\":\"night hours are off\"}";
                director.night.force = arg.equals("on") ? Boolean.TRUE : arg.equals("off") ? Boolean.FALSE : null;
                break;
            case "ambient": {                       // ambient [LUX|auto|on|off]: the light sensor's reading and what it asks for
                Ambient a = ambient;
                if (a == null) return "{\"error\":\"ambient is off (files/face.json)\"}";
                String x = arg.trim();
                if (x.equals("off") || x.equals("on")) {
                    a.enabled = x.equals("on");
                } else if (x.isEmpty() || x.equals("auto")) {
                    a.force = null;
                } else {
                    try {
                        a.force = Float.parseFloat(x);
                    } catch (NumberFormatException e) {
                        return "{\"error\":\"ambient LUX|auto|on|off\"}";
                    }
                }
                if (a.present()) a.sample(Math.max(0f, a.lux()), SystemClock.elapsedRealtime());   // now, not at the next change
                lastKey = null;
                return "{\"ok\":true," + a.describe() + ",\"black\":" + a.black(SystemClock.elapsedRealtime()) + ",\"dim\":"
                        + String.format(Locale.US, "%.2f", director.dimNow()) + "}";
            }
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
            case "alarms":                          // alarms open|close|alarms|timers|stopwatch: the clock screen (a test)
                if (arg.equals("open") || arg.equals("close")) alarms.show(arg.equals("open"), now);
                else alarms.show(arg, now);
                lastKey = null;
                invalidate();
                break;
            case "alarmtap": {                      // alarmtap X Y: a press and release on the clock screen there (a test)
                String[] xy = arg.trim().split("\\s+");
                float x = Float.parseFloat(xy[0]), y = Float.parseFloat(xy[1]);
                if (alarms.down(x, y)) alarms.up(x, y, now);
                lastKey = null;
                invalidate();
                break;
            }
            case "emote": {                         // emote: the menu's list; emote NAME: play it; emote menu|close
                if (arg.equals("menu") || arg.equals("close")) {
                    openMenu(arg.equals("menu"), now);
                    break;
                }
                if (arg.equals("stop")) {
                    director.stopEmote(now);
                    break;
                }
                if (arg.isEmpty()) {
                    StringBuilder b = new StringBuilder("{\"emotes\":[");
                    for (String[] e : emotes()) {
                        if (b.charAt(b.length() - 1) != '[') b.append(',');
                        b.append("[").append(house.owl.nyx.Json.str(e[0])).append(',')
                                .append(house.owl.nyx.Json.str(e[1])).append("]");
                    }
                    return b.append("],\"playing\":").append(house.owl.nyx.Json.str(
                            director.emote == null ? "" : director.emote)).append("}").toString();
                }
                if (!director.emote(arg, now)) return "{\"error\":\"no emote " + arg + " here\"}";
                break;
            }
            case "status":
                break;
            case "lab": {
                java.util.function.Function<String, String> l = labHook;
                return l == null ? "{\"error\":\"no lab\"}" : l.apply(arg);
            }
            case "music": {                         // music open|close|status|js CODE|result (Music Assistant)
                java.util.function.Function<String, String> m = musicHook;
                return m == null ? "{\"error\":\"no music\"}" : m.apply(arg.isEmpty() ? "status" : arg);
            }
            case "layout": {                       // auto|on|off|portrait|landscape|status
                java.util.function.Function<String, String> l = layoutHook;
                return l == null ? "{\"error\":\"no layout hook\"}" : l.apply(arg);
            }
            case "clock": {                         // clock on|off|full|split|status
                java.util.function.Function<String, String> l = clockHook;
                return l == null ? "{\"error\":\"no clock hook\"}" : l.apply(arg);
            }
            case "transcript": {                    // transcript selftest: parser checks on the phone
                if (arg.equals("selftest")) {
                    return "{\"result\":" + house.owl.nyx.Json.str(
                            house.owl.nyx.voice.Transcript.selfTest()) + "}";
                }
                return "{\"error\":\"transcript selftest\"}";
            }
            case "panel": {                         // panel home|menu|emotes|transcript|clock [tab]
                java.util.function.Function<String, String> p = panelHook;
                return p == null ? "{\"error\":\"no panel hook\"}" : p.apply(arg);
            }
            default:
                return "{\"error\":\"cmd = state, error, demo, tap, oops, twirl, look, next, scene, emote, night, ambient, say, heard, says, capdone, alarms, alarmtap, lab, music, layout, clock, panel, transcript or status\"}";
        }
        lastKey = null;
        Director.Pose p = pose;
        Physics ph = rig.physics;
        return String.format(Locale.US, "{\"ok\":true,\"mood\":%s,\"scene\":%s,\"emote\":%s,\"menu\":%b,\"outfit\":%s,\"frame\":%s,"
                        + "\"soft\":{\"chest\":[%.1f,%.1f],\"hair\":[%.1f,%.1f],\"hoop_deg\":%.1f},"
                        + "\"fps\":%d,\"draw_ms\":%d,\"dim\":%.2f}",
                house.owl.nyx.Json.str(p == null ? "" : p.mood), house.owl.nyx.Json.str(p == null || p.scene == null ? "" : p.scene),
                house.owl.nyx.Json.str(director.emote == null ? "" : director.emote), menuOpen,
                house.owl.nyx.Json.str(rig.outfit == null ? "" : rig.outfit), house.owl.nyx.Json.str(p == null || p.frame == null ? "" : p.frame),
                ph.chest.x, ph.chest.y, ph.hair.x, ph.hair.y, Math.toDegrees(ph.theta), fpsNow(), drawMs,
                director.dimNow());
    }

    public void release() {
        pause();
        if (weather != null) weather.finish();
    }
}
