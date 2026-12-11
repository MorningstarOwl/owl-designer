package house.owl.nyx.face;

import android.graphics.Canvas;
import android.graphics.LinearGradient;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.RectF;
import android.graphics.Shader;
import android.graphics.Typeface;

import java.util.Calendar;
import java.util.Locale;
import java.util.Map;

/**
 * The band across the top, a port of owl-avatar's Ribbon: the weather on the left, the time in the middle, her mood
 * on the right, with the same small pastel icons. Drawn in the avatar's 480-wide space, H tall.
 */
final class Ribbon {
    static final float H = 44;
    private static final Map<String, String> WEATHER_ICON = Map.ofEntries(
            Map.entry("sunny", "sunny"), Map.entry("clear-night", "clear-night"),
            Map.entry("partlycloudy", "partlycloudy"), Map.entry("cloudy", "cloudy"), Map.entry("fog", "fog"),
            Map.entry("rainy", "rainy"), Map.entry("pouring", "rainy"), Map.entry("lightning", "lightning"),
            Map.entry("lightning-rainy", "lightning"), Map.entry("snowy", "snowy"), Map.entry("snowy-rainy", "snowy"),
            Map.entry("hail", "snowy"), Map.entry("windy", "windy"), Map.entry("windy-variant", "windy"));
    private static final Map<String, String> MOOD_ICON = Map.of("happy", "heart", "cozy", "cup", "sleepy", "moon",
            "playful", "star", "shy", "heart", "excited", "sparkle", "bored", "cloud");

    private final Paint band = new Paint();
    private final Paint text = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Path path = new Path();
    private final RectF r = new RectF();
    private final boolean clock24;

    Ribbon(boolean clock24) {
        this.clock24 = clock24;
        band.setShader(new LinearGradient(0, 0, 0, H, 0xAF181E2C, 0x87181E2C, Shader.TileMode.CLAMP));
        text.setColor(Fx.WHITE);
        text.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
    }

    /** weather: HA's condition and temperature (or null); mood: a word (or null). */
    void draw(Canvas c, double now, String condition, Double temp, String mood, boolean night) {
        c.drawRect(-20, 0, Rig.W + 20, H, band);          // past both edges: the screen drifts a few px
        p.setStyle(Paint.Style.FILL);
        p.setColor(Fx.PINK);
        p.setAlpha(210);
        c.drawRect(-20, H - 2, Rig.W + 20, H, p);
        Calendar cal = Director.calendar(now);
        int hh = cal.get(Calendar.HOUR_OF_DAY), mm = cal.get(Calendar.MINUTE);
        String clock = clock24 ? String.format(Locale.US, "%02d:%02d", hh, mm)
                : String.format(Locale.US, "%d:%02d", hh % 12 == 0 ? 12 : hh % 12, mm);
        float mid = (H - 2) / 2;
        text.setTextAlign(Paint.Align.CENTER);
        text.setTextSize(24);
        c.drawText(clock, Rig.W / 2, baseline(mid), text);
        text.setTextAlign(Paint.Align.LEFT);
        if (condition != null) {
            float x = 10;
            String icon = WEATHER_ICON.get(condition);
            if (icon != null) {
                icon(c, icon, night, x, mid - 15, 30);
                x += 36;
            }
            if (temp != null) {
                text.setTextSize(20);
                c.drawText(Math.round(temp) + "°", x, baseline(mid), text);
            }
        }
        if (mood != null) {
            text.setTextSize(18);
            float w = text.measureText(mood);
            float x = Rig.W - 12 - w;
            c.drawText(mood, x, baseline(mid), text);
            String icon = MOOD_ICON.get(mood.toLowerCase(Locale.US));
            if (icon != null) icon(c, icon, false, x - 6 - 30, mid - 15, 30);
        }
    }

    private float baseline(float mid) {
        Paint.FontMetrics fm = text.getFontMetrics();
        return mid - (fm.ascent + fm.descent) / 2;
    }

    private void circle(Canvas c, float x, float y, float rad, int color) {
        p.setStyle(Paint.Style.FILL);
        p.setColor(color);
        c.drawCircle(x, y, rad, p);
    }

    private void line(Canvas c, float x1, float y1, float x2, float y2, int color, float w) {
        p.setStyle(Paint.Style.STROKE);
        p.setStrokeCap(Paint.Cap.ROUND);
        p.setColor(color);
        p.setStrokeWidth(w);
        c.drawLine(x1, y1, x2, y2, p);
    }

    private void sun(Canvas c, float cx, float cy, float rad) {
        for (int i = 0; i < 8; i++) {
            double a = Math.PI / 4 * i;
            line(c, cx + rad * 1.35f * (float) Math.cos(a), cy + rad * 1.35f * (float) Math.sin(a),
                    cx + rad * 1.75f * (float) Math.cos(a), cy + rad * 1.75f * (float) Math.sin(a), Fx.GOLD, 2);
        }
        circle(c, cx, cy, rad, Fx.GOLD);
    }

    private void moon(Canvas c, float cx, float cy, float rad) {
        path.reset();
        path.addCircle(cx, cy, rad, Path.Direction.CW);
        Path bite = new Path();
        bite.addCircle(cx + rad * 0.55f, cy - rad * 0.35f, rad * 0.85f, Path.Direction.CW);
        path.op(bite, Path.Op.DIFFERENCE);
        p.setStyle(Paint.Style.FILL);
        p.setColor(Fx.rgb(255, 236, 170));
        c.drawPath(path, p);
    }

    private void cloud(Canvas c, float cx, float cy, float rad, int col) {
        circle(c, cx - rad * 0.55f, cy + rad * 0.15f, rad * 0.55f, col);
        circle(c, cx + rad * 0.1f, cy - rad * 0.2f, rad * 0.72f, col);
        circle(c, cx + rad * 0.7f, cy + rad * 0.2f, rad * 0.5f, col);
        p.setStyle(Paint.Style.FILL);
        r.set(cx - rad * 0.55f, cy + rad * 0.1f, cx + rad * 0.7f, cy + rad * 0.7f);
        c.drawRoundRect(r, rad * 0.3f, rad * 0.3f, p);
    }

    private void star(Canvas c, float cx, float cy, float outer, float inner, int n) {
        path.reset();
        for (int i = 0; i < 2 * n; i++) {
            double a = Math.PI / n * i - Math.PI / 2;
            float rr = i % 2 == 0 ? outer : inner;
            float x = cx + rr * (float) Math.cos(a), y = cy + rr * (float) Math.sin(a);
            if (i == 0) path.moveTo(x, y); else path.lineTo(x, y);
        }
        path.close();
        p.setStyle(Paint.Style.FILL);
        p.setColor(Fx.GOLD);
        c.drawPath(path, p);
    }

    /** A small pastel weather or mood icon in a w-sized box at (x, y). */
    private void icon(Canvas c, String kind, boolean night, float x, float y, float W) {
        c.save();
        c.translate(x, y);
        float cc = W / 2;
        switch (kind) {
            case "sunny":
                sun(c, cc, cc, W * 0.22f);
                break;
            case "clear-night":
                moon(c, cc, cc, W * 0.34f);
                circle(c, W * 0.85f, W * 0.2f, W * 0.04f, Fx.WHITE);
                circle(c, W * 0.78f, W * 0.7f, W * 0.03f, Fx.WHITE);
                break;
            case "partlycloudy":
                if (night) moon(c, W * 0.62f, W * 0.35f, W * 0.24f);
                else sun(c, W * 0.62f, W * 0.35f, W * 0.16f);
                cloud(c, W * 0.42f, W * 0.6f, W * 0.32f, Fx.rgb(232, 236, 250));
                break;
            case "cloudy": case "fog": case "windy": case "rainy": case "lightning": case "snowy": {
                boolean top = kind.equals("rainy") || kind.equals("lightning") || kind.equals("snowy");
                int col = top ? Fx.rgb(205, 212, 232) : Fx.rgb(232, 236, 250);
                if (kind.equals("fog")) {
                    float[] ys = {0.35f, 0.55f, 0.75f};
                    for (int i = 0; i < 3; i++) {
                        line(c, W * (0.12f + 0.08f * i), W * ys[i], W * (0.88f - 0.06f * i), W * ys[i], Fx.rgb(220, 226, 240), 3);
                    }
                } else if (kind.equals("windy")) {
                    float[][] ls = {{0.35f, 0.75f}, {0.55f, 0.9f}, {0.75f, 0.6f}};
                    for (float[] l : ls) line(c, W * 0.1f, W * l[0], W * l[1], W * l[0], Fx.BLUE, 3);
                } else {
                    cloud(c, W * 0.5f, W * (top ? 0.38f : 0.5f), W * 0.36f, col);
                }
                if (kind.equals("rainy")) {
                    for (float xx : new float[]{0.3f, 0.5f, 0.7f}) line(c, W * xx, W * 0.72f, W * (xx - 0.06f), W * 0.94f, Fx.BLUE, 3);
                } else if (kind.equals("snowy")) {
                    float[][] fl = {{0.3f, 0.8f}, {0.5f, 0.9f}, {0.7f, 0.8f}};
                    for (float[] f : fl) circle(c, W * f[0], W * f[1], W * 0.06f, Fx.WHITE);
                } else if (kind.equals("lightning")) {
                    path.reset();
                    float[] pts = {0.55f, 0.62f, 0.38f, 0.82f, 0.5f, 0.82f, 0.42f, 1.0f, 0.66f, 0.74f, 0.53f, 0.74f};
                    path.moveTo(W * pts[0], W * pts[1]);
                    for (int i = 2; i < pts.length; i += 2) path.lineTo(W * pts[i], W * pts[i + 1]);
                    path.close();
                    p.setStyle(Paint.Style.FILL);
                    p.setColor(Fx.GOLD);
                    c.drawPath(path, p);
                }
                break;
            }
            case "heart":
                circle(c, W * 0.33f, W * 0.38f, W * 0.2f, Fx.PINK);
                circle(c, W * 0.67f, W * 0.38f, W * 0.2f, Fx.PINK);
                path.reset();
                path.moveTo(W * 0.15f, W * 0.46f); path.lineTo(W * 0.85f, W * 0.46f); path.lineTo(W * 0.5f, W * 0.86f);
                path.close();
                c.drawPath(path, p);
                break;
            case "star":
                star(c, cc, cc, W * 0.45f, W * 0.2f, 5);
                break;
            case "sparkle":
                star(c, cc, cc, W * 0.48f, W * 0.12f, 4);
                break;
            case "cup":
                p.setStyle(Paint.Style.FILL);
                p.setColor(Fx.CREAM);
                r.set(W * 0.2f, W * 0.35f, W * 0.68f, W * 0.8f);
                c.drawRoundRect(r, W * 0.1f, W * 0.1f, p);
                p.setStyle(Paint.Style.STROKE);
                p.setStrokeWidth(3);
                c.drawCircle(W * 0.72f, W * 0.55f, W * 0.12f, p);
                break;
            case "moon":
                moon(c, cc, cc, W * 0.34f);
                break;
            case "cloud":
                cloud(c, cc, cc, W * 0.36f, Fx.rgb(232, 236, 250));
                break;
            default:
                break;
        }
        c.restore();
    }
}
