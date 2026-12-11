import house.owl.nyx.brain.Rules;
import java.io.BufferedReader;
import java.io.InputStreamReader;

/** One utterance per line on stdin → the rules' moves as one JSON line each (tests/rules.sh). */
public class RulesMain {
    public static void main(String[] a) throws Exception {
        BufferedReader r = new BufferedReader(new InputStreamReader(System.in, "UTF-8"));
        String line;
        while ((line = r.readLine()) != null) System.out.println(Rules.json(Rules.parse(line)));
    }
}
