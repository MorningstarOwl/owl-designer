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
 * Her alarms on the screen (the phone's own list, brain/Timers): a button in the bottom-left corner showing the next
 * alarm's time, which opens the alarm screen (each alarm with ✕ to cancel it, "Add alarm" with a time picker, Done);
 * and while one rings, a big card with Stop over everything ("Time's up!" for a timer). Running timers get a card
 * each above the button (0.8.28): a ring that empties, the label, the time left. Not on the ribbon. Drawn on
 * FaceView's canvas, above the night's dimming; FaceView gives it touches first.
 */
final class AlarmUi {
    private static final String TAG = "NyxAlarmUi";
    private final Context ctx;
    private final Timers timers;
    private final boolean clock24;
    private final Runnable redraw;

    private final Paint fill = new Paint(Paint.ANTI_ALIAS_FLAG), ring = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final TextPaint text = new TextPaint(Paint.ANTI_ALIAS_FLAG);
    private final RectF button = new RectF(), card = new RectF(), stop = new RectF(), add = new RectF(), done = new RectF();
    private final List<RectF> crosses = new ArrayList<>();
    private final List<Integer> crossIds = new ArrayList<>();

    boolean open;
    private double openedAt;
    private int down = NONE;
    private static final int NONE = 0, BUTTON = 1, STOP = 2, ADD = 3, DONE = 4, INSIDE = 5, CROSS0 = 100;
    private static final double IDLE_S = 45;

    AlarmUi(Context c, boolean clock24, Runnable redraw) {
        ctx = c;
        timers = Timers.get(c);
        this.clock24 = clock24;
        this.redraw = redraw;
        text.setColor(0xFF3A3150);
        ring.setStyle(Paint.Style.STROKE);
    }

    /** What's on show, for FaceView to know when to draw again. */
    String key(double now) {
        Timers.Item r = timers.ringingItem();
        List<Timers.Item> all = timers.list("alarm");
        StringBuilder b = new StringBuilder(open ? "open" : "shut").append(r == null ? "" : "ringing" + r.id);
        for (Timers.Item i : all) b.append('|').append(i.id).append('@').append(i.at);
        if (open) b.append('|').append((long) (now / 60));
        List<Timers.Item> ts = timers.list("timer");
        for (Timers.Item i : ts) b.append("|t").append(i.id);
        if (!ts.isEmpty()) b.append('|').append(left(ts.get(0), now));     // the countdown: a new second, a redraw
        return b.toString();
    }

    /** Timers are counting down (FaceView keeps the screen readable and ticks often enough to show every second). */
    boolean counting() {
        return !timers.list("timer").isEmpty();
    }

    /** Seconds left on a timer, as of now. */
    private static long left(Timers.Item t, double now) {
        return Math.max(0, (long) Math.ceil(t.at / 1000.0 - now - 0.05));
    }

    private static String fmtLeft(long secs) {
        long h = secs / 3600, m = secs / 60 % 60, s = secs % 60;
        return h > 0 ? String.format(Locale.US, "%d:%02d:%02d", h, m, s) : String.format(Locale.US, "%d:%02d", m, s);
    }

    boolean ringing() {
        return timers.ringingItem() != null;
    }

    /** Animating (the ringing card pulses). */
    boolean busy() {
        return ringing();
    }

    void show(boolean on, double now) {
        open = on;
        openedAt = now;
    }

    void tick(double now) {
        if (open && now - openedAt > IDLE_S) open = false;      // left open: it goes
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

    // ------------------------------------------------------------------ drawing

    void draw(Canvas c, double now, int w, int hgt, int bottomInset, boolean night) {
        crosses.clear();
        crossIds.clear();
        stop.setEmpty();
        add.setEmpty();
        done.setEmpty();
        card.setEmpty();
        int a = night ? 170 : 255;
        Timers.Item rang = timers.ringingItem();
        List<Timers.Item> all = timers.list("alarm");
        drawButton(c, w, hgt, bottomInset, a, all.isEmpty() ? null : all.get(0));
        drawTimers(c, now, w, a, timers.list("timer"));
        if (rang != null) {
            drawRinging(c, now, w, hgt, rang);
        } else if (open) {
            drawScreen(c, w, hgt, bottomInset, all);
        }
    }

    private void drawButton(Canvas c, int w, int hgt, int bottomInset, int a, Timers.Item next) {
        float r = w * 0.068f, cx = w * 0.105f, cy = hgt - bottomInset - w * 0.105f;
        String t = next == null ? null : clock(next.at);
        text.setTextSize(w * 0.046f);
        float tw = t == null ? 0 : text.measureText(t) + r * 0.7f;
        RectF pill = new RectF(cx - r, cy - r, cx + r + tw, cy + r);
        button.set(pill.left - r * 0.3f, pill.top - r * 0.3f, pill.right + r * 0.3f, pill.bottom + r * 0.3f);
        fill.setColor(0xFFFFF4FA);
        fill.setAlpha(a * 4 / 5);
        fill.setShadowLayer(w * 0.012f, 0, w * 0.004f, 0x55000000);
        c.drawRoundRect(pill, r, r, fill);
        fill.clearShadowLayer();
        ring.setStrokeWidth(w * 0.005f);
        ring.setColor(next != null || open ? 0xFFE07AB0 : 0xFFE8B4D0);
        ring.setAlpha(a);
        c.drawRoundRect(pill, r, r, ring);
        text.setTextAlign(Paint.Align.CENTER);
        text.setTextSize(r * 0.95f);
        text.setAlpha(a);
        Paint.FontMetrics fm = text.getFontMetrics();
        c.drawText("⏰", cx, cy - (fm.ascent + fm.descent) / 2, text);              // ⏰
        if (t != null) {
            text.setTextAlign(Paint.Align.LEFT);
            text.setTextSize(w * 0.046f);
            fm = text.getFontMetrics();
            c.drawText(t, cx + r * 0.95f, cy - (fm.ascent + fm.descent) / 2, text);
        }
    }

    private void drawRinging(Canvas c, double now, int w, int hgt, Timers.Item it) {
        fill.setColor(0xB0141020);
        c.drawRect(0, 0, w, hgt, fill);
        float cw = w * 0.84f, ch = w * 0.95f, left = (w - cw) / 2, top = hgt * 0.42f - ch / 2;
        card.set(left, top, left + cw, top + ch);
        fill.setColor(0xFFFFF4FA);
        c.drawRoundRect(card, w * 0.06f, w * 0.06f, fill);
        float pulse = (float) (0.5 + 0.5 * Math.sin(now * Math.PI * 2 * 1.2));
        ring.setStrokeWidth(w * (0.008f + 0.008f * pulse));
        ring.setColor(0xFFE07AB0);
        ring.setAlpha((int) (140 + 115 * pulse));
        c.drawRoundRect(card, w * 0.06f, w * 0.06f, ring);
        text.setAlpha(255);
        text.setTextAlign(Paint.Align.CENTER);
        float cx = card.centerX();
        text.setTextSize(w * 0.16f);
        c.drawText("⏰", cx, top + ch * 0.25f, text);
        boolean alarm = it.kind.equals("alarm");
        text.setTextSize(w * 0.12f);
        c.drawText(alarm ? clock(it.at) : "Time's up!", cx, top + ch * 0.47f, text);
        text.setTextSize(w * 0.05f);
        String sub = alarm ? (it.label.isEmpty() ? "Alarm" : it.label) : (it.label.isEmpty() ? "Timer" : cap(it.label) + " timer");
        c.drawText(sub, cx, top + ch * 0.58f, text);
        float bw = cw * 0.7f, bh = w * 0.17f;
        stop.set(cx - bw / 2, top + ch * 0.68f, cx + bw / 2, top + ch * 0.68f + bh);
        fill.setColor(0xFFE07AB0);
        c.drawRoundRect(stop, bh / 2, bh / 2, fill);
        text.setColor(0xFFFFFFFF);
        text.setTextSize(w * 0.075f);
        Paint.FontMetrics fm = text.getFontMetrics();
        c.drawText("Stop", cx, stop.centerY() - (fm.ascent + fm.descent) / 2, text);
        text.setColor(0xFF3A3150);
    }

    private static String cap(String s) {
        return s.isEmpty() ? s : s.substring(0, 1).toUpperCase(Locale.US) + s.substring(1);
    }

    /** The running timers' cards, stacked up from just above the alarm button (soonest at the bottom), at most 3. */
    private void drawTimers(Canvas c, double now, int w, int a, List<Timers.Item> ts) {
        if (ts.isEmpty()) return;
        float m = w * 0.04f, h = w * 0.15f, gap = w * 0.02f;
        float y = button.top - gap;
        int shown = Math.min(3, ts.size());
        if (ts.size() > shown) {
            text.setTextAlign(Paint.Align.CENTER);
            text.setTextSize(w * 0.036f);
            String more = "+ " + (ts.size() - shown) + " more";
            float tw = text.measureText(more) + w * 0.06f, th = w * 0.06f;
            RectF pill = new RectF(w / 2f - tw / 2, y - th, w / 2f + tw / 2, y);
            fill.setColor(0xFF181E2C);
            fill.setAlpha(a * 3 / 4);
            c.drawRoundRect(pill, th / 2, th / 2, fill);
            text.setColor(0xFFFFFAFC);
            text.setAlpha(a);
            Paint.FontMetrics fm = text.getFontMetrics();
            c.drawText(more, pill.centerX(), pill.centerY() - (fm.ascent + fm.descent) / 2, text);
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
            long secs = left(t, now);
            float rad = h * 0.32f, cx = r.left + h * 0.2f + rad, cy = r.centerY();
            ring.setStrokeWidth(w * 0.011f);
            ring.setStrokeCap(Paint.Cap.ROUND);
            ring.setColor(0xFF58596F);
            ring.setAlpha(a);
            c.drawCircle(cx, cy, rad, ring);
            float frac = t.seconds > 0 ? Math.min(1f, secs / (float) t.seconds) : 1f;
            if (frac > 0) {
                ring.setColor(0xFFFFACCE);
                ring.setAlpha(a);
                c.drawArc(new RectF(cx - rad, cy - rad, cx + rad, cy + rad), -90, 360 * frac, false, ring);
            }
            ring.setStrokeCap(Paint.Cap.BUTT);
            text.setColor(0xFFFFFAFC);
            text.setAlpha(a);
            text.setTextAlign(Paint.Align.RIGHT);
            text.setTextSize(h * 0.5f);
            Paint.FontMetrics fm = text.getFontMetrics();
            float clockX = r.right - h * 0.25f;
            String clock = fmtLeft(secs);
            c.drawText(clock, clockX, cy - (fm.ascent + fm.descent) / 2, text);
            float nameX = cx + rad + h * 0.2f, room = clockX - text.measureText(clock) - h * 0.15f - nameX;
            text.setTextAlign(Paint.Align.LEFT);
            text.setTextSize(h * 0.3f);
            fm = text.getFontMetrics();
            String name = t.label.isEmpty() ? "Timer" : cap(t.label);
            int fit = text.breakText(name, true, Math.max(0, room), null);
            c.drawText(name.substring(0, Math.max(0, fit)), nameX, cy - (fm.ascent + fm.descent) / 2, text);
        }
        text.setColor(0xFF3A3150);
        text.setAlpha(255);
    }

    private void drawScreen(Canvas c, int w, int hgt, int bottomInset, List<Timers.Item> all) {
        fill.setColor(0xB0141020);
        c.drawRect(0, 0, w, hgt, fill);
        float m = w * 0.06f;
        card.set(m, hgt * 0.16f, w - m, hgt - bottomInset - w * 0.24f);
        fill.setColor(0xFFFFF4FA);
        c.drawRoundRect(card, w * 0.05f, w * 0.05f, fill);
        text.setAlpha(255);
        text.setColor(0xFF3A3150);
        text.setTextAlign(Paint.Align.LEFT);
        text.setTextSize(w * 0.075f);
        float x = card.left + w * 0.07f, y = card.top + w * 0.15f;
        c.drawText("⏰  Alarms", x, y, text);
        text.setTextSize(w * 0.036f);
        text.setColor(0xFF8A7F99);
        c.drawText("on this phone: they ring here", x, y + w * 0.065f, text);
        y += w * 0.12f;

        float bh = w * 0.15f, rowH = w * 0.17f;
        float bottomButtons = card.bottom - w * 0.05f - bh;
        int fit = (int) Math.max(0, (bottomButtons - w * 0.04f - y) / rowH);
        Paint.FontMetrics fm;
        if (all.isEmpty()) {
            text.setTextSize(w * 0.05f);
            text.setColor(0xFF8A7F99);
            c.drawText("No alarms set.", x, y + rowH * 0.6f, text);
        }
        for (int i = 0; i < all.size() && i < fit; i++) {
            Timers.Item it = all.get(i);
            float ry = y + i * rowH;
            if (i > 0) {
                fill.setColor(0xFFEDE6F2);
                c.drawRect(x, ry, card.right - w * 0.07f, ry + w * 0.003f, fill);
            }
            text.setColor(0xFF3A3150);
            text.setTextSize(w * 0.08f);
            c.drawText(clock(it.at), x, ry + rowH * 0.62f, text);
            text.setTextSize(w * 0.038f);
            text.setColor(0xFF8A7F99);
            c.drawText(day(it.at) + (it.label.isEmpty() ? "" : " · " + it.label), x, ry + rowH * 0.88f, text);
            float r = w * 0.05f, cx = card.right - w * 0.07f - r, cy = ry + rowH / 2;
            fill.setColor(0xFFEDE6F2);
            c.drawCircle(cx, cy, r, fill);
            text.setColor(0xFF3A3150);
            text.setTextAlign(Paint.Align.CENTER);
            text.setTextSize(r * 1.0f);
            fm = text.getFontMetrics();
            c.drawText("✕", cx, cy - (fm.ascent + fm.descent) / 2, text);
            text.setTextAlign(Paint.Align.LEFT);
            crosses.add(new RectF(cx - r * 1.6f, cy - r * 1.6f, cx + r * 1.6f, cy + r * 1.6f));
            crossIds.add(it.id);
        }
        if (all.size() > fit) {
            text.setTextSize(w * 0.036f);
            text.setColor(0xFF8A7F99);
            c.drawText("and " + (all.size() - fit) + " more", x, y + fit * rowH + w * 0.03f, text);
        }

        float gap = w * 0.04f, bw = (card.width() - w * 0.14f - gap) / 2;
        add.set(x, bottomButtons, x + bw, bottomButtons + bh);
        done.set(add.right + gap, bottomButtons, add.right + gap + bw, bottomButtons + bh);
        fill.setColor(0xFFE07AB0);
        c.drawRoundRect(add, bh / 2, bh / 2, fill);
        fill.setColor(0xFFEDE6F2);
        c.drawRoundRect(done, bh / 2, bh / 2, fill);
        text.setTextAlign(Paint.Align.CENTER);
        text.setTextSize(w * 0.05f);
        fm = text.getFontMetrics();
        text.setColor(0xFFFFFFFF);
        c.drawText("+ Add alarm", add.centerX(), add.centerY() - (fm.ascent + fm.descent) / 2, text);
        text.setColor(0xFF3A3150);
        c.drawText("Done", done.centerX(), done.centerY() - (fm.ascent + fm.descent) / 2, text);
    }

    // ------------------------------------------------------------------ touch

    private int at(float x, float y) {
        if (!stop.isEmpty()) return STOP;                                 // ringing: anywhere stops it
        if (open) {
            for (int i = 0; i < crosses.size(); i++) if (crosses.get(i).contains(x, y)) return CROSS0 + i;
            if (add.contains(x, y)) return ADD;
            if (done.contains(x, y)) return DONE;
            if (card.contains(x, y)) return INSIDE;
            return DONE;                                                  // beside the card: closes it
        }
        if (!button.isEmpty() && button.contains(x, y)) return BUTTON;
        return NONE;
    }

    /** A press began at (x, y): true if it's ours (then up() gets its end). */
    boolean down(float x, float y) {
        down = at(x, y);
        return down != NONE;
    }

    void up(float x, float y, double now) {
        int what = down;
        down = NONE;
        if (what == NONE) return;
        if (what != STOP && what != DONE && what != at(x, y)) return;  // slid off it
        openedAt = now;
        if (what == STOP) {
            Log.i(TAG, "stopped on the screen");
            timers.hush();
        } else if (what == BUTTON) {
            open = true;
        } else if (what == DONE) {
            open = false;
        } else if (what == ADD) {
            pick();
        } else if (what >= CROSS0 && what - CROSS0 < crossIds.size()) {
            int id = crossIds.get(what - CROSS0);
            Log.i(TAG, "alarm " + id + " cancelled on the screen");
            timers.remove(id);
        }
        redraw.run();
    }

    private void pick() {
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
