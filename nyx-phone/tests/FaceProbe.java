package house.owl.nyx.face;

import java.util.Random;

/** The real Director with a small avatar made here (one animated scene, "reading"), for FaceMain. */
public final class FaceProbe {
    private static final double T0 = 1_800_000_000d;
    private final Director d;
    private String state = "wake", frame = "";

    public FaceProbe(String scene, Random rng) {
        Avatar a = new Avatar();
        a.sceneAfterTalk = new double[]{60, 120};
        a.sceneLen = new double[]{180, 360};
        a.sceneGap = new double[]{30, 90};
        a.variantLen = new double[]{20, 40};
        a.sceneFade = 0.6;
        a.wakeMax = 1.2;
        a.twirlS = 0.8;
        a.blink = new Avatar.Step[]{new Avatar.Step(".half", 0.05), new Avatar.Step(".closed", 0.1)};
        a.sequences.put("processing", new Avatar.Step[]{s("thinking-1", 1.4), s("thinking-3", .7), s("thinking-1", .6),
                s("thinking-2", 1.4), s("thinking-4", .6), s("thinking-2", .7)});
        for (String m : new String[]{"happy", "wink", "excited", "oops"}) a.sequences.put(m, new Avatar.Step[]{s(m + "-1", 3)});
        for (String m : a.sequences.keySet()) a.sequenceLoops.put(m, m.equals("processing"));
        Avatar.Scene r = new Avatar.Scene();
        r.name = "reading";
        r.outfit = "everyday";
        r.loop = clip("loop", 192);
        r.wake = clip("wake", 96);
        r.action = new Avatar.Step[0];
        r.fx = r.actionFx = r.wakeFx = new Avatar.Effect[0];
        a.scenes.add(r);
        a.byName.put(r.name, r);
        a.sleep = r;
        d = new Director(a, null, rng, null, null, null);
        d.nextBlink = T0 + 3;
        if (scene != null) d.startScene(scene, T0);
    }

    private static Avatar.Step s(String f, double secs) {
        return new Avatar.Step(f, secs);
    }

    private static Avatar.Step[] clip(String kind, int n) {
        Avatar.Step[] out = new Avatar.Step[n];
        for (int i = 0; i < n; i++) out[i] = s("clip:reading:" + kind + ":" + (i + 1), 1 / 24.0);
        return out;
    }

    /** As FaceView's "state" command. */
    public void state(String st, long ms) {
        state = st;
        d.mouth(st.equals("responding") ? "on" : "off", T0 + ms / 1000.0);
    }

    public void mouth(String how, long ms) {
        d.mouth(how, T0 + ms / 1000.0);
    }

    public void cut() {
        d.cut();
    }

    public void oops(long ms) {
        d.oops(T0 + ms / 1000.0);
    }

    /** Her mood at `ms`. */
    public String at(long ms) {
        Director.Pose p = d.pose(T0 + ms / 1000.0, state, true, "");
        frame = p.frame;
        return p.mood;
    }

    public String frame() {
        return frame;
    }

    public boolean lipsApart() {
        return frame.contains(".talk") || frame.startsWith("thinking-4") || frame.startsWith("thinking-3");
    }
}
