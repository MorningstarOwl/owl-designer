package house.owl.nyx.face;

import android.app.TimePickerDialog;
import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.RectF;
import android.text.TextPaint;
import android.util.Log;

import house.owl.nyx.brain.AlarmTimes;
import house.owl.nyx.brain.Timers;

import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalTime;
import java.time.ZoneId;
import java.time.ZonedDateTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * Her clock screen (the phone's own lists, brain/Timers), like parliament's owl-avatar clock_screen.py: a button in
 * the bottom-left corner (the running stopwatch, else the next alarm) opens a card with tabs across the top:
 * <ul>
 * <li><b>Alarms</b>: each alarm with its days and an on/off switch; a tap on one, or "+ Add", opens the editor (time,
 * days, Delete). One that's snoozing is on top, with Stop.</li>
 * <li><b>Timers</b>: each timer with Pause/Resume, +1 min and Cancel; "+ New" (presets, or hours, minutes and
 * seconds); "Cancel all" when there are several.</li>
 * <li><b>Stopwatch</b>: tenths, Start/Stop, Lap/Reset, the laps newest first. Kept in memory (an app restart resets
 * it); it runs on when the screen closes, and the screen doesn't idle shut on its tab while it runs.</li>
 * </ul>
 * Running timers get a card each above the button: a ring that empties, the label, the time left; a tap on one opens
 * the Timers tab. While one rings it covers everything: a timer's card stops wherever it's touched, an alarm has Snooze
 * and Stop, and anywhere but Stop snoozes. Not on the
 * ribbon. Drawn on FaceView's canvas, above the night's dimming; FaceView gives it touches first.
 */
final class AlarmUi {
    private static final String TAG = "NyxAlarmUi";
    static final String ALARMS = "alarms", TIMERS = "timers", STOPWATCH = "stopwatch";
    private static final String[] TABS = {ALARMS, TIMERS, STOPWATCH};
    private static final String[] TAB_NAMES = {"Alarms", "Timers", "Stopwatch"};
    private static final int[] PRESETS = {60, 300, 600, 900, 1800};
    private static final double IDLE_S = 45;
    /** Its colours: the day's, or the clock's own on black (setSkin). */
    private Skin skin = Skin.LIGHT_ALARMS;

    private final Context ctx;
    private final Timers timers;
    private final boolean clock24;
    private final Runnable redraw;

    private final Paint fill = new Paint(Paint.ANTI_ALIAS_FLAG), ring = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final TextPaint text = new TextPaint(Paint.ANTI_ALIAS_FLAG);
    private final RectF button = new RectF(), card = new RectF();

    /** Something to tap, as drawn on the last frame: what it does, and the item it's for. */
    private static final class Hit {
        final RectF r;
        final String act;
        final int id;

        Hit(RectF r, String act, int id) {
            this.r = r;
            this.act = act;
            this.id = id;
        }
    }

    private final List<Hit> hits = new ArrayList<>();
    private int alpha = 255;                                      // the text helpers' alpha (night: dimmer)
    private Hit down;
    private boolean ringingShown;

    boolean open;
    String tab = ALARMS;
    private boolean pickingTimer;
    private int newSecs = 600;
    private double openedAt;
    private boolean editing;                                      // the alarm editor: editId 0 is a new one
    private int editId, editMinute = 7 * 60, editDays;
    private int page;                                             // of the alarm list, when they don't all fit
    private boolean picking;                                      // the time picker (its own window) is up

    // the stopwatch (this screen's own, in memory)
    private boolean swRunning;
    private double swSince, swAcc;
    private final List<Double> laps = new ArrayList<>();

    AlarmUi(Context c, boolean clock24, Runnable redraw) {
        ctx = c;
        timers = Timers.get(c);
        this.clock24 = clock24;
        this.redraw = redraw;
        text.setColor(skin.ink);
        ring.setStyle(Paint.Style.STROKE);
    }

    /** Clock mode's dark colours and its font, or the usual ones. */
    void setSkin(boolean dark) {
        skin = dark ? Skin.DARK : Skin.LIGHT_ALARMS;
        text.setTypeface(dark ? Skin.fredoka(ctx, true) : null);
    }

    /** Someone is in the middle of something here: the time picker is up, or they're watching the stopwatch run. */
    boolean held() {
        return picking || (open && tab.equals(STOPWATCH) && swRunning);
    }

    /** "6:30 AM", "Sat 9:00 AM" when it's more than a day off, or null with none set. */
    String nextAlarm() {
        List<Timers.Item> all = timers.list("alarm");
        if (all.isEmpty()) return null;
        long at = all.get(0).at;
        return (at - System.currentTimeMillis() < 24 * 3600_000L ? "" : Instant.ofEpochMilli(at).atZone(ZoneId.systemDefault())
                .format(DateTimeFormatter.ofPattern("EEE ", Locale.US))) + clock(at);
    }

    /** The next one to ring is an alarm that's snoozing. */
    boolean snoozing() {
        List<Timers.Item> all = timers.list("alarm");
        return !all.isEmpty() && all.get(0).snooze;
    }

    /** The soonest timer's time left ("4:32", "paused"), or null with none running. */
    String nextTimer(double now) {
        List<Timers.Item> all = timers.list("timer");
        if (all.isEmpty()) return null;
        Timers.Item t = all.get(0);
        return t.paused ? "paused" : fmtLeft(secsLeft(t, (long) (now * 1000)));
    }

    /** The running stopwatch, or null. */
    String stopwatch(double now) {
        return swRunning ? fmtWatch(swElapsed(now), false) : null;
    }

    private double swElapsed(double now) {
        return swAcc + (swRunning ? now - swSince : 0);
    }

    /** What's on show, for FaceView to know when to draw again. */
    String key(double now) {
        Timers.Item r = timers.ringingItem();
        long ms = (long) (now * 1000);
        StringBuilder b = new StringBuilder(open ? "open" + tab + pickingTimer + newSecs : "shut")
                .append(r == null ? "" : "ringing" + r.id);
        for (Timers.Item i : timers.list("alarm")) b.append('|').append(i.id).append('@').append(i.at);
        if (open && tab.equals(ALARMS)) {
            for (Timers.Item i : timers.alarms()) b.append("|a").append(i.id).append(i.off ? "-" : "+").append(i.minute).append('d').append(i.days);
            b.append("|p").append(page);
            if (editing) b.append("|e").append(editId).append(':').append(editMinute).append('d').append(editDays);
        }
        if (open) b.append('|').append((long) (now / 60));
        for (Timers.Item i : timers.list("timer"))
            b.append("|t").append(i.id).append(i.paused ? "p" : "").append(':').append(secsLeft(i, ms));
        if (swRunning) b.append("|sw").append(open && tab.equals(STOPWATCH) ? (long) (swElapsed(now) * 10) : (long) swElapsed(now));
        else b.append("|sw").append(laps.size()).append(':').append((long) (swAcc * 10));
        return b.toString();
    }

    /** Timers count down or the stopwatch runs (FaceView keeps the screen readable and ticks every second). */
    boolean counting() {
        return swRunning || !timers.list("timer").isEmpty();
    }

    private static long secsLeft(Timers.Item t, long nowMs) {
        return Math.max(0, (long) Math.ceil((t.leftMs(nowMs) - 50) / 1000.0));
    }

    private static String fmtLeft(long secs) {
        long h = secs / 3600, m = secs / 60 % 60, s = secs % 60;
        return h > 0 ? String.format(Locale.US, "%d:%02d:%02d", h, m, s) : String.format(Locale.US, "%d:%02d", m, s);
    }

    private static String fmtWatch(double secs, boolean tenths) {
        long whole = (long) Math.max(0, secs);
        String s = fmtLeft(whole);
        return tenths ? s + "." + (int) ((secs - whole) * 10) : s;
    }

    boolean ringing() {
        return timers.ringingItem() != null;
    }

    /** Animating: the ringing card pulses; the stopwatch's tenths while its tab shows. */
    boolean busy() {
        return ringing() || (open && tab.equals(STOPWATCH) && swRunning);
    }

    void show(boolean on, double now) {
        open = on;
        openedAt = now;
        if (!on) {
            pickingTimer = editing = false;
            page = 0;
        }
    }

    void show(String which, double now) {
        if (!which.equals(tab)) pickingTimer = editing = false;
        tab = which;
        show(true, now);
    }

    /** True if the screen just closed itself, left alone. */
    boolean tick(double now) {
        if (held()) openedAt = Math.max(openedAt, picking ? now : openedAt);
        if (!open || held() || now - openedAt <= IDLE_S) return false;
        show(false, now);
        return true;
    }

    // ------------------------------------------------------------------ words

    private String clock(long ms) {
        LocalTime t = Instant.ofEpochMilli(ms).atZone(ZoneId.systemDefault()).toLocalTime();
        return t.format(DateTimeFormatter.ofPattern(clock24 ? "H:mm" : "h:mm a", Locale.US));
    }

    /** A time of day given as minutes after midnight, as the phone shows times. */
    private String clock12(int minute) {
        return LocalTime.of(minute / 60, minute % 60)
                .format(DateTimeFormatter.ofPattern(clock24 ? "H:mm" : "h:mm a", Locale.US));
    }

    private static String day(long ms) {
        ZonedDateTime z = Instant.ofEpochMilli(ms).atZone(ZoneId.systemDefault());
        LocalDate d = z.toLocalDate(), today = LocalDate.now();
        if (d.equals(today)) return "Today";
        if (d.equals(today.plusDays(1))) return "Tomorrow";
        return z.format(DateTimeFormatter.ofPattern("EEE, MMM d", Locale.US));
    }

    /** As day(), inside a sentence: "tomorrow", "Sat, Dec 26". */
    private static String soon(long ms) {
        String d = day(ms);
        return d.startsWith("To") ? d.toLowerCase(Locale.US) : d;
    }

    private static String cap(String s) {
        return s.isEmpty() ? s : s.substring(0, 1).toUpperCase(Locale.US) + s.substring(1);
    }

    private static String name(Timers.Item t) {
        return t.label.isEmpty() ? "Timer" : cap(t.label);
    }

    // ------------------------------------------------------------------ drawing helpers

    private void hit(RectF r, String act, int id) {
        hits.add(0, new Hit(new RectF(r), act, id));              // later ones win (drawn on top)
    }

    private void centered(Canvas c, String s, float cx, float cy, float size, int color) {
        text.setTextAlign(Paint.Align.CENTER);
        text.setTextSize(size);
        text.setColor(color);
        text.setAlpha(alpha);
        Paint.FontMetrics fm = text.getFontMetrics();
        c.drawText(s, cx, cy - (fm.ascent + fm.descent) / 2, text);
    }

    private void left(Canvas c, String s, float x, float cy, float size, int color) {
        text.setTextAlign(Paint.Align.LEFT);
        text.setTextSize(size);
        text.setColor(color);
        text.setAlpha(alpha);
        Paint.FontMetrics fm = text.getFontMetrics();
        c.drawText(s, x, cy - (fm.ascent + fm.descent) / 2, text);
    }

    private void right(Canvas c, String s, float x, float cy, float size, int color) {
        text.setTextAlign(Paint.Align.RIGHT);
        text.setTextSize(size);
        text.setColor(color);
        text.setAlpha(alpha);
        Paint.FontMetrics fm = text.getFontMetrics();
        c.drawText(s, x, cy - (fm.ascent + fm.descent) / 2, text);
    }

    /** Washed out towards the card's own light or dark: a button that can't be pressed. */
    private int dimmed(int color) {
        int r = (color >> 16) & 0xFF, g = (color >> 8) & 0xFF, b = color & 0xFF, to = (skin.dark ? 0 : 255) * 45;
        return 0xFF000000 | ((r * 55 + to) / 100) << 16 | ((g * 55 + to) / 100) << 8 | (b * 55 + to) / 100;
    }

    private void pill(Canvas c, RectF r, String label, int bg, int ink, float size, boolean dim) {
        fill.setColor(dim ? dimmed(bg) : bg);
        c.drawRoundRect(r, r.height() / 2, r.height() / 2, fill);
        centered(c, label, r.centerX(), r.centerY(), size, dim ? dimmed(ink) : ink);
    }

    /** Buttons side by side across the card's bottom, `n` of them. */
    private RectF[] bottomRow(int w, int n) {
        float bh = w * 0.14f, gap = w * 0.03f, x0 = card.left + w * 0.06f, x1 = card.right - w * 0.06f;
        float bw = (x1 - x0 - gap * (n - 1)) / n, top = card.bottom - w * 0.05f - bh;
        RectF[] out = new RectF[n];
        for (int i = 0; i < n; i++) out[i] = new RectF(x0 + i * (bw + gap), top, x0 + i * (bw + gap) + bw, top + bh);
        return out;
    }

    // ------------------------------------------------------------------ drawing

    /** `bar`: how much of the bottom the app's own bar takes; it has the button then. */
    void draw(Canvas c, double now, int w, int hgt, int bottomInset, int bar, boolean night) {
        hits.clear();
        int a = night ? 170 : 255;
        Timers.Item rang = timers.ringingItem();
        List<Timers.Item> alarms = timers.list("alarm");
        alpha = a;
        if (bar == 0) drawButton(c, now, w, hgt, bottomInset, a, alarms.isEmpty() ? null : alarms.get(0));
        else button.set(0, hgt - bar, 0, hgt - bar);
        drawTimerCards(c, now, w, a, timers.list("timer"));
        alpha = 255;
        ringingShown = rang != null;
        if (rang != null) {
            drawRinging(c, now, w, hgt, rang);
        } else if (open && bar == 0) {
            drawScreen(c, now, w, hgt, bottomInset);
        }
        text.setAlpha(255);
        text.setColor(skin.ink);
    }

    /** Landscape's full-window ringing card: no corner button or timer cards, so it can sit above everything. */
    void drawRingingOnly(Canvas c, double now, int w, int hgt) {
        hits.clear();
        Timers.Item rang = timers.ringingItem();
        ringingShown = rang != null;
        if (rang == null) return;
        alpha = 255;
        drawRinging(c, now, w, hgt, rang);
        text.setAlpha(255);
        text.setColor(skin.ink);
    }

    /** The clock page hosted in the landscape panel: no corner button or timer cards behind the card. */
    void drawScreenOnly(Canvas c, double now, int w, int hgt, int bottomInset) {
        hits.clear();
        alpha = 255;
        if (open) drawScreen(c, now, w, hgt, bottomInset);
        text.setAlpha(255);
        text.setColor(skin.ink);
    }

    private void drawButton(Canvas c, double now, int w, int hgt, int bottomInset, int a, Timers.Item next) {
        float r = w * 0.068f, cx = w * 0.105f, cy = hgt - bottomInset - w * 0.105f;
        String t = swRunning ? fmtWatch(swElapsed(now), false) : next == null ? null : clock(next.at);
        text.setTextSize(w * 0.046f);
        float tw = t == null ? 0 : text.measureText(t) + r * 0.7f;
        RectF pill = new RectF(cx - r, cy - r, cx + r + tw, cy + r);
        button.set(pill.left - r * 0.3f, pill.top - r * 0.3f, pill.right + r * 0.3f, pill.bottom + r * 0.3f);
        fill.setColor(skin.card);
        fill.setAlpha(a * 4 / 5);
        fill.setShadowLayer(w * 0.012f, 0, w * 0.004f, 0x55000000);
        c.drawRoundRect(pill, r, r, fill);
        fill.clearShadowLayer();
        ring.setStrokeWidth(w * 0.005f);
        ring.setColor(t != null || open ? skin.pink : 0xFFE8B4D0);
        ring.setAlpha(a);
        c.drawRoundRect(pill, r, r, ring);
        text.setAlpha(a);
        centered(c, swRunning ? "⏱" : "⏰", cx, cy, r * 0.95f, skin.ink);
        if (t != null) {
            text.setAlpha(a);
            left(c, t, cx + r * 0.95f, cy, w * 0.046f, skin.ink);
        }
        text.setAlpha(255);
        if (!ringing()) hit(button, "button", 0);
    }

    /** An alarm: the time, why, a big Snooze and a smaller Stop. Landscape uses the whole window. */
    private void drawAlarmRinging(Canvas c, double now, int w, int hgt, Timers.Item it) {
        boolean wide = w > hgt;
        fill.setColor(skin.dark ? 0xFF000000 : wide ? skin.card : 0xB0141020);
        c.drawRect(0, 0, w, hgt, fill);
        float u = wide ? hgt : w;                                 // everything is sized from the short side
        if (wide) card.set(0, 0, w, hgt);
        else card.set(w * 0.06f, hgt * 0.42f - w * 0.55f, w * 0.94f, hgt * 0.42f + w * 0.55f);
        float round = wide ? u * 0.09f : u * 0.06f;
        if (!wide) {
            fill.setColor(skin.card);
            c.drawRoundRect(card, round, round, fill);
        }
        float pulse = (float) (0.5 + 0.5 * Math.sin(now * Math.PI * 2 * 1.2));
        float sw = u * (0.010f + 0.008f * pulse);
        ring.setStrokeWidth(sw);
        ring.setColor(skin.pink);
        ring.setAlpha((int) (140 + 115 * pulse));
        RectF edge = new RectF(card);
        edge.inset(sw / 2, sw / 2);
        c.drawRoundRect(edge, round, round, ring);
        float cx = card.centerX(), ch = card.height();
        String t = LocalTime.now().format(DateTimeFormatter.ofPattern(clock24 ? "H:mm" : "h:mm", Locale.US));
        centered(c, t, cx, card.top + ch * (wide ? 0.32f : 0.2f), u * (wide ? 0.42f : 0.26f), skin.ink);
        String sub = it.days == 0 ? "Alarm" : AlarmTimes.name(it.days);
        if (!it.label.isEmpty()) sub = cap(it.label);
        centered(c, sub + "  ·  " + clock12(it.minute), cx, card.top + ch * (wide ? 0.58f : 0.38f), u * 0.055f, skin.soft);
        RectF snooze, stop;
        if (wide) {
            float x = w * 0.09f, xr = w * 0.91f, y = hgt * 0.69f, yb = hgt * 0.88f, gap = w * 0.03f;
            snooze = new RectF(x, y, x + (xr - x) * 0.66f, yb);
            stop = new RectF(snooze.right + gap, y, xr, yb);
        } else {
            float x = card.left + u * 0.07f, xr = card.right - u * 0.07f, y = card.top + ch * 0.5f;
            snooze = new RectF(x, y, xr, y + u * 0.22f);
            stop = new RectF(x + u * 0.14f, snooze.bottom + u * 0.05f, xr - u * 0.14f, snooze.bottom + u * 0.19f);
        }
        pill(c, snooze, "Snooze " + AlarmTimes.SNOOZE_MIN + " min", skin.pink, skin.white, u * 0.08f, false);
        pill(c, stop, "Stop", skin.pale, skin.ink, u * 0.065f, false);
        hit(stop, "stop", 0);
    }

    private void drawRinging(Canvas c, double now, int w, int hgt, Timers.Item it) {
        if (it.kind.equals("alarm")) {
            drawAlarmRinging(c, now, w, hgt, it);
            return;
        }
        fill.setColor(skin.dark ? 0xFF000000 : 0xB0141020);
        c.drawRect(0, 0, w, hgt, fill);
        // Portrait uses the width as before. In landscape the width alone would make the card taller than the
        // screen, so size it from a width that also fits the height and centre it.
        float rw = Math.min(w, hgt * 1.05f);
        float cw = rw * 0.84f, ch = rw * 0.95f, left = (w - cw) / 2;
        float top = rw == w ? hgt * 0.42f - ch / 2 : (hgt - ch) / 2;
        card.set(left, top, left + cw, top + ch);
        fill.setColor(skin.card);
        c.drawRoundRect(card, rw * 0.06f, rw * 0.06f, fill);
        float pulse = (float) (0.5 + 0.5 * Math.sin(now * Math.PI * 2 * 1.2));
        ring.setStrokeWidth(rw * (0.008f + 0.008f * pulse));
        ring.setColor(skin.pink);
        ring.setAlpha((int) (140 + 115 * pulse));
        c.drawRoundRect(card, rw * 0.06f, rw * 0.06f, ring);
        text.setAlpha(255);
        text.setTextAlign(Paint.Align.CENTER);
        float cx = card.centerX();
        text.setTextSize(rw * 0.16f);
        text.setColor(skin.ink);
        c.drawText("⏰", cx, top + ch * 0.25f, text);
        text.setTextSize(rw * 0.12f);
        c.drawText("Time's up!", cx, top + ch * 0.47f, text);
        text.setTextSize(rw * 0.05f);
        String sub = (it.label.isEmpty() ? "Timer" : cap(it.label) + " timer");
        c.drawText(sub, cx, top + ch * 0.58f, text);
        float bw = cw * 0.7f, bh = rw * 0.17f;
        RectF stop = new RectF(cx - bw / 2, top + ch * 0.68f, cx + bw / 2, top + ch * 0.68f + bh);
        pill(c, stop, "Stop", skin.pink, skin.white, rw * 0.075f, false);
    }

    /** The running timers' cards, stacked up from just above the button (soonest at the bottom), at most 3. */
    private void drawTimerCards(Canvas c, double now, int w, int a, List<Timers.Item> ts) {
        if (ts.isEmpty()) return;
        long ms = (long) (now * 1000);
        float m = w * 0.04f, h = w * 0.15f, gap = w * 0.02f;
        float y = button.top - gap;
        int shown = Math.min(3, ts.size());
        if (ts.size() > shown) {
            text.setTextSize(w * 0.036f);
            String more = "+ " + (ts.size() - shown) + " more";
            float tw = text.measureText(more) + w * 0.06f, th = w * 0.06f;
            RectF pill = new RectF(w / 2f - tw / 2, y - th, w / 2f + tw / 2, y);
            fill.setColor(0xFF181E2C);
            fill.setAlpha(a * 3 / 4);
            c.drawRoundRect(pill, th / 2, th / 2, fill);
            text.setAlpha(a);
            centered(c, more, pill.centerX(), pill.centerY(), w * 0.036f, 0xFFFFFAFC);
            hit(new RectF(pill.left - w * 0.05f, pill.top - gap, pill.right + w * 0.05f, pill.bottom + gap), "card", 0);
            y = pill.top - gap;
        }
        for (int i = 0; i < shown; i++) {
            Timers.Item t = ts.get(i);
            RectF r = new RectF(m, y - h, w - m, y);
            y = r.top - gap;
            fill.setColor(0xFF181E2C);
            fill.setAlpha(a * 4 / 5);
            c.drawRoundRect(r, h * 0.3f, h * 0.3f, fill);
            ring.setStrokeWidth(w * 0.004f);
            ring.setColor(0xFFFFACCE);
            ring.setAlpha(a * 9 / 10);
            c.drawRoundRect(r, h * 0.3f, h * 0.3f, ring);
            long secs = secsLeft(t, ms);
            float rad = h * 0.32f, cx = r.left + h * 0.2f + rad, cy = r.centerY();
            drawRing(c, cx, cy, rad, w * 0.011f, t.seconds > 0 ? Math.min(1f, secs / (float) t.seconds) : 1f,
                    t.paused ? 0xFFB9B4C4 : 0xFFFFACCE, 0xFF58596F, a);
            int ink = t.paused ? 0xFFB9B4C4 : 0xFFFFFAFC;
            text.setAlpha(a);
            float clockX = r.right - h * 0.25f;
            String clock = fmtLeft(secs);
            text.setTextSize(h * 0.5f);
            float clockW = text.measureText(clock);
            right(c, clock, clockX, cy, h * 0.5f, ink);
            float nameX = cx + rad + h * 0.2f, room = clockX - clockW - h * 0.15f - nameX;
            text.setTextSize(h * 0.3f);
            String nm = name(t);
            int fit = text.breakText(nm, true, Math.max(0, room), null);
            text.setAlpha(a);
            left(c, nm.substring(0, Math.max(0, fit)), nameX, cy - h * 0.13f, h * 0.3f, ink);
            String sub = t.paused ? "paused · tap for options" : "tap for options";
            text.setTextSize(h * 0.19f);
            fit = text.breakText(sub, true, Math.max(0, room), null);
            text.setAlpha(a);
            left(c, sub.substring(0, Math.max(0, fit)), nameX, cy + h * 0.2f, h * 0.19f, t.paused ? 0xFFFFACCE : 0xFFB9B4C4);
            hit(r, "card", t.id);
        }
        text.setAlpha(255);
    }

    private void drawRing(Canvas c, float cx, float cy, float rad, float width, float frac, int color, int empty, int a) {
        ring.setStrokeWidth(width);
        ring.setStrokeCap(Paint.Cap.ROUND);
        ring.setColor(empty);
        ring.setAlpha(a);
        c.drawCircle(cx, cy, rad, ring);
        if (frac > 0) {
            ring.setColor(color);
            ring.setAlpha(a);
            c.drawArc(new RectF(cx - rad, cy - rad, cx + rad, cy + rad), -90, 360 * frac, false, ring);
        }
        ring.setStrokeCap(Paint.Cap.BUTT);
    }

    private void drawScreen(Canvas c, double now, int w, int hgt, int bottomInset) {
        fill.setColor(skin.dark ? 0xFF000000 : 0xB0141020);
        c.drawRect(0, 0, w, hgt, fill);
        float m = w * 0.06f;
        boolean wide = hgt < w;
        card.set(m, hgt * (wide ? 0.06f : 0.12f), w - m,
                hgt - bottomInset - w * (wide ? 0.03f : 0.24f));
        fill.setColor(skin.card);
        c.drawRoundRect(card, w * 0.05f, w * 0.05f, fill);
        hits.add(new Hit(new RectF(0, 0, w, hgt), "close", 0));        // beside the card: closes it (checked last)
        hits.add(0, new Hit(new RectF(card), "inside", 0));
        RectF bar = new RectF(card.left + w * 0.035f, card.top + w * 0.035f, card.right - w * 0.035f, card.top + w * 0.155f);
        fill.setColor(skin.pale);
        c.drawRoundRect(bar, bar.height() / 2, bar.height() / 2, fill);
        float tw = bar.width() / TABS.length;
        for (int i = 0; i < TABS.length; i++) {
            RectF seg = new RectF(bar.left + i * tw, bar.top, bar.left + (i + 1) * tw, bar.bottom);
            boolean on = TABS[i].equals(tab);
            if (on) {
                RectF in = new RectF(seg.left + w * 0.008f, seg.top + w * 0.008f, seg.right - w * 0.008f, seg.bottom - w * 0.008f);
                fill.setColor(skin.pink);
                c.drawRoundRect(in, in.height() / 2, in.height() / 2, fill);
            }
            centered(c, TAB_NAMES[i], seg.centerX(), seg.centerY(), w * 0.045f, on ? skin.white : skin.ink);
            hit(seg, "tab:" + TABS[i], 0);
        }
        float top = bar.bottom + w * 0.04f;
        switch (tab) {
            case TIMERS:
                if (pickingTimer) drawTimerPicker(c, w, top);
                else drawTimersTab(c, now, w, top);
                break;
            case STOPWATCH:
                drawStopwatch(c, now, w, top);
                break;
            default:
                if (editing) drawEditor(c, w, top);
                else drawAlarmsTab(c, w, top);
        }
    }

    private void drawAlarmsTab(Canvas c, int w, float top) {
        List<Timers.Item> all = timers.alarms();
        Timers.Item nap = timers.snoozing();
        if (nap != null) all.add(0, nap);
        boolean wide = card.height() < w;
        float x = card.left + w * 0.07f, xr = card.right - w * 0.07f;
        if (!wide) left(c, "on this phone: they ring here", x, top + w * 0.02f, w * 0.036f, skin.soft);
        float y = top + (wide ? 0 : w * 0.06f), bottom = bottomRow(w, 2)[0].top - w * 0.03f;
        int fit = Math.max(1, (int) ((bottom - y) / (w * (wide ? 0.14f : 0.17f))));
        float rowH = wide ? (bottom - y) / fit : w * 0.17f;
        int pages = Math.max(1, (all.size() + fit - 1) / fit);
        page = Math.min(page, pages - 1);
        if (all.isEmpty()) left(c, "No alarms set.", x, y + w * 0.08f, w * 0.05f, skin.soft);
        for (int i = 0; i < fit && page * fit + i < all.size(); i++) {
            Timers.Item it = all.get(page * fit + i);
            float ry = y + i * rowH, cy = ry + rowH / 2;
            if (i > 0) {
                fill.setColor(skin.pale);
                c.drawRect(x, ry, xr, ry + w * 0.003f, fill);
            }
            int ink = it.off ? skin.soft : skin.ink;
            left(c, it.snooze ? clock(it.at) : clock12(it.minute), x, cy - rowH * 0.13f, w * 0.07f, ink);
            String sub = it.snooze ? "Snoozing, rings again then" : it.off ? AlarmTimes.name(it.days) + "  ·  off"
                    : it.days == 0 ? day(it.at) : AlarmTimes.name(it.days) + "  ·  next " + soon(it.at);
            left(c, sub, x, cy + rowH * 0.27f, w * 0.034f, skin.soft);
            if (it.snooze) {
                RectF b = new RectF(xr - w * 0.2f, cy - w * 0.047f, xr, cy + w * 0.047f);
                pill(c, b, "Stop", skin.pink, skin.white, w * 0.042f, false);
                hit(b, "end_snooze", it.id);
                continue;
            }
            hit(new RectF(x, ry, xr, ry + rowH), "edit", it.id);
            RectF sw = new RectF(xr - w * 0.15f, cy - w * 0.042f, xr, cy + w * 0.042f);
            fill.setColor(it.off ? skin.pale : skin.pink);
            c.drawRoundRect(sw, sw.height() / 2, sw.height() / 2, fill);
            fill.setColor(it.off ? skin.soft : skin.white);
            float r = sw.height() * 0.38f;
            c.drawCircle(it.off ? sw.left + sw.height() / 2 : sw.right - sw.height() / 2, cy, r, fill);
            hit(new RectF(sw.left - w * 0.04f, ry, card.right, ry + rowH), it.off ? "on" : "off", it.id);
        }
        RectF[] row = bottomRow(w, pages > 1 ? 3 : 2);
        pill(c, row[0], "+ Add", skin.pink, skin.white, w * 0.05f, false);
        hit(row[0], "add", 0);
        if (pages > 1) {
            pill(c, row[1], "More " + (page + 1) + "/" + pages, skin.pale, skin.ink, w * 0.042f, false);
            hit(row[1], "more", (page + 1) % pages);
        }
        pill(c, row[row.length - 1], "Done", skin.pale, skin.ink, w * 0.05f, false);
        hit(row[row.length - 1], "close", 0);
    }

    private static final int[] DAY_SETS = {AlarmTimes.ONCE, AlarmTimes.WEEKDAYS, AlarmTimes.WEEKENDS, AlarmTimes.EVERY_DAY};
    private static final String[] DAY_LETTERS = {"M", "T", "W", "T", "F", "S", "S"};

    /** One alarm: its time (a tap opens the time picker), its days, and Save. */
    private void drawEditor(Canvas c, int w, float top) {
        float x = card.left + w * 0.07f, xr = card.right - w * 0.07f, gap = w * 0.02f;
        RectF[] row = bottomRow(w, editId == 0 ? 2 : 3);
        boolean wide = card.height() < w;
        float room = row[0].top - w * 0.03f - top, k = wide ? 1f : 1.25f;
        float th = w * 0.14f * k, sh = w * 0.085f * k, dw = (xr - x - 6 * gap) / 7, dh = Math.min(dw, w * 0.1f * k);
        float space = Math.min(w * 0.06f, (room - th - sh - dh - w * 0.04f) / 2);
        RectF time = new RectF(x, top, xr, top + th);
        fill.setColor(skin.pale);
        c.drawRoundRect(time, w * 0.04f, w * 0.04f, fill);
        centered(c, clock12(editMinute), time.centerX(), time.centerY(), w * 0.1f, skin.ink);
        hit(time, "pick", 0);
        float y = time.bottom + space, sw = (xr - x - 3 * gap) / 4;
        for (int i = 0; i < 4; i++) {
            RectF r = new RectF(x + i * (sw + gap), y, x + i * (sw + gap) + sw, y + sh);
            boolean on = editDays == DAY_SETS[i];
            pill(c, r, AlarmTimes.name(DAY_SETS[i]), on ? skin.pink : skin.pale, on ? skin.white : skin.ink, w * 0.034f, false);
            hit(r, "days", DAY_SETS[i]);
        }
        y += sh + space;
        for (int i = 0; i < 7; i++) {
            RectF r = new RectF(x + i * (dw + gap), y, x + i * (dw + gap) + dw, y + dh);
            boolean on = (editDays >> i & 1) != 0;
            pill(c, r, DAY_LETTERS[i], on ? skin.pink : skin.pale, on ? skin.white : skin.ink, w * 0.042f, false);
            hit(r, "day", i);
        }
        long at = AlarmTimes.next(editMinute, editDays, System.currentTimeMillis(), ZoneId.systemDefault());
        centered(c, (editDays == 0 ? "rings " : "next: ") + soon(at), card.centerX(),
                y + dh + w * 0.03f, w * 0.034f, skin.soft);
        pill(c, row[0], "Back", skin.pale, skin.ink, w * 0.048f, false);
        hit(row[0], "edit_back", 0);
        if (editId != 0) {
            pill(c, row[1], "Delete", skin.pale, skin.ink, w * 0.048f, false);
            hit(row[1], "remove", editId);
        }
        pill(c, row[row.length - 1], "Save", skin.pink, skin.white, w * 0.048f, false);
        hit(row[row.length - 1], "save", 0);
    }

    private void drawTimersTab(Canvas c, double now, int w, float top) {
        List<Timers.Item> ts = timers.list("timer");
        long ms = (long) (now * 1000);
        float x = card.left + w * 0.07f, xr = card.right - w * 0.07f;
        left(c, "on this phone: they ring here", x, top + w * 0.02f, w * 0.036f, skin.soft);
        float y = top + w * 0.06f, rowH = w * 0.25f;
        RectF[] row = bottomRow(w, ts.size() > 1 ? 3 : 2);
        int fit = (int) Math.max(1, (row[0].top - w * 0.03f - y) / rowH);
        if (ts.isEmpty()) left(c, "No timers running.", x, y + w * 0.08f, w * 0.05f, skin.soft);
        for (int i = 0; i < ts.size() && i < fit; i++) {
            Timers.Item t = ts.get(i);
            float ry = y + i * rowH;
            if (i > 0) {
                fill.setColor(skin.pale);
                c.drawRect(x, ry, xr, ry + w * 0.003f, fill);
            }
            long secs = secsLeft(t, ms);
            float rad = w * 0.032f, cy = ry + w * 0.07f;
            drawRing(c, x + rad, cy, rad, w * 0.01f, t.seconds > 0 ? Math.min(1f, secs / (float) t.seconds) : 1f,
                    t.paused ? skin.soft : skin.pink, skin.pale, 255);
            int ink = t.paused ? skin.soft : skin.ink;
            left(c, name(t) + (t.paused ? " · paused" : ""), x + rad * 2 + w * 0.03f, cy, w * 0.045f, ink);
            right(c, fmtLeft(secs), xr, cy, w * 0.08f, ink);
            float gap = w * 0.025f, bw = (xr - x - 2 * gap) / 3, bt = ry + w * 0.125f, bh = w * 0.1f;
            RectF b1 = new RectF(x, bt, x + bw, bt + bh), b2 = new RectF(b1.right + gap, bt, b1.right + gap + bw, bt + bh),
                    b3 = new RectF(b2.right + gap, bt, xr, bt + bh);
            pill(c, b1, t.paused ? "Resume" : "Pause", skin.pale, skin.ink, w * 0.042f, false);
            pill(c, b2, "+1 min", skin.pale, skin.ink, w * 0.042f, false);
            pill(c, b3, "Cancel", skin.pink, skin.white, w * 0.042f, false);
            hit(b1, t.paused ? "resume" : "pause", t.id);
            hit(b2, "plus", t.id);
            hit(b3, "cancel", t.id);
        }
        if (ts.size() > fit) left(c, "and " + (ts.size() - fit) + " more", x, y + fit * rowH + w * 0.02f, w * 0.036f, skin.soft);
        pill(c, row[0], "+ New", skin.pink, skin.white, w * 0.048f, false);
        hit(row[0], "new", 0);
        if (ts.size() > 1) {
            pill(c, row[1], "Cancel all", skin.pink, skin.white, w * 0.042f, false);
            hit(row[1], "cancel_all", 0);
        }
        pill(c, row[row.length - 1], "Done", skin.pale, skin.ink, w * 0.048f, false);
        hit(row[row.length - 1], "close", 0);
    }

    private void drawTimerPicker(Canvas c, int w, float top) {
        float x = card.left + w * 0.07f, xr = card.right - w * 0.07f;
        left(c, "New timer", x, top + w * 0.02f, w * 0.036f, skin.soft);
        float gap = w * 0.02f, cw = (xr - x - 4 * gap) / 5, pt = top + w * 0.07f, ph = w * 0.09f;
        for (int i = 0; i < PRESETS.length; i++) {
            RectF r = new RectF(x + i * (cw + gap), pt, x + i * (cw + gap) + cw, pt + ph);
            boolean on = PRESETS[i] == newSecs;
            pill(c, r, PRESETS[i] / 60 + "m", on ? skin.pink : skin.pale, on ? skin.white : skin.ink, w * 0.042f, false);
            hit(r, "preset", PRESETS[i]);
        }
        if (card.height() < w) {
            drawTimerPickerWide(c, w, x, xr, pt + ph);
            return;
        }
        float cy = pt + ph + w * 0.3f, cx = card.centerX(), dx = w * 0.26f;
        int h = newSecs / 3600, mi = newSecs / 60 % 60, s = newSecs % 60;
        String[] vals = {String.valueOf(h), String.format(Locale.US, "%02d", mi), String.format(Locale.US, "%02d", s)};
        String[] units = {"hours", "min", "sec"}, acts = {"h", "m", "s"};
        for (int i = 0; i < 3; i++) {
            float colX = cx + (i - 1) * dx, bw = w * 0.19f, bh = w * 0.12f, off = w * 0.1f;
            RectF up = new RectF(colX - bw / 2, cy - off - bh, colX + bw / 2, cy - off);
            RectF dn = new RectF(colX - bw / 2, cy + off, colX + bw / 2, cy + off + bh);
            for (int k = 0; k < 2; k++) {
                RectF r = k == 0 ? up : dn;
                fill.setColor(skin.pale);
                c.drawRoundRect(r, w * 0.04f, w * 0.04f, fill);
                centered(c, k == 0 ? "▲" : "▼", r.centerX(), r.centerY(), w * 0.05f, skin.ink);
                hit(r, (k == 0 ? "up:" : "down:") + acts[i], 0);
            }
            centered(c, vals[i], colX, cy, w * 0.12f, skin.ink);
            centered(c, units[i], colX, cy + off + bh + w * 0.04f, w * 0.032f, skin.soft);
        }
        for (int i = 0; i < 2; i++) centered(c, ":", cx + (i - 0.5f) * dx, cy - w * 0.01f, w * 0.12f, skin.ink);
        drawPickerRow(c, w);
    }

    /** Landscape hasn't the height for arrows above and below: hours, minutes and seconds each get − and + beside them. */
    private void drawTimerPickerWide(Canvas c, int w, float x, float xr, float from) {
        String[] units = {"hours", "min", "sec"}, acts = {"h", "m", "s"};
        int[] vals = {newSecs / 3600, newSecs / 60 % 60, newSecs % 60};
        float to = bottomRow(w, 2)[0].top, cy = from + (to - from) * 0.42f, col = (xr - x) / 3;
        float bw = w * 0.07f, bh = Math.min(w * 0.12f, (to - from) * 0.42f);
        for (int i = 0; i < 3; i++) {
            float cx = x + (i + 0.5f) * col, off = col / 2 - bw / 2 - w * 0.006f;
            for (int k = -1; k <= 1; k += 2) {
                RectF r = new RectF(cx + k * off - bw / 2, cy - bh / 2, cx + k * off + bw / 2, cy + bh / 2);
                fill.setColor(skin.pale);
                c.drawRoundRect(r, w * 0.03f, w * 0.03f, fill);
                centered(c, k < 0 ? "−" : "+", r.centerX(), r.centerY(), w * 0.055f, skin.ink);
                hit(r, (k < 0 ? "down:" : "up:") + acts[i], 0);
            }
            centered(c, i == 0 ? String.valueOf(vals[i]) : String.format(Locale.US, "%02d", vals[i]), cx, cy, w * 0.064f, skin.ink);
            centered(c, units[i], cx, cy + bh / 2 + w * 0.035f, w * 0.032f, skin.soft);
        }
        drawPickerRow(c, w);
    }

    private void drawPickerRow(Canvas c, int w) {
        RectF[] row = bottomRow(w, 2);
        pill(c, row[0], "Back", skin.pale, skin.ink, w * 0.05f, false);
        pill(c, row[1], "Start", skin.pink, skin.white, w * 0.05f, newSecs <= 0);
        hit(row[0], "back", 0);
        if (newSecs > 0) hit(row[1], "start", 0);
    }

    private void drawStopwatch(Canvas c, double now, int w, float top) {
        float x = card.left + w * 0.07f, xr = card.right - w * 0.07f;
        double t = swElapsed(now);
        RectF[] row = bottomRow(w, 1);
        boolean wide = card.height() < w;
        float gap = w * 0.04f;
        float timeBase = t < 3600 ? w * 0.17f : w * 0.13f;
        float timeSize = timeBase;
        float bt, bh, y, rowH;
        if (wide) {
            // Landscape: the same width-based vertical spacing as portrait would run the time through the
            // buttons and Done. Lay the content out in the space above the bottom row instead.
            float avail = Math.max(w * 0.1f, row[0].top - w * 0.03f - top);
            timeSize = Math.min(timeBase, avail * 0.30f);
            centered(c, fmtWatch(t, true), card.centerX(), top + timeSize * 0.65f, timeSize, skin.ink);
            bh = Math.min(w * 0.15f, avail * 0.23f);
            bt = top + avail * 0.44f;
            y = bt + bh + avail * 0.04f;
            rowH = avail * 0.12f;
        } else {
            centered(c, fmtWatch(t, true), card.centerX(), top + w * 0.14f, timeBase, skin.ink);
            bt = top + w * 0.28f;
            bh = w * 0.15f;
            y = bt + bh + w * 0.05f;
            rowH = w * 0.075f;
        }
        float bw = (xr - x - gap) / 2;
        RectF go = new RectF(x, bt, x + bw, bt + bh), other = new RectF(go.right + gap, bt, xr, bt + bh);
        float buttonText = Math.min(w * 0.058f, bh * 0.46f);
        pill(c, go, swRunning ? "Stop" : t > 0 ? "Resume" : "Start", skin.pink, skin.white, buttonText, false);
        hit(go, swRunning ? "sw_stop" : "sw_start", 0);
        if (swRunning) {
            pill(c, other, "Lap", skin.pale, skin.ink, buttonText, false);
            hit(other, "sw_lap", 0);
        } else {
            pill(c, other, "Reset", skin.pale, skin.ink, buttonText, t <= 0);
            if (t > 0) hit(other, "sw_reset", 0);
        }
        int fit = (int) Math.max(0, (row[0].top - w * 0.03f - y) / rowH);
        List<double[]> shown = new ArrayList<>();                 // {lap number, its total}, newest first
        if (swRunning && !laps.isEmpty()) shown.add(new double[]{laps.size() + 1, t});
        for (int i = laps.size() - 1; i >= 0; i--) shown.add(new double[]{i + 1, laps.get(i)});
        for (int i = 0; i < shown.size() && i < fit; i++) {
            int n = (int) shown.get(i)[0];
            double total = shown.get(i)[1], split = total - (n >= 2 ? laps.get(n - 2) : 0);
            float cy = y + i * rowH + rowH / 2;
            int ink = swRunning && i == 0 ? skin.pink : skin.ink;
            left(c, "Lap " + n, x, cy, w * 0.04f, ink);
            centered(c, fmtWatch(split, true), card.centerX() + w * 0.02f, cy, w * 0.045f, ink);
            right(c, fmtWatch(total, true), xr, cy, w * 0.04f, skin.soft);
            fill.setColor(skin.pale);
            c.drawRect(x, y + (i + 1) * rowH, xr, y + (i + 1) * rowH + w * 0.002f, fill);
        }
        if (shown.isEmpty())
            centered(c, swRunning ? "Lap marks the time without stopping." : "Keeps running when you close this.",
                    card.centerX(), y + w * 0.05f, w * 0.036f, skin.soft);
        pill(c, row[0], "Done", skin.pale, skin.ink, w * 0.05f, false);
        hit(row[0], "close", 0);
    }

    // ------------------------------------------------------------------ touch

    private Hit at(float x, float y) {
        Timers.Item it = timers.ringingItem();
        // landscape's ringing card is hidden, not drawn again, when the ringing ends: only believe it while it rings
        if (it == null) ringingShown = false;
        if (ringingShown) {                                             // a timer stops anywhere; an alarm snoozes
            if (!it.kind.equals("alarm")) return new Hit(new RectF(), "stop", 0);
            for (Hit h : hits) if (h.act.equals("stop") && h.r.contains(x, y)) return h;
            return new Hit(new RectF(), "snooze", 0);
        }
        for (Hit h : hits) if (h.r.contains(x, y)) return h;
        return null;
    }

    /** A press began at (x, y): true if it's ours (then up() gets its end). */
    boolean down(float x, float y) {
        down = at(x, y);
        return down != null;
    }

    void up(float x, float y, double now) {
        Hit what = down;
        down = null;
        if (what == null) return;
        Hit end = at(x, y);
        if (what.act.equals("snooze") || end != null && end.act.equals("snooze")) {   // Stop takes the whole press
            act("snooze", 0, now);
            redraw.run();
            return;
        }
        boolean same = end != null && end.act.equals(what.act) && end.id == what.id;
        if (!same && !what.act.equals("stop") && !what.act.equals("close")) return;   // slid off it
        openedAt = now;
        act(what.act, what.id, now);
        redraw.run();
    }

    private void act(String act, int id, double now) {
        switch (act) {
            case "stop":
                Log.i(TAG, "stopped on the screen");
                timers.hush();
                break;
            case "button":
                if (open) show(false, now);
                else show(tab, now);
                break;
            case "card":
                show(TIMERS, now);
                break;
            case "close":
                show(false, now);
                break;
            case "inside":
                break;
            case "snooze":
                if (timers.snooze()) Log.i(TAG, "snoozed on the screen");
                break;
            case "end_snooze":
                Log.i(TAG, "snooze ended on the screen");
                timers.remove(id);
                break;
            case "add":
                editing = true;
                editId = 0;
                editMinute = 7 * 60;
                editDays = AlarmTimes.ONCE;
                pickTime();
                break;
            case "edit":
                for (Timers.Item i : timers.alarms()) {
                    if (i.id != id) continue;
                    editing = true;
                    editId = id;
                    editMinute = i.minute;
                    editDays = i.days;
                }
                break;
            case "edit_back":
                editing = false;
                break;
            case "pick":
                pickTime();
                break;
            case "days":
                editDays = id;
                break;
            case "day":
                editDays ^= 1 << id;
                break;
            case "save": {
                Timers.Item i = timers.setAlarm(editId, editMinute, editDays);
                Log.i(TAG, "alarm " + i.id + " set on the screen for " + clock(i.at) + ", " + AlarmTimes.name(i.days));
                editing = false;
                break;
            }
            case "on":
            case "off":
                timers.setOn(id, act.equals("on"));
                break;
            case "more":
                page = id;
                break;
            case "remove":
                Log.i(TAG, "alarm " + id + " deleted on the screen");
                timers.remove(id);
                editing = false;
                break;
            case "pause":
                timers.pause(id);
                break;
            case "resume":
                timers.resume(id);
                break;
            case "plus":
                timers.addTime(id, 60);
                break;
            case "cancel":
                Log.i(TAG, "timer " + id + " cancelled on the screen");
                timers.remove(id);
                break;
            case "cancel_all":
                for (Timers.Item t : timers.list("timer")) timers.remove(t.id);
                Log.i(TAG, "all timers cancelled on the screen");
                break;
            case "new":
                pickingTimer = true;
                break;
            case "back":
                pickingTimer = false;
                break;
            case "preset":
                newSecs = id;
                break;
            case "start": {
                Timers.Item t = timers.add("timer", System.currentTimeMillis() + newSecs * 1000L, newSecs, "");
                Log.i(TAG, "timer " + t.id + " (" + newSecs + " s) set on the screen");
                pickingTimer = false;
                break;
            }
            case "sw_start":
                swRunning = true;
                swSince = now;
                break;
            case "sw_stop":
                swAcc = swElapsed(now);
                swRunning = false;
                break;
            case "sw_lap":
                laps.add(swElapsed(now));
                break;
            case "sw_reset":
                swAcc = 0;
                laps.clear();
                break;
            default:
                if (act.startsWith("tab:")) show(act.substring(4), now);
                else if (act.startsWith("up:") || act.startsWith("down:")) step(act.substring(act.indexOf(':') + 1), act.startsWith("up:") ? 1 : -1);
        }
    }

    /** The new-timer picker's arrows: hours by 1, minutes by 1 up to 10 then by 5, seconds by 5 (all wrap). */
    private void step(String what, int sign) {
        int h = newSecs / 3600, m = newSecs / 60 % 60, s = newSecs % 60;
        if (what.equals("h")) {
            h = (h + sign + 24) % 24;
        } else if (what.equals("m")) {
            if (sign > 0) m = (m < 10 ? m + 1 : (m / 5 + 1) * 5) % 60;
            else m = m > 0 && m <= 10 ? m - 1 : m > 0 ? (m - 1) / 5 * 5 : 55;
        } else {
            s = sign > 0 ? (s / 5 + 1) * 5 % 60 : s > 0 ? (s - 1) / 5 * 5 : 55;
        }
        newSecs = h * 3600 + m * 60 + s;
    }

    /** The editor's time, in Android's time picker (a window of its own). */
    private void pickTime() {
        try {
            TimePickerDialog d = new TimePickerDialog(ctx, skin.dark ? android.R.style.Theme_DeviceDefault_Dialog_Alert
                    : android.R.style.Theme_DeviceDefault_Light_Dialog_Alert,
                    (v, hh, mm) -> {
                        editMinute = hh * 60 + mm;
                        redraw.run();
                    }, editMinute / 60, editMinute % 60, clock24);
            d.setTitle(editId == 0 ? "New alarm" : "Alarm");
            d.setOnDismissListener(x -> picking = false);
            picking = true;
            d.show();
        } catch (RuntimeException e) {
            picking = false;
            Log.w(TAG, "no time picker", e);
        }
    }
}
