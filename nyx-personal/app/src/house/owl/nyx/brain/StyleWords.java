package house.owl.nyx.brain;

import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** "Be sweet today", "be more professional", "always be flirty", "stop flirting", "call me Sam", "don't call me gorgeous", "use your cozy voice". */
public final class StyleWords {
    private static final int I = Pattern.CASE_INSENSITIVE;
    private static final String FLIRTY = "flirt(?:y|ier|atious)|playful|cheeky|sass(?:y|ier)|fun", SWEET = "sweet(?:er)?|gentle(?:r)?|kind(?:er)?|nice(?:r)?|polite|calm(?:er)?|softer",
            EXECUTIVE = "professional|serious|formal|precise|proper|business ?like|(?:an? |my |the )?executive(?: officer)?|efficient",
            WITTY = "wit(?:ty|tier)|clever(?:er)?|funn(?:y|ier)|sarcastic|wry|dry|humorous", COZY = "co[sz](?:y|ier)|snug|soothing|comforting|homey", MYSTERIOUS = "mysterious|enigmatic|mystical";
    /** Those that aren't each other's opposite: "less" of one of them is her usual self. */
    private static final java.util.Map<String, String> OTHERS = java.util.Map.of("executive", Style.EXECUTIVE, "witty", Style.WITTY, "cozy", Style.COZY, "mysterious", Style.MYSTERIOUS);
    /** "Use your cozy voice", "change your voice to the dark one": her voice only, never her personality. Those are the names they have (Voices). */
    private static final String NAMES = "(?<voice>cute|witty|co[sz]y|executive|mysterious|dark|own|usual|normal|regular)";
    private static final Pattern VOICE = Pattern.compile("^(?:(?:switch|change|go|use|put on|speak|talk)(?: back)?(?: to| with| in)?(?: your| the| a)? " + NAMES + " voice|(?:switch|change|set|turn) (?:your|the) voice(?: back)? to (?:the |your )?" + NAMES.replace("<voice>", "<one>") + "(?: one| voice)?)$", I);
    private static final Pattern BE = Pattern.compile("^(?:be|act|sound|talk)(?: (?:a bit|a little|a little bit|much|way))?(?<less> less)?(?: more)? (?:(?<flirty>" + FLIRTY + ")|(?<sweet>" + SWEET + ")|(?<executive>" + EXECUTIVE + ")|(?<witty>" + WITTY + ")|(?<cozy>" + COZY + ")|(?<mysterious>" + MYSTERIOUS + "))(?: with me| to me)?$", I);
    /** "Switch to professional mode", "use your sweet personality". */
    private static final Pattern MODE = Pattern.compile("^(?:switch|change|go|turn|set|use|put on)(?: yourself| your personality)?(?: back)?(?: to| into| on)?(?: your| the| a)? (?:(?<flirty>flirty|playful)|(?<sweet>sweet)|(?<executive>" + EXECUTIVE + ")|(?<witty>witty|funny|sarcastic)|(?<cozy>co[sz]y)|(?<mysterious>mysterious))(?: (?:mode|personality|style|self|voice))?$", I);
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
            String other = other(m);
            if (other != null) return less ? new Move("style").arg("back", true) : to(other, always);
            return to((m.group("flirty") != null) != less, always);
        }
        if ((m = VOICE.matcher(s)).matches()) {
            String v = (m.group("voice") != null ? m.group("voice") : m.group("one")).toLowerCase(java.util.Locale.US);
            return new Move("voice").arg("set", v.equals("cosy") ? "cozy" : v.matches("usual|normal|regular") ? "own" : v);
        }
        if ((m = MODE.matcher(s)).matches()) return to(other(m) != null ? other(m) : m.group("flirty") != null ? Style.FLIRTY : Style.SWEET, always);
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

    private static String other(Matcher m) {
        for (java.util.Map.Entry<String, String> e : OTHERS.entrySet()) if (m.group(e.getKey()) != null) return e.getValue();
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
