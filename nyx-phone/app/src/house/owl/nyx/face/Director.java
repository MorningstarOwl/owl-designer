package house.owl.nyx.face;

import java.util.ArrayList;
import java.util.Calendar;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.Set;
import java.util.TreeSet;
import java.util.function.Predicate;
import java.util.function.Supplier;

/**
 * What she looks like at each moment: a port of owl-avatar's director.py (frame mode). Since 0.23.0 it differs in a
 * conversation: her mouth moves only while she can be heard (mouth()), and the wake reaction gives way at once when
 * she starts thinking or talking. Since 0.24.0, with her moves on the phone (Moves), she turns to you, listens, thinks,
 * talks and reacts in them, and goes into and out of her scenes by them; without them all is as before.
 * pose(now, state, ok) -> Pose. Times are seconds since the epoch, as in Python's time.time().
 *
 *   assistant state   face
 *   wake (waiting)    calm: blinks, flourishes, idle scenes
 *   idle              drowsy
 *   listening, processing, responding: their own frames
 *   after a run       happy (or wink, excited); an error: oops
 *   a tap             perks up
 *   not ok            offline (puzzled)
 *   night, quiet      asleep in her nightgown
 */
final class Director {
    static final String[] ACTIVE = {"listening", "processing", "responding"};

    /** The night hours: start and end in minutes after midnight, local time. */
    static final class Night {
        final int start, end;
        volatile Boolean force;                      // a test: night (true) or day (false) whatever the clock says

        Night(int start, int end) {
            this.start = start;
            this.end = end;
        }

        static Night parse(String spec) {
            if (spec == null || spec.isEmpty() || spec.equalsIgnoreCase("off")) return null;
            String[] ab = spec.split("-");
            return new Night(minutes(ab[0]), minutes(ab[1]));
        }

        private static int minutes(String hm) {
            String[] p = hm.trim().split(":");
            return Integer.parseInt(p[0]) * 60 + Integer.parseInt(p[1]);
        }

        boolean at(double now) {
            if (force != null) return force;
            int m = minuteOf(now);
            return start < end ? (start <= m && m < end) : (m >= start || m < end);
        }
    }

    static final class Pose {
        String bg = "bg", fx;
        int[] head = {0, 0}, body = {0, 0}, fxAt = {0, 0};
        float[] at = {0, 0};                             // where she's drawn (head x, body y) unrounded: the physics
        int fxAlpha = 255;
        float dim;
        boolean asleep;
        boolean dark;                                    // evening or night (18:00 to the morning, or the night hours)
        int fps = 20;
        String mood = "calm";
        String frame;
        String scene;
        String place;                                    // the scene whose place she is in: the one playing, or one cut short
        String lips;                                     // in a talking move: her mouth now (talk1..4; null: closed)
        int[] lipsAt = {0, 0};                           // and how far her head is from the standing picture's place
        List<String> next = List.of();                   // the frames of her move that come next, to be decoded
        List<Avatar.Effect> effects = new ArrayList<>();
        List<Object[]> bursts = new ArrayList<>();      // {id, name, x, y}
        float[] bubble;                                  // {size 0..1, x, y}
        Float twirl;
        String outfit = "everyday";
        Double fade;

        String key() {
            return frame + "|" + lips + "|" + fx + "|" + head[0] + "," + head[1] + "|" + body[1] + "|" + fxAt[0] + "," + fxAt[1]
                    + "|" + fxAlpha / 16 + "|" + Math.round(dim * 100) + "|" + outfit;
        }
    }

    private final Avatar A;
    Night night;
    /** The room's light, dimming her further than the clock's night hours do (null: the clock alone). */
    Ambient ambient;
    private final Random rng;
    private final Supplier<String> weather;
    private final Predicate<Avatar.Scene> sceneOk;
    private final Predicate<String> outfitOk;

    Avatar.Scene scene, sub;
    String place;                                      // a scene cut short (a tap, a talk): she stays in its place
    private double sceneT0, sceneUntil, subT0, subUntil;
    private boolean subChecked;
    private Double nextSceneAt;
    private final List<String> recent = new ArrayList<>();
    private int firstDay = -1;
    private Double actionT0;
    private double loopT0;                               // when her scene's loop (last) began, and which round of it she is in:
    private int round;                                   // a filmed scene goes on to its action, or ends, where the loop comes round
    String emote;                                      // the scene playing because it was chosen (the emote button)
    private Double emoteUntil;                         // when it ends (null: when its action has played)
    private double nextAction;
    private boolean gumPops, gumPopped;
    String outfit = "everyday", twirlTo;
    /** Her gothic look: one outfit of its own (assets full-body-goth) for all she does; the colorful scenes stay away. */
    static final String GOTH = "goth";
    private static final String GOTH_BED = "goth-sleep";
    private boolean goth;
    /** She is the executive officer now: a smile when she is done, never a wink or a heart. */
    public static volatile boolean formal;
    private double twirlT0 = -1e9;
    private final List<Object[]> bursts = new ArrayList<>();   // {id, name, x, y, t}
    private int bid;
    private double fadeUntil = -1e9;
    private Avatar.Step[] wakeSteps, perkSteps;
    private List<Avatar.Effect> curEffects = new ArrayList<>();
    private float[] curBubble;
    private double curTilt;
    private String prevState, prevError = "";
    private Boolean prevOk;
    private String mood;
    private double moodUntil;
    private double tapAt = -1e9;
    double lastActivity = -1e9;
    double nextBlink, blinkAt = -1e9;
    private float dim;
    private Double lastNow;
    private String shownMood;
    private double moodSince;
    private String happyKind = "happy";
    private String flourish;
    private double flourishAt;
    private Double nextFlourish;
    private final Lips lips;
    private double now0;
    private double nextTalk;
    private boolean mouth = true;                      // she can be heard: her lips move
    private double thinkAt = Double.POSITIVE_INFINITY;  // she said her piece, but the turn goes on: thinking from then
    /** How loud she is right now, 0..1; below 0 when that isn't known (then her mouth makes it up). */
    java.util.function.DoubleSupplier loud = () -> -1;
    private boolean cut;                               // this turn was stopped: no happy face after it

    Director(Avatar a, Night night, Random rng, Supplier<String> weather, Predicate<Avatar.Scene> sceneOk,
             Predicate<String> outfitOk) {
        this.A = a;
        this.night = night;
        this.rng = rng != null ? rng : new Random();
        lips = new Lips(this.rng);
        this.weather = weather != null ? weather : () -> null;
        this.sceneOk = sceneOk != null ? sceneOk : sc -> true;
        this.outfitOk = outfitOk != null ? outfitOk : o -> o.equals("everyday");
    }

    // ------------------------------------------------------------------ events
    /** How far she is dimmed right now (0..1): the window brightness and the panel's night multiply follow it. */
    float dimNow() {
        return dim;
    }
    void tapped(double now) {
        perkSteps = wake(now);
        tapAt = now;
        lastActivity = now;
    }

    void oops(double now) {
        setMood("oops", now, 3.0);
    }

    /** What can be heard of her: "on", "off" (a breath, or lips closed), "done" (that was all, for now). */
    void mouth(String how, double now) {
        mouth = how.equals("on");
        thinkAt = how.equals("done") ? now + THINK_AFTER_S : Double.POSITIVE_INFINITY;
        if (mouth) {
            nextTalk = now;
            lips.now(now);
        }
    }

    private static final double THINK_AFTER_S = 0.6;

    void cut() {
        cut = true;
    }

    private void setMood(String m, double now, double secs) {
        mood = m;
        moodUntil = now + secs;
        lastActivity = now;
    }

    private static boolean active(String st) {
        if (st == null) return false;
        for (String a : ACTIVE) if (a.equals(st)) return true;
        return false;
    }

    private String[] observe(double now, String st, boolean ok, String err) {
        err = err == null ? "" : err;
        if (active(st)) lastActivity = now;
        if (!err.isEmpty() && !err.equals(prevError) && prevState != null) {
            setMood("oops", now, 3.0);
        } else if (("processing".equals(prevState) || "responding".equals(prevState))
                && ("wake".equals(st) || "idle".equals(st)) && err.isEmpty() && !cut) {
            setMood("happy", now, 1.8);
        } else if (ok && Boolean.FALSE.equals(prevOk)) {
            setMood("happy", now, 1.4);
        }
        if (active(st) && ("happy".equals(mood) || "oops".equals(mood))) mood = null;
        boolean talk = "processing".equals(st) || "responding".equals(st);
        if ("wake".equals(mood) && (talk || !active(st))) mood = null;    // her reaction to being called is over
        if (active(st)) cut = false;
        else if (active(prevState)) {
            cut = false;
            tapAt = -1e9;                                                 // nor does the tap's go on after the turn
        }
        if (talk && !active(prevState)) {
            if (scene != null) endScene(now, null);                       // an announcement: straight to her words
        } else if (active(st) && !active(prevState) && now - tapAt > 4.0) {
            Avatar.Step[] steps = wake(now);
            if (steps != null) {
                wakeSteps = steps;
                double most = Avatar.isClip(steps[0].frame) ? A.clipWakeMax : A.wakeMax;   // a clip's plays whole
                setMood("wake", now, Math.min(most, total(steps)));
            }
        }
        prevState = st;
        prevError = err;
        prevOk = ok;
        return new String[]{st};
    }

    // ------------------------------------------------------------------ the pose
    /** st: the assistant's state (null when unreachable); ok: it and Home Assistant are reachable. */
    Pose pose(double now, String st, boolean ok, String err) {
        if ("responding".equals(st) && now >= thinkAt) st = "processing";
        observe(now, st, ok, err);
        double dt = lastNow == null ? 0.05 : Math.max(0.0, Math.min(0.5, now - lastNow));
        lastNow = now;
        if (mood != null && now >= moodUntil) mood = null;
        if (emote != null) lastActivity = now;           // an emote keeps her awake (and isn't drowsy)
        boolean perk = now - tapAt < 4.0 && !active(st);
        boolean nightNow = night != null && night.at(now);
        Ambient amb = ambient;
        boolean roomDark = amb != null && amb.dark();
        boolean darkNow = nightNow || roomDark;          // the night room: by the clock, or by the room itself

        String m;
        if (mood != null) m = mood;
        else if (active(st)) m = st;
        else if (perk) m = "perk";
        else if (!ok) m = "offline";
        else if (nightNow && now - lastActivity > (roomDark ? 10 : 30)) m = "asleep";
        else if ("idle".equals(st) && emote == null) m = "drowsy";
        else m = "calm";

        // The clock's night hours are the floor; a dark room may dim her further, its light may bring her back up.
        float target = m.equals("asleep") ? 1f : Math.max(nightNow ? 0.45f : 0f, amb == null ? 0f : amb.dim());
        float step = (float) dt / 2f;
        dim = target > dim ? Math.min(target, dim + step) : Math.max(target, dim - step * 2);

        if (!m.equals(shownMood)) {
            shownMood = m;
            moodSince = now;
            if (m.equals("happy")) happyKind = formal ? "happy" : choose(new String[]{"happy", "wink", "excited"}, new double[]{6, 2, 2});
        }
        if (!m.equals("calm") && scene != null) endScene(now, null);
        if (m.equals("asleep")) dress(now, "nightgown");
        Pose p = new Pose();
        p.mood = m;
        p.dim = dim;
        p.asleep = m.equals("asleep");
        curEffects = new ArrayList<>();
        curBubble = null;
        curTilt = 0.0;
        A.moves.stirs = m.equals("calm") && flourish == null && !darkNow;          // (by night she keeps still)
        p.frame = frame(m, now);
        boolean moving = p.frame.startsWith("clip:" + Moves.ROOT);
        if (!A.moves.isEmpty()) p.next = A.moves.ahead(now, 6);
        if (moving) {
            if (mouth && A.moves.talking()) {
                p.lips = shape(now);
                p.lipsAt = A.moves.head(now);
            }
        }
        p.scene = scene != null ? (sub != null ? sub : scene).name : null;
        if (m.equals("asleep")) place = null;                       // asleep she is in bed
        p.place = p.scene != null ? p.scene : p.asleep && goth ? GOTH_BED : place;
        p.effects = curEffects;
        p.bubble = curBubble;
        bursts.removeIf(b -> now - (double) b[4] >= 1.0);
        for (Object[] b : bursts) p.bursts.add(new Object[]{b[0], b[1], b[2], b[3]});
        double tw = (now - twirlT0) / A.twirlS;
        if (tw >= 0 && tw <= 1) {
            p.twirl = (float) tw;
            if (tw >= 0.5) outfit = twirlTo;
        }
        p.outfit = outfit;
        p.fade = now < fadeUntil ? A.sceneFade : null;
        p.bg = darkNow ? "bg-night" : "bg";
        Calendar cal = calendar(now);
        String part = A.dayPart(cal.get(Calendar.HOUR_OF_DAY) * 60 + cal.get(Calendar.MINUTE));
        p.dark = darkNow || part == null || part.equals("evening");

        double breathT = m.equals("asleep") || m.equals("drowsy") ? 6.0 : 4.2;
        double b = Math.sin(2 * Math.PI * now / breathT);
        double sway = Math.sin(2 * Math.PI * now / 7.3);
        double hdx = 2.4 * sway, hdy = 2.2 * Math.sin(2 * Math.PI * now / breathT - 0.5);
        double bdy = 1.6 * b;
        double fxdy = 3 * Math.sin(2 * Math.PI * now / 2.2);

        switch (m) {
            case "asleep":
                p.fx = "fx-zzz";
                hdy += 4;
                p.fxAlpha = (int) (150 + 100 * (0.5 + 0.5 * Math.sin(2 * Math.PI * now / 3)));
                p.fps = 8;
                break;
            case "drowsy":
                p.fps = 12;
                break;
            case "calm":
                p.fps = 20;
                break;
            case "perk":
                hdy += 3;
                p.fps = 30;
                break;
            case "listening":
                p.fx = "fx-listen";
                p.fxAlpha = (int) (140 + 115 * (0.5 + 0.5 * Math.sin(2 * Math.PI * now * 1.4)));
                hdy += 4;
                fxdy = 0;
                p.fps = 30;
                break;
            case "processing": {
                double t = now - moodSince;
                int stage = t < 0.2 ? 1 : t < 0.4 ? 2 : t < 0.6 ? 3 : new int[]{4, 5, 6, 3}[(int) ((t - 0.6) / 0.35) % 4];
                p.fx = "fx-think-" + stage;
                hdx += 2;
                p.fps = 30;
                break;
            }
            case "responding":
                hdy += 1.6 * Math.abs(Math.sin(2 * Math.PI * now * 1.1));
                p.fps = 30;
                break;
            case "happy":
                if (!formal) p.fx = "fx-heart";
                hdy -= 3 * Math.abs(Math.sin(2 * Math.PI * now * 1.5));
                p.fps = 30;
                break;
            case "oops":
                p.fx = "fx-sweat";
                fxdy = 2 * ((now * 8) % 1);
                p.fps = 20;
                break;
            case "offline":
                if (((long) (now / 4)) % 2 == 0) p.fx = "fx-question";
                p.fps = 10;
                break;
            default:
                break;
        }
        if (goth && !m.equals("offline")) p.fx = null;       // no hearts, dots or drops: too cute for her
        hdx += curTilt;
        p.head = new int[]{(int) Math.round(hdx), (int) Math.round(hdy)};
        p.body = new int[]{0, (int) Math.round(bdy)};
        // her picture's place: still, but for the moods' and scenes' own moves (the idle sway and the breathing bob
        // moved her whole picture about, which the user found disorienting; 2026-12-11)
        p.at = new float[]{moving ? 0f : (float) (hdx - 2.4 * sway), 0f};
        p.fxAt = new int[]{p.head[0], p.head[1] + (int) Math.round(fxdy)};
        return p;
    }

    // ------------------------------------------------------------------ frame mode
    private static double total(Avatar.Step[] steps) {
        double t = 0;
        for (Avatar.Step s : steps) t += s.secs;
        return t;
    }

    private static String play(Avatar.Step[] steps, double t, boolean loop) {
        double tot = total(steps);
        if (loop && tot > 0) t %= tot;
        for (Avatar.Step s : steps) {
            if (t < s.secs) return s.frame;
            t -= s.secs;
        }
        return steps[steps.length - 1].frame;
    }

    private String blink(double now, String frame, boolean slow) {
        double bt = now - blinkAt;
        if (bt < total(A.blink)) return frame + play(A.blink, bt, false);
        if (now >= nextBlink) {
            blinkAt = now;
            nextBlink = now + uniform(3.5, 7.0) * (slow ? 1.5 : 1.0);
        }
        return frame;
    }

    /** The thinking pictures with her lips apart: only for the "Okay" she says while she thinks. */
    private static final String THINK_OPEN = "thinking-4", THINK_HALF = "thinking-3", THINK_SHUT = "thinking-2";
    private boolean apart;

    /** Her lips in an "Okay" said while thinking: wide, less, by turns. */
    private boolean lips(double now) {
        if (now >= nextTalk) {
            apart = !apart;
            nextTalk = now + uniform(0.09, 0.16);
        }
        return apart;
    }

    /** Her mouth while she can be heard. */
    private String shape(double now) {
        return lips.at(now, loud.getAsDouble());
    }

    /** She has her moves in what she's wearing. */
    private boolean moves(String in) {
        return !A.moves.isEmpty() && A.moves.dressed(in);
    }

    /** What her moves should show in this mood, or null: nothing of theirs. */
    private String doing(String m) {
        switch (m) {
            case "listening": return Moves.LISTEN;
            case "processing": return mouth ? Moves.TALK : Moves.THINK;      // "Okay" is said to you, then she thinks
            case "responding": return Moves.TALK;
            case "happy": return Moves.HAPPY;
            case "oops": return Moves.OOPS;
            case "calm": return scene == null || now0 < sceneT0 ? Moves.REST : null;
            case "perk": case "drowsy": return Moves.REST;
            default: return null;
        }
    }

    private String frame(String m, double now) {
        double t = now - moodSince;
        now0 = now;
        if (!A.moves.isEmpty()) {
            String g = doing(m), f = null;
            if (g != null) f = A.moves.frame(now, g, outfit);
            else A.moves.stop();
            if (f != null) return f;
        }
        if (m.equals("wake")) return play(wakeSteps, t, false);
        if (m.equals("perk") && perkSteps != null) return play(perkSteps, t, false);
        if (m.equals("happy")) return play(A.sequences.get(happyKind), t, A.sequenceLoops.get(happyKind));
        if (m.equals("processing")) {
            String f = play(A.sequences.get(m), t, A.sequenceLoops.get(m));
            if (f.equals(THINK_OPEN) || f.equals(THINK_HALF)) f = THINK_SHUT;                     // open lips say she's talking
            return !mouth ? blink(now, f, false) : lips(now) ? THINK_OPEN : THINK_HALF;
        }
        Avatar.Scene bed = goth ? A.byName.get(GOTH_BED) : A.sleep;
        if (m.equals("asleep") && bed != null && Avatar.isClip(bed.loop[0].frame)) return play(bed.loop, t, true);
        if (m.equals("asleep") && goth) return "neutral-1.closed";              // (without its clip: on her feet, eyes shut)
        if (A.sequences.containsKey(m)) return play(A.sequences.get(m), t, A.sequenceLoops.get(m));
        if (m.equals("responding")) {
            if (!mouth) return blink(now, "neutral-1", false);
            String s = shape(now);
            boolean closed = now - blinkAt < total(A.blink);
            if (now >= nextBlink) {
                blinkAt = now;
                nextBlink = now + uniform(3.5, 7.0);
            }
            return "neutral-1" + (s == null ? "" : "." + s) + (closed ? ".closed" : "");
        }
        if (m.equals("listening")) return blink(now, "happy-1", true);
        if (m.equals("calm")) {
            String f = scenes(now), into = null;
            // a scene that begins or ends just now: her move into or out of it from this very picture on
            if (!A.moves.isEmpty() && (scene == null || now < sceneT0)) into = A.moves.frame(now, Moves.REST, outfit);
            if (into != null) return into;
            if (f != null) return f;
            if (nextFlourish == null) nextFlourish = now + uniform(20, 45);
            if (flourish == null && now >= nextFlourish) {
                List<String> names = new ArrayList<>(new TreeSet<>(A.flourishes.keySet()));
                flourish = names.get(rng.nextInt(names.size()));
                flourishAt = now;
            }
            if (flourish != null) {
                Avatar.Step[] steps = A.flourishes.get(flourish);
                double ft = now - flourishAt;
                if (ft < total(steps)) return play(steps, ft, false);
                flourish = null;
                nextFlourish = now + uniform(25, 60);
            }
        }
        return blink(now, "neutral-1", false);
    }

    // ------------------------------------------------------------------ emotes (the button)
    /** Play scene name now, on demand: its action once (after a moment of its loop), or a while if it has none;
     *  then she goes back to what she was doing. False if she can't (no such scene, or its pictures missing). */
    boolean emote(String name, double now) {
        Avatar.Scene sc = A.byName.get(name);
        if (sc == null || !mine(sc)) return false;
        mood = null;
        tapAt = -1e9;
        perkSteps = null;
        lastActivity = now;
        startScene(sc, now);
        boolean acts = sc.every != null && sc.action.length > 0;
        if (acts) nextAction = sceneT0 + (Avatar.isClip(sc.loop[0].frame) ? 0 : EMOTE_LEAD_S);     // (filmed: right as she gets there)
        emote = name;
        emoteUntil = acts ? null : sceneT0 + A.emoteS;
        return true;
    }

    /** Stop the chosen scene: she stands a while (the usual gap) before the next. */
    void stopEmote(double now) {
        if (emote != null) endScene(now, A.sceneGap);
    }

    private static final double EMOTE_LEAD_S = 0.9;    // its loop first, as she gets going

    // ------------------------------------------------------------------ idle scenes
    void startScene(String name, double now) {
        Avatar.Scene sc = A.byName.get(name);
        if (sc != null) startScene(sc, now);
    }

    void twirl(double now, String to) {
        twirlT0 = now;
        twirlTo = to != null ? to : outfit;
    }

    private void burst(String name, float x, float y, double now) {
        bursts.add(new Object[]{++bid, name, x, y, now});
    }

    /** What she wears for a scene or the night: in her gothic look always that. */
    private String wears(String want) {
        return goth ? GOTH : outfitOk.test(want) ? want : "everyday";
    }

    /** This scene is there, and of the look she has now. */
    boolean mine(Avatar.Scene sc) {
        return sc.outfit.equals(GOTH) == goth && sceneOk.test(sc);
    }

    boolean goth() {
        return goth;
    }

    /** Her other look, with a twirl (or at once: how she starts). False if there are no pictures of it. */
    boolean look(boolean gothic, double now, boolean atOnce) {
        if (gothic && !outfitOk.test(GOTH)) return false;
        if (gothic == goth) return true;
        goth = gothic;
        if (atOnce) {
            outfit = wears("everyday");
            return true;
        }
        if (scene != null || emote != null) endScene(now, null);
        nextSceneAt = null;
        place = null;
        flourish = null;
        perkSteps = null;
        A.moves.stop();                                      // the sparkles hide the change
        lastActivity = now;                                  // (at night too: awake for it)
        dress(now, "everyday");
        return true;
    }

    private void dress(double now, String want) {
        String target = wears(want);
        boolean busy = now - twirlT0 >= 0 && now - twirlT0 <= A.twirlS;
        if (!target.equals(busy ? twirlTo : outfit)) twirl(now, target);
    }

    private Avatar.Step[] wake(double now) {
        if ("asleep".equals(shownMood)) {
            if (!moves(outfit) && !goth) return A.sleep.wake.clone();
            // colorful Nyx has no turn out of her sleep: a slow dissolve
            if (!goth || !moves(outfit) || !A.moves.turn(GOTH_BED, now)) fadeUntil = now + 0.3;
            return null;
        }
        if (scene == null) return null;
        Avatar.Scene sc = sub != null ? sub : scene;
        for (Avatar.Effect e : sc.wakeFx) burst(e.name, e.x, e.y, now);
        endScene(now, null);
        if (moves(outfit)) {
            if (!A.moves.turn(sc.name, now)) fadeUntil = now + 0.3;
            return null;
        }
        return sc.wake.length > 0 ? sc.wake.clone() : null;
    }

    private void startScene(Avatar.Scene sc, double now) {
        emote = null;
        emoteUntil = null;
        scene = sc;
        sub = null;
        subChecked = false;
        place = null;
        // she gets into it by her move, if she needn't change first (the twirl hides the change)
        boolean change = !wears(sc.outfit).equals(outfit) || now - twirlT0 <= A.twirlS;
        double lead = !change && moves(outfit) ? A.moves.into(sc.name, now) : 0;
        sceneT0 = loopT0 = now + lead;
        round = -1;
        sceneUntil = sceneT0 + uniform(A.sceneLen[0], A.sceneLen[1]);
        actionT0 = null;
        nextAction = sc.every != null ? sceneT0 + uniform(sc.every[0], sc.every[1]) : 0.0;
        recent.add(sc.name);
        while (recent.size() > 2) recent.remove(0);
        if (lead == 0) fadeUntil = now + 0.3;
        flourish = null;
        dress(now, sc.outfit);
    }

    /** Back to standing: for a while (after: lo, hi seconds) before the next scene, or (null) until calm again. */
    void endScene(double now, double[] after) {
        if (scene != null && after != null) {                // it ran out: out of it by her move, or a dissolve
            boolean out = now >= sceneT0 && moves(outfit) && A.moves.turn((sub != null ? sub : scene).name, now);
            if (!out) fadeUntil = now + 0.3;
        }
        // cut short (a tap, a talk): she stays where she was until the next scene; it ran out: back to her room
        place = after != null ? null : scene != null ? (sub != null ? sub : scene).name : place;
        scene = sub = null;
        emote = null;
        emoteUntil = null;
        nextSceneAt = after != null ? now + uniform(after[0], after[1]) : null;
    }

    void nextScene(double now) {
        endScene(now, new double[]{0, 0});
    }

    private Avatar.Scene pick(double now) {
        if (night != null && night.at(now)) return null;
        Calendar c = calendar(now);
        int minute = c.get(Calendar.HOUR_OF_DAY) * 60 + c.get(Calendar.MINUTE);
        String part = A.dayPart(minute), kind = weather.get();
        List<Avatar.Scene> ok = new ArrayList<>();
        for (Avatar.Scene sc : A.scenes) {
            boolean fits = (part != null && sc.parts.contains(part));
            for (int[] h : sc.hours) fits |= h[0] <= minute && minute < h[1];
            if (sc.weight > 0 && fits && mine(sc)) ok.add(sc);
        }
        List<Avatar.Scene> normal = new ArrayList<>(), wx = new ArrayList<>();
        for (Avatar.Scene sc : ok) {
            if (sc.weather == null) normal.add(sc);
            else if (sc.weather.equals(kind)) wx.add(sc);
        }
        int yday = c.get(Calendar.DAY_OF_YEAR);
        if (firstDay != yday) {                              // the first scene of the morning is coffee
            firstDay = yday;
            Avatar.Scene coffee = A.byName.get(goth ? "goth-coffee" : "coffee");
            if ("morning".equals(part) && normal.contains(coffee)) return coffee;
        }
        List<Avatar.Scene> all = new ArrayList<>(normal);
        all.addAll(wx);
        List<Avatar.Scene> fresh = new ArrayList<>();
        for (Avatar.Scene sc : all) if (!recent.contains(sc.name)) fresh.add(sc);
        if (fresh.isEmpty()) {
            for (Avatar.Scene sc : all) {
                if (recent.isEmpty() || !sc.name.equals(recent.get(recent.size() - 1))) fresh.add(sc);
            }
        }
        if (fresh.isEmpty()) return null;
        boolean beforeNight = night != null && Math.floorMod(night.start - minute, 1440) <= 30;
        Map<String, Double> w = new HashMap<>();
        double plain = 0;
        List<Avatar.Scene> wxf = new ArrayList<>();
        for (Avatar.Scene sc : fresh) {
            if (sc.weather != null) {
                wxf.add(sc);
                continue;
            }
            double v = sc.weight * (sc.name.equals("dozing") && beforeNight ? 3 : 1);
            w.put(sc.name, v);
            plain += v;
        }
        if (plain == 0) plain = 1.0;
        for (Avatar.Scene sc : wxf) w.put(sc.name, plain / wxf.size());   // the weather's scenes: about half
        double[] ws = new double[fresh.size()];
        for (int i = 0; i < ws.length; i++) ws[i] = w.get(fresh.get(i).name);
        return fresh.get(chooseIndex(ws));
    }

    private String scenes(double now) {
        if (scene == null) {
            if (nextSceneAt == null) nextSceneAt = now + uniform(A.sceneAfterTalk[0], A.sceneAfterTalk[1]);
            if (now >= nextSceneAt && flourish == null && !A.moves.busy()) {
                Avatar.Scene sc = pick(now);
                if (sc != null) startScene(sc, now);
                else nextSceneAt = now + 60;
            }
            if (scene == null) return null;
        }
        if (emote != null && emoteUntil != null && now >= emoteUntil) {      // a chosen scene without an action: done
            endScene(now, A.sceneGap);
            return null;
        }
        boolean joint = joint(now, sub != null ? sub : scene, sub != null ? subT0 : loopT0);
        if (now >= sceneUntil && actionT0 == null && joint) {     // (an action plays to its end: the dance)
            endScene(now, A.sceneGap);
            return null;
        }
        Avatar.Scene sc = scene;
        if (sc.variant != null && !subChecked && now - sceneT0 >= A.variantAfter) {
            subChecked = true;
            Avatar.Scene v = A.byName.get(sc.variant);
            if (v != null && sceneOk.test(v) && rng.nextDouble() < A.variantChance) {
                sub = v;
                subT0 = now;
                subUntil = Math.min(sceneUntil, now + uniform(A.variantLen[0], A.variantLen[1]));
            }
        }
        if (sub != null && now >= subUntil) {
            sub = null;
            loopT0 = now;
        }
        Avatar.Scene cur = sub != null ? sub : sc;
        double t0 = sub != null ? subT0 : loopT0;
        List<Avatar.Effect> effects = new ArrayList<>();
        for (Avatar.Effect e : cur.fx) if (!A.bursts.contains(e.name)) effects.add(e);
        String frame = null;
        if (cur.every != null) {
            if (actionT0 == null && now >= nextAction && joint) {
                actionT0 = now;
                gumPops = rng.nextDouble() < 0.3;
                gumPopped = false;
                for (Avatar.Effect e : cur.actionFx) if (A.bursts.contains(e.name)) burst(e.name, e.x, e.y, now);
            }
            if (actionT0 != null) {
                double at = now - actionT0, tot = total(cur.action);
                if (at < tot) {
                    frame = play(cur.action, at, false);
                    for (Avatar.Effect e : cur.actionFx) if (!A.bursts.contains(e.name)) effects.add(e);
                    if (cur.bubble) curBubble = bubble(at, tot, now);
                } else {
                    actionT0 = null;
                    if (sub == null) t0 = loopT0 = now;  // (it ends where the loop begins)
                    round = 0;
                    nextAction = now + uniform(cur.every[0], cur.every[1]);
                    if (emote != null) {                 // a chosen scene's action has played: done
                        endScene(now, A.sceneGap);
                        return null;
                    }
                }
            }
        }
        if (frame == null) frame = play(cur.loop, now - t0, true);
        if (cur.tilt != 0) {
            double period = total(cur.loop);
            if (period == 0) period = 1.0;
            curTilt = cur.tilt * Math.sin(2 * Math.PI * (now - t0) / period);
        }
        curEffects = effects;
        return Avatar.isClip(frame) ? frame : blink(now, frame, false);     // a clip blinks by itself
    }

    /** May she go on from her loop here: a filmed one only where it comes round, as everything that follows starts from its first picture. */
    private boolean joint(double now, Avatar.Scene sc, double t0) {
        double tot = total(sc.loop);
        if (tot <= 0 || !Avatar.isClip(sc.loop[0].frame)) return true;
        int n = (int) Math.floor((now - t0) / tot);
        boolean at = n != round && n >= 0;
        round = n;
        return at;
    }

    /** Her pursed lips in gum-blow, from the mouth point (waist-up units): the bubble grows from there. */
    private static final float GUM_DX = -10, GUM_DY = -7;

    private float[] bubble(double at, double tot, double now) {
        double grow = tot - 0.6;
        float gx = A.mouth[0] + GUM_DX, gy = A.mouth[1] + GUM_DY;
        if (at < grow) return new float[]{(float) Math.pow(at / grow, 0.8), gx, gy};
        if (gumPops) {                                   // it pops: the gum left stuck over her lips (Fx "pop")
            if (!gumPopped) {
                gumPopped = true;
                burst("gum-pop", gx, gy, now);
            }
            return null;
        }
        return new float[]{(float) Math.max(0.0, 1 - (at - grow) / 0.6), gx, gy};
    }

    // ------------------------------------------------------------------ helpers
    private double uniform(double lo, double hi) {
        return lo + (hi - lo) * rng.nextDouble();
    }

    private int chooseIndex(double[] w) {
        double sum = 0;
        for (double x : w) sum += x;
        double r = rng.nextDouble() * sum;
        for (int i = 0; i < w.length; i++) {
            r -= w[i];
            if (r < 0) return i;
        }
        return w.length - 1;
    }

    private String choose(String[] items, double[] w) {
        return items[chooseIndex(w)];
    }

    static Calendar calendar(double now) {
        Calendar c = Calendar.getInstance();
        c.setTimeInMillis((long) (now * 1000));
        return c;
    }

    static int minuteOf(double now) {
        Calendar c = calendar(now);
        return c.get(Calendar.HOUR_OF_DAY) * 60 + c.get(Calendar.MINUTE);
    }

    Set<String> sceneNames() {
        return A.byName.keySet();
    }
}
