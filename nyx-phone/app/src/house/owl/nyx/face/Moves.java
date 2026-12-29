package house.owl.nyx.face;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.Iterator;
import java.util.List;
import java.util.Map;
import java.util.Random;

/**
 * Her moves in a conversation (owl-avatar/art/motion_frames.py's frames), and which frame of them shows now. The
 * director says what she is doing (want()); this finds the way there. Every move starts and ends in her outfit's
 * standing picture, or in a pose that an "-in" move leads to from there, so the way out of a pose is its "-in"
 * backwards, faster the more it hurries. What can't be joined that way is dissolved (Rig does that wherever a frame
 * doesn't follow the one before).
 *
 * Everything runs on a clock of 24 ticks a second, so the frames that come next are known exactly (ahead()) and can be
 * decoded before they're due. No Android in here: tests/face.sh runs it. The small Nyx of the personal app plays hers
 * with it too (Face, Film).
 */
public final class Moves {
    static final double TICK = 1 / 24.0;
    public static final String REST = "rest", LISTEN = "listen", THINK = "think", TALK = "talk", HAPPY = "happy", OOPS = "oops", IDEA = "idea";

    /** One move: its frames 1..frames, of which from..to are the ones where she moves; her head's place in each. */
    public static final class Move {
        final int frames, from, to;
        final int[] hx, hy;
        /** How far her head is turned in each frame, in degrees clockwise; null if that isn't known. */
        public float[] tilt;
        /** A turn that can't be played backwards to get into its scene (a cat that jumps down): dissolved to instead. */
        public boolean oneWay;

        public Move(int frames, int from, int to, int[] hx, int[] hy) {
            this.frames = frames;
            this.from = from;
            this.to = to;
            this.hx = hx;
            this.hy = hy;
        }
    }

    /** Frames a..b of a move (backwards if b < a), `stride` frames a tick. */
    private static final class Seg {
        final String key;
        final int a, b, ticks;
        final double stride;

        Seg(String key, int a, int b, double stride) {
            this.key = key;
            this.a = a;
            this.b = b;
            this.stride = stride;
            this.ticks = Math.max(1, (int) Math.ceil((Math.abs(b - a) + 1) / stride - 1e-6));
        }

        int frame(int tick) {
            int d = (int) Math.min(Math.abs(b - a), Math.round(Math.max(0, tick) * stride));
            return b >= a ? a + d : a - d;
        }

        String id(int tick) {
            return "clip:" + ROOT + key.replace('/', ':') + ":" + frame(tick);
        }
    }

    /** Where the frames are among the scenes' clips: clip:moves/body:think:12 is clips/moves/body/think/0012.webp. */
    public static final String ROOT = "moves/";
    /** The longest she takes, in seconds: turning to you, getting into a pose, and out of one again. */
    private static final double TURN_S = 1.0, IN_S = 1.6, OUT_S = 0.35, OUT_TO_TALK_S = 0.25, OUT_CALM_S = 0.9;
    private static final double FASTEST = 2.0;              // in a turn: faster than this looks like a jump

    private final Map<String, Move> all = new HashMap<>();
    private final ArrayDeque<Seg> line = new ArrayDeque<>();
    private long t0;                                        // the tick the first of the line started at
    private String goal = REST, set = "";
    private boolean longer;                                 // which of the two ways of thinking, or of talking, comes next
    /** Just standing, she may stir now and then ("idle"), with pauses in which she is her still picture. */
    public boolean stirs = true;
    private double stirAt = -1;
    private final Random rng = new Random();
    private static final double STILL_MIN_S = 3, STILL_MAX_S = 8;

    public void put(String key, Move m) {
        all.put(key, m);
    }

    public boolean isEmpty() {
        return all.isEmpty();
    }

    public Move get(String key) {
        return all.get(key);
    }

    public boolean has(String key) {
        return all.containsKey(key);
    }

    static String setOf(String outfit) {
        return outfit.equals("everyday") ? "body" : outfit;
    }

    /** She has her moves in this outfit: at least a way to listen, think and talk. */
    public boolean dressed(String outfit) {
        String s = setOf(outfit);
        return has(s + "/listen") && has(s + "/talk") && (has(s + "/think") || has(s + "/think-long"));
    }

    private static long tick(double now) {
        return (long) Math.floor(now / TICK + 1e-6);
    }

    private static double secs(Seg s) {
        return s.ticks * TICK;
    }

    /** Move `key` whole, one way or the other, in at most `most` seconds. */
    private Seg whole(String key, boolean back, double most) {
        Move m = all.get(key);
        double stride = Math.max(1, (m.to - m.from + 1) / (most / TICK));
        return back ? new Seg(key, m.to, m.from, stride) : new Seg(key, m.from, m.to, stride);
    }

    private void start(Seg s, double now) {
        line.clear();
        line.add(s);
        t0 = tick(now);
    }

    /** Drop what's over, and with nothing left go on with what she's doing. */
    private void advance(double now) {
        long t = tick(now);
        while (!line.isEmpty() && t - t0 >= line.peek().ticks) {
            if (line.size() == 1) {
                Seg next = more();
                if (next == null) {
                    if (goal.equals(REST)) line.clear();    // standing again: her still picture takes over
                    return;                                 // (a reaction: its last frame, until her mood is over)
                }
                line.add(next);
            }
            t0 += line.poll().ticks;
        }
    }

    /** What comes after the line's last, for as long as she goes on with it. */
    private Seg more() {
        String k;
        switch (goal) {
            case LISTEN:
                k = set + "/listen";
                break;
            case TALK:
                k = set + (longer && has(set + "/talk-more") ? "/talk-more" : "/talk");
                longer = !longer;
                break;
            case THINK: {
                String a = set + "/think", b = set + "/think-long";
                k = !has(b) || has(a) && !longer ? a : b;
                longer = !longer;
                break;
            }
            default:
                return null;
        }
        Move m = all.get(k);
        return m == null ? null : new Seg(k, 1, m.frames, 1);
    }

    /** The way in to what she wants to do, from standing; null if there is none (then it's dissolved to). */
    private Seg in(String g) {
        String k = set + "/" + g + (g.equals(LISTEN) || g.equals(THINK) ? "-in" : "");
        if (g.equals(REST) || g.equals(TALK) || !has(k)) return null;
        return whole(k, false, g.equals(HAPPY) || g.equals(IDEA) ? 1.8 : g.equals(OOPS) ? 2.6 : IN_S);
    }

    /**
     * The frame that shows her doing `g` (REST, LISTEN...) in this outfit at `now`, or null when that is just standing
     * (or there are no moves for it).
     */
    public String frame(double now, String g, String outfit) {
        String s = setOf(outfit);
        if (!s.equals(set)) {                               // other clothes: the twirl hides it
            boolean turning = !line.isEmpty() && line.peek().key.startsWith("turn/");
            if (!turning) line.clear();
            set = s;
        }
        if (!g.equals(REST) && !dressed(outfit)) {
            line.clear();
            goal = g;
            return null;
        }
        advance(now);
        if (!g.equals(goal)) change(now, g);
        else if (line.isEmpty() && !g.equals(REST)) begin(now, g);
        advance(now);
        if (line.isEmpty()) stir(now);
        else stirAt = -1;
        return line.isEmpty() ? null : line.peek().id((int) (tick(now) - t0));
    }

    /** Standing there: after a while she looks about her, once. */
    private void stir(double now) {
        String k = set + "/idle";
        if (!stirs || !goal.equals(REST) || !has(k)) {
            stirAt = -1;
        } else if (stirAt < 0) {
            stirAt = now + STILL_MIN_S + rng.nextDouble() * (STILL_MAX_S - STILL_MIN_S);
        } else if (now >= stirAt) {
            stirAt = -1;
            start(new Seg(k, 1, all.get(k).frames, 1), now);
        }
    }

    private void begin(double now, String g) {
        goal = g;
        longer = false;
        Seg first = in(g);
        if (first == null) first = more();
        if (first == null) line.clear();
        else start(first, now);
    }

    private void change(double now, String g) {
        Seg c = line.peek();
        if (c == null) {
            begin(now, g);
            return;
        }
        goal = g;
        int i = c.frame((int) (tick(now) - t0));
        String entry = set + "/" + g + "-in";
        if (c.key.startsWith("turn/")) {
            // turning to you: it plays out before she listens or stands, and gives way to thinking and talking
            if (g.equals(LISTEN) || g.equals(REST)) {
                Move m = all.get(c.key);
                if (c.b < c.a) start(new Seg(c.key, i, Math.max(i, m.to), Math.max(1, c.stride)), now);    // getting into a scene: back
                while (line.size() > 1) line.removeLast();
                Seg next = in(g);
                if (next != null) line.add(next);
                return;
            }
            begin(now, g);
            return;
        }
        if (c.key.equals(entry)) {                          // on the way out of it: in again, from here
            Move m = all.get(entry);
            start(new Seg(entry, i, Math.max(i, m.to), 1), now);
            return;
        }
        String way = c.key.endsWith("-in") ? c.key
                : c.key.endsWith("/listen") ? set + "/listen-in"
                : c.key.endsWith("/think") || c.key.endsWith("/think-long") ? set + "/think-in" : null;
        if (way == null || !has(way)) {                     // talking, or a reaction: near enough to standing
            begin(now, g);
            return;
        }
        Move m = all.get(way);
        int from = c.key.equals(way) ? i : m.to;
        double most = g.equals(TALK) || g.equals(OOPS) ? OUT_TO_TALK_S : g.equals(REST) ? OUT_CALM_S : OUT_S;
        int n = Math.max(1, from - m.from + 1);
        Seg out = new Seg(way, from, Math.min(from, m.from), Math.max(1, n / (most / TICK)));
        begin(now, g);                                      // the way in, if there is one
        ArrayList<Seg> rest = new ArrayList<>(line);
        start(out, now);
        line.addAll(rest);
    }

    // ------------------------------------------------------------------ into and out of a scene
    /** She turns from the scene to you. False if there is no such move (then she's dissolved). */
    boolean turn(String scene, double now) {
        String k = "turn/" + scene;
        if (!has(k)) return false;
        advance(now);
        Seg c = line.peek();
        Move m = all.get(k);
        goal = REST;
        if (c != null && c.key.equals(k)) {                 // she was still getting into the scene: back from here
            int i = c.frame((int) (tick(now) - t0));
            start(new Seg(k, i, Math.max(i, m.to), c.stride), now);
        } else {
            start(whole(k, false, TURN_S * stretch(m)), now);
        }
        return true;
    }

    /** The turn backwards: from standing into the scene. How long it takes, or 0 if there is no such move. */
    double into(String scene, double now) {
        String k = "turn/" + scene;
        if (!has(k) || all.get(k).oneWay) return 0;
        goal = REST;
        Seg s = whole(k, true, 1.6);
        start(s, now);
        return secs(s);
    }

    /** Long turns (headphones off) may take a little longer than TURN_S rather than be too fast to follow. */
    private static double stretch(Move m) {
        return Math.max(1, (m.to - m.from + 1) * TICK / FASTEST / TURN_S);
    }

    /** One of the moves is showing. */
    boolean busy() {
        return !line.isEmpty();
    }

    public void stop() {
        line.clear();
        goal = REST;
    }

    /** She's in her talking move, standing towards you: her mouth can move. */
    public boolean talking() {
        return !line.isEmpty() && (line.peek().key.endsWith("/talk") || line.peek().key.endsWith("/talk-more"));
    }

    /** How far her head is from its place on the standing picture, in this frame of hers. */
    public int[] head(double now) {
        Seg s = line.peek();
        Move m = s == null ? null : all.get(s.key);
        if (m == null || m.hx == null) return new int[]{0, 0};
        int i = s.frame((int) (tick(now) - t0)) - 1;
        return i < m.hx.length ? new int[]{m.hx[i], m.hy[i]} : new int[]{0, 0};
    }

    /** How far it is turned in this frame, in degrees clockwise. */
    public float tilt(double now) {
        Seg s = line.peek();
        Move m = s == null ? null : all.get(s.key);
        if (m == null || m.tilt == null) return 0;
        int i = s.frame((int) (tick(now) - t0)) - 1;
        return i < m.tilt.length ? m.tilt[i] : 0;
    }

    /** The next `n` frames after the one at `now`, as far as they are known. */
    public List<String> ahead(double now, int n) {
        List<String> out = new ArrayList<>();
        Iterator<Seg> it = line.iterator();
        if (!it.hasNext()) {                                // about to stir?
            if (stirAt >= 0 && stirAt - now < 0.4 && has(set + "/idle")) for (int i = 1; i <= n; i++) out.add("clip:" + ROOT + set + ":idle:" + i);
            return out;
        }
        Seg s = it.next();
        int t = (int) (tick(now) - t0);
        while (out.size() < n) {
            if (++t >= s.ticks) {
                if (it.hasNext()) {
                    s = it.next();
                } else {                                    // the loop it goes on with
                    boolean was = longer;
                    s = more();
                    longer = was;
                    if (s == null) break;
                    it = java.util.Collections.emptyIterator();
                }
                t = 0;
            }
            out.add(s.id(t));
        }
        return out;
    }
}
