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
                if (show) System.out.println(ms + "\t" + (loud() ? 1 : 0) + "\t" + face.frame());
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
            p[i] = stop ? 0 : (float) (0.2 * Math.sin(i * 0.05));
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

    public static void main(String[] a) {
        if (a.length > 0) {
            show = true;
            Turn t = new Turn(new FaceProbe("reading", new Random(3)), true);
            t.run(1000);
            t.face.state("listening", t.ms);
            t.run(2200);
            t.face.state("processing", t.ms);
            t.run(100);
            t.play(voice(350, 5, 140), Sounding.Now.ASIDE);
            t.run(5200);
            t.play(voice(1600, 200, 250), Sounding.Now.TALKING);
            t.play(voice(1300, 200, 250), Sounding.Now.TALKING);
            t.more = false;
            t.run(3800);
            t.done(false);
            t.run(1500);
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
        System.out.println(failed == 0 ? "all ok" : failed + " failed");
        System.exit(failed == 0 ? 0 : 1);
    }
}
