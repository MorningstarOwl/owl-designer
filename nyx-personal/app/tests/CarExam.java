import house.owl.nyx.brain.*;
import java.util.List;
/** What counts as a yes in the car, and what she keeps to herself. */
public final class CarExam {
    public static void main(String[] x) throws Exception {
        int ok = 0, n = 0, wrong = 0;
        for (String l : java.nio.file.Files.readAllLines(java.nio.file.Path.of("tests/car.tsv"))) {
            if (l.startsWith("#")) continue;
            String[] w = l.split("\t");
            Object got = switch (w[1]) {
                case "text" -> CarWords.answer(w[0], true);
                case "call" -> CarWords.answer(w[0], false);
                case "cancel" -> CarWords.cancels(w[0]);
                case "pick" -> CarWords.pick(w[0], List.of("Sam Lee, mobile", "Sam Park, work", "Mom, mobile"));
                case "yes" -> CarWords.yes(w[0]);
                case "private" -> CarWords.privately(w[0]);
                default -> CarWords.withoutCode(w[0]);
            };
            n++;
            if (String.valueOf(got).equals(w[2])) ok++;
            else System.out.println("X " + l + "   got " + got);
            if (w[1].equals("text") && got == CarWords.Answer.YES && !w[2].equals("YES")) wrong++;
        }
        System.out.println(ok + " of " + n + ", texts sent on the wrong words: " + wrong);
        System.out.println(CarWords.aloud("See https://a.b/c?d=1 for the plan " + "and more of it ".repeat(30)));
        System.out.println(CarWords.brief("Dr. Smith won in 2016. It was close. He beat 3.5 percent. And then more. And more."));
    }
}
