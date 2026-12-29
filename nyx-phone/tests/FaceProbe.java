package house.owl.nyx.face;

import java.util.Random;

/** The real Director with a small avatar made here (one animated scene, "reading"), for FaceMain. */
public final class FaceProbe {
    private static final double T0 = 1_800_000_000d;
    /** Moves as they are on this computer (key, frames, from, to), for a preview. */
    public static java.util.List<String[]> MEASURED = java.util.List.of();
    private final Director d;
    private final Avatar avatar;
    private String state = "wake", frame = "";

    public FaceProbe(String scene, Random rng) {
        this(scene, rng, false);
    }

    /** With her moves, as motion_frames.py measured the everyday ones. */
    public FaceProbe(String scene, Random rng, boolean moves) {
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
        a.flourishes.put("look", new Avatar.Step[]{s("neutral-1", 1)});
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
        if (moves) {
            Object[][] m = {{"listen-in", 72, 10, 32}, {"listen", 96, 1, 96}, {"think-in", 72, 10, 58}, {"think", 144, 1, 144},
                    {"think-long", 144, 1, 144}, {"talk", 144, 1, 144}, {"happy", 72, 13, 62}, {"oops", 72, 10, 52}};
            for (Object[] x : m) a.moves.put("body/" + x[0], new Moves.Move((int) x[1], (int) x[2], (int) x[3], null, null));
            a.moves.put("turn/reading", new Moves.Move(72, 9, 42, null, null));
            for (String[] x : MEASURED) a.moves.put(x[0], new Moves.Move(Integer.parseInt(x[1]), Integer.parseInt(x[2]), Integer.parseInt(x[3]), null, null));
        }
        avatar = a;
        d = new Director(a, null, rng, null, null, o -> o.equals("everyday") || o.equals("goth") && dark);
        d.nextBlink = T0 + 3;
        if (scene != null) d.startScene(scene, T0);
    }

    private static Avatar.Step s(String f, double secs) {
        return new Avatar.Step(f, secs);
    }

    private static Avatar.Step[] clip(String kind, int n) {
        return clip("reading", kind, n);
    }

    private static Avatar.Step[] clip(String scene, String kind, int n) {
        Avatar.Step[] out = new Avatar.Step[n];
        for (int i = 0; i < n; i++) out[i] = s("clip:" + scene + ":" + kind + ":" + (i + 1), 1 / 24.0);
        return out;
    }

    /** There are pictures of her gothic look, with moves of their own. */
    public FaceProbe dark() {
        dark = true;
        Avatar.Scene r = new Avatar.Scene();                 // and a scene that comes by itself, at any hour
        r.name = "sketching";
        r.outfit = "everyday";
        r.weight = 1;
        r.hours = new int[][]{{0, 1440}};
        r.loop = new Avatar.Step[]{s("clip:sketching:loop:1", 1)};
        r.action = r.wake = new Avatar.Step[0];
        r.fx = r.actionFx = r.wakeFx = new Avatar.Effect[0];
        avatar.scenes.add(r);
        avatar.byName.put(r.name, r);
        Object[][] m = {{"listen-in", 72, 10, 32}, {"listen", 96, 1, 96}, {"think-in", 72, 10, 58}, {"think", 144, 1, 144}, {"think-long", 144, 1, 144}, {"talk", 144, 1, 144}, {"happy", 72, 13, 62}};
        if (MEASURED.isEmpty()) for (Object[] x : m) avatar.moves.put("goth/" + x[0], new Moves.Move((int) x[1], (int) x[2], (int) x[3], null, null));
        return this;
    }

    private boolean dark;

    /** Her gothic look has a scene of its own (goth-cat: an 8 s loop, a 5 s action) and a bed, each with a turn to you. */
    public FaceProbe own() {
        return own("goth-cat", "goth-sleep");
    }

    public FaceProbe own(String... names) {
        for (String n : names) {
            Avatar.Scene r = new Avatar.Scene();
            r.name = n;
            r.outfit = "goth";
            r.weight = n.endsWith("sleep") ? 0 : 1;
            r.hours = new int[][]{{0, 1440}};
            r.loop = clip(n, "loop", 192);
            r.action = n.endsWith("sleep") ? new Avatar.Step[0] : clip(n, "action", 120);
            if (!n.endsWith("sleep")) r.every = new double[]{8.5, 14};
            r.wake = new Avatar.Step[0];
            r.fx = r.actionFx = r.wakeFx = new Avatar.Effect[0];
            avatar.scenes.add(r);
            avatar.byName.put(n, r);
            if (!avatar.moves.has("turn/" + n)) avatar.moves.put("turn/" + n, new Moves.Move(72, 9, 50, null, null));
        }
        return this;
    }

    /** Her turn out of the scene can't be played backwards. */
    public FaceProbe oneWay(String scene) {
        avatar.moves.get("turn/" + scene).oneWay = true;
        return this;
    }

    /** It is night (or day), whatever the clock says. */
    public void night(boolean on) {
        d.night = new Director.Night(0, 0);
        d.night.force = on;
    }

    /** The number of the picture shown now, in its clip. */
    public int picture() {
        return frame.startsWith("clip:") ? Integer.parseInt(frame.substring(frame.lastIndexOf(':') + 1)) : 0;
    }

    public boolean look(boolean goth, long ms) {
        changed = true;
        return d.look(goth, T0 + ms / 1000.0, false);
    }

    public String wears() {
        return d.outfit;
    }

    public boolean emote(String name, long ms) {
        changed = true;
        return d.emote(name, T0 + ms / 1000.0);
    }

    /** The moves that not every outfit has. */
    public FaceProbe more(Avatar a) {
        a.moves.put("body/idle", new Moves.Move(144, 1, 144, null, null));
        a.moves.put("body/talk-more", new Moves.Move(144, 1, 144, null, null));
        return this;
    }

    public FaceProbe more() {
        return more(avatar);
    }

    /** As FaceView's "state" command. */
    public void state(String st, long ms) {
        state = st;
        changed = true;
        d.mouth(st.equals("responding") ? "on" : "off", T0 + ms / 1000.0);
    }

    public void mouth(String how, long ms) {
        changed = true;
        d.mouth(how, T0 + ms / 1000.0);
    }

    public void cut() {
        d.cut();
        changed = true;
    }

    public void oops(long ms) {
        changed = true;
        d.oops(T0 + ms / 1000.0);
    }

    /** Her mood at `ms`. */
    public String at(long ms) {
        Director.Pose p = d.pose(T0 + ms / 1000.0, state, true, "");
        if (p.frame.startsWith("clip:moves/")) check(p, ms);
        else due.clear();
        lips = p.lips != null;
        shape = p.lips;
        frame = p.frame;
        return p.mood;
    }

    private boolean lips;
    private java.util.List<String> due = new java.util.ArrayList<>();
    private double dueTick;
    /** Frames of her moves that came without having been announced (so not decoded in time), though neither what she was told nor her mood changed. */
    public int surprises, moveFrames;

    /** What was announced as next must be what comes, unless what she does changed. */
    private void check(Director.Pose p, long ms) {
        double tick = Math.floor((T0 + ms / 1000.0) / Moves.TICK + 1e-6);
        moveFrames++;
        int k = (int) (tick - dueTick);
        if (k > 0 && !due.isEmpty() && k <= due.size() && !changed && p.mood.equals(mood) && !due.get(k - 1).equals(p.frame)) surprises++;
        changed = false;
        mood = p.mood;
        due = p.next;
        dueTick = tick;
    }

    private boolean changed;
    private String mood = "";

    /** What she's doing, in short: a move's name (body/think), or the still picture's. */
    public String doing() {
        return frame.startsWith("clip:") ? frame.substring(5, frame.lastIndexOf(':')).replace("moves/", "").replace(':', '/') : frame.split("\\.")[0];
    }

    /** She was told something: her next frame may be another than announced. */
    public void told() {
        changed = true;
    }

    public void scene(String name, long ms) {
        changed = true;
        d.startScene(name, T0 + ms / 1000.0);
    }

    public void endScene(long ms) {
        changed = true;
        d.endScene(T0 + ms / 1000.0, new double[]{30, 90});
    }

    public String frame() {
        return frame;
    }

    /** Her mouth in a talking move, or - . */
    public String mouthNow() {
        return shape == null ? "-" : shape;
    }

    private String shape;

    /** How loud she is, for her mouth. */
    public void loud(java.util.function.DoubleSupplier l) {
        d.loud = l;
    }

    public boolean lipsApart() {
        return lips || frame.contains(".talk") || frame.startsWith("thinking-4") || frame.startsWith("thinking-3");
    }
}
