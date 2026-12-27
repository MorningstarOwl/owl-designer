package house.owl.nyx.brain;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** "Remember that…", "forget…", "what do you remember", private chat and the history, said out loud. Plain Java: tests/KeepExam.java. */
public final class MemoryWords {
    private MemoryWords() {
    }

    private static final String ASK = "(?:please |can you |could you |will you |would you |i want you to |i need you to )?";
    private static final Pattern PRIVATE_ON = Pattern.compile("^" + ASK + "(?:(?:start|open|begin|turn on|switch to|go|go to|have|let's have|make this)(?: a| an| into)?(?: new)? )?(?:private|incognito|off the record)(?: (?:chat|mode|conversation))?(?: on| please)?$");
    private static final Pattern PRIVATE_OFF = Pattern.compile("^" + ASK + "(?:(?:stop|end|close|leave|exit|quit|turn off|finish)(?: the| this)? (?:private|incognito)(?: (?:chat|mode|conversation))?|private (?:chat|mode) off)$");
    private static final Pattern HISTORY = Pattern.compile("^" + ASK + "(?:(?:show|open|see|view|go to|search|delete|clear|erase|wipe)(?: me)? )?(?:my |our |the |your )?(?:chat |conversation )?(?:history|(?:past|old|previous|earlier) (?:chats?|conversations?))$|^what did (?:i|we) (?:ask|talk about|say|discuss)(?: you)?(?: about)? (?:yesterday|today|earlier|last week|last night|this morning)$");
    private static final Pattern LIST = Pattern.compile("^(?:what|which things) (?:do|did|can) (?:you|i) (?:remember|know|ask you to remember|tell you to remember)(?: about (?:me|us))?$|^" + ASK + "(?:show|open|see|list)(?: me)? (?:what you(?:'ve)? remember(?:ed)?|(?:your|my|the) (?:notes?|memory|memories))$");
    private static final Pattern RECALL = Pattern.compile("^what (?:do|did) (?:you|i) (?:remember|ask you to remember|tell you to remember|tell you) about (?:the |my |our )?(.+)$");
    private static final Pattern FORGET = Pattern.compile("^" + ASK + "(?:forget|stop remembering|don't remember|delete the note)(?: that| about| what (?:i|you) (?:said|know|told you|remember) about)? (?!it$|that$|this$|about it$|about that$|about this$|i (?:said|asked)|how |why |to )(?:the |my |our )?(.+)$");
    private static final Pattern REMEMBER = Pattern.compile("^(?:hey nyx,? |nyx,? )?" + ASK + "(?:remember|make a note|take a note|note down|note|write down|don't forget|keep in mind|save a note)(?: for me)?(?:,|:)?(?: that)? (?!me$|when |the time |how |what |who |why |if |us$|this$|it$|that$)(.+)$", Pattern.CASE_INSENSITIVE);

    /** A move "private", "history" or "memory" (action: list, recall, forget, add), or null. */
    public static Move parse(String heard) {
        String t = PhoneRules.bare(heard);
        if (PRIVATE_OFF.matcher(t).matches()) return new Move("private").arg("on", false);
        if (PRIVATE_ON.matcher(t).matches()) return new Move("private").arg("on", true);
        if (HISTORY.matcher(t).matches()) return new Move("history");
        if (LIST.matcher(t).matches()) return new Move("memory").arg("action", "list");
        Matcher m = RECALL.matcher(t);
        if (m.matches()) return new Move("memory").arg("action", "recall").arg("what", m.group(1));
        m = FORGET.matcher(t);
        if (m.matches()) return new Move("memory").arg("action", "forget").arg("what", m.group(1));
        m = REMEMBER.matcher(heard.strip().replaceFirst("[.!?]+$", ""));
        if (m.matches() && t.split(" ").length > 2) return new Move("memory").arg("action", "add").arg("what", note(m.group(1)));
        return null;
    }

    /** The note as it is kept: "the router is in the closet" -> "The router is in the closet". */
    public static String note(String s) {
        s = s.strip().replaceAll("\\s+", " ").replaceFirst("[.!?]+$", "").replaceFirst("(?i)^to ", "");
        if (s.length() > 300) s = s.substring(0, 299).stripTrailing() + "…";
        return s.isEmpty() ? s : s.substring(0, 1).toUpperCase(Locale.US) + s.substring(1);
    }

    private static final Set<String> PLAIN = Set.of(("a an the and or but if of to in on at by for from with about into over is are was were be been am do does did done have has had can could should would will i me my mine you your yours we us our he him his she her it its they them their "
            + "this that these those what when where who whom whose which why how much many some any no not don't isn't there here now then today tomorrow yesterday tonight please tell know like want need get got make go good best one two new old just also really very thing things time day remember forget note").split(" "));

    private static Set<String> words(String s) {
        Set<String> out = new HashSet<>();
        for (String w : s.toLowerCase(Locale.US).replace("’", "'").replaceAll("'s\\b", "").split("[^\\p{L}\\p{N}']+")) {
            if (w.length() < 2 || PLAIN.contains(w)) continue;
            // "allergies" and "allergy", "parked" and "park" are one word here
            w = w.length() > 4 ? w.replaceFirst("ies$", "y").replaceFirst("(?<=[^s])s$", "") : w.replaceFirst("(?<=\\w{2}[^s])s$", "");
            out.add(w.length() > 5 ? w.replaceFirst("(?:ing|ed)$", "") : w);
        }
        return out;
    }

    /** The notes that go with a question: those that share a word that says something, the best first, five at most. */
    public static List<String> fit(String heard, List<String> notes) {
        Set<String> asked = words(heard);
        List<String> out = new ArrayList<>();
        int[] score = new int[notes.size()];
        for (int n = 0; n < score.length; n++) for (String w : words(notes.get(n))) if (asked.contains(w)) score[n]++;
        for (int want = 20; want > 0 && out.size() < 5; want--) for (int n = 0; n < score.length && out.size() < 5; n++) if (Math.min(score[n], 20) == want) out.add(notes.get(n));
        return out;
    }
}
