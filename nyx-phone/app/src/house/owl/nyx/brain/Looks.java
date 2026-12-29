package house.owl.nyx.brain;

import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** "Switch to your gothic look", on the phone you carry and on the one that stays: which of her looks is asked for. */
final class Looks {
    static final String GOTH = "goth", USUAL = "nyx", OTHER = "other";

    private static final int I = Pattern.CASE_INSENSITIVE;
    private static final String IS_GOTH = "(?<goth>goth(?:ic)?|black|velvet|dark)", IS_USUAL = "(?<usual>usual|normal|regular|old|original|colou?rful|pink|everyday|first)";
    private static final String LOOK = "(?:look|style|outfit|avatar|self|clothes|hair)";
    private static final Pattern NAMED = Pattern.compile("^(?:(?:change|switch|go|turn|get)(?: back)? (?:in)?to|go|be|become|turn|wear|put on|use|show(?: me)?|let me see|go(?: back to)?) (?:the |your |my )?(?:"
            + IS_GOTH + "|" + IS_USUAL + ")(?: (?:nyx|" + LOOK + "|(?<=goth |gothic )mode))?$", I);
    private static final Pattern ANOTHER = Pattern.compile("^(?:change|switch) (?:your|the|her) (?:look|style|outfit|avatar|clothes)$|^(?:wear|put on) something (?:else|different)$|^(?:change|switch) (?:in)?to (?:your|the) other " + LOOK + "$", I);

    private Looks() {
    }

    /** GOTH, USUAL, or OTHER (the one she doesn't wear now); null when it is about something else. */
    static String asked(String heard) {
        String t = heard.strip().replaceAll("[.!?]+$", "").replaceFirst("(?i)^(?:please|can you|could you|will you) ", "").replaceFirst("(?i),? (?:please|now|again|for me)$", "").strip();
        if (ANOTHER.matcher(t).matches()) return OTHER;
        Matcher m = NAMED.matcher(t);
        if (!m.matches()) return null;
        // "show me black" or "wear the old" could be about anything
        boolean sure = t.matches("(?i).*\\b(?:nyx|" + LOOK + ")$") || t.matches("(?i).*\\bgoth(?:ic)?(?: mode)?$");
        return sure ? m.group("goth") != null ? GOTH : USUAL : null;
    }
}
