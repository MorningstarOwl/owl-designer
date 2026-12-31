package house.owl.nyx.personal;

import android.app.Activity;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.view.Gravity;
import android.view.HapticFeedbackConstants;
import android.view.MotionEvent;
import android.view.View;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

import org.json.JSONObject;

import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.List;
import java.util.Locale;
import java.util.Map;

import house.owl.nyx.Site;
import house.owl.nyx.brain.HouseGate;
import house.owl.nyx.brain.HouseGate.Thing;
import house.owl.nyx.brain.Timers;

/**
 * The kiosk's home screen in front of Nyx's scene: a small bar with the next alarm, the music and the lights, and an owl for everything
 * else. On its side she stands at the left, with a big clock and the same bar at the right. Holding the owl is the way out.
 */
final class KioskFront implements Site.Front {
    private static final int HOLD_MS = 2000, IDLE_MS = 45_000, INK = 0xFFFFFFFF, SOFT = 0xFFCFC4E0, TILE = 0xD9352A52, EDGE = 0xFF57496F, CARD = 0xFC24193A;
    private static final int BAR = 96, GAP = 14;

    private final Activity a;
    private final Site.Home home;
    private final Handler main = new Handler(Looper.getMainLooper());
    private final FrameLayout all;
    private final LinearLayout bar, side;
    private final ImageView owl;
    private final TextView time, date, rest;
    private final TextView[] top = new TextView[3], under = new TextView[3];
    private final FrameLayout cover;
    private final RoomPanel panel;
    private final ScrollView menu;
    private boolean landscape, clock, shown;
    private long touched;
    private House.Watch watch;
    private List<Thing> about = List.of();
    private Map<String, JSONObject> known = Map.of();
    private boolean live, trouble;

    KioskFront(Activity a, Site.Home home) {
        this.a = a;
        this.home = home;
        all = new FrameLayout(a);
        side = new LinearLayout(a);
        side.setOrientation(LinearLayout.VERTICAL);
        side.setGravity(Gravity.CENTER);
        time = text("", 96, INK, true);
        time.setTypeface(new Typeface.Builder(a.getAssets(), "fonts/Fredoka.ttf").setFontVariationSettings("'wght' 600").setWeight(600).setFallback("sans-serif-medium").build());
        time.setIncludeFontPadding(false);
        date = text("", 22, SOFT, false);
        side.addView(time, new LinearLayout.LayoutParams(-2, -2));
        side.addView(date, new LinearLayout.LayoutParams(-2, -2));
        all.addView(side);
        bar = new LinearLayout(a);
        tile(0, R.drawable.ui_alarm, () -> {
            clear();
            home.alarms(timer() == null ? "alarms" : "timers");
        });
        tile(1, R.drawable.ui_music, () -> room(true));
        tile(2, R.drawable.ui_light, () -> room(true));
        all.addView(bar);
        owl = new ImageView(a);
        owl.setImageResource(R.drawable.ic_nyx_owl);
        int p = dp(7);
        owl.setPadding(p, p, p, p);
        owl.setBackground(Skin.box(a, TILE, EDGE, 26));
        Skin.button(owl, "Menu. Hold for two seconds to leave kiosk mode.", this::menu);
        hold(owl);
        all.addView(owl);
        rest = text("", 16, INK, true);
        rest.setGravity(Gravity.CENTER);
        rest.setPadding(dp(18), dp(12), dp(18), dp(12));
        rest.setBackground(Skin.box(a, CARD, EDGE, 24));
        Skin.button(rest, "Back to kiosk mode", () -> Stay.resume(a));
        FrameLayout.LayoutParams rp = new FrameLayout.LayoutParams(-2, -2, Gravity.CENTER);
        all.addView(rest, rp);
        cover = new FrameLayout(a) {
            @Override
            public boolean dispatchTouchEvent(MotionEvent e) {
                touched = SystemClock.uptimeMillis();
                return super.dispatchTouchEvent(e);
            }
        };
        cover.setBackgroundColor(0x99140F20);
        cover.setClickable(true);
        cover.setOnClickListener(v -> clear());
        cover.setVisibility(View.GONE);
        panel = new RoomPanel(a, new RoomPanel.Around() {
            @Override
            public void unlock() {
            }

            @Override
            public void settings() {
                a.startActivity(HouseActivity.page(a, null));
            }
        });
        panel.setBackground(Skin.box(a, CARD, EDGE, 24));
        panel.setClipToOutline(true);
        cover.addView(panel);
        menu = new ScrollView(a);
        menu.setBackground(Skin.box(a, CARD, EDGE, 24));
        menu.setClipToOutline(true);
        menu.setVisibility(View.GONE);
        cover.addView(menu);
        all.addView(cover, new FrameLayout.LayoutParams(-1, -1));
        arrange(false, false);
    }

    private int dp(float v) {
        return Skin.dp(a, v);
    }

    private TextView text(String s, float size, int colour, boolean bold) {
        TextView t = new TextView(a);
        t.setText(s);
        t.setTextSize(size);
        t.setTextColor(colour);
        if (bold) t.setTypeface(Typeface.create("sans-serif-medium", Typeface.BOLD));
        return t;
    }

    private void tile(int n, int icon, Runnable r) {
        LinearLayout x = new LinearLayout(a);
        x.setOrientation(LinearLayout.VERTICAL);
        x.setGravity(Gravity.CENTER);
        x.setPadding(dp(6), dp(8), dp(6), dp(8));
        GradientDrawable g = Skin.box(a, TILE, EDGE, 18);
        x.setBackground(new android.graphics.drawable.RippleDrawable(android.content.res.ColorStateList.valueOf(0x33FFC6DE), g, g));
        ImageView i = new ImageView(a);
        i.setImageResource(icon);
        i.setColorFilter(INK);
        x.addView(i, new LinearLayout.LayoutParams(dp(22), dp(22)));
        top[n] = text("", 15.5f, INK, true);
        under[n] = text("", 13.5f, SOFT, false);
        for (TextView t : new TextView[]{top[n], under[n]}) {
            t.setSingleLine();
            t.setEllipsize(android.text.TextUtils.TruncateAt.END);
            t.setGravity(Gravity.CENTER);
            x.addView(t, new LinearLayout.LayoutParams(-1, -2));
        }
        ((LinearLayout.LayoutParams) top[n].getLayoutParams()).topMargin = dp(3);
        Skin.button(x, "", r);
        LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(0, -1, 1);
        p.setMargins(dp(4), 0, dp(4), 0);
        bar.addView(x, p);
    }

    private void hold(View v) {
        Runnable out = () -> {
            v.performHapticFeedback(HapticFeedbackConstants.LONG_PRESS);
            clear();
            Stay.leave(a);
        };
        boolean[] held = {false};
        v.setOnTouchListener((w, e) -> {
            switch (e.getActionMasked()) {
                case MotionEvent.ACTION_DOWN -> {
                    held[0] = false;
                    w.setPressed(true);
                    w.animate().scaleX(1.25f).scaleY(1.25f).setDuration(HOLD_MS);
                    main.postDelayed(out, HOLD_MS);
                    held[0] = true;
                }
                case MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                    w.setPressed(false);
                    main.removeCallbacks(out);
                    w.animate().scaleX(1).scaleY(1).setDuration(120);
                    if (e.getActionMasked() == MotionEvent.ACTION_UP && held[0] && e.getEventTime() - e.getDownTime() < HOLD_MS / 2) w.performClick();
                    held[0] = false;
                }
                default -> {
                }
            }
            return true;
        });
    }

    // ------------------------------------------------------------------ what Site.Front is

    @Override
    public View view() {
        return all;
    }

    @Override
    public int height() {
        return dp(BAR + 2 * GAP);
    }

    @Override
    public void arrange(boolean landscape, boolean clock) {
        this.landscape = landscape;
        this.clock = clock;
        clear();
        int w = a.getResources().getDisplayMetrics().widthPixels, h = a.getResources().getDisplayMetrics().heightPixels;
        if (landscape && w < h || !landscape && w > h) {           // it is being turned
            int x = w;
            w = h;
            h = x;
        }
        for (View v : new View[]{bar, owl}) v.setVisibility(clock ? View.GONE : View.VISIBLE);
        side.setVisibility(landscape && !clock ? View.VISIBLE : View.GONE);
        FrameLayout.LayoutParams b, o, r;
        if (landscape) {
            b = new FrameLayout.LayoutParams(w / 2 - dp(2 * GAP), dp(BAR), Gravity.END | Gravity.BOTTOM);
            b.setMargins(0, 0, dp(GAP), dp(GAP + 4));
            o = new FrameLayout.LayoutParams(dp(52), dp(52), Gravity.END | Gravity.TOP);
            o.setMargins(0, dp(GAP), dp(GAP + 4), 0);
            r = new FrameLayout.LayoutParams(w / 2, h - dp(BAR + GAP), Gravity.END | Gravity.TOP);
            time.setTextSize(android.util.TypedValue.COMPLEX_UNIT_PX, Math.min(h * .33f, w * .15f));
        } else {
            b = new FrameLayout.LayoutParams(-1, dp(BAR), Gravity.BOTTOM);
            b.setMargins(dp(8), 0, dp(8), dp(GAP));
            o = new FrameLayout.LayoutParams(dp(52), dp(52), Gravity.END | Gravity.BOTTOM);
            o.setMargins(0, 0, dp(GAP), dp(BAR + 2 * GAP));
            r = new FrameLayout.LayoutParams(0, 0);
        }
        bar.setLayoutParams(b);
        owl.setLayoutParams(o);
        side.setLayoutParams(r);
        for (View v : new View[]{panel, menu}) {
            FrameLayout.LayoutParams p = landscape ? new FrameLayout.LayoutParams(Math.min(dp(420), w / 2 - dp(GAP)), -2, Gravity.END | Gravity.CENTER_VERTICAL) : new FrameLayout.LayoutParams(-1, -2, Gravity.BOTTOM);
            if (landscape) p.setMargins(0, dp(8), dp(GAP), dp(8));
            else p.setMargins(dp(12), Math.round(h * .2f), dp(12), dp(GAP));
            v.setLayoutParams(p);
        }
        panel.flat(landscape);
        draw();
    }

    @Override
    public void night(float dim) {
        float v = 1 - .8f * Math.max(0, Math.min(1, dim));
        bar.setAlpha(v);
        owl.setAlpha(v);
        cover.setAlpha(Math.max(.45f, v));
    }

    @Override
    public boolean room(boolean open) {
        if (!open) {
            clear();
            return true;
        }
        if (!RoomPanel.useful(a)) {
            a.startActivity(HouseActivity.page(a, null));
            return true;
        }
        menu.setVisibility(View.GONE);
        up();
        panel.show();
        return true;
    }

    @Override
    public void clear() {
        main.removeCallbacks(idle);
        if (panel.open()) panel.hide();
        menu.setVisibility(View.GONE);
        menu.removeAllViews();
        cover.setVisibility(View.GONE);
    }

    @Override
    public boolean busy() {
        return cover.getVisibility() == View.VISIBLE;
    }

    @Override
    public void resume() {
        shown = true;
        String r = RoomPanel.place(a);
        if (r != null && !r.isEmpty() && !r.equals(Stay.prefs(a).getString("room", null))) {
            Stay.prefs(a).edit().putString("room", r).apply();
            Stay.room(a, r);
        }
        listen();
        main.removeCallbacks(tick);
        tick.run();
    }

    @Override
    public void pause() {
        shown = false;
        clear();
        main.removeCallbacks(tick);
        if (watch != null) watch.close();
        watch = null;
    }

    // ------------------------------------------------------------------ the bar

    private void listen() {
        if (watch != null) watch.close();
        watch = null;
        about = RoomPanel.about(a);
        known = Map.of();
        live = trouble = false;
        if (about.isEmpty()) return;
        watch = new House.Watch(a, about, now -> {
            known = now;
            live = true;
            trouble = false;
            draw();
        }, bad -> {
            live = false;
            trouble = true;
            draw();
        });
    }

    private final Runnable tick = this::tick;

    private void tick() {
        if (!shown) return;
        if (!about.equals(RoomPanel.about(a))) listen();
        draw();
        main.postDelayed(tick, 1000 - System.currentTimeMillis() % 1000);
    }

    private Timers.Item timer() {
        List<Timers.Item> t = Timers.get(a).list("timer");
        return t.isEmpty() ? null : t.get(0);
    }

    private void draw() {
        long now = System.currentTimeMillis();
        boolean h24 = android.text.format.DateFormat.is24HourFormat(a);
        LocalDateTime is = LocalDateTime.now();
        set(time, is.format(DateTimeFormatter.ofPattern(h24 ? "H:mm" : "h:mm", Locale.US)));
        set(date, is.format(DateTimeFormatter.ofPattern("EEE, MMM d", Locale.US)));
        long until = Stay.breakUntil(a);
        rest.setVisibility(until > now ? View.VISIBLE : View.GONE);
        if (until > now) set(rest, "On a break until " + Kiosk.clock(at(until).toLocalTime(), h24) + "\nTap to come back now");
        Timers.Item t = timer();
        List<Timers.Item> alarms = Timers.get(a).list("alarm");
        if (t != null) {
            long s = (t.leftMs(now) + 999) / 1000;
            tell(0, s >= 3600 ? String.format(Locale.US, "%d:%02d:%02d", s / 3600, s / 60 % 60, s % 60) : String.format(Locale.US, "%d:%02d", s / 60, s % 60), t.paused ? "Timer, paused" : "Timer");
        } else if (alarms.isEmpty()) tell(0, "Alarm", "None set");
        else {
            LocalDateTime x = at(alarms.get(0).at);
            LocalDate d = x.toLocalDate(), today = is.toLocalDate();
            tell(0, Kiosk.clock(x.toLocalTime(), h24), alarms.get(0).snooze ? "Snoozing" : d.equals(today) ? "Today" : d.equals(today.plusDays(1)) ? "Tomorrow" : x.format(DateTimeFormatter.ofPattern(d.isBefore(today.plusDays(7)) ? "EEEE" : "MMM d", Locale.US)));
        }
        Thing speaker = about.isEmpty() || !about.get(0).kind().equals(HouseGate.MEDIA) ? null : about.get(0);
        if (!House.ready(a) || about.isEmpty()) {
            tell(1, "Music", "Not set up");
            tell(2, "Lights", "Not set up");
            return;
        }
        String wait = trouble ? "Can't reach it" : live ? "" : "…";
        if (speaker == null) tell(1, "Music", "No speaker");
        else if (!live) tell(1, "Music", wait);
        else {
            JSONObject o = known.get(speaker.id()), m = o == null ? null : o.optJSONObject("attributes");
            String s = o == null ? "" : o.optString("state"), song = m == null || m.isNull("media_title") ? "" : m.optString("media_title").strip();
            boolean on = s.equals("playing"), held = s.equals("paused");
            tell(1, song.isEmpty() || !on && !held ? "Music" : song, on ? "Playing" : held ? "Paused" : s.equals("unavailable") || s.isEmpty() ? "Away" : "Quiet");
        }
        int n = speaker == null ? about.size() : about.size() - 1, on = 0;
        for (Thing l : about) if (l.kind().equals(HouseGate.LIGHT) && known.get(l.id()) != null && known.get(l.id()).optString("state").equals("on")) on++;
        tell(2, "Lights", n == 0 ? "No room" : !live ? wait : on == 0 ? "All off" : on == n && n > 1 ? "All on" : on + " on");
    }

    private static LocalDateTime at(long ms) {
        return LocalDateTime.ofInstant(Instant.ofEpochMilli(ms), ZoneId.systemDefault());
    }

    private static void set(TextView v, String s) {
        if (!s.contentEquals(v.getText())) v.setText(s);
    }

    private void tell(int n, String s, String u) {
        set(top[n], s);
        set(under[n], u);
        View tile = (View) top[n].getParent();
        String says = (n == 0 ? "Alarms. " : n == 1 ? "Music. " : "Lights. ") + (s.equals("Alarm") || s.equals("Music") || s.equals("Lights") ? "" : s + ", ") + u;
        if (!says.contentEquals(tile.getContentDescription())) tile.setContentDescription(says);
    }

    // ------------------------------------------------------------------ the owl's menu

    private void up() {
        cover.setVisibility(View.VISIBLE);
        touched = SystemClock.uptimeMillis();
        main.removeCallbacks(idle);
        main.postDelayed(idle, 5000);
    }

    private final Runnable idle = this::idle;

    private void idle() {
        if (!busy()) return;
        if (SystemClock.uptimeMillis() - touched > IDLE_MS) clear();
        else main.postDelayed(idle, 5000);
    }

    private void menu() {
        if (panel.open()) panel.hide();
        LinearLayout x = new LinearLayout(a);
        x.setOrientation(LinearLayout.VERTICAL);
        x.setPadding(dp(10), dp(8), dp(10), dp(8));
        String other = home.otherLook();                     // her looks belong here, not only at the end of the emotes: that's where they are looked for
        String[] names = {"Alarms", "Timers", "Stopwatch", "Clock", "Emotes", other, "Our conversation", "Personality", "Voice", "Kiosk settings", "Leave kiosk mode"};
        int[] icons = {R.drawable.ui_alarm, R.drawable.ui_timer, R.drawable.ui_history, R.drawable.ui_night, R.drawable.ui_face, R.drawable.ui_look, R.drawable.ui_text, R.drawable.ui_brain, R.drawable.ui_wave, R.drawable.ui_settings, R.drawable.ui_close};
        Runnable[] what = {() -> home.alarms("alarms"), () -> home.alarms("timers"), () -> home.alarms("stopwatch"), () -> home.clock(true), home::emotes, home::changeLook, home::chat, () -> a.startActivity(OptionsActivity.page(a, OptionsActivity.MANNER)), () -> a.startActivity(OptionsActivity.page(a, OptionsActivity.VOICE)),
                () -> a.startActivity(new android.content.Intent(a, StayActivity.class)), () -> Stay.leave(a)};
        LinearLayout row = null;
        for (int n = 0, at = 0; n < names.length; n++) {
            if (names[n] == null) continue;
            if (at++ % 2 == 0) {
                row = new LinearLayout(a);
                x.addView(row, new LinearLayout.LayoutParams(-1, -2));
            }
            int k = n;
            LinearLayout b = new LinearLayout(a);
            b.setGravity(Gravity.CENTER_VERTICAL);
            b.setPadding(dp(12), 0, dp(6), 0);
            b.setMinimumHeight(dp(!landscape ? 64 : other == null ? 54 : 44));
            GradientDrawable g = Skin.box(a, TILE, 0, 16);
            b.setBackground(new android.graphics.drawable.RippleDrawable(android.content.res.ColorStateList.valueOf(0x33FFC6DE), g, g));
            ImageView i = new ImageView(a);
            i.setImageResource(icons[n]);
            i.setColorFilter(INK);
            b.addView(i, new LinearLayout.LayoutParams(dp(22), dp(22)));
            TextView t = text(names[n], 15.5f, INK, true);
            t.setPadding(dp(10), 0, 0, 0);
            b.addView(t, new LinearLayout.LayoutParams(0, -2, 1));
            Skin.button(b, names[n], () -> {
                clear();
                what[k].run();
            });
            LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(0, -1, 1);
            p.setMargins(dp(4), dp(4), dp(4), dp(4));
            row.addView(b, p);
        }
        menu.removeAllViews();
        menu.addView(x);
        menu.setVisibility(View.VISIBLE);
        up();
    }
}
