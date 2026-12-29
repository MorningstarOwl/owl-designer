package house.owl.nyx.face;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.Rect;
import android.graphics.Typeface;
import android.view.DisplayCutout;
import android.view.View;
import android.view.WindowInsets;

import java.util.Random;

/**
 * The quiet clock of kiosk mode on a phone you carry: big pink digits on black, the date, the next alarm and the owl, upright or
 * on its side. The bedroom app's ClockFace is its model, but that one hangs on the bedroom app's FaceView; the owl and the minute's
 * small shift (for the screen's sake) are the same. It sits in this package to borrow them.
 */
public final class BedsideClock extends View {
    /** By how dark it is, as on the bedroom clock. */
    public static final int[] DIGITS = {0xFFFFC6DE, 0xFFC98FAB, 0xFF8F5F78}, QUIET = {0xFFB98BA3, 0xFF8E6378, 0xFF6B4A5B};

    private final Paint text = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Owl owl = new Owl();
    private final Random rng = new Random();
    private final Rect bounds = new Rect();
    private final Typeface regular, medium;
    private String time = "", half = "", date = "", alarm = "";
    private int level;
    private long minute, nextBlink;
    private boolean buttons, still, blinking, panel;
    private int side;
    private final Runnable open = () -> {
        blinking = false;
        invalidate();
    };

    public BedsideClock(Context c) {
        super(c);
        setBackgroundColor(0xFF000000);
        regular = font(c, 400);
        medium = font(c, 500);
    }

    /** Fredoka (assets/fonts, OFL), for the digits only; the phone's own if it can't be read. */
    private static Typeface font(Context c, int weight) {
        try {
            Typeface t = new Typeface.Builder(c.getAssets(), "fonts/Fredoka.ttf").setFontVariationSettings("'wght' " + weight).build();
            if (t != null) return t;
        } catch (RuntimeException e) {
            // the phone's own, then
        }
        return Typeface.create("sans-serif", Typeface.NORMAL);
    }

    /** `half`: AM or PM, or nothing; there is only room for it sideways. `buttons`: there are some over the lower edge, so it stays free. */
    public void show(long minute, String time, String half, String date, String alarm, int level, boolean buttons, boolean still) {
        this.still = still;
        if (minute == this.minute && level == this.level && buttons == this.buttons && time.equals(this.time) && half.equals(this.half) && date.equals(this.date) && alarm.equals(this.alarm)) return;
        this.minute = minute;
        this.time = time;
        this.half = half;
        this.date = date;
        this.alarm = alarm;
        this.level = level;
        this.buttons = buttons;
        invalidate();
    }

    /** `panel`: there is one, under the time when upright; on its side it takes `side` pixels at the right. */
    public void beside(boolean panel, int side) {
        if (panel == this.panel && side == this.side) return;
        this.panel = panel;
        this.side = side;
        invalidate();
    }

    /** Now and then, while it is light and things may move. */
    public void blink(long now) {
        if (level > 0 || still || now < nextBlink) return;
        if (nextBlink > 0) {
            blinking = true;
            invalidate();
            postDelayed(open, 150);
        }
        nextBlink = now + 5000 + rng.nextInt(9000);
    }

    @Override
    protected void onDraw(Canvas c) {
        int w = getWidth() - side, h = getHeight();
        boolean up = h > getWidth(), small = panel && up;
        float[] shift = ClockMode.shift(minute);
        c.save();
        c.translate(shift[0], shift[1]);

        // each digit in a slot of its own width, so the time stands still when a narrow 1 comes or goes
        text.setTypeface(level == 0 ? medium : regular);
        text.setTextSize(100);
        float slot = 0;
        for (char d = '0'; d <= '9'; d++) slot = Math.max(slot, text.measureText(String.valueOf(d)));
        float colon = text.measureText(":") * 1.1f;
        text.getTextBounds("0", 0, 1, bounds);
        float tall = bounds.height();
        text.setTextSize(12);
        float beside = up || half.isEmpty() ? 0 : text.measureText("PM") + 4;
        float margin = Math.max(up ? 0 : cutout(), Math.min(w, h) * .06f) + ClockMode.SHIFT_X;
        float k = Math.min((w - 2 * margin) / (4 * slot + colon + 2 * beside), h * (small ? .1f : up ? .3f : .5f) / tall);
        float base = small ? h * .185f : up ? h * .4f : panel ? h * .3f + tall * k / 2 : h * .1f + ClockMode.SHIFT_Y + tall * k, wide = 0;
        for (int i = 0; i < time.length(); i++) wide += (time.charAt(i) == ':' ? colon : slot) * k;
        float x = (w - wide) / 2;
        text.setTextAlign(Paint.Align.CENTER);
        text.setTextSize(100 * k);
        text.setColor(DIGITS[level]);
        for (int i = 0; i < time.length(); i++) {
            float cell = (time.charAt(i) == ':' ? colon : slot) * k;
            c.drawText(time, i, i + 1, x + cell / 2, base, text);
            x += cell;
        }
        text.setColor(QUIET[level]);
        if (beside > 0) {
            text.setTextAlign(Paint.Align.LEFT);
            text.setTextSize(12 * k);
            c.drawText(half, x + 4 * k, base, text);
        }

        // its branch grows in from the right edge, and past it: the shift must not show the end
        float os = Math.min(w, h) / 1080f * (up ? 1.55f : 1.2f), ox = w - (Owl.BRANCH_END * os - ClockMode.SHIFT_X - 2);
        if (!buttons) {
            c.save();
            c.translate(ox, h * .92f - Owl.FEET * os);
            c.scale(os, os);
            owl.draw(c, QUIET[level], level > 0, blinking);
            c.restore();
        }

        // in the dark the date can wait: the less light, the better
        text.setTypeface(Typeface.create("sans-serif", Typeface.NORMAL));
        text.setTextAlign(Paint.Align.CENTER);
        boolean dated = level < 2;
        if (small) line(c, alarm, w / 2f, base + h * .034f, w * .045f, w - 2 * margin);
        else if (up) {
            float s = w * .062f, y = base + s * 2.4f;
            if (dated) {
                line(c, date, w / 2f, y, s, w - 2 * margin);
                y += s * 1.6f;
            }
            line(c, alarm, w / 2f, y, s, w - 2 * margin);
        } else if (panel) {
            float s = h * .055f, y = base + s * 2;
            if (dated) {
                line(c, date, w / 2f, y, s, w - 2 * margin);
                y += s * 1.5f;
            }
            line(c, alarm, w / 2f, y, s, w - 2 * margin);
        } else if (!buttons) line(c, dated ? date + "  ·  " + alarm : alarm, w / 2f, h * .82f, h * .06f, 2 * (ox - h * .03f - w / 2f));
        c.restore();
    }

    private void line(Canvas c, String s, float x, float y, float size, float room) {
        text.setTextSize(size);
        float is = text.measureText(s);
        if (is > room) text.setTextSize(size * room / is);
        c.drawText(s, x, y, text);
    }

    /** The camera's strip, on either side: the digits stay clear of it whichever way the phone lies. */
    private float cutout() {
        WindowInsets in = getRootWindowInsets();
        DisplayCutout d = in == null ? null : in.getDisplayCutout();
        return d == null ? 0 : Math.max(d.getSafeInsetLeft(), d.getSafeInsetRight());
    }
}
