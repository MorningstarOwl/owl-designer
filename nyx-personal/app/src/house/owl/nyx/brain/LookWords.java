package house.owl.nyx.brain;

import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** "Switch to your gothic look": which of her sets of pictures she wears. */
final class LookWords {
    private static final int I = Pattern.CASE_INSENSITIVE;
    private static final String GOTH = "(?<goth>goth(?:ic)?|black|velvet|dark)", USUAL = "(?<usual>usual|normal|regular|old|original|colou?rful|pink|everyday|first)";
    private static final String LOOK = "(?:look|style|outfit|avatar|self|clothes|hair)";
    private static final Pattern NAMED = Pattern.compile("^(?:(?:change|switch|go|turn|get)(?: back)? (?:in)?to|wear|put on|use|show(?: me)?|let me see|go(?: back to)?) (?:the |your |my )?(?:"
            + GOTH + "|" + USUAL + ")(?: (?:nyx|" + LOOK + "))?$", I);
    private static final Pattern OTHER = Pattern.compile("^(?:change|switch) (?:your|the|her) (?:look|style|outfit|avatar|clothes)$|^(?:wear|put on) something (?:else|different)$|^(?:change|switch) (?:in)?to (?:your|the) other " + LOOK + "$", I);

    private LookWords() {
    }

    static Move parse(String heard) {
        String t = heard.strip().replaceAll("[.!?]+$", "").replaceFirst("(?i)^(?:please|can you|could you|will you) ", "").replaceFirst("(?i),? (?:please|now|again|for me)$", "").strip();
        if (OTHER.matcher(t).matches()) return new Move("look");
        Matcher m = NAMED.matcher(t);
        if (!m.matches()) return null;
        // "show me black" or "wear the old" could be about anything
        boolean sure = t.matches("(?i).*\\b(?:nyx|" + LOOK + ")$") || t.matches("(?i).*\\bgoth(?:ic)?$");
        return sure ? new Move("look").arg("which", m.group("goth") != null ? "goth" : "nyx") : null;
    }
}
