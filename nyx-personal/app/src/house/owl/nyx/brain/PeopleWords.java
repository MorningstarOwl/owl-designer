package house.owl.nyx.brain;

import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * What's said about people and their messages: whose texts to read, a reply, a phone number or address, and who "my
 * sister" is. Plain Java, no Android: tests/phase2.tsv is its exam.
 */
public final class PeopleWords {
    private PeopleWords() {
    }

    private static Pattern p(String re) {
        return Pattern.compile(re);
    }

    private static Pattern any(String re) {
        return Pattern.compile(re, Pattern.CASE_INSENSITIVE);
    }

    /** Words for a person that a contact may not be saved under. */
    private static final String REL = "(?:(?:step|half)[ -]?)?(?:sister|brother|mom|mum|mother|dad|father|wife|husband|partner|girlfriend|boyfriend|fianc[eé]e?|son|daughter|kid|grandma|grandmother|grandpa|grandfather|"
            + "aunt|uncle|cousin|niece|nephew|boss|manager|assistant|roommate|landlord|landlady|neighbor|neighbour|best friend|friend|babysitter|nanny|doctor|dentist|therapist|vet|lawyer|accountant|mechanic|hairdresser|barber|"
            + "(?:mother|father|sister|brother|son|daughter)[ -]in[ -]law)";
    private static final Pattern RELATION = p("^(?:my )?" + REL + "$");

    /** "my sister", "mom": someone she may have to ask about once. */
    public static String relation(String who) {
        String t = who == null ? "" : who.toLowerCase(java.util.Locale.US).trim();
        return RELATION.matcher(t).matches() ? t.replaceFirst("^my ", "") : null;
    }

    private static final Pattern IS_MY = any("^(?:remember (?:that )?|note that )?(?!who|what|where|when|how|she|he|it|that|this|there)([\\p{L}'.-]+(?: [\\p{L}'.-]+){0,2}) is my (" + REL + ")$");
    private static final Pattern MY_IS = any("^(?:remember (?:that )?|note that )?my (" + REL + ")(?:'s name)? is (?:called |named )?(?!a |an |the |not |so |very |sick|here|coming|in |on |at |calling|being|\\w+ing\\b)([\\p{L}'.-]+(?: [\\p{L}'.-]+){0,2})$");
    private static final Pattern WHO_IS = any("^who(?:'s| is) my (" + REL + ")$");

    private static final Pattern DETAIL = any("^(?:what(?:'s| is)|when(?:'s| is)|where(?:'s| is)|do (?:you|i) have|give me|tell me|show me|find|look up|get me|read me) (?:the )?(.+?)(?:'s|s') (?:(?:cell|mobile|home|work|office) )?"
            + "(phone number|number|cell|phone|address|e-?mail(?: address)?|birthday|house|contact(?: info| card)?)$");
    private static final Pattern DETAIL_FOR = any("^(?:what(?:'s| is)|do (?:you|i) have|give me|find|look up|get me|show me) (?:the |a |an )?(phone number|number|address|e-?mail(?: address)?|birthday) (?:for|of) (.+)$");
    private static final Pattern LIVES = any("^where does (.+) live$");

    static Move contact(String said) {
        Matcher m;
        if ((m = MY_IS.matcher(said)).matches()) return new Move("learn").arg("relation", m.group(1).toLowerCase(java.util.Locale.US)).arg("who", m.group(2));
        if ((m = IS_MY.matcher(said)).matches()) return new Move("learn").arg("relation", m.group(2).toLowerCase(java.util.Locale.US)).arg("who", m.group(1));
        if ((m = WHO_IS.matcher(said)).matches()) return new Move("contact").arg("who", "my " + m.group(1)).arg("what", "name");
        if ((m = LIVES.matcher(said)).matches()) return new Move("contact").arg("who", m.group(1)).arg("what", "address");
        String who, what;
        if ((m = DETAIL.matcher(said)).matches()) {
            who = m.group(1);
            what = m.group(2).toLowerCase(java.util.Locale.US);
        } else if ((m = DETAIL_FOR.matcher(said)).matches()) {
            who = m.group(2);
            what = m.group(1).toLowerCase(java.util.Locale.US);
        } else return null;
        // "today's number", "the president's address"
        if (who.matches("(?i)(?:today|tomorrow|yesterday|it|this|that|the .*|here|there)")) return null;
        what = what.startsWith("e") ? "email" : what.matches("address|house") ? "address" : what.equals("birthday") ? "birthday" : "number";
        if (said.toLowerCase(java.util.Locale.US).startsWith("where") && !what.equals("address")) return null;
        return new Move("contact").arg("who", who).arg("what", what);
    }

    // ------------------------------------------------------------------ reading

    private static final String MSG = "(?:text messages?|texts?|messages?)";
    private static final String NEW = "(?:(?:new|unread|recent|latest|last|newest|most recent|missed) )*";
    private static final Pattern FROM = any("^(?:(?:read|play|show|check|open|see|hear|what(?:'s| is| was| are| were)|any|are there(?: any)?|is there(?: a| any)?|do i have|have i got|did i get|got|get)\\b(?: me)?(?: (?:any|a|an|the|my|all))*(?: (?:last|latest) "
            + "(\\d|two|three|four|five))? ?" + NEW + MSG + ") (?:is |was |are |that (?:is|was) )?from (.+)$");
    private static final Pattern WHOSE = any("^(?:read|play|show|what(?:'s| is| was)|check)\\b(?: me)? (.+?)(?:'s|s') (?:(?:last|latest|newest|recent|new|unread|most recent) )*" + MSG + "$");
    private static final Pattern DID = any("^(?:did|has|have) (?!anyone|anybody|someone|somebody|i |you |we )(.+?) (?:text(?:ed)?|messaged?|repl(?:y|ied)|respond(?:ed)?|answer(?:ed)?|writ(?:e|ten)|wrote|get back to|got(?:ten)? back to|sen[dt] me (?:a |any )?" + MSG + ")(?: (?:to )?me)?(?: (?:back|yet|today|again|anything))*$");
    private static final Pattern SAY = any("^what did (?!i |you |we |it |they |that )(.+?) (?:just )?(?:say|text(?: me)?|send(?: me)?|write|want|message(?: me)?|reply)(?: (?:to me|back|in (?:her|his|their) (?:text|message)))*$");
    private static final Pattern THING = any("^what (?:was|is) the last (?:thing|text|message) (.+?) (?:text(?:ed)?|sent|messaged|wrote|said)(?: (?:to )?me)?$");
    private static final Pattern MINE = any("^what did i (?:(?:last |just )?(?:text|send|say to|tell|write(?: to)?|message|reply to)) (.+?)(?: last| in my last (?:text|message))?$"
            + "|^(?:read|what(?:'s| is| was))(?: me)? (?:my |the )?(?:last|latest) " + MSG + " (?:i sent )?to (.+)$");
    private static final Pattern UNREAD = any("\\b(?:new|unread|missed)\\b.*\\b" + MSG + "\\b|^(?:do i have|have i got|got|any|are there|is there|did i get|check)\\b(?: \\w+){0,3}? " + MSG + "(?: (?:from anyone|today|waiting))?$"
            + "|^who sent me (?:a |any |the )?(?:last )?" + MSG + "$|^(?:who|did (?:anyone|anybody|someone|somebody)|has (?:anyone|anybody|someone|somebody)) (?:just )?(?:text|messag)\\w*(?: me)?(?: (?:back|today|lately))?$|^(?:read|check|play)(?: me)? (?:all )?(?:my )?(?:texts|text messages|messages)$");

    private static final Pattern SEEN = any("^(?:mark|set) (?:(?:(?:all|every|of|my|the|these|those|new|unread|other|rest) )*" + MSG + "|(?:all of )?(?:them|those|these|it|everything)(?: all)?|all)?(?: all)? ?(?:as |to )?(?:read|seen)$"
            + "|^i(?:'ve| have)? already (?:read|seen) (?:(?:all|of|my|the|those|these|new) )*" + MSG + "$");
    private static final Pattern CHANGE = any("^(?:delete|erase|archive|trash|clear|get rid of|pin) .*\\b" + MSG + "\\b.*|^mark .*\\b" + MSG + "\\b.* as \\w+$|^mark .*\\b(?:as )?unread$");

    /** Marking and deleting. Only the phone's own messages app may do it; what she counts as new herself is hers to change. */
    static Move change(String t) {
        if (SEEN.matcher(t).matches()) return new Move("read_messages").arg("action", "seen");
        return CHANGE.matcher(t).matches() ? new Move("not_yet").arg("what", "text_change") : null;
    }

    static Move read(String said) {
        Matcher m;
        if ((m = MINE.matcher(said)).matches()) return new Move("read_messages").arg("sent", true).arg("who", name(m.group(1) != null ? m.group(1) : m.group(2)));
        if ((m = FROM.matcher(said)).matches()) {
            String n = m.group(1), who = name(m.group(2));
            if (who.matches("(?i)anyone|anybody|someone|today|yesterday|this .*|last .*")) return new Move("read_messages").arg("unread", true);
            int many = n == null ? 1 : n.matches("\\d") ? Integer.parseInt(n) : List.of("", "one", "two", "three", "four", "five").indexOf(n.toLowerCase(java.util.Locale.US));
            return new Move("read_messages").arg("who", who).arg("count", many > 1 ? many : null);
        }
        if ((m = THING.matcher(said)).matches() || (m = DID.matcher(said)).matches() || (m = SAY.matcher(said)).matches()) {
            String who = name(m.group(1));
            // "what did the doctor say" is fine; "what did the news say" isn't a person, but asking costs nothing
            return who.matches("(?i)(?:he|she|her|him|them|someone)") ? new Move("read_messages") : new Move("read_messages").arg("who", who);
        }
        if ((m = WHOSE.matcher(said)).matches() && !m.group(1).matches("(?i)it|that|today|what")) return new Move("read_messages").arg("who", name(m.group(1)));
        if (UNREAD.matcher(said).find() && !said.matches("(?i).*\\b(?:last|latest|newest|recent)\\b.*")) return new Move("read_messages").arg("unread", true);
        return null;
    }

    private static String name(String s) {
        return s.strip().replaceFirst("(?i)(?:,? (?:today|yet|please|again|lately|this morning|back|just now))+$", "").replaceFirst("(?i)'s$", "");
    }

    // ------------------------------------------------------------------ answering

    private static final Pattern REPLY = any("^(?:reply|respond|text back|write back|answer|message back|send a reply|send back)(?: (?:to )?(him|her|them|that|it|this|(?:to )(?!say\\b)\\S+(?: (?!saying|that|and|with|to\\b)\\S+)?))?(?:'s? (?:text|message))?"
            + "(?:,? (?:saying|that says|to say|and say|and tell (?:him|her|them)|and ask(?: (?:him|her|them))?|with|that))?(?:,? (.+))?$");
    private static final Pattern BACK = any("^(?:text|message|tell|let|ask) (him|her|them)(?: back)?(?: know)?(?:,? (?:saying|that says|to say|and say|that))? (.+)$");

    static Move reply(String said) {
        Matcher m = REPLY.matcher(said);
        if (m.matches()) {
            String who = m.group(1), body = m.group(2);
            if (said.matches("(?i)answer (?:the |my |a |this |that |me).*") && body == null) return null;           // a phone call, a question
            if (said.matches("(?i)(?:answer|reply) (?:the |my )(?:phone|call|door|question).*")) return null;
            if (who != null && who.matches("(?i)him|her|them|that|it|this")) who = null;
            return new Move("reply").arg("who", who == null ? null : who.replaceFirst("(?i)^to ", "")).arg("body", body);
        }
        if ((m = BACK.matcher(said)).matches()) return new Move("reply").arg("body", m.group(2));
        return null;
    }

    /** "take me to Sam's house": whose, or null when it isn't somebody's place. */
    public static String home(String where) {
        Matcher m = any("^(.+?)(?:'s|s') (?:house|place|home|apartment|address|condo)$").matcher(where);
        if (m.matches()) return m.group(1);
        m = any("^(.+?)'s$").matcher(where);
        return m.matches() && relation(m.group(1)) != null ? m.group(1) : null;
    }
}
