package house.owl.nyx.personal;

import house.owl.nyx.face.Lips;
import house.owl.nyx.face.Moves;

import java.io.File;
import java.util.List;
import java.util.Random;

/** The small Nyx's moves through whole turns, as Face asks for them (film-exam.sh; no phone). With a look and "show": every frame, for a preview. */
public final class FilmExam {
    static int failed;
    static final Moves moves = new Moves();
    static String look = "goth";
    static double now = 1000;
    static int surprises;
    static List<String> due = List.of();

    static void ok(String what, Object got, Object want) {
        boolean y = String.valueOf(got).equals(String.valueOf(want));
        if (!y) failed++;
        System.out.println((y ? "ok   " : "FAIL ") + what + (y ? "" : ": " + got + ", not " + want));
    }

    /** What she does while Face asks for `goal`, move by move with its length in ms. */
    static String acts(String goal, double secs, boolean show, Lips lips) {
        StringBuilder b = new StringBuilder();
        String last = null;
        double since = now, end = now + secs;
        boolean first = true;
        for (; now < end; now += 1 / 24.0) {
            String id = moves.frame(now, goal, look), part = id == null ? "still" : id.substring(id.lastIndexOf(':', id.lastIndexOf(':') - 1) + 1, id.lastIndexOf(':'));
            if (!first && id != null && !due.isEmpty() && !due.get(0).equals(id)) surprises++;
            due = moves.ahead(now, 8);
            first = false;
            if (show) {
                String m = goal.equals(Moves.TALK) && moves.talking() ? lips.at(now, Math.abs(Math.sin(now * 11) * Math.sin(now * 3.1))) : null;
                int[] h = moves.head(now);
                System.out.println(goal + "\t" + (id == null ? "-" : id) + "\t" + (m == null ? "-" : m) + "\t" + h[0] + "\t" + h[1] + "\t" + moves.tilt(now));
            }
            if (part.equals(last)) continue;
            if (last != null) b.append(last).append(' ').append(Math.round((now - since) * 1000)).append(", ");
            last = part;
            since = now;
        }
        return b.append(last).toString();
    }

    static String order(String acts) {
        return acts.replaceAll(" \\d+", "");
    }

    /** moves.tsv: name, frames, head's x and y (film-exam.sh makes it from moves.json, or from what the moves are like). */
    public static void main(String[] a) throws Exception {
        for (String l : java.nio.file.Files.readAllLines(new File(a[0]).toPath())) {
            String[] p = l.split("\t", -1);
            int n = Integer.parseInt(p[1]);
            Moves.Move m = new Moves.Move(n, 1, n, ints(p[2]), ints(p[3]));
            int[] tilt = ints(p[4]);
            if (tilt != null) {
                m.tilt = new float[n];
                for (int i = 0; i < n; i++) m.tilt[i] = tilt[i];
            }
            moves.put(look + "/" + p[0], m);
        }
        Lips lips = new Lips(new Random(1));
        if (a.length > 1) {
            moves.stirs = false;
            acts(Moves.REST, 1, true, lips);
            acts(Moves.LISTEN, 4, true, lips);
            acts(Moves.THINK, 9, true, lips);
            acts(Moves.IDEA, 1.9, true, lips);
            acts(Moves.TALK, 11, true, lips);
            moves.stirs = true;
            acts(Moves.REST, 9, true, lips);
            return;
        }
        ok("she has her moves", moves.dressed(look), true);
        ok("she listens", order(acts(Moves.LISTEN, 5, false, lips)), "listen");
        String s = acts(Moves.THINK, 13, false, lips);
        ok("she thinks, and changes how", order(s), "think-in, think, think-long");
        surprises = 0;
        s = acts(Moves.IDEA, 2, false, lips);
        ok("she has it", order(s), "think-in, idea");
        s = acts(Moves.TALK, 3, false, lips);
        ok("she tells you", order(s), "talk");
        ok("... in the talking move, where her mouth can move", moves.talking(), true);
        s = acts(Moves.REST, 30, false, lips);
        ok("done: her still picture, and she stirs now and then", order(s).startsWith("still, idle, still"), true);
        moves.stop();
        acts(Moves.THINK, 4, false, lips);
        s = acts(Moves.TALK, 2, false, lips);
        ok("the voice before she could show that she has it", order(s), "think-in, talk");
        ok("her hand is down within 300 ms", Integer.parseInt(s.split("[ ,]")[1]) <= 300, true);
        ok("she is glad, and stays so", order(acts(Moves.HAPPY, 3, false, lips)), "happy");
        ok("every frame was announced before it came", surprises, 0);
        System.out.println(failed == 0 ? "all ok" : failed + " failed");
        if (failed > 0) System.exit(1);
    }

    static int[] ints(String s) {
        return s.isEmpty() ? null : java.util.Arrays.stream(s.split(",")).mapToInt(v -> (int) Math.round(Double.parseDouble(v))).toArray();
    }
}
