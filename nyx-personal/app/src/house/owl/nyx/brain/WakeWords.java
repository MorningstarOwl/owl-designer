package house.owl.nyx.brain;

import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** Words about her own name: turning "Hey Nyx" on or off, telling her she got it wrong, and taking the name off the front of a request. */
public final class WakeWords {
    private static final int I = Pattern.CASE_INSENSITIVE;
    /** How the phone's recognizer writes her name down. */
    private static final String NAME = "(?:nyx|nix|nicks|nick's|knicks|knick's|nyx's|nics|niks|nick|knick|nixed|next|mix|necks|nykes?|\\p{L}{1,6}(?:nix|nyx|nex|nicks|gax))";
    private static final Pattern CALLED = Pattern.compile("^\\W*(?:(?:hey|hay|hi|he|a|eh|ay|k|okay|ok)\\b\\W*)?" + NAME + "\\b\\W*", I);
    private static final Pattern POLITE = Pattern.compile("^\\W*(?:hey|hi|okay|ok)\\W+(?:nyx|nix|nicks|knicks)\\b\\W*(?=\\S)", I);
    private static final String HEY = "(?:(?:listen(?:ing)?|waiting) (?:out )?(?:for|to) )?(?:your name|(?:hey |the )?(?:nyx|nix|nicks|knicks)|(?:the |your )?wake ?word)";
    private static final Pattern OFF = Pattern.compile("^(?:stop|quit|don't|do not|no more) (?:always )?listen(?:ing)? (?:out )?(?:for|to) (?:your name|(?:hey )?(?:nyx|nix|nicks|knicks)|(?:the |your )?wake ?word)$"
            + "|^(?:turn|switch|shut) off " + HEY + "$|^(?:turn|switch|shut) " + HEY + " off$|^disable " + HEY + "$", I);
    private static final Pattern ON = Pattern.compile("^(?:start |always |keep )?listen(?:ing)? (?:out )?(?:for|to) (?:your name|hey (?:nyx|nix|nicks|knicks)|(?:the |your )?wake ?word)(.*)$"
            + "|^(?:turn|switch) on " + HEY + "(.*)$|^(?:turn|switch) " + HEY + " on(.*)$|^enable " + HEY + "(.*)$", I);
    private static final String MEANT = "what i (?:said|asked(?: for)?|meant|wanted)";
    private static final Pattern WRONG = Pattern.compile("^(?:(?:no|nope|nyx),? )?(?:"
            + "(?:that|this|it)(?:'s| is| was) (?:wrong|incorrect|not right|not " + MEANT + ")"
            + "|(?:(?:that|this|it) ?)?(?:isn't|wasn't) (?:right|" + MEANT + ")"
            + "|you (?:got (?:that|it|this) wrong|misheard(?: me| that)?|heard (?:me|that) wrong|misunderstood(?: me| that)?)"
            + "|i didn't (?:say|ask for|mean) that|wrong answer"
            + "|(?:mark|note|remember) (?:that|it|this) (?:as|was) (?:wrong|a mistake))$", I);

    private WakeWords() {
    }

    /** After "Hey Nyx" was heard: the request without her name; empty when that was all. */
    public static String strip(String heard) {
        return CALLED.matcher(heard).replaceFirst("").strip();
    }

    /** One stray word that means nothing to her: most likely her name, written down strangely. */
    public static boolean stray(String request) {
        return !request.contains(" ") && PhoneRules.parse(request).tool.equals("chat") && !request.matches("(?i)(?:hello|help|thanks|weather|news|goodnight)\\W*");
    }

    /** With the side button nobody called her, so only what is surely her name goes. */
    public static String polite(String heard) {
        return POLITE.matcher(heard).replaceFirst("");
    }

    static Move parse(String heard) {
        String t = heard.strip().replace('’', '\'').replaceAll("[.!?]+$", "").replaceAll("[“”\"]", "").replaceFirst("(?i)^(?:please|can you|could you|will you) ", "").replaceFirst("(?i)(?:,? (?:please|now|again)|, nyx)$", "").strip();
        if (WRONG.matcher(t).matches()) return new Move("wrong");
        if (t.matches("(?i)(?:stop|quit) listening|don't listen")) return new Move("stop");
        if (OFF.matcher(t).matches()) return new Move("wake").arg("mode", "off");
        Matcher m = ON.matcher(t);
        if (!m.matches()) return null;
        String when = t.matches("(?i)always.*") ? "always " : "";
        for (int i = 1; i <= m.groupCount(); i++) if (m.group(i) != null) when += m.group(i).toLowerCase(java.util.Locale.ROOT);
        return new Move("wake").arg("mode", when.matches(".*\\b(?:car|driv\\w*|head(?:set|phones?)|ear(?:buds?|phones?)|bluetooth)\\b.*") ? "out"
                : when.matches(".*\\b(?:always|all (?:day|the time)|24)\\b.*") ? "always" : when.matches(".*\\b(?:charg\\w*|plugged)\\b.*") ? "charging" : null);
    }
}
