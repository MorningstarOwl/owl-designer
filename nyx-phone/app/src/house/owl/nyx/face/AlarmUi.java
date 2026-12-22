package house.owl.nyx.face;

import android.app.TimePickerDialog;
import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.RectF;
import android.text.TextPaint;
import android.util.Log;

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
 * <li><b>Alarms</b>: each alarm with ✕ to cancel it, "+ Add" with a time picker, Done.</li>
 * <li><b>Timers</b>: each timer with Pause/Resume, +1 min and Cancel; "+ New" (presets, or hours, minutes and
 * seconds); "Cancel all" when there are several.</li>
 * <li><b>Stopwatch</b>: tenths, Start/Stop, Lap/Reset, the laps newest first. Kept in memory (an app restart resets
 * it); it runs on when the screen closes, and the screen doesn't idle shut on its tab while it runs.</li>
 * </ul>
 * Running timers get a card each above the button: a ring that empties, the label, the time left; a tap on one opens
 * the Timers tab. While one rings, a big card with Stop covers everything ("Time's up!" for a timer). Not on the
 * ribbon. Drawn on FaceView's canvas, above the night's dimming; FaceView gives it touches first.
 */
final class AlarmUi {
    private static final String TAG = "NyxAlarmUi";
    static final String ALARMS = "alarms", TIMERS = "timers", STOPWATCH = "stopwatch";
    private static final String[] TABS = {ALARMS, TIMERS, STOPWATCH};
    private static final String[] TAB_NAMES = {"Alarms", "Timers", "Stopwatch"};
    private static final int[] PRESETS = {60, 300, 600, 900, 1800};
    private static final double IDLE_S = 45;
    private static final int INK = 0xFF3A3150, SOFT = 0xFF8A7F99, CARD = 0xFFFFF4FA, PINK = 0xFFE07AB0,
            PALE = 0xFFEDE6F2, WHITE = 0xFFFFFFFF;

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

    // the stopwatch (this screen's own, in memory)
    private boolean swRunning;
    private double swSince, swAcc;
    private final List<Double> laps = new ArrayList<>();

    AlarmUi(Context c, boolean clock24, Runnable redraw) {
        ctx = c;
        timers = Timers.get(c);
        this.clock24 = clock24;
        this.redraw = redraw;
        text.setColor(INK);
        ring.setStyle(Paint.Style.STROKE);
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
        if (!on) pickingTimer = false;
    }

    void show(String which, double now) {
        if (!which.equals(tab)) pickingTimer = false;
        tab = which;
        show(true, now);
    }

    void tick(double now) {
        if (open && now - openedAt > IDLE_S && !(tab.equals(STOPWATCH) && swRunning)) show(false, now);
    }

    // ------------------------------------------------------------------ words

    private String clock(long ms) {
        LocalTime t = Instant.ofEpochMilli(ms).atZone(ZoneId.systemDefault()).toLocalTime();
        return t.format(DateTimeFormatter.ofPattern(clock24 ? "H:mm" : "h:mm a", Locale.US));
    }

    private static String day(long ms) {
        ZonedDateTime z = Instant.ofEpochMilli(ms).atZone(ZoneId.systemDefault());
        LocalDate d = z.toLocalDate(), today = LocalDate.now();
        if (d.equals(today)) return "Today";
        if (d.equals(today.plusDays(1))) return "Tomorrow";
        return z.format(DateTimeFormatter.ofPattern("EEE, MMM d", Locale.US));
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

    private static int dimmed(int color) {
        int r = (color >> 16) & 0xFF, g = (color >> 8) & 0xFF, b = color & 0xFF;
        return 0xFF000000 | ((r * 55 + 255 * 45) / 100) << 16 | ((g * 55 + 255 * 45) / 100) << 8 | (b * 55 + 255 * 45) / 100;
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

    void draw(Canvas c, double now, int w, int hgt, int bottomInset, boolean night) {
        hits.clear();
        int a = night ? 170 : 255;
        Timers.Item rang = timers.ringingItem();
        List<Timers.Item> alarms = timers.list("alarm");
        alpha = a;
        drawButton(c, now, w, hgt, bottomInset, a, alarms.isEmpty() ? null : alarms.get(0));
        drawTimerCards(c, now, w, a, timers.list("timer"));
        alpha = 255;
        ringingShown = rang != null;
        if (rang != null) {
            drawRinging(c, now, w, hgt, rang);
        } else if (open) {
            drawScreen(c, now, w, hgt, bottomInset);
        }
        text.setAlpha(255);
        text.setColor(INK);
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
        text.setColor(INK);
    }

    /** The clock page hosted in the landscape panel: no corner button or timer cards behind the card. */
    void drawScreenOnly(Canvas c, double now, int w, int hgt, int bottomInset) {
        hits.clear();
        alpha = 255;
        if (open) drawScreen(c, now, w, hgt, bottomInset);
        text.setAlpha(255);
        text.setColor(INK);
    }

    private void drawButton(Canvas c, double now, int w, int hgt, int bottomInset, int a, Timers.Item next) {
        float r = w * 0.068f, cx = w * 0.105f, cy = hgt - bottomInset - w * 0.105f;
        String t = swRunning ? fmtWatch(swElapsed(now), false) : next == null ? null : clock(next.at);
        text.setTextSize(w * 0.046f);
        float tw = t == null ? 0 : text.measureText(t) + r * 0.7f;
        RectF pill = new RectF(cx - r, cy - r, cx + r + tw, cy + r);
        button.set(pill.left - r * 0.3f, pill.top - r * 0.3f, pill.right + r * 0.3f, pill.bottom + r * 0.3f);
        fill.setColor(CARD);
        fill.setAlpha(a * 4 / 5);
        fill.setShadowLayer(w * 0.012f, 0, w * 0.004f, 0x55000000);
        c.drawRoundRect(pill, r, r, fill);
        fill.clearShadowLayer();
        ring.setStrokeWidth(w * 0.005f);
        ring.setColor(t != null || open ? PINK : 0xFFE8B4D0);
        ring.setAlpha(a);
        c.drawRoundRect(pill, r, r, ring);
        text.setAlpha(a);
        centered(c, swRunning ? "⏱" : "⏰", cx, cy, r * 0.95f, INK);
        if (t != null) {
            text.setAlpha(a);
            left(c, t, cx + r * 0.95f, cy, w * 0.046f, INK);
        }
        text.setAlpha(255);
        if (!ringing()) hit(button, "button", 0);
    }

    private void drawRinging(Canvas c, double now, int w, int hgt, Timers.Item it) {
        fill.setColor(0xB0141020);
        c.drawRect(0, 0, w, hgt, fill);
        // Portrait uses the width as before. In landscape the width alone would make the card taller than the
        // screen, so size it from a width that also fits the height and centre it.
        float rw = Math.min(w, hgt * 1.05f);
        float cw = rw * 0.84f, ch = rw * 0.95f, left = (w - cw) / 2;
        float top = rw == w ? hgt * 0.42f - ch / 2 : (hgt - ch) / 2;
        card.set(left, top, left + cw, top + ch);
        fill.setColor(CARD);
        c.drawRoundRect(card, rw * 0.06f, rw * 0.06f, fill);
        float pulse = (float) (0.5 + 0.5 * Math.sin(now * Math.PI * 2 * 1.2));
        ring.setStrokeWidth(rw * (0.008f + 0.008f * pulse));
        ring.setColor(PINK);
        ring.setAlpha((int) (140 + 115 * pulse));
        c.drawRoundRect(card, rw * 0.06f, rw * 0.06f, ring);
        text.setAlpha(255);
        text.setTextAlign(Paint.Align.CENTER);
        float cx = card.centerX();
        text.setTextSize(rw * 0.16f);
        text.setColor(INK);
        c.drawText("⏰", cx, top + ch * 0.25f, text);
        boolean alarm = it.kind.equals("alarm");
        text.setTextSize(rw * 0.12f);
        c.drawText(alarm ? clock(it.at) : "Time's up!", cx, top + ch * 0.47f, text);
        text.setTextSize(rw * 0.05f);
        String sub = alarm ? (it.label.isEmpty() ? "Alarm" : it.label) : (it.label.isEmpty() ? "Timer" : cap(it.label) + " timer");
        c.drawText(sub, cx, top + ch * 0.58f, text);
        float bw = cw * 0.7f, bh = rw * 0.17f;
        RectF stop = new RectF(cx - bw / 2, top + ch * 0.68f, cx + bw / 2, top + ch * 0.68f + bh);
        pill(c, stop, "Stop", PINK, WHITE, rw * 0.075f, false);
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
        fill.setColor(0xB0141020);
        c.drawRect(0, 0, w, hgt, fill);
        float m = w * 0.06f;
        boolean wide = hgt < w;
        card.set(m, hgt * (wide ? 0.06f : 0.12f), w - m,
                hgt - bottomInset - w * (wide ? 0.03f : 0.24f));
        fill.setColor(CARD);
        c.drawRoundRect(card, w * 0.05f, w * 0.05f, fill);
        hits.add(new Hit(new RectF(0, 0, w, hgt), "close", 0));        // beside the card: closes it (checked last)
        hits.add(0, new Hit(new RectF(card), "inside", 0));
        RectF bar = new RectF(card.left + w * 0.035f, card.top + w * 0.035f, card.right - w * 0.035f, card.top + w * 0.155f);
        fill.setColor(PALE);
        c.drawRoundRect(bar, bar.height() / 2, bar.height() / 2, fill);
        float tw = bar.width() / TABS.length;
        for (int i = 0; i < TABS.length; i++) {
            RectF seg = new RectF(bar.left + i * tw, bar.top, bar.left + (i + 1) * tw, bar.bottom);
            boolean on = TABS[i].equals(tab);
            if (on) {
                RectF in = new RectF(seg.left + w * 0.008f, seg.top + w * 0.008f, seg.right - w * 0.008f, seg.bottom - w * 0.008f);
                fill.setColor(PINK);
                c.drawRoundRect(in, in.height() / 2, in.height() / 2, fill);
            }
            centered(c, TAB_NAMES[i], seg.centerX(), seg.centerY(), w * 0.045f, on ? WHITE : INK);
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
                drawAlarmsTab(c, w, top);
        }
    }

    private void drawAlarmsTab(Canvas c, int w, float top) {
        List<Timers.Item> all = timers.list("alarm");
        float x = card.left + w * 0.07f, xr = card.right - w * 0.07f;
        left(c, "on this phone: they ring here", x, top + w * 0.02f, w * 0.036f, SOFT);
        float y = top + w * 0.06f, rowH = w * 0.17f;
        RectF[] row = bottomRow(w, 2);
        int fit = (int) Math.max(0, (row[0].top - w * 0.03f - y) / rowH);
        if (all.isEmpty()) left(c, "No alarms set.", x, y + rowH * 0.45f, w * 0.05f, SOFT);
        for (int i = 0; i < all.size() && i < fit; i++) {
            Timers.Item it = all.get(i);
            float ry = y + i * rowH;
            if (i > 0) {
                fill.setColor(PALE);
                c.drawRect(x, ry, xr, ry + w * 0.003f, fill);
            }
            left(c, clock(it.at), x, ry + rowH * 0.42f, w * 0.08f, INK);
            left(c, day(it.at) + (it.label.isEmpty() ? "" : " · " + it.label), x, ry + rowH * 0.8f, w * 0.038f, SOFT);
            float r = w * 0.05f, cx = xr - r, cy = ry + rowH / 2;
            fill.setColor(PALE);
            c.drawCircle(cx, cy, r, fill);
            centered(c, "✕", cx, cy, r, INK);
            hit(new RectF(cx - r * 1.6f, cy - r * 1.6f, cx + r * 1.6f, cy + r * 1.6f), "remove", it.id);
        }
        if (all.size() > fit) left(c, "and " + (all.size() - fit) + " more", x, y + fit * rowH + w * 0.02f, w * 0.036f, SOFT);
        pill(c, row[0], "+ Add", PINK, WHITE, w * 0.05f, false);
        pill(c, row[1], "Done", PALE, INK, w * 0.05f, false);
        hit(row[0], "add", 0);
        hit(row[1], "close", 0);
    }

    private void drawTimersTab(Canvas c, double now, int w, float top) {
        List<Timers.Item> ts = timers.list("timer");
        long ms = (long) (now * 1000);
        float x = card.left + w * 0.07f, xr = card.right - w * 0.07f;
        left(c, "on this phone: they ring here", x, top + w * 0.02f, w * 0.036f, SOFT);
        float y = top + w * 0.06f, rowH = w * 0.25f;
        RectF[] row = bottomRow(w, ts.size() > 1 ? 3 : 2);
        int fit = (int) Math.max(1, (row[0].top - w * 0.03f - y) / rowH);
        if (ts.isEmpty()) left(c, "No timers running.", x, y + w * 0.08f, w * 0.05f, SOFT);
        for (int i = 0; i < ts.size() && i < fit; i++) {
            Timers.Item t = ts.get(i);
            float ry = y + i * rowH;
            if (i > 0) {
                fill.setColor(PALE);
                c.drawRect(x, ry, xr, ry + w * 0.003f, fill);
            }
            long secs = secsLeft(t, ms);
            float rad = w * 0.032f, cy = ry + w * 0.07f;
            drawRing(c, x + rad, cy, rad, w * 0.01f, t.seconds > 0 ? Math.min(1f, secs / (float) t.seconds) : 1f,
                    t.paused ? SOFT : PINK, PALE, 255);
            int ink = t.paused ? SOFT : INK;
            left(c, name(t) + (t.paused ? " · paused" : ""), x + rad * 2 + w * 0.03f, cy, w * 0.045f, ink);
            right(c, fmtLeft(secs), xr, cy, w * 0.08f, ink);
            float gap = w * 0.025f, bw = (xr - x - 2 * gap) / 3, bt = ry + w * 0.125f, bh = w * 0.1f;
            RectF b1 = new RectF(x, bt, x + bw, bt + bh), b2 = new RectF(b1.right + gap, bt, b1.right + gap + bw, bt + bh),
                    b3 = new RectF(b2.right + gap, bt, xr, bt + bh);
            pill(c, b1, t.paused ? "Resume" : "Pause", PALE, INK, w * 0.042f, false);
            pill(c, b2, "+1 min", PALE, INK, w * 0.042f, false);
            pill(c, b3, "Cancel", PINK, WHITE, w * 0.042f, false);
            hit(b1, t.paused ? "resume" : "pause", t.id);
            hit(b2, "plus", t.id);
            hit(b3, "cancel", t.id);
        }
        if (ts.size() > fit) left(c, "and " + (ts.size() - fit) + " more", x, y + fit * rowH + w * 0.02f, w * 0.036f, SOFT);
        pill(c, row[0], "+ New", PINK, WHITE, w * 0.048f, false);
        hit(row[0], "new", 0);
        if (ts.size() > 1) {
            pill(c, row[1], "Cancel all", PINK, WHITE, w * 0.042f, false);
            hit(row[1], "cancel_all", 0);
        }
        pill(c, row[row.length - 1], "Done", PALE, INK, w * 0.048f, false);
        hit(row[row.length - 1], "close", 0);
    }

    private void drawTimerPicker(Canvas c, int w, float top) {
        float x = card.left + w * 0.07f, xr = card.right - w * 0.07f;
        left(c, "New timer", x, top + w * 0.02f, w * 0.036f, SOFT);
        float gap = w * 0.02f, cw = (xr - x - 4 * gap) / 5, pt = top + w * 0.07f, ph = w * 0.09f;
        for (int i = 0; i < PRESETS.length; i++) {
            RectF r = new RectF(x + i * (cw + gap), pt, x + i * (cw + gap) + cw, pt + ph);
            boolean on = PRESETS[i] == newSecs;
            pill(c, r, PRESETS[i] / 60 + "m", on ? PINK : PALE, on ? WHITE : INK, w * 0.042f, false);
            hit(r, "preset", PRESETS[i]);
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
                fill.setColor(PALE);
                c.drawRoundRect(r, w * 0.04f, w * 0.04f, fill);
                centered(c, k == 0 ? "▲" : "▼", r.centerX(), r.centerY(), w * 0.05f, INK);
                hit(r, (k == 0 ? "up:" : "down:") + acts[i], 0);
            }
            centered(c, vals[i], colX, cy, w * 0.12f, INK);
            centered(c, units[i], colX, cy + off + bh + w * 0.04f, w * 0.032f, SOFT);
        }
        for (int i = 0; i < 2; i++) centered(c, ":", cx + (i - 0.5f) * dx, cy - w * 0.01f, w * 0.12f, INK);
        RectF[] row = bottomRow(w, 2);
        pill(c, row[0], "Back", PALE, INK, w * 0.05f, false);
        pill(c, row[1], "Start", PINK, WHITE, w * 0.05f, newSecs <= 0);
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
            centered(c, fmtWatch(t, true), card.centerX(), top + timeSize * 0.65f, timeSize, INK);
            bh = Math.min(w * 0.15f, avail * 0.23f);
            bt = top + avail * 0.44f;
            y = bt + bh + avail * 0.04f;
            rowH = avail * 0.12f;
        } else {
            centered(c, fmtWatch(t, true), card.centerX(), top + w * 0.14f, timeBase, INK);
            bt = top + w * 0.28f;
            bh = w * 0.15f;
            y = bt + bh + w * 0.05f;
            rowH = w * 0.075f;
        }
        float bw = (xr - x - gap) / 2;
        RectF go = new RectF(x, bt, x + bw, bt + bh), other = new RectF(go.right + gap, bt, xr, bt + bh);
        float buttonText = Math.min(w * 0.058f, bh * 0.46f);
        pill(c, go, swRunning ? "Stop" : t > 0 ? "Resume" : "Start", PINK, WHITE, buttonText, false);
        hit(go, swRunning ? "sw_stop" : "sw_start", 0);
        if (swRunning) {
            pill(c, other, "Lap", PALE, INK, buttonText, false);
            hit(other, "sw_lap", 0);
        } else {
            pill(c, other, "Reset", PALE, INK, buttonText, t <= 0);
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
            int ink = swRunning && i == 0 ? PINK : INK;
            left(c, "Lap " + n, x, cy, w * 0.04f, ink);
            centered(c, fmtWatch(split, true), card.centerX() + w * 0.02f, cy, w * 0.045f, ink);
            right(c, fmtWatch(total, true), xr, cy, w * 0.04f, SOFT);
            fill.setColor(PALE);
            c.drawRect(x, y + (i + 1) * rowH, xr, y + (i + 1) * rowH + w * 0.002f, fill);
        }
        if (shown.isEmpty())
            centered(c, swRunning ? "Lap marks the time without stopping." : "Keeps running when you close this.",
                    card.centerX(), y + w * 0.05f, w * 0.036f, SOFT);
        pill(c, row[0], "Done", PALE, INK, w * 0.05f, false);
        hit(row[0], "close", 0);
    }

    // ------------------------------------------------------------------ touch

    private Hit at(float x, float y) {
        if (ringingShown) return new Hit(new RectF(), "stop", 0);        // ringing: anywhere stops it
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
            case "add":
                pickAlarm();
                break;
            case "remove":
                Log.i(TAG, "alarm " + id + " cancelled on the screen");
                timers.remove(id);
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

    private void pickAlarm() {
        List<Timers.Item> all = timers.list("alarm");
        LocalTime t = all.isEmpty() ? LocalTime.of(7, 0)
                : Instant.ofEpochMilli(all.get(all.size() - 1).at).atZone(ZoneId.systemDefault()).toLocalTime();
        try {
            TimePickerDialog d = new TimePickerDialog(ctx, android.R.style.Theme_DeviceDefault_Light_Dialog_Alert,
                    (v, hh, mm) -> {
                        long at = Timers.nextAt(String.format(Locale.US, "%02d:%02d", hh, mm));
                        Timers.Item it = timers.add("alarm", at, 0, "");
                        Log.i(TAG, "alarm " + it.id + " set on the screen for " + clock(at));
                        open = true;
                        redraw.run();
                    }, t.getHour(), t.getMinute(), clock24);
            d.setTitle("New alarm");
            d.show();
        } catch (RuntimeException e) {
            Log.w(TAG, "no time picker", e);
        }
    }
}
