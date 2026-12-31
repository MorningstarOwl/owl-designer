import house.owl.nyx.brain.Confirm;
import house.owl.nyx.brain.Style;
import java.util.List;
/** What goes along with a request, and when no style does. tests/style-exam.sh */
public final class StyleExam {
    static int ok, n;
    static void is(boolean b, String what) { n++; if (b) ok++; else System.out.println("X " + what); }
    public static void main(String[] x) {
        for (String s : new String[]{"I had a horrible day. My friend is in the hospital.", "my grandma died this morning", "I feel so alone", "I'm really scared", "my dad had a heart attack", "I got fired today", "she broke up with me", "I want to die", "the smoke alarm is going off", "my dog just died", "I can\u2019t stop crying", "someone is following me", "I just got bad news", "I'm in so much pain", "what do I say at a funeral"}) is(Style.grave(s), "grave: " + s);
        for (String s : new String[]{"what's the weather", "my phone died", "the battery is dead", "I finally finished painting the hallway", "kill the lights", "how do I boil an egg", "tell me a scary story", "is it going to be a nice day", "what time does the pharmacy open", "who won the game", "it hurts to say but you were right", "how did the dinosaurs die out", "why should I go to the gym"}) is(!Style.grave(s), "not grave: " + s);
        Style.Choice f = new Style.Choice(Style.FLIRTY, "Sam", List.of("gorgeous"), "honey", "like a pirate", 0, null), s = new Style.Choice(Style.SWEET, null, List.of("gorgeous"), null, null, -1, null), none = new Style.Choice(Style.FLIRTY, null, List.of(), null, null, 1, null);
        for (boolean calm : new boolean[]{true, false}) for (String t : new String[]{Style.forHermes(f, calm), Style.forPhone(f, calm)}) { is(t.contains("honey"), "never words " + calm); is(calm != t.contains("pirate"), "own words " + calm); is(calm != t.contains("gorgeous"), "pet names " + calm); is(calm != t.contains("easier habits"), "example " + calm); }
        for (String t : new String[]{Style.forHermes(s, false), Style.forPhone(s, false), Style.forHermes(none, false), Style.forPhone(none, false)}) is(t.contains("No pet names") && !t.contains("null") && !t.contains("gorgeous"), "no pet names: " + t);
        is(Style.forHermes(s, false).contains("one short sentence"), "short"); is(Style.forHermes(none, false).contains("five sentences"), "longer");
        is(Style.hello(f, 8, 5).equals("Good morning, gorgeous. "), "hello"); is(Style.hello(s, 8, 5).equals("Good morning! I hope you slept well. "), "sweet hello"); is(Style.hello(none, 8, -3).equals("Good morning. "), "plain hello");
        is("a b c".equals(Style.clean(" a\n\n## b\t<c> ", 50)), "clean"); is(Style.clean(" \n#", 50) == null, "nothing left"); is(Style.clean("x".repeat(900), 500).length() == 500, "too long");
        is(Style.kind("I want to die").contains("988"), "988"); is(Style.kind("someone is following me").contains("911"), "911"); is(Style.kind("my grandma passed away this morning").startsWith("I'm so sorry"), "loss");
        for (String t : new String[]{"I got fired today", "I'm so sad", "my dog just died", "my friend is in the hospital"}) is(!Style.kind(t).contains("911") && !Style.kind(t).contains("988"), "no numbers: " + t);
        // the executive officer, and her own prompt
        Style.Choice e = new Style.Choice(Style.EXECUTIVE, "Sam", List.of("gorgeous"), null, null, 0, null), m = new Style.Choice(Style.MINE, null, List.of("gorgeous"), null, null, 0, null), w = new Style.Choice(Style.MINE, null, List.of(), null, null, 0, "You are a pirate queen.\nYou say arr.");
        for (String t : new String[]{Style.forHermes(e, false), Style.forPhone(e, false)}) is(t.contains("No flirting") && t.contains("No pet names") && !t.contains("gorgeous") && t.contains("Sam"), "executive: " + t);
        is(Style.forHermes(e, false).contains("ask for a yes first"), "executive asks first"); is(!Style.forHermes(s, false).contains("ask for a yes first"), "sweet doesn't");
        for (String t : new String[]{Style.forHermes(m, false), Style.forPhone(m, false)}) is(t.contains("waifu") && t.contains("gorgeous") && t.contains("never sexual"), "hers: " + t);
        for (String t : new String[]{Style.forHermes(w, false), Style.forPhone(w, false)}) is(t.contains("pirate queen") && t.contains("arr") && !t.contains("waifu") && t.contains("never sexual"), "yours: " + t);
        for (Style.Choice c : List.of(m, w, e)) for (String t : new String[]{Style.forHermes(c, true), Style.forPhone(c, true)}) is(!t.contains("waifu") && !t.contains("pirate") && !t.contains("executive") && !t.contains("gorgeous"), "calm: " + t);
        for (String t : new String[]{Style.hello(e, 8, 1), Style.hello(e, 14, 1), Style.look(e, true), Style.look(e, false), Style.wearing(e), Style.snooze(e), Style.sample(e), Style.changed(e, false, true), Style.changed(e, true, false)}) is(!t.contains("!") && !t.contains("gorgeous"), "no exclamation: " + t);
        is(Style.sample(w) == null && Style.sample(m) != null, "no example of your own words"); is("a b\nc".equals(Style.lines("a  b\n\n c ", 50)), "lines stay lines"); is(Style.lines("x\n".repeat(3000), 2000).length() <= 2000, "not too long");
        is(Style.forPhone(new Style.Choice(Style.MINE, null, List.of(), null, null, 0, "Be kind and warm. ".repeat(100)), false).length() < 1400, "the small model gets a short one");
        // the six, each of them itself in everything she says, with your name and without pet names
        is(Style.SIX.size() == 6 && !Style.SIX.contains(Style.MINE), "six and your own");
        java.util.Map<String, String> seen = new java.util.HashMap<>();
        for (String set : Style.SIX) {
            Style.Choice c = new Style.Choice(set, "Sam", List.of("gorgeous"), "honey", "like a pirate", -1, null), plain = new Style.Choice(set, null, List.of(), null, null, 0, null);
            boolean flirty = set.equals(Style.FLIRTY);
            for (String t : new String[]{Style.forHermes(c, false), Style.forPhone(c, false)}) {
                is(t.contains("Sam") && t.contains("honey") && t.contains("pirate") && !t.contains("null"), set + ", yours: " + t);
                is(flirty == t.contains("gorgeous") && flirty != t.contains("No pet names") && flirty != t.contains("o flirting"), set + ", pet names: " + t);
            }
            is(Style.forHermes(c, false).contains("one short sentence") && Style.forPhone(c, false).contains("One short sentence"), set + " short");
            is(Style.forHermes(c, false).contains("drop the style, no pet names") && Style.forPhone(c, false).contains("be calm, clear and kind instead"), set + " in a serious moment");
            is(Style.forHermes(c, true).equals(Style.forHermes(new Style.Choice(Style.SWEET, "Sam", List.of(), "honey", null, -1, null), true)) && Style.forPhone(c, true).equals(Style.forPhone(new Style.Choice(Style.SWEET, "Sam", List.of(), "honey", null, -1, null), true)), set + " is gone when something is wrong");
            is(Style.forHermes(c, false).contains("ask for a yes first") == set.equals(Style.EXECUTIVE), set + " asks first?");
            is(Style.forPhone(plain, false).length() < 900, set + " is short enough for the small model");
            java.util.List<String> all = new java.util.ArrayList<>(List.of(Style.title(set), Style.sample(c), Style.forHermes(c, false), Style.forPhone(c, false), Style.hello(plain, 8, 1), Style.hello(plain, 14, 1), Style.hello(plain, 20, 1), Style.look(c, true), Style.look(c, false), Style.wearing(c), Style.snooze(c), Style.changed(c, false, false), Style.changed(c, false, true), Style.changed(c, true, false)));
            for (int i = 0; i < all.size(); i++) if (i != 4 || !set.equals(Style.EXECUTIVE)) is(!all.get(i).isBlank() && seen.put(i + all.get(i), set) == null, set + " has its own line " + i + ": " + all.get(i));
            is(Style.hello(c, 8, 1).contains(flirty ? "gorgeous" : "Sam") && Style.sample(c).contains("Sam") && !Style.sample(plain).contains("null"), set + " knows your name");
            if (set.equals(Style.COZY) || set.equals(Style.MYSTERIOUS)) for (String t : all.subList(4, all.size())) is(!t.contains("!"), set + " is quiet: " + t);
            for (String[] l : new String[][]{Style.time(c, null), Style.timer(c), Style.alarm(c)}) for (String t : l) is(t.formatted("X").replace("X", "").length() == t.length() - 2, set + ", one blank: " + t);
            is(Style.tidy(c, "Good morning, darling.").equals(flirty ? "Good morning, darling." : "Good morning."), set + " tidy");
        }
        // what the executive officer asks about
        for (String t : new String[]{"yes", "Oh yes", "Um, yes, go ahead", "Yes, please.", "Yeah, do it", "go ahead", "Yes, cancel them all.", "sure", "okay, go ahead", "confirmed", "Yes, turn it off"}) is(Boolean.TRUE.equals(Confirm.answer(t)), "yes: " + t);
        for (String t : new String[]{"no", "Oh, leave them.", "Or leave them", "No, thanks.", "never mind", "don't", "stop", "Cancel that.", "leave it", "not now", "no, leave them on"}) is(Boolean.FALSE.equals(Confirm.answer(t)), "no: " + t);
        for (String t : new String[]{"stop the timer", "oh what time is it", "cancel my six thirty alarm", "what time is it", "yes what's the weather", "right now what time is it", "turn off the kitchen light"}) is(Confirm.answer(t) == null, "neither: " + t);
        String[][] reach = {{"turn off everything", "the whole house"}, {"turn off all the lights", "the whole house"}, {"turn everything off downstairs", "everything downstairs"}, {"turn off the first floor", "the first floor"}, {"turn off the lights on the second floor", "the second floor"}, {"turn off all the lights in the house", "the whole house"}, {"shut off every light", "the whole house"},
                {"turn off the light", null}, {"turn off the bedroom light", null}, {"turn off the bedroom lights", null}, {"turn off all the lights in the kitchen", null}, {"turn off everything in the bedroom", null}, {"turn off the floor lamp", null}, {"turn off the fan", null}, {"lights off", null}, {"turn off all the living room lights", null}, {"turn off all the lights in here", null}};
        for (String[] r : reach) is(java.util.Objects.equals(Confirm.reach(r[0]), r[1]), "reach: " + r[0] + " -> " + Confirm.reach(r[0]));
        // the last look before she speaks
        String[][] tidy = {{"The lights are on, sweetie.", "The lights are on."}, {"Good morning, sunshine.", "Good morning."}, {"Good morning, sunshine!", "Good morning!"}, {"Darling, it's six thirty.", "It's six thirty."}, {"Love, the news is short.", "The news is short."}, {"Of course, my dear. Rest well.", "Of course. Rest well."}, {"sweetie.", ""},
                {"You need milk, eggs, honey.", null}, {"Add milk, honey, and flour.", null}, {"I love that song.", null}, {"They found a honey bee.", null}, {"Rain, then clouds, then sunshine.", null}, {"The council said yes.", null}, {"It's a beautiful day.", null}, {"He plays for the Phoenix Suns, no trouble there.", null}};
        for (String[] t : tidy) is(Style.tidy(s, t[0]).equals(t[1] == null ? t[0] : t[1]) && Style.tidy(e, t[0]).equals(Style.tidy(s, t[0])), "tidy: " + t[0] + " -> " + Style.tidy(s, t[0]));
        is(Style.tidy(m, "Hello, gorgeous.").equals("Hello, gorgeous."), "flirty keeps hers"); is(Style.tidy(new Style.Choice(Style.SWEET, "Babe", List.of(), null, null, 0, null), "Hello, babe.").equals("Hello, babe."), "your own name stays");
        System.out.println(ok + " of " + n);
    }
}
