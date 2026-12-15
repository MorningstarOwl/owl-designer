package house.owl.nyx.face;

import java.util.Map;

/**
 * What of her moves on its own when she moves: her gold hoop (a pendulum from her earlobe), her hair and her chest
 * (springs that lag behind her body and overshoot). All in the 480-wide space, in logical pixels and seconds.
 *
 * Her body's motion is the anchor: where the director draws her (sway, breathing, the bounces of her moods), plus the
 * scenes' own moves (MOVES: a hop on each jumping jack, the dance's side steps, a dip in each workout rep). Every
 * change in the anchor's velocity is an impulse on the soft parts, in the other direction: they stay where they were
 * a moment longer. The director's position jumps when her mood changes, so the anchor follows it through a short
 * critically damped spring first (a jump becomes a quick move, not an infinite kick).
 */
final class Physics {
    /** A frame of a scene that moves her body: {dx, dy (where she goes), hop height, hop time}. */
    static final Map<String, float[]> MOVES = Map.ofEntries(
            Map.entry("jj-open", new float[]{0, -2, 9, 0.30f}),
            Map.entry("jj-closed", new float[]{0, 1, 0, 0}),
            Map.entry("dance-1", new float[]{-5, 1, 3, 0.22f}),
            Map.entry("dance-2", new float[]{5, 1, 3, 0.22f}),
            Map.entry("dance-3", new float[]{-2, -2, 6, 0.28f}),
            Map.entry("dance-4", new float[]{4, 0, 3, 0.22f}),
            Map.entry("dance-caught", new float[]{0, -2, 5, 0.25f}),
            Map.entry("music-left", new float[]{-2, 0, 2, 0.2f}),
            Map.entry("music-right", new float[]{2, 0, 2, 0.2f}),
            Map.entry("music-wake", new float[]{0, 0, 0, 0}),
            Map.entry("workout-up", new float[]{0, -1, 0, 0}),
            Map.entry("workout-down", new float[]{0, 1, 0, 0}),
            Map.entry("workout-wake", new float[]{0, 0, 0, 0}),
            Map.entry("pose-1", new float[]{-4, 0, 2, 0.25f}),
            Map.entry("pose-2", new float[]{4, 1, 2, 0.25f}),
            Map.entry("pose-3", new float[]{0, -1, 2, 0.25f}),
            Map.entry("pose-wake", new float[]{0, 0, 0, 0}),
            Map.entry("phones-1", new float[]{-2, 0, 0, 0}),
            Map.entry("phones-2", new float[]{2, 0, 1, 0.3f}),
            Map.entry("phones-3", new float[]{0, 1, 1, 0.3f}),
            Map.entry("phones-4", new float[]{0, -1, 4, 0.35f}),
            Map.entry("phones-5", new float[]{2, 0, 0, 0}),
            Map.entry("phones-6", new float[]{0, 0, 0, 0}));

    /** A damped spring holding a soft part to her body: its displacement from rest (x, y). */
    static final class Spring {
        final float w, z, gx, gy, cap;
        float x, y, vx, vy;

        /** f: its own frequency (Hz); z: damping ratio; gx, gy: how much it feels each direction; cap: at most. */
        Spring(float f, float z, float gx, float gy, float cap) {
            this.w = (float) (2 * Math.PI * f);
            this.z = z;
            this.gx = gx;
            this.gy = gy;
            this.cap = cap;
        }

        void kick(float dvx, float dvy) {
            vx -= dvx * gx;
            vy -= dvy * gy;
        }

        void step(float dt) {
            vx += (-w * w * x - 2 * z * w * vx) * dt;
            vy += (-w * w * y - 2 * z * w * vy) * dt;
            x = Math.max(-cap, Math.min(cap, x + vx * dt));
            y = Math.max(-cap, Math.min(cap, y + vy * dt));
        }

        boolean still() {
            return Math.abs(x) < 0.15f && Math.abs(y) < 0.15f && Math.abs(vx) < 1.5f && Math.abs(vy) < 1.5f;
        }

        void reset() {
            x = y = vx = vy = 0;
        }
    }

    private static final float STEP = 1 / 120f;
    private static final float FOLLOW = 22f;        // rad/s: how fast the anchor follows the director (~0.05 s)
    private static final float MOVE = 13f;          // rad/s: how fast she steps to a move's place
    // the hoop: a pendulum of its own period (2 Hz: off the jumping jacks' 1.4 Hz, which pumped it), lightly damped
    private static final float HOOP_W = (float) (2 * Math.PI * 2.0), HOOP_Z = 0.12f, HOOP_L = 15f, HOOP_MAX = 0.45f;
    private static final float HOOP_TILT = 0.1f;   // rad: its hook isn't centred, so an up-down jolt swings it too

    final Spring chest = new Spring(2.6f, 0.22f, 0.35f, 0.8f, 6f);
    final Spring hair = new Spring(1.5f, 0.22f, 1.0f, 0.55f, 13f);
    float theta, omega;                              // the hoop: angle from hanging straight down (rad), its speed

    private float fx, fy, fvx, fvy;                  // the anchor following the director
    private float mx, my, mvx, mvy, tx, ty;          // her move (a scene's) and where it's going
    private double hopT0 = -1e9;
    private float hopA, hopT;
    private float lastX, lastY, lastVx, lastVy;
    private double lastT = -1;
    private String move;
    private boolean swingSign;

    /** The scene's frame changed: her body goes where it goes in it (and hops if it does). */
    void frame(String base, double now) {
        if (base.equals(move)) return;
        move = base;
        float[] m = MOVES.get(base);
        tx = m == null ? 0 : m[0];
        ty = m == null ? 0 : m[1];
        if (m != null && m[2] > 0) {
            hopT0 = now;
            hopA = m[2];
            hopT = m[3];
        }
    }

    /** Her head jumped (dx, dy) between two drawn pictures (the dance's poses): the soft parts stay behind a moment,
     *  as if she'd moved there quickly. A big jump counts as a smaller one: the spring would fly off. */
    void jolt(float dx, float dy) {
        float dvx = JOLT * Math.max(-JOLT_MAX, Math.min(JOLT_MAX, dx));
        float dvy = JOLT * Math.max(-JOLT_MAX, Math.min(JOLT_MAX, dy));
        chest.kick(dvx, dvy);
        hair.kick(dvx, dvy);
        omega -= dvx / HOOP_L;
    }

    private static final float JOLT = 9f, JOLT_MAX = 9f;     // velocity per pixel jumped; the most pixels counted

    /** She just spun around: everything soft is still going round. */
    void spun() {
        swingSign = !swingSign;
        float s = swingSign ? 1 : -1;
        hair.vx += 110 * s;
        chest.vx += 35 * s;
        omega += 3.5f * s;
    }

    /** Her move's offset from where the director draws her, now (x, y): drawn with her. */
    float[] offset(double now) {
        return new float[]{mx, my - hop(now)};
    }

    float hop(double now) {
        double t = (now - hopT0) / hopT;
        return t >= 0 && t < 1 ? (float) (hopA * Math.sin(Math.PI * t)) : 0;
    }

    /** Advance to now; (ax, ay): where the director draws her. */
    void update(double now, float ax, float ay) {
        if (lastT < 0 || now - lastT > 0.5) {         // the first frame, or after a long still spell: start at rest
            lastT = now;
            fx = ax;
            fy = ay;
            fvx = fvy = 0;
            lastX = fx + mx;
            lastY = fy + my - hop(now);
            lastVx = lastVy = 0;
            return;
        }
        int n = (int) Math.min(30, Math.ceil((now - lastT) / STEP));
        float dt = (float) ((now - lastT) / Math.max(1, n));
        for (int i = 1; i <= n; i++) {
            double t = lastT + dt * i;
            // the anchor: the director's place, followed (critically damped), plus her move, plus the hop
            fvx += (FOLLOW * FOLLOW * (ax - fx) - 2 * FOLLOW * fvx) * dt;
            fvy += (FOLLOW * FOLLOW * (ay - fy) - 2 * FOLLOW * fvy) * dt;
            fx += fvx * dt;
            fy += fvy * dt;
            mvx += (MOVE * MOVE * (tx - mx) - 2 * MOVE * mvx) * dt;
            mvy += (MOVE * MOVE * (ty - my) - 2 * MOVE * mvy) * dt;
            mx += mvx * dt;
            my += mvy * dt;
            float px = fx + mx, py = fy + my - hop(t);
            float vx = (px - lastX) / dt, vy = (py - lastY) / dt;
            float dvx = vx - lastVx, dvy = vy - lastVy;
            lastX = px;
            lastY = py;
            lastVx = vx;
            lastVy = vy;
            chest.kick(dvx, dvy);
            hair.kick(dvx, dvy);
            chest.step(dt);
            hair.step(dt);
            // the hoop: the body's sideways jolts swing it, an up-down jolt a little
            omega -= (dvx * (float) Math.cos(theta) + dvy * (float) Math.sin(theta + HOOP_TILT)) / HOOP_L;
            omega += (-HOOP_W * HOOP_W * (float) Math.sin(theta) - 2 * HOOP_Z * HOOP_W * omega) * dt;
            theta = Math.max(-HOOP_MAX, Math.min(HOOP_MAX, theta + omega * dt));
        }
        lastT = now;
    }

    /** Whether anything is still moving (she's drawn often while it is). */
    boolean moving(double now) {
        return !chest.still() || !hair.still() || Math.abs(theta) > 0.01f || Math.abs(omega) > 0.05f
                || Math.abs(mx - tx) > 0.1f || Math.abs(my - ty) > 0.1f || Math.abs(mvx) > 0.5f
                || Math.abs(mvy) > 0.5f || hop(now) != 0;
    }
}
