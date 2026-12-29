package house.owl.nyx.personal;

import android.app.Activity;
import android.app.KeyguardManager;
import android.content.ActivityNotFoundException;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.provider.AlarmClock;
import android.view.Gravity;
import android.view.View;
import android.view.Window;
import android.view.WindowInsets;
import android.view.WindowInsetsController;
import android.view.WindowManager;
import android.view.accessibility.AccessibilityManager;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.TextView;

import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.Locale;

import house.owl.nyx.face.Ambient;
import house.owl.nyx.face.AmbientSensor;
import house.owl.nyx.face.BedsideClock;
import house.owl.nyx.face.NightLight;

/**
 * The bedside clock. It is an ordinary full screen that anyone can leave, also over the lock screen, so it shows nothing of yours but
 * the time of the next alarm. It keeps the screen on while the phone has power, and goes when the phone is taken off it: that is you,
 * picking it up. The alarms stay with the phone's own clock; this one only shows them. A tap brings its buttons, and the music and lights
 * of one room (RoomPanel) when Home Assistant is connected.
 */
public final class KioskActivity extends Activity {
    /** A cable that slips, or a charger that starts over, isn't you leaving. */
    private static final long TAKEN_MS = 20_000, UNPOWERED_MS = 10 * 60_000;
    private static final int BUTTONS_MS = 7000, PANEL_MS = 20_000;
    private static KioskActivity me;

    private final Handler main = new Handler(Looper.getMainLooper());
    private final Ambient room = new Ambient();
    private AmbientSensor eyes;
    private FrameLayout all;
    private BedsideClock clock;
    private LinearLayout buttons;
    private RoomPanel panel;
    private long next, due;
    private int level = -1;
    private boolean started;

    static boolean showing() {
        return me != null && me.started;
    }

    static void close() {
        if (me != null) me.finish();
    }

    /** For the connected computer. */
    static String state() {
        KioskActivity k = me;
        return k == null ? "off" : (k.started ? "showing" : "behind") + ", level " + k.level + ", light " + k.room.lux() + ", brightness " + k.getWindow().getAttributes().screenBrightness
                + ", buttons " + (k.buttons.getVisibility() == View.VISIBLE) + ", keeps on " + ((k.getWindow().getAttributes().flags & WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON) != 0) + ", " + k.panel.told() + ", " + k.clock.getContentDescription();
    }

    /** A made-up room for the emulator, which has no dark; null for the real one. */
    static void pretend(Float lux) {
        if (me == null || !android.os.Build.HARDWARE.equals("ranchu")) return;
        NightLight.pretend(me.room, lux);
        me.room.sample(lux == null ? 100 : lux, SystemClock.elapsedRealtime());
        me.draw();
    }

    @Override
    protected void onCreate(Bundle b) {
        requestWindowFeature(Window.FEATURE_NO_TITLE);
        super.onCreate(b);
        if (me != null && me != this) me.finish();
        me = this;
        overrideActivityTransition(OVERRIDE_TRANSITION_OPEN, android.R.anim.fade_in, android.R.anim.fade_out);
        overrideActivityTransition(OVERRIDE_TRANSITION_CLOSE, android.R.anim.fade_in, android.R.anim.fade_out);
        eyes = new AmbientSensor(this, room);
        all = new FrameLayout(this);
        all.setBackgroundColor(0xFF000000);
        clock = new BedsideClock(this);
        clock.setOnClickListener(v -> buttons(buttons.getVisibility() != View.VISIBLE));
        clock.setSoundEffectsEnabled(false);
        all.addView(clock, new FrameLayout.LayoutParams(-1, -1));
        buttons = new LinearLayout(this);
        buttons.setGravity(Gravity.CENTER);
        buttons.setPadding(dp(8), 0, dp(8), dp(28));
        buttons.setVisibility(View.GONE);
        button(R.drawable.ui_alarm, "Alarms", this::alarms);
        button(R.drawable.ui_mic, "Ask Nyx", this::ask);
        button(R.drawable.ui_close, "Close", this::finish);
        all.addView(buttons, new FrameLayout.LayoutParams(-1, -2, Gravity.BOTTOM));
        panel = new RoomPanel(this, new RoomPanel.Around() {
            @Override
            public void unlock() {
                unlocked(() -> main.postDelayed(() -> buttons(true), 300));
            }

            @Override
            public void settings() {
                startActivity(HouseActivity.page(KioskActivity.this, null));
            }
        });
        all.addView(panel, new FrameLayout.LayoutParams(-1, -2, Gravity.BOTTOM));
        all.addOnLayoutChangeListener((v, l, t, r, u, l0, t0, r0, u0) -> {
            if (r - l != r0 - l0 || u - t != u0 - t0) main.post(this::arrange);
        });
        setContentView(all);
        Window w = getWindow();
        WindowManager.LayoutParams p = w.getAttributes();
        p.layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_ALWAYS;
        w.setAttributes(p);
        w.setDecorFitsSystemWindows(false);
        WindowInsetsController bars = w.getInsetsController();
        if (bars != null) {
            bars.setSystemBarsBehavior(WindowInsetsController.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE);
            bars.hide(WindowInsets.Type.systemBars());
        }
        IntentFilter f = new IntentFilter(Intent.ACTION_TIME_TICK);
        for (String s : new String[]{Intent.ACTION_TIME_CHANGED, Intent.ACTION_TIMEZONE_CHANGED, Intent.ACTION_POWER_CONNECTED, Intent.ACTION_POWER_DISCONNECTED, android.app.AlarmManager.ACTION_NEXT_ALARM_CLOCK_CHANGED}) f.addAction(s);
        registerReceiver(changes, f, RECEIVER_EXPORTED);
        look();
        power(WakeService.plugged(this), UNPOWERED_MS);
        draw();
        if (!Comfort.still(this)) {
            all.setAlpha(0);
            all.animate().alpha(1).setDuration(400);
        }
        Journal.put(this, "kiosk mode", "charging", WakeService.plugged(this));
    }

    private int dp(float v) {
        return Skin.dp(this, v);
    }

    private void button(int icon, String s, Runnable r) {
        LinearLayout x = new LinearLayout(this);
        x.setGravity(Gravity.CENTER);
        x.setMinimumHeight(dp(60));
        x.setPadding(dp(8), dp(6), dp(8), dp(6));
        x.setBackground(new android.graphics.drawable.RippleDrawable(android.content.res.ColorStateList.valueOf(0x33FFC6DE), Skin.box(this, 0xFF17121A, 0xFF4A3542, 30), null));
        android.widget.ImageView i = new android.widget.ImageView(this);
        i.setImageResource(icon);
        i.setColorFilter(BedsideClock.DIGITS[0]);
        x.addView(i, new LinearLayout.LayoutParams(dp(20), dp(20)));
        TextView t = new TextView(this);
        t.setText(s);
        t.setTextSize(15);
        t.setMaxLines(1);
        t.setTextColor(BedsideClock.DIGITS[0]);
        t.setPadding(dp(8), 0, 0, 0);
        x.addView(t);
        Skin.button(x, s, r);
        LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(0, -2, 1);
        p.setMargins(dp(5), 0, dp(5), 0);
        buttons.addView(x, p);
    }

    /** Upright, the panel stands on the buttons, under the time; on its side it is at the right, with the time and the buttons beside it. */
    private void arrange() {
        int w = all.getWidth(), h = all.getHeight();
        boolean open = panel.open(), up = h > w;
        panel.flat(!up);
        android.graphics.Insets in = all.getRootWindowInsets() == null ? android.graphics.Insets.NONE : all.getRootWindowInsets().getInsetsIgnoringVisibility(WindowInsets.Type.displayCutout());
        int side = open && !up ? Math.min(dp(400), w / 2) + in.right + dp(14) : 0;
        FrameLayout.LayoutParams b = new FrameLayout.LayoutParams(-1, -2, Gravity.BOTTOM), p;
        b.rightMargin = side;
        b.leftMargin = open && !up ? in.left : 0;
        buttons.setLayoutParams(b);
        if (up) {
            p = new FrameLayout.LayoutParams(-1, -2, Gravity.BOTTOM);
            p.setMargins(dp(12), Math.round(h * .24f), dp(12), Math.max(buttons.getHeight(), dp(88)) + dp(12));
        } else {
            p = new FrameLayout.LayoutParams(side - in.right - dp(14), -2, Gravity.END | Gravity.CENTER_VERTICAL);
            p.setMargins(0, dp(8), in.right + dp(14), dp(8));
        }
        panel.setLayoutParams(p);
        clock.beside(open, side);
    }

    // ------------------------------------------------------------------ what it shows

    /** The one that is ringing is no longer the next, but that it was due is what the brightness goes by. */
    private void look() {
        if (next > 0 && System.currentTimeMillis() >= next - 2000) due = next;
        next = Kiosk.alarm(this);
    }

    private void draw() {
        LocalDateTime now = LocalDateTime.now();
        long at = System.currentTimeMillis();
        boolean h24 = android.text.format.DateFormat.is24HourFormat(this), open = buttons.getVisibility() == View.VISIBLE;
        if (next > 0 && at >= next) due = next;
        long up = SystemClock.elapsedRealtime();
        boolean black = room.black(up) || room.dark();
        level = NightLight.level(at, now.getHour() * 60 + now.getMinute(), Kiosk.from(this), Kiosk.to(this), due, eyes.present(), black);
        String time = now.format(DateTimeFormatter.ofPattern(h24 ? "HH:mm" : "h:mm", Locale.US)), half = h24 ? "" : now.getHour() < 12 ? "AM" : "PM";
        String date = now.format(DateTimeFormatter.ofPattern("EEE, MMM d", Locale.US)), alarm = due > 0 && at >= due && at - due < 60_000 ? "Alarm now" : Kiosk.alarm(next > at ? next : 0, now, h24);
        clock.show(at / 60_000, time, half, date, alarm, level, open, Comfort.still(this));
        String says = (time + " " + half).strip() + ". " + date + ". " + alarm + ". Tap for buttons.";
        if (!says.contentEquals(clock.getContentDescription() == null ? "" : clock.getContentDescription())) clock.setContentDescription(says);
        float lit = NightLight.brightness(level, open);
        WindowManager.LayoutParams p = getWindow().getAttributes();
        if (p.screenBrightness != lit) {
            p.screenBrightness = lit;
            getWindow().setAttributes(p);
        }
    }

    private final Runnable tick = this::tick;

    private void tick() {
        main.removeCallbacks(tick);
        if (!started) return;
        draw();
        clock.blink(SystemClock.elapsedRealtime());
        main.postDelayed(tick, 1000);
    }

    private final Runnable hide = () -> buttons(false);

    private void buttons(boolean show) {
        main.removeCallbacks(hide);
        buttons.setVisibility(show ? View.VISIBLE : View.GONE);
        if (show) panel.show();
        else panel.hide();
        arrange();
        if (show) {
            boolean still = Comfort.still(this);
            buttons.setAlpha(still ? 1 : 0);
            if (!still) buttons.animate().alpha(1).setDuration(250);
            later();
        }
        draw();
    }

    /** They go by themselves; longer for those who need longer, by the phone's own setting. */
    private void later() {
        main.removeCallbacks(hide);
        main.postDelayed(hide, getSystemService(AccessibilityManager.class).getRecommendedTimeoutMillis(panel.open() ? PANEL_MS : BUTTONS_MS, AccessibilityManager.FLAG_CONTENT_CONTROLS | AccessibilityManager.FLAG_CONTENT_ICONS | AccessibilityManager.FLAG_CONTENT_TEXT));
    }

    @Override
    public boolean dispatchTouchEvent(android.view.MotionEvent e) {
        boolean out = super.dispatchTouchEvent(e);
        if (buttons.getVisibility() == View.VISIBLE) later();
        return out;
    }

    // ------------------------------------------------------------------ the power

    private final BroadcastReceiver changes = new BroadcastReceiver() {
        @Override
        public void onReceive(Context c, Intent i) {
            String s = String.valueOf(i.getAction());
            if (s.equals(Intent.ACTION_POWER_CONNECTED)) power(true, 0);
            else if (s.equals(Intent.ACTION_POWER_DISCONNECTED)) power(false, TAKEN_MS);
            else if (!s.equals(Intent.ACTION_TIME_TICK)) look();
            if (started) draw();
        }
    };
    private final Runnable taken = () -> {
        if (!WakeService.plugged(this)) finish();
    };

    private void power(boolean on, long then) {
        main.removeCallbacks(taken);
        if (on) getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        else {
            if (then == UNPOWERED_MS) getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
            main.postDelayed(taken, then);
        }
    }

    // ------------------------------------------------------------------ the buttons

    private void alarms() {
        unlocked(() -> {
            try {
                startActivity(new Intent(AlarmClock.ACTION_SHOW_ALARMS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
            } catch (ActivityNotFoundException e) {
                android.widget.Toast.makeText(this, "I can't find a clock app.", android.widget.Toast.LENGTH_SHORT).show();
            }
        });
    }

    /** Now, or once you have unlocked the phone. */
    private void unlocked(Runnable go) {
        KeyguardManager k = getSystemService(KeyguardManager.class);
        if (!k.isKeyguardLocked()) go.run();
        else k.requestDismissKeyguard(this, new KeyguardManager.KeyguardDismissCallback() {
            @Override
            public void onDismissSucceeded() {
                go.run();
            }
        });
    }

    private void ask() {
        buttons(false);
        if (getSystemService(KeyguardManager.class).isKeyguardLocked()) startActivity(new Intent(this, LockActivity.class));
        else if (!Assistant.listen()) startActivity(new Intent(this, HomeActivity.class).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
    }

    // ------------------------------------------------------------------ coming and going

    @Override
    protected void onStart() {
        super.onStart();
        started = true;
        eyes.start();
        look();
        tick();
    }

    @Override
    protected void onStop() {
        started = false;
        eyes.stop();
        main.removeCallbacks(tick);
        buttons(false);
        super.onStop();
    }

    @Override
    protected void onDestroy() {
        main.removeCallbacksAndMessages(null);
        unregisterReceiver(changes);
        if (me == this) me = null;
        super.onDestroy();
    }
}
