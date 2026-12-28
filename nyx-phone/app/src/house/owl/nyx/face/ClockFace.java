package house.owl.nyx.face;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.Rect;
import android.graphics.Typeface;
import android.text.Layout;
import android.text.SpannableStringBuilder;
import android.text.StaticLayout;
import android.text.TextPaint;
import android.view.DisplayCutout;
import android.view.View;
import android.view.WindowInsets;

import java.time.ZonedDateTime;
import java.time.format.DateTimeFormatter;
import java.util.Locale;
import java.util.Random;

/**
 * Alarm clock mode's face: big pink Fredoka digits on black, a quiet line (the date, the next alarm, a running timer)
 * and the owl in the corner. It takes whatever room it's given: the whole screen, or the left half beside the menu.
 *
 * <p>FaceView stays the one that thinks (its tick runs on without a window): it holds the captions,
 * the alarms and how dim the clock should be, and calls {@link #tick} for this view to redraw when something changed.
 * The whole picture moves a little every minute (ClockMode.shift), for the AMOLED's sake.
 */
public final class ClockFace extends View {
    /** By how dark it is: day, night hours with a light on, dark. */
    private static final int[] DIGITS = {0xFFFFC6DE, 0xFFC98FAB, 0xFF8F5F78}, QUIET = {0xFFB98BA3, 0xFF8E6378, 0xFF6B4A5B};

    private final FaceView face;
    private final Runnable tapped;
    private final TextPaint text = new TextPaint(Paint.ANTI_ALIAS_FLAG);
    private final Owl owl = new Owl();
    private final Random rng = new Random();
    private final Rect bounds = new Rect();
    private String lastKey;
    private double nextBlink;
    private boolean blinking;
    private final Runnable blinkOver = () -> {
        blinking = false;
        invalidate();
    };

    public ClockFace(Context c, FaceView face, Runnable tapped) {
        super(c);
        this.face = face;
        this.tapped = tapped;
        setBackgroundColor(0xFF000000);
        setClickable(true);
        setOnClickListener(v -> this.tapped.run());
        setSoundEffectsEnabled(false);
        setContentDescription("Clock. Tap for the menu.");
    }

    /** FaceView's tick: redraw if anything shown changed. Returns the ticks a second it wants. */
    int tick(double now) {
        int level = face.clockLevel();
        String key = (long) (now / 60) + "|" + level + "|" + face.clockLine(now) + "|" + face.clockCaption(now);
        if (!key.equals(lastKey)) {
            lastKey = key;
            invalidate();
        }
        if (level == 0 && now >= nextBlink && isShown()) {
            if (nextBlink > 0) {
                blinking = true;
                invalidate();
                postDelayed(blinkOver, 150);
            }
            nextBlink = now + 5 + rng.nextInt(9);
        }
        return face.alarmUi() != null && face.alarmUi().counting() ? 4 : 1;
    }

    @Override
    protected void onDraw(Canvas c) {
        double now = System.currentTimeMillis() / 1000.0;
        int w = getWidth(), h = getHeight(), level = face.clockLevel();
        boolean half = w < h * 1.5f;
        float u = Math.min(h, w * 1.1f);                    // what things are measured by: the height, or less when upright
        Typeface font = Skin.fredoka(getContext(), level == 0);
        text.setTypeface(font);
        float[] shift = ClockMode.shift((long) (now / 60));
        c.save();
        c.translate(shift[0], shift[1]);

        // the digits: each in a slot of its own width, so the time stands still when a narrow 1 comes or goes
        ZonedDateTime t = ZonedDateTime.now();
        int hh = t.getHour();
        boolean c24 = face.clock24();
        String time = c24 ? String.format(Locale.US, "%02d:%02d", hh, t.getMinute())
                : String.format(Locale.US, "%d:%02d", hh % 12 == 0 ? 12 : hh % 12, t.getMinute());
        String half12 = c24 || half ? "" : hh < 12 ? "AM" : "PM";
        text.setTextSize(100);
        float slot = 0;
        for (char d = '0'; d <= '9'; d++) slot = Math.max(slot, text.measureText(String.valueOf(d)));
        float colon = text.measureText(":") * 1.1f, small = 12;
        text.getTextBounds("0", 0, 1, bounds);
        float tall = bounds.height();
        text.setTextSize(small);
        float apm = half12.isEmpty() ? 0 : text.measureText("PM") + 4;
        float margin = Math.max(cutout(), h * 0.05f) + ClockMode.SHIFT_X;
        float size = Math.min((w - 2 * margin) / (4 * slot + colon + apm), h * 0.53f / tall) * 100;
        float k = size / 100, base = half ? h * 0.46f : h * 0.075f + ClockMode.SHIFT_Y + tall * k;
        float wide = 0;
        for (int i = 0; i < time.length(); i++) wide += (time.charAt(i) == ':' ? colon : slot) * k;
        float x = (w - wide - apm * k) / 2;
        text.setTextAlign(Paint.Align.CENTER);
        text.setTextSize(size);
        text.setColor(DIGITS[level]);
        for (int i = 0; i < time.length(); i++) {
            float cell = (time.charAt(i) == ':' ? colon : slot) * k;
            c.drawText(time, i, i + 1, x + cell / 2, base, text);
            x += cell;
        }
        if (!half12.isEmpty()) {
            text.setTextAlign(Paint.Align.LEFT);
            text.setTextSize(small * k);
            text.setColor(QUIET[level]);
            c.drawText(half12, x + 4 * k, base, text);
        }

        // the owl, its branch growing in from the right edge (and past it: the shift must not show the end)
        float os = u / 1080f * (half ? 1.1f : 1.25f), ox = w - (Owl.BRANCH_END * os - ClockMode.SHIFT_X - 2);
        float oy = h * 0.93f - Owl.FEET * os;
        c.save();
        c.translate(ox, oy);
        c.scale(os, os);
        owl.draw(c, QUIET[level], level > 0, blinking);
        c.restore();

        // the words: a conversation's caption while there is one, else the quiet line
        CharSequence said = face.clockCaption(now);
        if (said.length() > 0) {
            float top = base + h * 0.04f, bottom = half ? oy - h * 0.01f : h * 0.96f;
            float left = margin, right = half ? w - margin : ox - h * 0.02f;
            caption(c, said, left, top, right, bottom, u * 0.058f, level);
        } else {
            String line = face.clockLine(now);
            text.setTextAlign(Paint.Align.CENTER);
            text.setColor(QUIET[level]);
            float ls = u * (half ? 0.048f : 0.061f), room = w - 2 * margin, cx = w / 2f;
            if (!half) room = 2 * (ox - h * 0.03f - cx);
            text.setTextSize(ls);
            float lw = text.measureText(line);
            if (lw > room) text.setTextSize(ls * room / lw);
            c.drawText(line, cx, half ? base + u * 0.13f : h * 0.815f, text);
        }
        c.restore();
    }

    /** What's being said, centred in its room; a long answer shows its latest lines. */
    private void caption(Canvas c, CharSequence said, float left, float top, float right, float bottom, float size,
                         int level) {
        text.setTextAlign(Paint.Align.LEFT);
        text.setColor(DIGITS[level]);
        text.setTextSize(size);
        int tw = (int) (right - left);
        StaticLayout lay = layout(said, tw);
        int lines = Math.max(1, (int) ((bottom - top) / (lay.getHeight() / (float) lay.getLineCount())));
        if (lay.getLineCount() > lines) {
            int from = lay.getLineStart(lay.getLineCount() - lines);
            lay = layout(said.subSequence(from, said.length()), tw);
        }
        c.save();
        c.translate(left, top + (bottom - top - lay.getHeight()) / 2);
        lay.draw(c);
        c.restore();
    }

    private StaticLayout layout(CharSequence s, int width) {
        return StaticLayout.Builder.obtain(s, 0, s.length(), text, width)
                .setAlignment(Layout.Alignment.ALIGN_CENTER).build();
    }

    /** The camera's strip, on either side: the digits stay clear of it whichever way the phone lies. */
    private float cutout() {
        WindowInsets wi = getRootWindowInsets();
        DisplayCutout d = wi == null ? null : wi.getDisplayCutout();
        return d == null ? 0 : Math.max(d.getSafeInsetLeft(), d.getSafeInsetRight());
    }

    static String date() {
        return ZonedDateTime.now().format(DateTimeFormatter.ofPattern("EEE, MMM d", Locale.US));
    }

    /** Yours in the quiet colour over hers. */
    static CharSequence words(String heard, String caption, int level) {
        SpannableStringBuilder b = new SpannableStringBuilder();
        if (heard != null && !heard.isEmpty()) {
            b.append(heard);
            b.setSpan(new android.text.style.ForegroundColorSpan(QUIET[level]), 0, b.length(), 0);
            b.setSpan(new android.text.style.RelativeSizeSpan(0.85f), 0, b.length(), 0);
        }
        if (caption != null && !caption.isEmpty()) {
            if (b.length() > 0) b.append("\n");
            b.append(caption);
        }
        return b;
    }
}
