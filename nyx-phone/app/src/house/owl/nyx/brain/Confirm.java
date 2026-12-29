package house.owl.nyx.brain;

import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * What the executive officer asks about before she does it: things that reach far. Never one light, one lamp or one room.
 * Plain Java, so that it can be tested on any computer (nyx-personal/app/tests/style-exam.sh).
 */
public final class Confirm {
    private Confirm() {
    }

    private static final Pattern YES = Pattern.compile("^(?:(?:yes|yeah|yep|yup|sure|okay|ok|correct|affirmative|confirm(?:ed)?|proceed|approved|absolutely|of course|please(?: do)?|do it|go ahead|go for it|that's right|right|i'm sure|do that|make it so)(?:[, ]+|$))+(?:nyx|please|thanks|thank you|do|it|all of them|everything|cancel (?:them|it)(?: all)?|turn (?:it|them) off)*$");
    private static final Pattern NO = Pattern.compile("^(?:no|nope|nah|negative|don't|do not|never ?mind|forget (?:it|that)|leave (?:it|them)(?: on| alone)?|wait|hold on|not now)\\b.*|^(?:cancel|stop)(?: that| it)?$");

    /** Null: neither, so it is a new request. */
    public static Boolean answer(String t) {
        String s = t.strip().replaceAll("[.!?]+$", "").toLowerCase(java.util.Locale.US).replace('\u2019', '\'');
        s = s.replaceFirst("^(?:(?:oh|or|um|uh|well|hmm|mm)[, ]+)+(?=\\w)", "");            // "No, leave them" is sometimes written down as "Oh, leave them"
        if (NO.matcher(s).matches()) return false;
        return YES.matcher(s).matches() ? true : null;
    }

    private static final Pattern FLOOR = Pattern.compile("\\b(?:the )?(?:(?<which>first|second|third|top|ground|main|upper|lower|bottom|whole|entire) floor|(?<way>upstairs|downstairs))\\b");
    private static final Pattern HOUSE = Pattern.compile("\\b(?:everything|everywhere|(?:whole|entire) (?:house|home|place)|every (?:light|lamp|room)|all (?:of )?(?:the |my |our )?(?:rooms|floors)"
            + "|(?:lights?|lamps?) in (?:the|every) (?:house|room))\\b|\\b(?:all|every one)(?: of)?(?: the| my| our)? (?:lights?|lamps?)(?: (?:off|out|now|please|in the house|at home))*$");
    /** "Everything in the kitchen" is one room. */
    private static final Pattern ROOM = Pattern.compile("\\b(?:in|of) (?:the |my |our )?(?!house\\b|home\\b|whole\\b|entire\\b)(?:[a-z']+ )?(?:room|bedroom|kitchen|office|bathroom|garage|hall|hallway|den|basement|attic|closet|porch|patio|yard|here)\\b");

    /** How far "turn off ..." reaches, as she says it: "the whole house", "the first floor"; null when that is one room or less. */
    public static String reach(String heard) {
        String t = heard.toLowerCase(java.util.Locale.US).replaceAll("[.!?,]+", " ").replaceAll("\\s+", " ").strip();
        Matcher m = FLOOR.matcher(t);
        if (m.find()) return m.group("way") != null ? "everything " + m.group("way") : "the " + m.group("which") + " floor";
        return HOUSE.matcher(t).find() && !ROOM.matcher(t).find() ? "the whole house" : null;
    }
}
