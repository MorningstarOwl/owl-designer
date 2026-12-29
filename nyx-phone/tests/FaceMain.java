package house.owl.nyx.voice;

import house.owl.nyx.face.FaceProbe;

import java.util.Random;

/**
 * Whole turns on the computer: what is played (Sounding, as Tts feeds it), what her face does with it (Director,
 * told what Conductor's FaceFollows tells it). The rule that must hold: her mouth never moves while she's silent.
 */
public final class FaceMain {
    static final int RATE = 25_920;
    static int failed;
    static boolean show;                                    // --show: a slow answer as time, sound, picture (for a preview)

    /** A speaker and a turn, 20 ms at a time. */
    static final class Turn {
        final FaceProbe face;
        final boolean answering;
        Sounding heard = new Sounding(RATE);
        final StringBuilder seen = new StringBuilder();
        long ms, head, written, loudUntil = -1;
        java.util.List<float[]> playing = new java.util.ArrayList<>();
        Sounding.Now told = Sounding.Now.WAITING;
        boolean talking, more = true;
        int silentMouth, silentRun, worst, talkFrames;
        String last = "";

        Turn(FaceProbe f, boolean answering) {
            face = f;
            this.answering = answering;
        }

        void play(float[] pcm, Sounding.Now as) {
            heard.add(pcm, as);
            playing.add(pcm);
            written += pcm.length;
        }

        boolean loud() {                                    // is there sound at the speaker's position?
            long at = head;
            for (float[] p : playing) {
                if (at < p.length) return Math.abs(p[(int) at]) > 0.01f || at + 40 < p.length && Math.abs(p[(int) at + 40]) > 0.01f;
                at -= p.length;
            }
            return false;
        }

        void run(long forMs) {
            for (long end = ms + forMs; ms < end; ms += 20) {
                head = Math.min(written, head + RATE / 50);
                if (ms % 80 == 0 || head >= written) {       // Tts looks after each write: every 79 ms
                    Sounding.Now n = heard.at(head, ms, more);
                    if (n != told) tell(told = n);
                }
                if (loud()) loudUntil = ms;
                String m = face.at(ms);
                if (!m.equals(last)) seen.append(seen.length() == 0 ? "" : " ").append(last = m);
                if (show) System.out.println(ms + "\t" + (loud() ? 1 : 0) + "\t" + face.frame() + "\t" + face.mouthNow() + "\t" + face.wears());
                boolean open = face.lipsApart();
                if (open) talkFrames++;
                silentRun = open && ms - loudUntil > 0 ? silentRun + 20 : loudUntil == ms ? 0 : open ? silentRun : 0;
                worst = Math.max(worst, silentRun);
            }
        }

        void tell(Sounding.Now n) {                          // Conductor.FaceFollows, word for word
            switch (n) {
                case TALKING:
                    if (talking) face.mouth("on", ms);
                    else face.state("responding", ms);
                    talking = true;
                    break;
                case PAUSE:
                    face.mouth("off", ms);
                    break;
                default:
                    if (!answering) {
                        face.mouth("off", ms);
                        break;
                    }
                    if (talking) face.state("processing", ms);
                    talking = false;
                    face.mouth(n == Sounding.Now.ASIDE ? "on" : "off", ms);
            }
        }

        void done(boolean cut) {
            face.mouth(answering ? "done" : "off", ms);
            if (cut) face.cut();
            face.state("wake", ms);
        }
    }

    static float[] voice(int ms, int leadMs, int tailMs) {
        float[] p = new float[RATE * (ms + leadMs + tailMs) / 1000];
        int a = RATE * leadMs / 1000, b = a + RATE * ms / 1000;
        for (int i = a; i < b; i++) {
            boolean stop = (i - a) / (RATE / 20) % 6 == 5;       // a 50 ms stop inside the words now and then
            double syllable = show ? 0.25 + 0.75 * Math.abs(Math.sin((i - a) * 1.0 / RATE * 14) * Math.sin((i - a) * 1.0 / RATE * 5.3 + 1)) : 1;
            p[i] = stop ? 0 : (float) (0.2 * syllable * Math.sin(i * 0.05));
        }
        return p;
    }

    static void ok(String what, Object got, Object want) {
        boolean y = String.valueOf(got).equals(String.valueOf(want));
        if (!y) failed++;
        System.out.println((y ? "ok   " : "FAIL ") + what + (y ? "" : ": " + got + ", not " + want));
    }

    static void quiet(String what, Turn t) {
        boolean y = t.worst <= 260;                 // the look comes every 80 ms, and 120 ms of quiet close her mouth
        if (!y) failed++;
        System.out.println((y ? "ok   " : "FAIL ") + what + ": mouth open in silence at most " + t.worst + " ms");
    }

    /** What she does, move by move, each with its length in ms (rounded to 10), from `ms` to `ms + forMs`. */
    static String acts(FaceProbe f, long ms, long forMs) {
        StringBuilder b = new StringBuilder();
        String last = null;
        long since = ms;
        for (long t = ms; t < ms + forMs; t += 10) {
            f.at(t);
            String d = f.doing();
            if (d.equals(last)) continue;
            if (last != null) b.append(last).append(' ').append(t - since).append(", ");
            last = d;
            since = t;
        }
        return b.append(last).toString();
    }

    /** The same, without the lengths. */
    static String order(String acts) {
        return acts.replaceAll(" \\d+", "");
    }

    static void most(String what, long got, long limit) {
        boolean y = got <= limit;
        if (!y) failed++;
        System.out.println((y ? "ok   " : "FAIL ") + what + ": " + got + " ms, at most " + limit);
    }

    static long len(String acts, String move) {
        for (String a : acts.split(", ")) if (a.startsWith(move + " ")) return Long.parseLong(a.substring(move.length() + 1));
        return -1;
    }

    /** With her moves: she gets from each to the next by way of standing, in time, and no frame comes as a surprise. */
    static void moves() {
        FaceProbe f = new FaceProbe("reading", new Random(2), true);
        String s = acts(f, 0, 5000);
        ok("into a scene by her turn, backwards", order(s), "turn/reading, reading/loop");
        f.state("listening", 5000);
        s = acts(f, 5000, 6000);
        ok("called in a scene", order(s), "turn/reading, body/listen-in, body/listen");
        most("turned to you", len(s, "turn/reading"), 1100);
        f.state("processing", 11000);
        s = acts(f, 11000, 16000);
        ok("she thinks, and changes how after a while", order(s), "body/listen-in, body/think-in, body/think, body/think-long, body/think");
        most("out of listening", len(s, "body/listen-in"), 400);
        f.state("responding", 27000);
        s = acts(f, 27000, 2000);
        ok("the answer", order(s), "body/think-in, body/talk");
        most("her hand down before she talks", len(s, "body/think-in"), 300);
        f.state("processing", 29000);
        f.at(29010);
        s = acts(f, 29000, 1000);
        ok("more to come", order(s), "body/think-in");
        f.state("responding", 30000);
        s = acts(f, 30000, 9000);
        ok("the rest of it, longer than one talking move", order(s), "body/think-in, body/talk");
        f.mouth("off", 39000);
        ok("a breath: she goes on, lips shut", order(acts(f, 39000, 500)) + " " + f.lipsApart(), "body/talk false");
        f.mouth("done", 39500);
        f.state("wake", 39500);
        s = acts(f, 39500, 4000);
        ok("then happy, and she stands", order(s), "body/happy, neutral-1");
        f.scene("reading", 43500);
        acts(f, 43500, 500);
        f.state("listening", 44000);
        s = acts(f, 44000, 3000);
        ok("called while getting into a scene", order(s), "turn/reading, body/listen-in, body/listen");
        most("back from there", len(s, "turn/reading"), 600);
        FaceProbe e = new FaceProbe(null, new Random(4), true);
        e.state("listening", 0);
        acts(e, 0, 3000);
        e.scene("reading", 3000);
        ok("a scene picked while she listens: she goes on listening", order(acts(e, 3040, 2500)).replace("turn/reading, ", ""), "body/listen-in, body/listen");
        f.cut();
        f.state("wake", 47000);
        s = acts(f, 47000, 2500);
        ok("called off", order(s), "body/listen-in, neutral-1");
        f.scene("reading", 49500);
        acts(f, 49500, 5000);
        f.endScene(54500);
        s = acts(f, 54500, 3000);
        ok("a scene runs out", order(s), "turn/reading, neutral-1");
        ok("every frame announced before it came", f.surprises + " of " + (f.moveFrames > 3000), "0 of true");

        f = new FaceProbe(null, new Random(6), true).more();   // the moves that came later: standing about, and another way to talk
        s = acts(f, 0, 40000);
        ok("just standing, she stirs now and then", order(s).startsWith("neutral-1, body/idle, neutral-1, body/idle"), true);
        most("a stir, once", len(s, "body/idle"), 6100);
        f.state("listening", 40000);
        f.state("wake", 40000);
        long at = 40000;
        while (!f.doing().equals("body/idle") && at < 60000) f.at(at += 20);
        f.state("listening", at + 500);
        ok("called while she stirs", order(acts(f, at + 500, 3000)), "body/listen-in, body/listen");
        f.state("responding", at + 3500);
        ok("a long answer, two ways of talking by turns", order(acts(f, at + 3500, 18000)), "body/listen-in, body/talk, body/talk-more, body/talk");
        ok("... all announced", f.surprises, 0);

        f = new FaceProbe("reading", new Random(7), true);
        f.at(0);
        ok("no pictures of her gothic look: she stays as she is", f.look(true, 100) + " " + f.wears(), "false everyday");
        f = new FaceProbe("reading", new Random(7), true).dark();
        acts(f, 0, 5000);
        ok("asked for it in a scene", f.look(true, 5000), true);
        s = acts(f, 5000, 200000);
        ok("she changes at once, and no colorful scene comes", order(s) + " " + f.wears(), "neutral-1 goth");
        ok("... nor can one be chosen", f.emote("reading", 205000), false);
        f.state("listening", 206000);
        s = acts(f, 206000, 3000);
        f.state("processing", 209000);
        s += ", " + acts(f, 209000, 3000);
        f.state("responding", 212000);
        s += ", " + acts(f, 212000, 3000);
        ok("she listens, thinks and talks in it", order(s), "goth/listen-in, goth/listen, goth/listen-in, goth/think-in, goth/think, goth/think-in, goth/talk");
        f.state("wake", 215000);
        f.at(215000);
        ok("and back", f.look(false, 216000), true);
        acts(f, 216000, 1500);
        ok("... in her everyday clothes", f.wears(), "everyday");
        s = acts(f, 217500, 200000);
        ok("... with her scenes", order(s).contains("sketching/loop"), true);

        // her gothic look's own scenes and bed
        f = new FaceProbe(null, new Random(4), true).dark().own();
        f.look(true, 0);
        acts(f, 0, 2000);
        ok("a scene of her gothic look, chosen", f.emote("goth-cat", 2000), true);
        ok("... its action as soon as she is there, and back", order(acts(f, 2000, 12000)), "turn/goth-cat, goth-cat/action, turn/goth-cat, neutral-1");
        f = new FaceProbe(null, new Random(4), true).dark().own();
        f.look(true, 0);
        s = acts(f, 0, 200000);
        ok("... and it comes by itself", order(s).contains("turn/goth-cat, goth-cat/loop, goth-cat/action, goth-cat/loop") ? "yes" : order(s), "yes");
        f = new FaceProbe(null, new Random(4), true).dark().own();
        f.look(true, 0);
        String was = "";
        int pic = 0, early = 0, joints = 0;
        for (long t = 0; t < 900000; t += 20) {
            f.at(t);
            String now = f.doing();
            if (was.startsWith("goth-cat/") && !now.equals(was)) {
                joints++;
                if (pic < (was.endsWith("loop") ? 191 : 119) || !now.startsWith("turn/") && f.picture() > 2) early++;
            }
            was = now;
            pic = f.picture();
        }
        ok("... every loop and action runs to its end and goes on from the first picture", (joints > 20) + " " + early, "true 0");
        f = new FaceProbe(null, new Random(4), true).dark().own().oneWay("goth-cat");
        f.look(true, 0);
        acts(f, 0, 2000);
        f.emote("goth-cat", 2000);
        ok("... a turn that can't go backwards leads out only", order(acts(f, 2000, 12000)), "goth-cat/action, turn/goth-cat, neutral-1");
        f = new FaceProbe(null, new Random(4), true).dark().own();
        f.look(true, 0);
        f.night(true);
        s = acts(f, 0, 60000);
        ok("by night she is in her own bed", order(s).endsWith("goth-sleep/loop"), true);
        f.state("listening", 60000);
        ok("... and wakes by her turn", order(acts(f, 60000, 4000)), "turn/goth-sleep, goth/listen-in, goth/listen");

        for (int seed = 0; seed < 20; seed++) {              // a whole turn with sound, as above
            Turn t = new Turn(new FaceProbe("reading", new Random(seed), true), true);
            t.run(3000);
            t.face.state("listening", t.ms);
            t.run(2500);
            t.face.state("processing", t.ms);
            t.run(80);
            t.play(voice(350, 5, 140), Sounding.Now.ASIDE);
            t.run(5000);
            t.play(voice(1500, 200, 250), Sounding.Now.TALKING);
            t.run(1900);
            t.play(voice(1200, 200, 250), Sounding.Now.TALKING);
            t.more = false;
            t.run(1700);
            t.done(false);
            t.run(2500);
            if (seed == 0 || t.worst > 260) quiet("a slow answer with her moves", t);
            if (seed == 0) ok("the same moods as without them", t.seen, "calm listening processing responding happy calm");
            if (seed == 0 || t.talkFrames < 80) ok("her lips move for the answer", t.talkFrames >= 80, true);
        }
        // interrupted at any moment, over and over: always a frame, never a mouth in silence
        Random r = new Random(5);
        String[] st = {"listening", "processing", "responding", "wake"};
        f = new FaceProbe("reading", r, true).more();
        long ms = 0;
        java.util.Set<String> seen = new java.util.TreeSet<>();
        for (int i = 0; i < 3000; i++) {
            if (r.nextInt(12) == 0) f.scene("reading", ms);
            else if (r.nextInt(12) == 0) f.oops(ms);
            else f.state(st[r.nextInt(4)], ms);
            long to = ms + 20 + r.nextInt(r.nextInt(10) == 0 ? 15000 : 2500);
            for (; ms < to; ms += 20) {
                f.at(ms);
                seen.add(f.doing());
            }
        }
        ok("told anything at any time", f.surprises + " " + seen, "0 [body/happy, body/idle, body/listen, body/listen-in, body/oops, body/talk, body/talk-more, body/think, "
                + "body/think-in, body/think-long, neutral-1, reading/loop, turn/reading]");

        Sounding h = new Sounding(RATE);                     // the loudness her mouth follows
        float[] p = new float[RATE];
        for (int i = 0; i < p.length; i++) p[i] = (float) ((i < RATE / 2 ? 0.05 : 0.3) * Math.sin(i * 0.3));
        h.add(p, Sounding.Now.TALKING);
        h.at(RATE / 4, 1000, false);
        float soft = h.loud(1000);
        h.at(RATE * 3 / 4, 1500, false);
        ok("soft, then loud", (soft > 0.1 && soft < 0.25) + " " + (h.loud(1500) > 0.9) + " " + (h.loud(1580) > 0.9), "true true true");
    }

    public static void main(String[] a) throws java.io.IOException {
        if (a.length > 0) {
            show = true;                                     // --show [moves.tsv [goth]]: with her moves, as measured; she changes into her gothic look first
            java.util.List<String[]> m = new java.util.ArrayList<>();
            if (a.length > 1) for (String l : java.nio.file.Files.readAllLines(java.nio.file.Path.of(a[1]))) m.add(l.split("\t"));
            FaceProbe.MEASURED = m;
            Turn t = new Turn(new FaceProbe("reading", new Random(3), a.length > 1), true);
            t.face.loud(() -> t.heard.loud(t.ms));
            t.run(a.length > 1 ? 3000 : 1000);
            if (a.length > 2) {
                t.face.dark().look(true, t.ms);
                t.run(12000);
            }
            t.face.state("listening", t.ms);
            t.run(a.length > 2 ? 4000 : 2200);
            t.face.state("processing", t.ms);
            t.run(100);
            t.play(voice(350, 5, 140), Sounding.Now.ASIDE);
            t.run(5200);
            t.play(voice(1600, 200, 250), Sounding.Now.TALKING);
            t.play(voice(1300, 200, 250), Sounding.Now.TALKING);
            t.more = false;
            t.run(3800);
            t.done(false);
            t.run(a.length > 1 ? 3000 : 1500);
            return;
        }
        for (int seed = 0; seed < 20; seed++) {
            boolean say = seed == 0;
            // called in a scene, a question, "Mm.", Hermes takes 3 s, two sentences with a gap
            Turn t = new Turn(new FaceProbe("reading", new Random(seed)), true);
            t.run(1000);
            t.face.state("listening", t.ms);
            t.run(2000);
            t.face.state("processing", t.ms);
            t.run(100);
            t.play(voice(300, 5, 140), Sounding.Now.HUM);
            t.run(400);
            int before = t.talkFrames;
            t.run(2600);
            if (say) ok("no talking before the answer", t.talkFrames - before, 0);
            t.play(voice(1500, 200, 250), Sounding.Now.TALKING);
            t.run(1900);
            t.play(voice(1200, 200, 250), Sounding.Now.TALKING);
            t.more = false;
            t.run(1700);
            t.done(false);
            t.run(2500);
            if (say || !t.seen.toString().equals("calm wake processing responding happy calm")) ok("a slow answer", t.seen, "calm wake processing responding happy calm");
            if (say || t.worst > 260) quiet("a slow answer", t);

            // "Okay.", "One sec." after 3 s, the answer after 8 s
            t = new Turn(new FaceProbe(null, new Random(seed)), true);
            t.face.state("listening", 0);
            t.run(2000);
            t.face.state("processing", t.ms);
            t.run(60);
            t.play(voice(350, 5, 140), Sounding.Now.ASIDE);
            t.run(3000);
            boolean lips = t.talkFrames > 0;
            t.play(voice(700, 200, 250), Sounding.Now.TALKING);
            t.run(5000);
            t.play(voice(2500, 200, 250), Sounding.Now.TALKING);
            t.more = false;
            t.run(3000);
            t.done(false);
            t.run(1000);
            if (say) ok("her lips move for \"Okay\"", lips, true);
            if (say || t.worst > 260) quiet("a very slow answer", t);
            if (say) ok("a very slow answer", t.seen, "listening processing responding processing responding happy");
        }
        Turn t = new Turn(new FaceProbe("reading", new Random(1)), false);
        t.run(1000);
        t.play(voice(1500, 200, 300), Sounding.Now.TALKING);
        t.run(3500);
        t.play(voice(1500, 200, 300), Sounding.Now.TALKING);
        t.more = false;
        t.run(2000);
        t.done(false);
        t.run(500);
        ok("an announcement in a scene, its second half late", t.seen, "calm responding happy");
        quiet("an announcement", t);

        t = new Turn(new FaceProbe("reading", new Random(1)), true);
        t.face.state("listening", 0);
        t.run(1000);
        t.done(true);
        t.run(3000);
        ok("called off after a second", t.seen, "wake calm");

        t = new Turn(new FaceProbe(null, new Random(1)), true);
        t.face.state("processing", 0);
        t.run(500);
        t.play(voice(3000, 0, 0), Sounding.Now.TALKING);
        t.run(1000);
        t.done(true);
        t.face.state("listening", t.ms);
        t.run(300);
        t.face.state("processing", t.ms);
        t.run(300);
        t.done(false);
        t.run(300);
        ok("\"Hey Nyx\" over her answer, and the next turn smiles", t.seen, "processing responding listening processing happy");

        t = new Turn(new FaceProbe(null, new Random(1)), true);
        t.face.state("processing", 0);
        t.run(100);
        t.play(voice(500, 0, 100), Sounding.Now.TALKING);
        t.more = false;
        t.run(700);
        t.face.mouth("done", t.ms);
        t.run(1500);
        ok("said something, and the turn goes on", t.seen, "processing responding processing");

        t = new Turn(new FaceProbe(null, new Random(1)), true);
        t.face.state("processing", 0);
        t.run(300);
        t.done(true);
        t.face.oops(t.ms);
        t.run(300);
        ok("nothing made out", t.seen, "processing oops");
        moves();
        System.out.println(failed == 0 ? "all ok" : failed + " failed");
        System.exit(failed == 0 ? 0 : 1);
    }
}
