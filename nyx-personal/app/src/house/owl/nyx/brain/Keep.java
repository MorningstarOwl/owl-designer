package house.owl.nyx.brain;

import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * What may stay in the history on the phone. Never the words of a text or an email, a code, a phone number or a street address;
 * for those there is one line that says what was done. Plain Java: tests/KeepExam.java.
 */
public final class Keep {
    /** What you asked and what she said, fit to be kept. `said` is null when only the line about it stays. */
    public record Kept(String asked, String said) {
    }

    public static final int ASKED = 500, SAID = 4000;

    private Keep() {
    }

    /** Asked to write to someone, though the rules made something else of it. */
    private static final Pattern WRITING = Pattern.compile("(?i)^(?:(?:hey |ok(?:ay)? )?nyx,? )?(?:please |can you |could you |will you )?(?:(?:send|write|shoot|draft|compose)\\b.*\\b(?:text|message|e-?mail|sms|reply|note to)\\b.*|(?:text|message|e-?mail|sms|reply|respond|answer)\\b.*|(?:tell|let) (?!me\\b|us\\b)[\\w' ]{1,40}?\\b(?:that|know|i'm|i am|i'll|i will|we|to)\\b.*)");
    private static final Pattern READING = Pattern.compile("(?i)\\b(?:my|the|any|new|last|unread|read) (?:\\w+ ){0,2}(?:texts?|messages?|e-?mails?|inbox|mail)\\b");

    /**
     * `tool` is what she took it for, `who` whom it was to or from. Null: nothing to keep (louder, stop, the flashlight).
     */
    public static Kept of(String tool, String action, String who, String heard, String said) {
        // a long one isn't a name: the words of a text got into it
        String name = who == null || who.isBlank() || who.strip().split("\\s+").length > 3 ? null : cut(hide(who.strip()), 60);
        switch (tool) {
            case "stop", "wrong", "volume", "media", "flashlight", "battery", "time", "settings", "wake", "look", "private", "history" -> {
                return null;
            }
            case "read_messages" -> {
                return only(name == null ? "Looked at your texts" : "Looked at texts from " + name);
            }
            case "text" -> {
                return only(name == null ? "Worked on a text" : "Worked on a text to " + name);
            }
            case "reply" -> {
                return only(name == null ? "Worked on an answer to a message" : "Worked on an answer to " + name);
            }
            case "mail" -> {
                return only("write".equals(action) || "reply".equals(action) || "send".equals(action) || "draft".equals(action) ? name == null ? "Worked on an email" : "Worked on an email to " + name
                        : name == null ? "Looked at your email" : "Looked at email from " + name);
            }
            case "contact" -> {
                return only(name == null ? "Looked something up in your contacts" : "Looked up " + name + " in your contacts");
            }
            case "rundown" -> {
                return only("Gave you your rundown");
            }
            case "door" -> {
                return only("Checked the front door");
            }
            default -> {
            }
        }
        if (heard == null || heard.isBlank()) return null;
        if (WRITING.matcher(heard.strip()).matches()) return only("Something about a message");
        if (READING.matcher(heard).find()) return only("Something about your messages");
        return new Kept(cut(hide(heard.strip()), ASKED), said == null || said.isBlank() ? null : cut(hide(said.strip()), SAID));
    }

    private static Kept only(String line) {
        return new Kept(line, null);
    }

    private static String cut(String s, int most) {
        return s.length() <= most ? s : s.substring(0, most - 1).stripTrailing() + "…";
    }

    // ------------------------------------------------------------------ codes, numbers, addresses

    private static final String DIGIT = "(?:zero|oh|one|two|three|four|five|six|seven|eight|nine|double|triple)";
    private static final Pattern MAIL = Pattern.compile("[\\w.+-]+@[\\w-]+(?:\\.[\\w-]+)+|(?i:\\b[\\w.]+ at (?:gmail|outlook|hotmail|yahoo|icloud|proton|protonmail|aol) dot (?:com|net|org|me)\\b)");
    private static final String WAY = "(?:street|str|st|avenue|ave|road|rd|lane|ln|drive|dr|boulevard|blvd|court|ct|way|circle|cir|place|pl|highway|hwy|parkway|pkwy|terrace|ter|trail|trl|loop|cove|alley|square|sq)";
    private static final String SIDE = "(?:north ?east|north ?west|south ?east|south ?west|north|south|east|west|n\\.?e\\.?|n\\.?w\\.?|s\\.?e\\.?|s\\.?w\\.?|[nsew]\\.?)";
    /** The town and the zip code that may follow. */
    private static final String TOWN = "(?:(?:,? (?:apt|apartment|unit|suite|ste|#)\\.? ?#?\\w{1,6})?,? (?:[A-Z][\\w.']+ ?){1,3},? (?:[A-Z]{2}|[A-Z][a-z]+)\\.?(?: \\d{5}(?:-\\d{4})?)|(?:,? (?:apt|apartment|unit|suite|ste|#)\\.? ?#?\\w{1,6})?)";
    private static final Pattern STREET = Pattern.compile("(?<![:.\\w])\\d{1,6}[a-zA-Z]? (?i:(?:" + SIDE + " )?(?!(?:more |quick |short |long )?(?:minutes?|mins?|hours?|hrs?|miles?|mi|km|kilometers?|days?|degrees?|percent|am|pm|people|ways?)\\b)(?:(?!(?:at|in|for|on|to|and|or|is|are|was|by|from|with|of|if|a|an|my|your|their|our|this|that|usual)\\b)[\\w.']+ ){1,4}?" + WAY + "\\b\\.?(?: " + SIDE + "\\b)?)" + TOWN
            // 1234 South 500 East, as in Utah
            + "|\\b\\d{1,6} (?i:" + SIDE + ") \\d{1,5} (?i:" + SIDE + ")(?![\\w'])" + TOWN
            + "|\\b(?i:p\\.? ?o\\.? box) \\d+");
    private static final Pattern ZIP = Pattern.compile("\\b(?:[A-Z]{2}|(?i:zip(?: code)?(?: is)?)) \\d{5}(?:-\\d{4})?\\b");
    private static final Pattern DATE = Pattern.compile("\\b(?:19|20)\\d\\d-\\d\\d-\\d\\d\\b");
    private static final Pattern LONG = Pattern.compile("(?<![\\w$€£.,])(?:\\+?\\(?\\d(?:[ ().\\-–]{0,2}\\d){6,})(?![\\w%])");
    private static final Pattern SPOKEN = Pattern.compile("(?i)\\b" + DIGIT + "(?:[ ,-]+" + DIGIT + "){4,}\\b");
    private static final String SECRET = "(?:codes?|pins?|pass ?codes?|pass ?words?|pass ?phrases?|otp|one[- ]time \\w+|verification|security number|social|combination|cvv|card|account|routing|license|passport|member(?:ship)? number)";
    /** "the wifi password is hunter2": what comes after "is" goes, whatever it looks like. */
    private static final Pattern IS = Pattern.compile("(?i)\\b(" + SECRET + "\\b(?:\\s+(?:for|to|of|at|on)\\s+(?:[\\w']+\\s+){0,4}?[\\w']+)?(?:\\s+number)?\\s*(?:is|was|:|=|are|will be|changed to)\\s*)(?!(?:in|on|at|not|the|a|an|my|your|wrong|right|correct|under|with|written|still|expired|needed|required|only|usually|very|too|valid|good)\\b)([^\\s,;]+(?:[ -]\\d+)*)");
    private static final Pattern NEAR = Pattern.compile("(?i)\\b" + SECRET + "\\b");
    private static final Pattern GROUP = Pattern.compile("(?<![\\w$€£])(?=[A-Z\\d-]*\\d)[A-Z\\d]{1,4}(?:-?[A-Z\\d]{2,5}){1,4}(?![\\w%])|(?<![\\w$€£])\\d(?:[ -]?\\d){2,}(?![\\w%])");
    private static final Pattern FEW = Pattern.compile("(?i)\\b" + DIGIT + "(?:[ ,-]+" + DIGIT + "){2,}\\b");

    /** The same words with codes, phone numbers, street addresses and email addresses taken out. */
    public static String hide(String s) {
        if (s == null) return null;
        s = MAIL.matcher(s).replaceAll("[email address]");
        s = STREET.matcher(s).replaceAll("[address]");
        // a date looks like a phone number: it steps aside
        java.util.List<String> dates = new java.util.ArrayList<>();
        s = DATE.matcher(s).replaceAll(m -> {
            dates.add(m.group());
            return "\u0001";
        });
        s = LONG.matcher(s).replaceAll("[number]");
        s = SPOKEN.matcher(s).replaceAll("[number]");
        if (NEAR.matcher(s).find()) {
            s = IS.matcher(s).replaceAll(m -> Matcher.quoteReplacement(m.group(1) + (m.group(2).startsWith("[") ? m.group(2) : "[hidden]")));
            s = GROUP.matcher(s).replaceAll("[number]");
            s = FEW.matcher(s).replaceAll("[number]");
        }
        s = ZIP.matcher(s).replaceAll(m -> m.group().substring(0, m.group().lastIndexOf(' ')) + " [zip]");
        for (String d : dates) s = s.replaceFirst("\u0001", d);
        return s;
    }

    /** Is there anything in it she mustn't write down as a note? */
    public static boolean secret(String s) {
        return !hide(s).equals(s);
    }
}
