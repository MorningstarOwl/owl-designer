import house.owl.nyx.face.Posture;

import java.util.ArrayList;
import java.util.List;

/** Desk tests for the accelerometer posture classifier (no Android runtime needed). */
public final class PostureMain {
    private static int checks;

    private static void ok(boolean v, String what) {
        checks++;
        if (!v) throw new AssertionError(what);
    }

    private static long feed(Posture p, float x, float y, float z, long start, long durationMs) {
        for (long t = start; t < start + durationMs; t += 50) p.sample(x, y, z, t);
        return start + durationMs;
    }

    private static Posture.Pose pose(Posture p) {
        return p.current();
    }

    public static void main(String[] args) {
        List<String> events = new ArrayList<>();
        Posture p = new Posture((pose, why) -> events.add(pose.name()));
        p.reset(Posture.Pose.PORTRAIT);

        long t = 0;
        t = feed(p, 0, 9.8f, 0, t, 200);
        ok(pose(p) == Posture.Pose.PORTRAIT, "upright is portrait");
        ok(events.isEmpty(), "no event on first portrait");

        t = feed(p, 9.8f, 0, 0, t, 1200);
        ok(pose(p) == Posture.Pose.LANDSCAPE, "left landscape after stable x gravity");
        ok(events.equals(List.of("LANDSCAPE")), "one landscape event: " + events);

        t = feed(p, -9.8f, 0, 0, t, 1500);
        ok(pose(p) == Posture.Pose.LANDSCAPE, "reverse landscape does not become portrait");

        t = feed(p, 0, -9.8f, 0, t, 1200);
        ok(pose(p) == Posture.Pose.PORTRAIT, "upside-down portrait returns portrait");
        ok(events.equals(List.of("LANDSCAPE", "PORTRAIT")), "one portrait event: " + events);

        t = feed(p, 0, 0, 9.8f, t, 1200);
        ok(pose(p) == Posture.Pose.PORTRAIT, "face-up flat holds portrait");
        t = feed(p, 0, 0, -9.8f, t, 1200);
        ok(pose(p) == Posture.Pose.PORTRAIT, "face-down flat holds portrait");

        t = feed(p, 6.9f, 6.9f, 0, t, 1200);
        ok(pose(p) == Posture.Pose.PORTRAIT, "45 degrees is the hysteresis band");

        t = feed(p, 9.8f, 0, 0, t, 300);
        ok(pose(p) == Posture.Pose.PORTRAIT, "a short tilt does not rotate");
        t = feed(p, 0, 9.8f, 0, t, 300);
        ok(pose(p) == Posture.Pose.PORTRAIT, "tilt back does not rotate");

        // Long, stable landscape still works after the short attempts.
        t = feed(p, 9.8f, 0, 0, t, 1500);
        ok(pose(p) == Posture.Pose.LANDSCAPE, "stable landscape after debounce checks");

        // A spike of linear acceleration while sideways must not flip it.
        for (int i = 0; i < 20; i++) {
            float s = i % 2 == 0 ? 12.5f : 8.0f;
            p.sample(s, 0.5f, 0, t);
            t += 50;
        }
        ok(pose(p) == Posture.Pose.LANDSCAPE, "shake does not flip a stable posture");

        System.out.println("PostureMain: " + checks + " checks passed");
    }
}