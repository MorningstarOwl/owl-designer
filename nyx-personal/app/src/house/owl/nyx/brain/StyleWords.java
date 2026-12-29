package house.owl.nyx.brain;

import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** "Be sweet today", "be more professional", "always be flirty", "stop flirting", "call me Sam", "don't call me gorgeous". */
public final class StyleWords {
    private static final int I = Pattern.CASE_INSENSITIVE;
    private static final String FLIRTY = "flirt(?:y|ier|atious)|playful|cheeky|sass(?:y|ier)|fun|funnier", SWEET = "sweet(?:er)?|gentle(?:r)?|kind(?:er)?|nice(?:r)?|polite|calm(?:er)?|softer",
            EXECUTIVE = "professional|serious|formal|precise|proper|business ?like|(?:an? |my |the )?executive(?: officer)?|efficient";
    private static final Pattern BE = Pattern.compile("^(?:be|act|sound|talk)(?: (?:a bit|a little|a little bit|much|way))?(?<less> less)?(?: more)? (?:(?<flirty>" + FLIRTY + ")|(?<sweet>" + SWEET + ")|(?<executive>" + EXECUTIVE + "))(?: with me| to me)?$", I);
    /** "Switch to professional mode", "use your sweet personality". */
    private static final Pattern MODE = Pattern.compile("^(?:switch|change|go|turn|set|use|put on)(?: yourself| your personality)?(?: back)?(?: to| into| on)?(?: your| the| a)? (?:(?<flirty>flirty|playful)|(?<sweet>sweet)|(?<executive>" + EXECUTIVE + "))(?: (?:mode|personality|style|self|voice))?$", I);
    private static final Pattern STOP = Pattern.compile("^(?:stop|quit|no(?: more)?|less|don't|do not) flirt(?:ing)?(?: with me| so much)*$|^tone (?:it|the flirting) down$", I);
    private static final Pattern MORE = Pattern.compile("^(?:flirt(?: more| with me)*|more flirting)$", I);
    private static final Pattern BACK = Pattern.compile("^(?:be yourself(?: again)?|(?:go )?back to (?:normal|your (?:usual|normal|old) self)|(?:be|act) normal(?: again)?)$", I);
    private static final Pattern CALL = Pattern.compile("^call me (?<name>[\\p{L}][\\p{L}'\\-]*(?: [\\p{L}][\\p{L}'\\-]*)?)$", I);
    /** "Call me a cab", "call me back", "call me when...": not names. */
    private static final Pattern NOT = Pattern.compile("^(?:an?|the|at|on|in|when|if|later|back|tomorrow|tonight|today|now|again|maybe|after|before|please|crazy|from|with|to|my|your|some|something|anything|whatever|that|this|an uber|someone|every)\\b.*", I);
    private static final Pattern DROP = Pattern.compile("^(?:don't|do not|never|stop|quit) call(?:ing)? me (?:(?<that>that|names|pet names|by (?:a )?pet names?)|(?<pet>[\\p{L}'\\-]+))$", I);

    private StyleWords() {
    }

    public static Move parse(String heard) {
        String t = heard.strip().replaceAll("[.!?]+$", "").replace('\u2019', '\'').replaceFirst("(?i)^(?:please|can you|could you|will you|i want you to|i'd like you to) ", "").strip();
        String s = t.replaceFirst("(?i),? please$", "");
        boolean always = false;
        Matcher a = Pattern.compile("^(?:always|from now on,?) |,? (?:always|from now on|every day|forever)$", I).matcher(s);
        if (a.find()) {
            always = true;
            s = a.replaceAll("");
        }
        s = s.replaceFirst("(?i),? (?:for )?(?:today|now|tonight|a while|the rest of the day)$", "").strip();
        Matcher m = BE.matcher(s);
        if (m.matches()) {
            boolean less = m.group("less") != null;
            if (m.group("executive") != null) return less ? new Move("style").arg("back", true) : to(Style.EXECUTIVE, always);
            return to((m.group("flirty") != null) != less, always);
        }
        if ((m = MODE.matcher(s)).matches()) return to(m.group("executive") != null ? Style.EXECUTIVE : m.group("flirty") != null ? Style.FLIRTY : Style.SWEET, always);
        if (STOP.matcher(s).matches()) return to(false, always);
        if (MORE.matcher(s).matches()) return to(true, always);
        if (BACK.matcher(s).matches()) return new Move("style").arg("back", true);
        if ((m = DROP.matcher(s)).matches()) {
            if (m.group("that") != null) return new Move("callme").arg("drop", "*");
            return NOT.matcher(m.group("pet")).matches() ? null : new Move("callme").arg("drop", m.group("pet").toLowerCase(java.util.Locale.US));
        }
        if ((m = CALL.matcher(s)).matches() && !NOT.matcher(m.group("name")).matches()) return new Move("callme").arg("name", name(m.group("name")));
        return null;
    }

    private static Move to(boolean flirty, boolean always) {
        return to(flirty ? Style.FLIRTY : Style.SWEET, always);
    }

    private static Move to(String set, boolean always) {
        Move m = new Move("style").arg("set", set);
        return always ? m.arg("always", true) : m;
    }

    /** Speech recognition writes "captain" small. */
    private static String name(String s) {
        StringBuilder b = new StringBuilder();
        for (String w : s.split(" ")) b.append(b.length() == 0 ? "" : " ").append(Character.toUpperCase(w.charAt(0))).append(w.substring(1));
        return b.toString();
    }
}
