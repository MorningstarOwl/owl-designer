package house.owl.nyx.face;

import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.RectF;
import android.graphics.Typeface;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.Set;

/**
 * Nyx's little effects, a port of owl-avatar's fx.py: music notes, steam, sparkles, hearts, crumbs, rain, snow, sun
 * glints, a sweat drop, zzz, a "!", the gum bubble and its pop, and the sparkle twirl over an outfit change. Drawn
 * as shapes in the avatar's 480x640 space (the canvas is already scaled to the screen), so they stay sharp.
 */
final class Fx {
    static final int PINK = rgb(255, 172, 206), ROSE = rgb(255, 128, 178), BLUE = rgb(160, 205, 255),
            LAVENDER = rgb(205, 180, 255), WHITE = rgb(255, 250, 252), GOLD = rgb(255, 224, 140),
            CREAM = rgb(255, 240, 225), TAN = rgb(214, 170, 120);
    private static final int[] PASTELS = {PINK, BLUE, LAVENDER};
    private static final Map<String, Double> RATE = new HashMap<>();

    static {
        String[] k = {"steam", "notes", "notes-lots", "sparkles", "hearts", "crumbs", "rain", "snow", "sunglints",
                "sweat", "zzz", "breath"};
        double[] v = {0.45, 0.75, 0.28, 0.35, 0.35, 0.12, 0.011, 0.14, 0.12, 2.6, 1.3, 0.35};
        for (int i = 0; i < k.length; i++) RATE.put(k[i], v[i]);
    }

    static int rgb(int r, int g, int b) {
        return 0xFF000000 | (r << 16) | (g << 8) | b;
    }

    /** A sprite: a shape drawn in a w x h box centred on the particle. */
    static final class Spr {
        final String kind;
        final float w, h, r;
        final int color, alpha;
        final boolean dbl;
        final String text;

        Spr(String kind, float w, float h, int color, int alpha, boolean dbl, String text) {
            this.kind = kind;
            this.w = w;
            this.h = h;
            this.r = w / 2;
            this.color = color;
            this.alpha = alpha;
            this.dbl = dbl;
            this.text = text;
        }
    }

    static Spr star(float r, int c) { return new Spr("star", 2 * r, 2 * r, c, 255, false, null); }
    static Spr heart(float w, int c) { return new Spr("heart", w, w, c, 255, false, null); }
    static Spr note(float w, int c, boolean dbl) { return new Spr("note", dbl ? w * 1.4f : w, w * 1.6f, c, 255, dbl, null); }
    static Spr blob(float r, int c, int a) { return new Spr("blob", 2 * r, 2 * r, c, a, false, null); }
    static Spr drop(float w, int c) { return new Spr("drop", w, w * 1.5f, c, 255, false, null); }
    static Spr streak(float h, int c) { return new Spr("streak", 3, h, c, 255, false, null); }
    static Spr flake(float r) { return new Spr("flake", 2 * r, 2 * r, WHITE, 255, false, null); }
    static Spr dot(float r, int c) { return new Spr("dot", 2 * r, 2 * r, c, 255, false, null); }
    static Spr splat(float w, float h) { return new Spr("splat", w, h, PINK, 255, false, null); }
    static Spr bang(float h, int c) { return new Spr("bang", h * 0.4f, h, c, 255, false, null); }
    static Spr text(String t, float size, int c) { return new Spr("text", size * 0.6f, size, c, 255, false, t); }

    /** One particle: moves from (x, y) by (vx, vy) px/s plus gravity and sway, fading in and out. */
    static final class P {
        Spr img;
        float x, y, vx, vy, g, sway, sf = 0.6f, grow0 = 1, grow1 = 1, fade = 0.25f;
        int alpha = 255;
        boolean pop;
        boolean stuck;              // there at once (no fade in), fading out at the end: the burst gum on her lips
        double t0, life;
        double fall = -1;           // landing on the ground this long after t0 (-1: never): it splashes or settles
        boolean back;               // behind her (it lands farther back than her feet): drawn before her
        float depth = 1;            // 0 far .. 1 near, for its size on the ground
    }

    private final Random rng = new Random();
    private final List<P> parts = new ArrayList<>();
    private final Map<String, Double> next = new HashMap<>();
    private final Set<Integer> seen = new HashSet<>();
    private int side = 1;
    private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Path path = new Path();
    private final RectF rect = new RectF();
    final Spr[] twirlStars = {star(16, GOLD), star(16, WHITE), star(16, PINK), star(16, LAVENDER)};

    Fx() {
        paint.setTypeface(Typeface.create("sans-serif", Typeface.BOLD));
    }

    boolean live() {
        return !parts.isEmpty();
    }

    /** The whole screen in the effects' space (the waist-up frames', mapped onto the tall screen): the weather (rain,
     * snow) falls over all of it, top to bottom, not just the 480x640 a waist-up frame covers. */
    private float fx0 = 0, fy0 = 0, fx1 = 480, fy1 = 640;
    /** The ground the setting has (its far edge gy0 down to the screen's bottom), what it is ("wet", "snow", "sand",
     * "floor" or null: no ground the weather lands on), and where her feet are on it: things landing above that are
     * behind her. */
    private float gy0 = Float.NaN, feetY = Float.NaN;
    private String ground;

    void ground(String kind, float far, float feet) {
        ground = kind;
        gy0 = far;
        feetY = feet;
    }

    /** Where a falling thing lands (a y on the ground, nearer ground more likely: it's more of the screen) or NaN. */
    private float landing() {
        if (ground == null || Float.isNaN(gy0) || gy0 >= fy1) return Float.NaN;
        return gy0 + (fy1 - gy0) * (float) Math.sqrt(rng.nextDouble());
    }

    private void lands(P p, float land) {
        if (Float.isNaN(land)) return;
        p.fall = (land - p.y) / p.vy;
        p.back = !Float.isNaN(feetY) && land < feetY;
        p.depth = (land - gy0) / Math.max(1, fy1 - gy0);
    }

    void field(float x0, float y0, float x1, float y1) {
        fx0 = x0;
        fy0 = y0;
        fx1 = x1;
        fy1 = y1;
    }

    void clear() {
        parts.clear();
        next.clear();
    }

    private double u(double lo, double hi) {
        return lo + (hi - lo) * rng.nextDouble();
    }

    void update(double now, List<Avatar.Effect> effects, List<Object[]> bursts) {
        Set<String> on = new HashSet<>();
        for (Avatar.Effect e : effects) {
            String key = e.name + "@" + e.x + "," + e.y;
            on.add(key);
            Double n = next.get(key);
            if (n == null || now >= n) {
                emit(e.name, e.x, e.y, now);
                double r = RATE.containsKey(e.name) ? RATE.get(e.name) : 1.0;
                if (e.name.equals("rain") || e.name.equals("snow")) r *= 480 / (fx1 - fx0);    // as dense on a wider field
                next.put(key, now + r * u(0.7, 1.3));
            }
        }
        next.keySet().retainAll(on);
        for (Object[] b : bursts) {
            int id = (int) b[0];
            if (seen.add(id)) burst((String) b[1], (float) b[2], (float) b[3], now);
        }
        if (seen.size() > 200) seen.clear();
        List<P> splashed = new ArrayList<>();
        for (P p : parts) {
            if (p.fall >= 0 && p.img.kind.equals("streak") && now - p.t0 >= p.fall) splashed.add(p);
        }
        parts.removeIf(p -> now - p.t0 >= p.life || splashed.contains(p));
        for (P p : splashed) splash(p, now);
    }

    /** A raindrop hitting the ground: a ripple spreading on it and a couple of droplets jumping up. */
    private void splash(P d, double now) {
        float x = (float) (d.x + d.vx * d.fall), y = (float) (d.y + d.vy * d.fall);
        float sz = 0.45f + 0.75f * d.depth;
        P r = add(new Spr("ripple", 30, 9, rgb(225, 240, 255), 255, false, null), x, y, now, 0.5);
        r.grow0 = 0.3f * sz; r.grow1 = 1.3f * sz; r.alpha = 220; r.fade = 0.5f; r.back = d.back;
        for (int i = 0; i < 2; i++) {
            P q = add(dot(2.2f * sz, rgb(225, 240, 255)), x + (float) u(-4, 4) * sz, y, now, 0.3);
            q.vx = (float) u(-40, 40) * sz; q.vy = (float) u(-70, -40) * sz; q.g = 520; q.alpha = 200; q.fade = 0.3f;
            q.back = d.back;
        }
    }

    private P add(Spr s, float x, float y, double now, double life) {
        P p = new P();
        p.img = s;
        p.x = x;
        p.y = y;
        p.t0 = now;
        p.life = life;
        parts.add(p);
        return p;
    }

    private void emit(String name, float ox, float oy, double now) {
        switch (name) {
            case "steam": {
                P p = add(blob(16, rgb(236, 240, 255), 255), ox + (float) u(-8, 8), oy, now, 2.8);
                p.vy = -40; p.sway = 8; p.sf = 0.5f; p.grow0 = 0.6f; p.grow1 = 1.8f; p.fade = 0.35f;
                break;
            }
            case "notes":
            case "notes-lots": {
                side = -side;
                int c = PASTELS[rng.nextInt(PASTELS.length)];
                P p = add(note(24, c, rng.nextDouble() < 0.4), ox + side * (float) u(100, 140), oy + (float) u(-30, 40), now, 3.0);
                p.vx = side * 8; p.vy = -40; p.sway = 8; p.sf = 0.7f; p.grow0 = 0.8f; p.grow1 = 1.1f;
                break;
            }
            case "sparkles":
            case "sunglints": {
                int[] cs = name.equals("sparkles") ? new int[]{GOLD, WHITE, PINK} : new int[]{GOLD, GOLD, WHITE};
                float w = name.equals("sparkles") ? 170 : 230;
                P p = add(star(9, cs[rng.nextInt(3)]), ox + (float) u(-w, w), oy + (float) u(-w * 0.8, w * 0.8), now, u(0.7, 1.1));
                p.pop = true; p.grow1 = (float) u(0.6, 1.3);
                break;
            }
            case "hearts": {
                P p = add(heart(18, rng.nextBoolean() ? PINK : ROSE), ox + (float) u(-20, 20), oy, now, 1.6);
                p.vx = (float) u(-10, 10); p.vy = -50; p.sway = 5; p.grow0 = 0.6f; p.grow1 = 1.1f;
                break;
            }
            case "crumbs": {
                P p = add(dot(2, TAN), ox + (float) u(-12, 12), oy, now, 0.7);
                p.vx = (float) u(-15, 15); p.vy = -10; p.g = 160; p.fade = 0.2f;
                break;
            }
            case "rain": {
                double life = (fy1 - fy0 + 60) / 720;                   // to the bottom of the screen
                P p = add(streak(26, rgb(200, 228, 255)), (float) u(fx0, fx1 + 60 * life), fy0 - 30, now, life);
                p.vx = -60; p.vy = 720; p.alpha = 190; p.fade = 0.05f;
                lands(p, landing());                                     // or on the ground, splashing
                break;
            }
            case "snow": {
                float vy = (float) u(38, 55);
                P p = add(flake(new int[]{3, 4, 5}[rng.nextInt(3)]), (float) u(fx0, fx1), fy0 - 10, now, (fy1 - fy0 + 20) / vy);
                p.vy = vy;
                lands(p, landing());
                if (p.fall >= 0) p.life = p.fall + SETTLE_S;                // it lies on the ground a while, melting p.sway = 14; p.sf = 0.25f; p.alpha = 230; p.fade = 0.05f;
                break;
            }
            case "sweat": {
                P p = add(drop(12, rgb(170, 215, 255)), ox, oy, now, 1.1);
                p.vy = 18; p.alpha = 230; p.fade = 0.3f;
                break;
            }
            case "zzz": {
                P p = add(text("z", 26, LAVENDER), ox, oy, now, 2.6);
                p.vx = 22; p.vy = -30; p.sway = 4; p.grow0 = 0.6f; p.grow1 = 1.3f;
                break;
            }
            case "breath": {
                P p = add(blob(12, WHITE, 160), ox + (float) u(-5, 5), oy, now, 1.4);
                p.vy = -30; p.sway = 4; p.grow0 = 0.5f; p.grow1 = 1.5f; p.alpha = 180;
                break;
            }
            default:
                break;
        }
    }

    private void burst(String name, float ox, float oy, double now) {
        switch (name) {
            case "sparkle-pop":
                for (int i = 0; i < 7; i++) {
                    double a = 2 * Math.PI * i / 7 + u(-0.3, 0.3);
                    int[] cs = {GOLD, WHITE, PINK};
                    P p = add(star(9, cs[rng.nextInt(3)]), ox + 30 * (float) Math.cos(a), oy + 30 * (float) Math.sin(a), now, 0.8);
                    p.vx = 70 * (float) Math.cos(a); p.vy = 70 * (float) Math.sin(a); p.pop = true; p.grow1 = 1.1f;
                }
                break;
            case "pop":
            case "gum-pop":                                          // gum-pop: the bubble, its gum left on her lips
                for (int i = 0; i < 10; i++) {
                    double a = 2 * Math.PI * i / 10;
                    P p = add(dot(4, PINK), ox, oy, now, 0.35);
                    p.vx = 170 * (float) Math.cos(a); p.vy = 170 * (float) Math.sin(a); p.fade = 0.3f;
                }
                if (name.equals("gum-pop")) {
                    P g = add(splat(44, 56), ox, oy + 14, now, 2.6);         // the gum, stuck over her lips
                    g.grow0 = 0.92f; g.fade = 0.35f; g.stuck = true;
                }
                add(star(22, WHITE), ox, oy, now, 0.3).pop = true;
                break;
            case "bang": {
                P p = add(bang(34, ROSE), ox, oy - 20, now, 0.9);
                p.pop = true; p.grow1 = 1.2f;
                break;
            }
            case "sweat":
                emit("sweat", ox, oy, now);
                break;
            case "hearts":
                for (int i = 0; i < 3; i++) emit("hearts", ox, oy, now);
                break;
            default:
                break;
        }
    }

    static final double SETTLE_S = 7;

    /** The particles behind her (back) or in front of her. */
    void draw(Canvas c, double now, boolean back) {
        for (P p : parts) {
            if (p.back != back) continue;
            double a = now - p.t0, u = a / p.life;
            if (p.fall >= 0 && a >= p.fall) {                        // landed: a flake lying on the ground, melting
                float x = (float) (p.x + p.vx * p.fall + p.sway * Math.sin(2 * Math.PI * p.sf * p.fall + p.x));
                float y = (float) (p.y + p.vy * p.fall);
                double k = 1 - (a - p.fall) / SETTLE_S;
                drawSprite(c, p.img, x, y, 0.5f + 0.5f * p.depth, (int) (p.alpha * Math.max(0, k)));
                continue;
            }
            float x = (float) (p.x + p.vx * a + p.sway * Math.sin(2 * Math.PI * p.sf * a + p.x));
            float y = (float) (p.y + p.vy * a + 0.5 * p.g * a * a);
            float sc;
            double k;
            if (p.pop) {
                sc = (float) (Math.sin(Math.PI * Math.min(1.0, u)) * p.grow1);
                k = 1.0;
            } else {
                sc = (float) (p.grow0 + (p.grow1 - p.grow0) * u);
                double f = p.fade;
                k = Math.min(1.0, Math.min(f > 0 && !p.stuck ? u / f : 1.0, f > 0 ? (1 - u) / f : 1.0));
            }
            if (sc <= 0.05 || k <= 0) continue;
            drawSprite(c, p.img, x, y, sc, (int) (p.alpha * Math.max(0, k)));
        }
    }

    /** One sprite centred at (x, y), scaled, with an overall alpha. */
    void drawSprite(Canvas c, Spr s, float x, float y, float sc, int alpha) {
        c.save();
        c.translate(x, y);
        c.scale(sc, sc);
        c.translate(-s.w / 2, -s.h / 2);
        float W = s.w, H = s.h;
        paint.setStyle(Paint.Style.FILL);
        switch (s.kind) {
            case "star": {
                float cx = W / 2, R = cx * 0.98f, q = cx * 0.22f;
                path.reset();
                for (int i = 0; i < 8; i++) {
                    double a = Math.PI / 4 * i - Math.PI / 2;
                    float rr = i % 2 == 0 ? R : q;
                    float px = cx + rr * (float) Math.cos(a), py = cx + rr * (float) Math.sin(a);
                    if (i == 0) path.moveTo(px, py); else path.lineTo(px, py);
                }
                path.close();
                fill(c, path, s.color, alpha);
                circle(c, cx, cx, q * 0.9f, WHITE, alpha);
                break;
            }
            case "heart": {
                float r = W * 0.26f;
                path.reset();
                path.addCircle(W * 0.29f, W * 0.32f, r, Path.Direction.CW);
                path.addCircle(W * 0.71f, W * 0.32f, r, Path.Direction.CW);
                path.moveTo(W * 0.05f, W * 0.40f);
                path.lineTo(W * 0.95f, W * 0.40f);
                path.lineTo(W * 0.5f, W * 0.92f);
                path.close();
                path.setFillType(Path.FillType.WINDING);
                fill(c, path, s.color, alpha);
                circle(c, W * 0.26f, W * 0.26f, W * 0.07f, WHITE, alpha);
                break;
            }
            case "note": {
                float hw = s.dbl ? W / 1.4f : W;      // the single note's width
                float[][] heads = s.dbl ? new float[][]{{hw * 0.28f, H * 0.80f}, {hw * 0.78f, H * 0.70f}}
                        : new float[][]{{W * 0.28f, H * 0.80f}};
                paint.setColor(s.color);
                paint.setAlpha(alpha);
                for (float[] hd : heads) {
                    rect.set(hd[0] - hw * 0.2f, hd[1] - H * 0.1f, hd[0] + hw * 0.2f, hd[1] + H * 0.1f);
                    c.drawOval(rect, paint);
                    paint.setStrokeWidth(Math.max(2f / 4, hw * 0.08f));
                    c.drawLine(hd[0] + hw * 0.17f, hd[1], hd[0] + hw * 0.17f, hd[1] - H * 0.62f, paint);
                }
                path.reset();
                if (s.dbl) {
                    float x1 = heads[0][0] + hw * 0.17f, x2 = heads[1][0] + hw * 0.17f;
                    path.moveTo(x1, H * 0.18f); path.lineTo(x2, H * 0.08f); path.lineTo(x2, H * 0.2f); path.lineTo(x1, H * 0.3f);
                } else {
                    float sx = heads[0][0] + W * 0.17f;
                    path.moveTo(sx, H * 0.18f); path.lineTo(sx + W * 0.36f, H * 0.38f); path.lineTo(sx + W * 0.3f, H * 0.46f); path.lineTo(sx, H * 0.3f);
                }
                path.close();
                fill(c, path, s.color, alpha);
                break;
            }
            case "blob": {
                float cx = W / 2;
                int a = (int) (s.alpha * 0.32f * alpha / 255f);
                for (int i = 6; i > 0; i--) circle(c, cx, cx, cx * i / 6f, s.color, a);
                break;
            }
            case "ripple": {                                          // a flat ring on the ground
                paint.setStyle(Paint.Style.STROKE);
                paint.setStrokeWidth(2.2f);
                paint.setColor(s.color);
                paint.setAlpha(alpha);
                rect.set(0, 0, W, H);
                c.drawOval(rect, paint);
                paint.setStyle(Paint.Style.FILL);
                break;
            }
            case "drop": {
                circle(c, W / 2, H * 0.68f, W * 0.42f, s.color, alpha);
                path.reset();
                path.moveTo(W / 2, 0); path.lineTo(W * 0.1f, H * 0.62f); path.lineTo(W * 0.9f, H * 0.62f); path.close();
                fill(c, path, s.color, alpha);
                circle(c, W * 0.38f, H * 0.66f, W * 0.12f, WHITE, alpha);
                break;
            }
            case "streak":
                paint.setColor(s.color);
                paint.setAlpha(alpha);
                paint.setStrokeWidth(1.5f);
                c.drawLine(W / 2, 0, W / 2, H, paint);
                break;
            case "flake": {
                float cx = W / 2;
                circle(c, cx, cx, cx * 0.55f, WHITE, alpha);
                paint.setColor(WHITE);
                paint.setAlpha(alpha);
                paint.setStrokeWidth(0.8f);
                for (int i = 0; i < 6; i++) {
                    double a = Math.PI / 3 * i;
                    c.drawLine(cx, cx, cx + cx * (float) Math.cos(a), cx + cx * (float) Math.sin(a), paint);
                }
                break;
            }
            case "dot":
                circle(c, W / 2, W / 2, W / 2, s.color, alpha);
                break;
            case "splat": {               // burst gum, goopy: a glossy film over her lips, two drips, a darker edge
                float[][] parts = {{0, 0, 0.32f}, {-0.30f, -0.10f, 0.16f}, {0.30f, -0.05f, 0.15f}, {-0.18f, 0.25f, 0.14f},
                        {0.20f, 0.27f, 0.13f}, {0, -0.28f, 0.12f}, {-0.40f, 0.15f, 0.09f}, {0.42f, 0.18f, 0.08f}};
                float[][] drips = {{-0.17f, 0.62f, 0.055f}, {0.13f, 0.48f, 0.045f}};   // dx x W, length x H, half width x W
                float cx = W / 2, cy = H * 0.28f, fh = W * 0.73f;
                c.saveLayerAlpha(-W, -H, 2 * W, 2 * H, alpha * 220 / 255);   // drawn solid, see-through as one
                for (int pass = 0; pass < 2; pass++) {
                    int col = pass == 0 ? rgb(235, 112, 170) : rgb(255, 165, 208);
                    int a = 255;
                    float grow = pass == 0 ? W * 0.035f : 0;
                    for (float[] q : parts) circle(c, cx + q[0] * W, cy + q[1] * fh, q[2] * W + grow, col, a);
                    for (float[] q : drips) {
                        float dx = cx + q[0] * W, y1 = cy + q[1] * H, hw = q[2] * W + grow;
                        paint.setColor(col);
                        paint.setAlpha(a);
                        c.drawRect(dx - hw, cy, dx + hw, y1, paint);
                        circle(c, dx, y1, q[2] * W * 1.5f + grow, col, a);
                    }
                }
                paint.setColor(rgb(255, 240, 248));
                paint.setAlpha(230);
                rect.set(cx - W * 0.22f, cy - fh * 0.28f, cx - W * 0.04f, cy - fh * 0.16f);
                c.drawOval(rect, paint);
                c.restore();
                break;
            }
            case "bang":
                paint.setColor(s.color);
                paint.setAlpha(alpha);
                rect.set(W * 0.3f, 0, W * 0.7f, H * 0.66f);
                c.drawRoundRect(rect, W * 0.2f, W * 0.2f, paint);
                circle(c, W / 2, H * 0.87f, W * 0.22f, s.color, alpha);
                break;
            case "text":
                paint.setColor(s.color);
                paint.setAlpha(alpha);
                paint.setTextSize(H);
                paint.setTextAlign(Paint.Align.CENTER);
                c.drawText(s.text, W / 2, H * 0.8f, paint);
                break;
            default:
                break;
        }
        c.restore();
    }

    private void fill(Canvas c, Path p, int color, int alpha) {
        paint.setColor(color);
        paint.setAlpha(alpha);
        c.drawPath(p, paint);
    }

    private void circle(Canvas c, float x, float y, float r, int color, int alpha) {
        paint.setColor(color);
        paint.setAlpha(alpha);
        c.drawCircle(x, y, r, paint);
    }

    /** The gum bubble at her lips, s = 0..1 of its full size. */
    void drawBubble(Canvas c, float ox, float oy, float s, float offX, float offY) {
        if (s <= 0.02f) return;
        float r = 5 + 38 * s;
        float cx = ox + offX, cy = oy + offY + r * 0.3f;          // hangs a little below her lips
        paint.setStyle(Paint.Style.FILL);
        circle(c, cx, cy, r, rgb(255, 150, 200), 215);
        paint.setStyle(Paint.Style.STROKE);
        paint.setStrokeWidth(Math.max(1f, r * 0.09f));
        paint.setColor(rgb(255, 190, 222));
        paint.setAlpha(255);
        c.drawCircle(cx, cy, r, paint);
        paint.setStyle(Paint.Style.FILL);
        paint.setColor(0xFFFFFFFF);
        paint.setAlpha(190);
        rect.set(cx - r * 0.6f, cy - r * 0.675f, cx - r * 0.6f + r * 0.375f, cy - r * 0.675f + r * 0.25f);
        c.drawOval(rect, paint);
    }

    /** The sparkle twirl over an outfit change, p = 0..1: sparkles spiral in around her, a pink flash halfway. */
    void drawTwirl(Canvas c, float p, float cx, float cy, RectF veilArea) {
        drawTwirl(c, p, cx, cy, 1, 1, veilArea);
    }

    /** The twirl's ring of stars, sx and sy times its usual size (for her whole body). */
    void drawTwirl(Canvas c, float p, float cx, float cy, float sx, float sy, RectF veilArea) {
        if (p < 0 || p > 1) return;
        double flash = Math.pow(Math.sin(Math.PI * p), 3);
        if (flash > 0.02) {
            paint.setStyle(Paint.Style.FILL);
            paint.setColor(rgb(255, 214, 236));
            paint.setAlpha((int) (215 * flash));
            c.drawRect(veilArea, paint);
        }
        int n = 16;
        for (int i = 0; i < n; i++) {
            double a = 2 * Math.PI * i / n + p * 2 * Math.PI * 1.4;
            double rr = 1 - 0.55 * p;
            float x = (float) (cx + 175 * sx * rr * Math.cos(a));
            float y = (float) (cy + 250 * sy * rr * Math.sin(a) * 0.9);
            float tw = (float) (0.6 + 0.4 * Math.sin(p * 25 + i * 1.7));
            drawSprite(c, twirlStars[i % twirlStars.length], x, y, tw, 255);
        }
    }
}
