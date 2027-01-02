import house.owl.nyx.voice.SpeechStream;
import house.owl.nyx.voice.TextNorm;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;

/** How she reads things (spoken.tsv) and where she takes a breath (cuts.tsv). Run by spoken.sh. */
public final class SpokenMain {
    static int ok, n;

    static void is(String want, String got, String what) {
        n++;
        if (want.equals(got)) ok++;
        else System.out.println("X " + what + "\n    want " + want + "\n    got  " + got);
    }

    /** The pieces, `step` letters at a time; what is there is taken before more comes, as on the phone. */
    static String pieces(String s, int step) {
        SpeechStream t = new SpeechStream(2);
        List<String> out = new ArrayList<>();
        for (int i = 0; i < s.length(); i += step) {
            t.add(s.substring(i, Math.min(s.length(), i + step)));
            if (step < s.length()) for (String c; (c = t.ready()) != null; ) out.add(c);
        }
        t.end();
        for (String c; (c = t.ready()) != null; ) out.add(c);
        return String.join("|", out);
    }

    static List<String[]> rows(String f) throws Exception {
        List<String[]> out = new ArrayList<>();
        for (String l : Files.readAllLines(Path.of(f))) if (!l.isBlank() && !l.startsWith("# ")) out.add(l.split("\t", 2));
        return out;
    }

    public static void main(String[] a) throws Exception {
        for (String[] r : rows(a[0])) is(r[1], TextNorm.normalize(r[0]), r[0]);
        System.out.println(a[0] + ": " + ok + " of " + n);
        int was = ok, of = n;
        for (String[] r : rows(a[1])) {
            is(r[1], pieces(r[0], r[0].length()), "whole: " + r[0]);
            is(r[1], pieces(r[0], 1), "letter by letter: " + r[0]);
        }
        // a whole announcement is cut by TextNorm itself: in as many pieces as its written form (the caption needs that), none inside a number
        for (String s : new String[]{"The number for the clinic in town is 435-555-0106, and they open at nine.", "Dr. Smith will see you on 12/29/2026 at 2 PM, so leave early and bring the forms.", "It is 7:50 AM. You have one meeting."}) {
            List<String> said = TextNorm.sentences(TextNorm.normalize(s));
            is("" + TextNorm.sentences(s).size(), "" + said.size(), "as many pieces: " + s + " " + said);
            String some = "(?:zero|one|two|three|four|five|six|seven|eight|nine|ninth|twenty)";
            is("false", "" + String.join("|", said).matches(".*\\b" + some + ",?\\|" + some + "\\b.*"), "not inside a number: " + said);
        }
        // words with accents, for the voice that needs every word in its dictionary
        java.util.Set<String> has = java.util.Set.of("cafe", "naive", "resume", "rose", "jose", "the", "hah", "la", "pain", "yo", "rez", "uh", "may", "row", "say", "fee", "on", "z", "q");
        for (String[] r : new String[][]{{"The café", "The cafe"}, {"Cafés", "cafe"}, {"cafe\u0301", "cafe"}, {"José", "Jose"}, {"naïve", "naive"}, {"jalapeño", "hah la pain yo"}, {"jalapen\u0303o", "hah la pain yo"},
                {"jalapenos", "hah la pain yo"}, {"résumé", "rez uh may"}, {"resume", "resume"}, {"rosé", "row say"}, {"rose", "rose"}, {"fiancée", "fee on say"}, {"žq", "z q"}})
            is(r[1], TextNorm.guard(TextNorm.normalize(r[0]), has, x -> { }), "dictionary: " + r[0]);
        is("The café has jalapeño.", TextNorm.normalize("The cafe\u0301 has jalapeño."), "written as it is for the other voices");
        System.out.println(a[1] + ": " + (ok - was) + " of " + (n - of));
        System.exit(ok == n ? 0 : 1);
    }
}
