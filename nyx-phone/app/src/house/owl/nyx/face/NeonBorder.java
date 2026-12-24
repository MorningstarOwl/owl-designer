package house.owl.nyx.face;

import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.PathMeasure;
import android.graphics.RectF;

import java.util.ArrayList;
import java.util.List;
import java.util.Random;

/**
 * Her "I'm listening" (0.8.40, in place of the spoken "Huh?"): the screen's edge flashes neon pink the moment she
 * hears "Hey Nyx" (or a tap), with a burst of sparkles all the way round, then keeps a soft shimmering glow and a
 * running glint while she listens, and fades when she stops. Silent, so it can't talk over you.
 *
 * Drawn last, over everything, in screen pixels, following the display's rounded corners.
 */
final class NeonBorder {
    private static final int HOT = 0xFF2EC4, NEON = 0xFF5FD2, SOFT = 0xFFA6E6, WHITE = 0xFFFFFF, VIOLET = 0xD08CFF;
    private static final int[] SPARK = {WHITE, WHITE, SOFT, NEON, HOT, VIOLET};
    private static final double FADE_S = 0.45;

    private final Paint glow = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint spark = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Path edge = new Path(), star = new Path();
    private final RectF r = new RectF();
    private final Random rng = new Random();
    private PathMeasure measure;
    private float length;
    private int w, h, radius;

    private double since = -1, until = -1, lastSpawn;
    private final List<double[]> sparks = new ArrayList<>();   // {at, life, where (0-1 round), inset, size, color, spin}

    NeonBorder() {
        glow.setStyle(Paint.Style.STROKE);
        glow.setStrokeJoin(Paint.Join.ROUND);
        spark.setStyle(Paint.Style.FILL);
    }

    /** Listening began: the flash. */
    void start(double now) {
        if (since >= 0 && until < 0) return;          // already listening
        since = now;
        until = -1;
        lastSpawn = now;
        for (int i = 0; i < 110; i++) add(now, now + rng.nextDouble() * 0.3, 0.6 + rng.nextDouble() * 0.8);
    }

    /** Listening ended: the glow fades. */
    void stop(double now) {
        if (since >= 0 && until < 0) until = now;
    }

    boolean active(double now) {
        return since >= 0 && (until < 0 || now - until < FADE_S + 1.2);
    }

    void draw(Canvas c, double now, int width, int height, int cornerRadius) {
        if (!active(now)) {
            if (since >= 0 && until >= 0) {
                since = -1;
                sparks.clear();
            }
            return;
        }
        if (width != w || height != h || cornerRadius != radius) layout(width, height, cornerRadius);
        float s = Math.min(w, h) / 1080f;
        double t = now - since;
        // the envelope: a quick bright flash, settling to a breathing glow; then the fade
        double env = t < 0.1 ? t / 0.1 : 0.5 + 0.5 * Math.exp(-(t - 0.1) / 0.28);
        if (t > 0.8) env = 0.5 + 0.08 * Math.sin((t - 0.8) * Math.PI * 2 / 2.2);
        if (until >= 0) env *= Math.max(0, 1 - (now - until) / FADE_S);

        if (env > 0.005) {
            // neon tube: many thin layers, so the glow falls off smoothly from a white-hot core to a wide hot-pink halo
            final int n = 16;
            for (int i = 0; i < n; i++) {
                double u = i / (double) (n - 1);                    // 0 = the widest, faintest; 1 = the core
                glow.setStrokeWidth((float) ((4 + 120 * Math.pow(1 - u, 1.6)) * s));
                glow.setColor(u < 0.6 ? HOT : u < 0.85 ? NEON : SOFT);
                glow.setAlpha(clamp(255 * (0.05 + 0.10 * u) * env));
                c.drawPath(edge, glow);
            }
            glow.setStrokeWidth(3.5f * s);
            glow.setColor(WHITE);
            glow.setAlpha(clamp(255 * Math.min(1, env * 1.6)));
            c.drawPath(edge, glow);

            // two glints running round in opposite directions, each with a short trail
            for (int dir = -1; dir <= 1; dir += 2) {
                double head = ((t / 2.6) * dir % 1 + 1) % 1 * length + (dir < 0 ? length / 2 : 0);
                for (int k = 0; k < 10; k++) {
                    double d = head - dir * k * 14 * s;
                    float a = (float) (env * (1 - k / 10.0));
                    dot(c, d, 0, (13 - k * 0.9f) * s, k == 0 ? WHITE : NEON, a);
                }
            }
        }

        // sparkles: the burst, then a steady few while she listens
        if (until < 0 && now - lastSpawn > 0.04) {
            int n = (int) ((now - lastSpawn) / 0.04);
            for (int i = 0; i < n; i++) add(now, now, 0.5 + rng.nextDouble() * 0.6);
            lastSpawn = now;
        }
        for (int i = sparks.size() - 1; i >= 0; i--) {
            double[] p = sparks.get(i);
            double u = (now - p[0]) / p[1];
            if (u >= 1) {
                sparks.remove(i);
                continue;
            }
            if (u < 0) continue;
            // a twinkle: up fast, down slow, with a flicker
            double a = (u < 0.2 ? u / 0.2 : 1 - (u - 0.2) / 0.8) * (0.75 + 0.25 * Math.sin(now * 40 + p[2] * 60));
            if (until >= 0) a *= Math.max(0, 1 - (now - until) / FADE_S);
            float size = (float) (p[4] * s * (0.6 + 0.6 * Math.sin(u * Math.PI)));
            sparkle(c, p[2] * length, (float) (p[3] * s), size, (int) p[5], (float) a, (float) (p[6] * u));
        }
    }

    private void add(double now, double at, double life) {
        sparks.add(new double[]{at, life, rng.nextDouble(), 4 + rng.nextDouble() * 60,
                16 + rng.nextDouble() * 26, SPARK[rng.nextInt(SPARK.length)], (rng.nextDouble() - 0.5) * 2});
    }

    private final float[] pos = new float[2], tan = new float[2];

    /** A point `distance` round the edge, `inset` px in from it. */
    private boolean at(double distance, float inset) {
        double d = ((distance % length) + length) % length;
        if (!measure.getPosTan((float) d, pos, tan)) return false;
        // the path runs clockwise, so the inward normal is (-tan.y, tan.x)
        pos[0] += -tan[1] * inset;
        pos[1] += tan[0] * inset;
        return true;
    }

    private void dot(Canvas c, double distance, float inset, float radius, int color, float alpha) {
        if (alpha <= 0.005f || !at(distance, inset)) return;
        spark.setColor(HOT);
        spark.setAlpha(clamp(90 * alpha));
        c.drawCircle(pos[0], pos[1], radius * 2.2f, spark);
        spark.setColor(color);
        spark.setAlpha(clamp(255 * alpha));
        c.drawCircle(pos[0], pos[1], radius, spark);
    }

    /** A four-point star with a pink halo. */
    private void sparkle(Canvas c, double distance, float inset, float size, int color, float alpha, float turn) {
        if (alpha <= 0.005f || !at(distance, inset)) return;
        float x = pos[0], y = pos[1], k = size * 0.22f;
        spark.setColor(HOT);
        spark.setAlpha(clamp(70 * alpha));
        c.drawCircle(x, y, size * 0.75f, spark);
        star.rewind();
        star.moveTo(0, -size);
        star.quadTo(k * 0.3f, -k * 0.3f, size, 0);
        star.quadTo(k * 0.3f, k * 0.3f, 0, size);
        star.quadTo(-k * 0.3f, k * 0.3f, -size, 0);
        star.quadTo(-k * 0.3f, -k * 0.3f, 0, -size);
        star.close();
        c.save();
        c.translate(x, y);
        c.rotate(turn * 45);
        spark.setColor(color);
        spark.setAlpha(clamp(255 * alpha));
        c.drawPath(star, spark);
        spark.setColor(WHITE);
        spark.setAlpha(clamp(255 * alpha));
        c.drawCircle(0, 0, size * 0.18f, spark);
        c.restore();
    }

    private void layout(int width, int height, int cornerRadius) {
        w = width;
        h = height;
        radius = cornerRadius;
        float in = 1.5f * (Math.min(w, h) / 1080f);
        r.set(in, in, w - in, h - in);
        float cr = Math.max(0, radius - in);
        edge.rewind();
        edge.addRoundRect(r, cr, cr, Path.Direction.CW);
        measure = new PathMeasure(edge, true);
        length = measure.getLength();
    }

    private static int clamp(double a) {
        return (int) Math.max(0, Math.min(255, Math.round(a)));
    }
}
