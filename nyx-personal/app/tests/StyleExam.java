import house.owl.nyx.brain.Style;
import java.util.List;
/** What goes along with a request, and when no style does. tests/style-exam.sh */
public final class StyleExam {
    static int ok, n;
    static void is(boolean b, String what) { n++; if (b) ok++; else System.out.println("X " + what); }
    public static void main(String[] x) {
        for (String s : new String[]{"I had a horrible day. My friend is in the hospital.", "my grandma died this morning", "I feel so alone", "I'm really scared", "my dad had a heart attack", "I got fired today", "she broke up with me", "I want to die", "the smoke alarm is going off", "my dog just died", "I can\u2019t stop crying", "someone is following me", "I just got bad news", "I'm in so much pain", "what do I say at a funeral"}) is(Style.grave(s), "grave: " + s);
        for (String s : new String[]{"what's the weather", "my phone died", "the battery is dead", "I finally finished painting the hallway", "kill the lights", "how do I boil an egg", "tell me a scary story", "is it going to be a nice day", "what time does the pharmacy open", "who won the game", "it hurts to say but you were right", "how did the dinosaurs die out", "why should I go to the gym"}) is(!Style.grave(s), "not grave: " + s);
        Style.Choice f = new Style.Choice(Style.FLIRTY, "Sam", List.of("gorgeous"), "honey", "like a pirate", 0), s = new Style.Choice(Style.SWEET, null, List.of("gorgeous"), null, null, -1), none = new Style.Choice(Style.FLIRTY, null, List.of(), null, null, 1);
        for (boolean calm : new boolean[]{true, false}) for (String t : new String[]{Style.forHermes(f, calm), Style.forPhone(f, calm)}) { is(t.contains("honey"), "never words " + calm); is(calm != t.contains("pirate"), "own words " + calm); is(calm != t.contains("gorgeous"), "pet names " + calm); is(calm != t.contains("easier habits"), "example " + calm); }
        for (String t : new String[]{Style.forHermes(s, false), Style.forPhone(s, false), Style.forHermes(none, false), Style.forPhone(none, false)}) is(t.contains("No pet names") && !t.contains("null") && !t.contains("gorgeous"), "no pet names: " + t);
        is(Style.forHermes(s, false).contains("one short sentence"), "short"); is(Style.forHermes(none, false).contains("five sentences"), "longer");
        is(Style.hello(f, 8, 5).equals("Good morning, gorgeous. "), "hello"); is(Style.hello(s, 8, 5).equals("Good morning! I hope you slept well. "), "sweet hello"); is(Style.hello(none, 8, -3).equals("Good morning. "), "plain hello");
        is("a b c".equals(Style.clean(" a\n\n## b\t<c> ", 50)), "clean"); is(Style.clean(" \n#", 50) == null, "nothing left"); is(Style.clean("x".repeat(900), 500).length() == 500, "too long");
        is(Style.kind("I want to die").contains("988"), "988"); is(Style.kind("someone is following me").contains("911"), "911"); is(Style.kind("my grandma passed away this morning").startsWith("I'm so sorry"), "loss");
        for (String t : new String[]{"I got fired today", "I'm so sad", "my dog just died", "my friend is in the hospital"}) is(!Style.kind(t).contains("911") && !Style.kind(t).contains("988"), "no numbers: " + t);
        System.out.println(ok + " of " + n);
    }
}
