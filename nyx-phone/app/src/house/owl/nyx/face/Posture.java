package house.owl.nyx.face;

/**
 * The phone's posture from accelerometer gravity, with no Android imports so it can be tested on the desk.
 *
 * A single axis comparison is not enough: a phone laid flat has almost no gravity in x/y, and a hand moving it
 * gives the accelerometer a large non-gravity component. This classifier low-pass filters, refuses to decide
 * when the lateral gravity is small, requires one axis to dominate by a margin, and then holds that candidate
 * for a stable interval before changing posture. Between the portrait and landscape thresholds it keeps the
 * current answer (hysteresis).
 */
public final class Posture {
    public enum Pose { PORTRAIT, LANDSCAPE }

    public interface Listener {
        void onPosture(Pose pose, String why);
    }

    /** Starting values: tuned on the S23+ and deliberately left here as one place to change. */
    static final float FLAT_LATERAL = 4.5f;    // m/s^2: below this the phone is too flat to decide
    static final float ENTER_AXIS = 6.0f;      // dominant axis must be at least this strong
    static final float DOMINANCE = 1.4f;       // dominant : other axis
    static final long STABLE_MS = 500;
    static final long COOLDOWN_MS = 800;
    private static final float ALPHA = 0.75f;  // low-pass: new = alpha*old + (1-alpha)*sample

    private final Listener listener;
    private float gx, gy, gz;
    private boolean primed;
    private Pose current = Pose.PORTRAIT;
    private Pose candidate;
    private long candidateSince;
    private long lastSwitch = -COOLDOWN_MS;

    public Posture(Listener listener) {
        this.listener = listener;
    }

    public synchronized Pose current() {
        return current;
    }

    public synchronized void reset(Pose pose) {
        current = pose == null ? Pose.PORTRAIT : pose;
        candidate = null;
        candidateSince = 0;
        lastSwitch = -COOLDOWN_MS;
        primed = false;
    }

    /** One accelerometer sample in m/s^2 and its monotonic timestamp. */
    public synchronized void sample(float x, float y, float z, long nowMs) {
        if (!primed) {
            gx = x;
            gy = y;
            gz = z;
            primed = true;
        } else {
            gx = ALPHA * gx + (1 - ALPHA) * x;
            gy = ALPHA * gy + (1 - ALPHA) * y;
            gz = ALPHA * gz + (1 - ALPHA) * z;
        }
        float ax = Math.abs(gx), ay = Math.abs(gy);
        float lateral = (float) Math.hypot(ax, ay);
        Pose wanted = null;
        String why = "";
        if (lateral < FLAT_LATERAL) {
            why = String.format(java.util.Locale.US, "flat (lateral %.1f)", lateral);
        } else if (ax >= ENTER_AXIS && ax > ay * DOMINANCE) {
            wanted = Pose.LANDSCAPE;
            why = String.format(java.util.Locale.US, "x %.1f dominates y %.1f", gx, gy);
        } else if (ay >= ENTER_AXIS && ay > ax * DOMINANCE) {
            wanted = Pose.PORTRAIT;
            why = String.format(java.util.Locale.US, "y %.1f dominates x %.1f", gy, gx);
        } else {
            why = String.format(java.util.Locale.US, "between (x %.1f, y %.1f)", gx, gy);
        }
        if (wanted == null || wanted == current) {
            candidate = null;
            candidateSince = 0;
            return;
        }
        if (candidate != wanted) {
            candidate = wanted;
            candidateSince = nowMs;
            return;
        }
        if (nowMs - candidateSince < STABLE_MS || nowMs - lastSwitch < COOLDOWN_MS) return;
        Pose was = current;
        current = wanted;
        candidate = null;
        candidateSince = 0;
        lastSwitch = nowMs;
        if (listener != null) {
            listener.onPosture(current, String.format(java.util.Locale.US,
                    "%s -> %s (%s)", was, current, why));
        }
    }

    /** Filtered gravity for diagnostics. */
    public synchronized float[] gravity() {
        return new float[]{gx, gy, gz};
    }

    public synchronized Pose candidate() {
        return candidate;
    }

    public synchronized String describe() {
        return String.format(java.util.Locale.US,
                "current=%s candidate=%s gravity=(%.1f, %.1f, %.1f)",
                current, candidate == null ? "-" : candidate, gx, gy, gz);
    }
}