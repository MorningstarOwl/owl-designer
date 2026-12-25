package house.owl.nyx.brain;

import java.util.List;
import java.util.Locale;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * What counts as an answer in the car, where nothing can be tapped: "send it", "cancel", "the second one"; and what she never reads
 * out there. A text goes only on words that can hardly mean anything else. Plain Java: tests/car.tsv.
 */
public final class CarWords {
    public enum Answer {YES, NO, CHANGE, UNCLEAR}

    private CarWords() {
    }

    private static final String SOFT = "(?:(?:yes|yeah|yep|yup|ok|okay|sure|please|alright|all right|perfect|great|good|nyx) )*";
    private static final Pattern SEND = Pattern.compile("^" + SOFT + "(?:go ahead and |you can )?send (?:it|that|this|the (?:text|message))(?: (?:off|now|please|to (?:him|her|them)|nyx|thanks|thank you))*$");
    private static final Pattern CALL = Pattern.compile("^" + SOFT + "(?:go ahead and )?(?:call|ring)(?: (?:it|him|her|them|now|please))*$");
    private static final Pattern NO = Pattern.compile("^(?:oh )?(?:no|nope|nah|never ?mind|cancel|stop|wait|don't|dont|do not|forget (?:it|that)|not now|hold on|delete (?:it|that)|leave it)\\b.*|^(?:actually|oh)? ?(?:cancel|stop|never ?mind)\\b.*|.*\\b(?:don't|dont|do not|never) (?:send|call)\\b.*");
    private static final Pattern CHANGE = Pattern.compile("^(?:no |wait |actually )*(?:change|redo|fix|edit) (?:it|that|this|the (?:text|message|words))\\b.*|^(?:no |wait |actually )*(?:let me )?(?:try|say|do) (?:it|that) again$|^(?:no )?that's (?:wrong|not (?:right|what i said))$|^start over$");

    static String plain(String s) {
        return s.toLowerCase(Locale.US).replace('’', '\'').replaceAll("[^\\p{L}\\p{N}' ]", " ").replaceAll("\\s+", " ").strip();
    }

    /** `send`: a text, which a bare "yes" doesn't send. Otherwise a call, where "yes" will do. */
    public static Answer answer(String heard, boolean send) {
        String t = plain(heard);
        if (CHANGE.matcher(t).matches()) return Answer.CHANGE;
        if (NO.matcher(t).matches()) return Answer.NO;
        if (send) return SEND.matcher(t).matches() ? Answer.YES : Answer.UNCLEAR;
        return CALL.matcher(t).matches() || yes(heard) ? Answer.YES : Answer.UNCLEAR;
    }

    /** While she says "Calling Sam": the start of it is enough, there are only seconds. */
    public static boolean cancels(String heard) {
        return plain(heard).matches("(?:.* )?(?:no|nope|cancel|stop|wait|don't|dont|never ?mind|hang up|wrong)(?: .*)?");
    }

    private static final Pattern YES = Pattern.compile("^(?:(?:yes|yeah|yep|yup|sure|ok|okay|please|go ahead|go for it|do it|read (?:it|them|that|them all)(?: to me)?|let's hear (?:it|them)|i do|absolutely|nyx|thanks|thank you) ?)+$");

    public static boolean yes(String heard) {
        return YES.matcher(plain(heard)).matches();
    }

    public static boolean no(String heard) {
        return NO.matcher(plain(heard)).matches();
    }

    /** Somebody else is in the car. TRUE: texts stay quiet from here on; FALSE: no longer; null: about something else. */
    public static Boolean privately(String heard) {
        String t = plain(heard).replaceFirst("^(?:please |can you |go into |turn on |switch to |start )+", "");
        if (t.matches("(?:turn off|stop|end|leave|exit) private mode|private mode off|i'm alone(?: now| again)?")) return false;
        return t.matches("private mode(?: on| please)?|(?:i'm|i am) not alone|(?:don't|do not) read (?:me )?my (?:texts|messages)(?: out loud| aloud)?|someone(?:'s| is) (?:here|with me|in the car)(?: with me)?") ? true : null;
    }

    private static final String[][] NTH = {{"first", "one", "1", "1st"}, {"second", "two", "2", "2nd"}, {"third", "three", "3", "3rd"}, {"fourth", "four", "4", "4th"}, {"fifth", "five", "5", "5th"}};

    /** Which of these was meant: by its place, or by words only one of them has. -1: can't tell. */
    public static int pick(String heard, List<String> labels) {
        String t = plain(heard).replaceFirst("^(?:um |uh |the |call |text |number |option |i want |i mean |it's |yes )+", "").replaceFirst(" (?:one|please|number)$", "");
        if (t.equals("last") && !labels.isEmpty()) return labels.size() - 1;
        for (int k = 0; k < Math.min(NTH.length, labels.size()); k++) for (String n : NTH[k]) if (t.equals(n)) return k;
        int best = -1, most = 0;
        boolean twice = false;
        for (int k = 0; k < labels.size(); k++) {
            List<String> has = List.of(plain(labels.get(k)).split(" "));
            int n = 0;
            for (String w : t.split(" ")) if (w.length() > 1 && !w.matches("the|one|and|my|on") && has.contains(w)) n++;
            if (n > most) {
                most = n;
                best = k;
                twice = false;
            } else if (n == most && n > 0) twice = true;
        }
        return twice ? -1 : best;
    }

    private static final Pattern CODE = Pattern.compile("(?i)\\b(?:code|passcode|pin|otp|one[- ]time|verification|verify|2fa|two[- ]factor|password|authenticat\\w*|log ?in|sign[- ]?in)\\b");
    private static final Pattern NUMBER = Pattern.compile("\\b(?:[A-Z]{1,3}-)?(?:\\d{4,8}|\\d{3}[ -]\\d{3,4})\\b(?![/:])");

    /** The words without a login code, or null when there is none in them. */
    public static String withoutCode(String s) {
        if (!CODE.matcher(s).find()) return null;
        Matcher m = NUMBER.matcher(s);
        return m.find() ? m.replaceAll("a hidden code") : null;
    }

    /** What is read aloud on the road: no codes, no links, and not much more than a sentence or two. */
    public static String aloud(String body) {
        String safe = withoutCode(body), s = (safe == null ? body : safe).replaceAll("https?://\\S+", "a link").replaceAll("\\s+", " ").strip();
        if (s.length() > 240) {
            int cut = s.lastIndexOf(' ', 220);
            s = s.substring(0, cut > 100 ? cut : 220) + "… and it goes on.";
        }
        return s.matches("(?s).*[.!?…]$") ? s : s + ".";
    }

    /** An answer from a model, cut to what can be followed while driving. */
    public static String brief(String s) {
        String t = s.replaceAll("\\s+", " ").strip();
        Matcher m = Pattern.compile("(?<!\\b(?:Mr|Ms|Dr|St|vs|Mrs))[.!?…]+[\"”']?(?=\\s|$)").matcher(t);
        int end = 0;
        for (int n = 0; n < 3 && m.find(); n++) if (n == 0 || m.end() <= 320) end = m.end();
        return end == 0 ? t : t.substring(0, end);
    }
}
