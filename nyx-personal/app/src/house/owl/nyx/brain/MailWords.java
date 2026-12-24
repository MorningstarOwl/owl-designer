package house.owl.nyx.brain;

import java.time.LocalTime;
import java.util.Locale;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * What was asked about email, and about the morning rundown. A "mail" move: unread, latest, from (who), about (what), write (who, about, body)
 * or reply (who, body). Nothing here can delete, forward or send.
 */
public final class MailWords {
    private MailWords() {
    }

    private static Pattern p(String re) {
        return Pattern.compile(re, Pattern.CASE_INSENSITIVE);
    }

    private static final String MAIL = "(?:e-?mails?|gmails?)", NEW = "(?:(?:new|unread|recent|latest|last|newest|most recent|important|urgent) )*";
    private static final String SAYING = "(?:saying|that says|to say|and say|which says|telling (?:him|her|them)|and tell (?:him|her|them)|to tell (?:him|her|them)|that|with)";
    /** These keep their word, because "ask if she's free" is what to write. */
    private static final String ASKING = "(?:and |to )?(?:ask(?:ing)?|let(?:ting)? (?:him|her|them) know|thank(?:ing)?|remind(?:ing)?|invit(?:e|ing)|congratulat(?:e|ing)|apologi[sz](?:e|ing)|confirm(?:ing)?)\\b";
    private static final String BODY = "(?:,? (?:" + SAYING + ",? (?<body>.+)|(?<asks>" + ASKING + ".*)))?";

    private static final Pattern WRITE = p("^(?:(?:send|write|draft|compose|shoot|start|make|type(?: up)?) (?:me )?(?:an? |the )?(?:new |quick |short |nice )?" + MAIL + "(?: (?:to |for )?(?<rest>.+))?"
            + "|(?:send|write|shoot|drop) (?<to>(?:my )?\\S+(?: \\S+)?) an? (?:new |quick |short |nice )?" + MAIL + "(?<more> .+)?"
            + "|e-?mail (?!apps?\\b|address|from\\b|about\\b|accounts?\\b|settings\\b|is\\b|isn't\\b|me (?:back|when|if)\\b)(?<who>.+))$");
    private static final String STARTS = "(?:i|i'm|i'll|i've|i'd|we|we're|we'll|we've|you|you're|he's|she's|they're|it's|it|the|my|our|your|this|there's|can|could|would|will|please|is|are|do|does|did|thanks|thank|yes|no|"
            + "okay|sorry|hey|hi|happy|merry|let's|don't|what|when|where|how|if|to)\\b";
    private static final Pattern TO = p("^(?<who>(?:my )?\\S+(?: (?!about\\b|saying\\b|that\\b|to\\b|and\\b|asking\\b|telling\\b|letting\\b|with\\b|which\\b)\\S+){0,3}?)(?: (?:back|an? e-?mail))?(?:,? (?:about|regarding) (?<about>.+?))?" + BODY + "$");
    private static final Pattern PLAIN = p("^(?<who>(?:my )?\\S+(?: (?!" + STARTS + ")\\S+)?),? (?<body>" + STARTS + ".+)$");

    private static final Pattern REPLY = p("^(?:reply|respond|answer|write back|send a reply)(?: to)?(?: (?:that|this|the|my|his|her|their|(?<whose>(?:my )?\\S+(?: \\S+)?)(?:'s|s')))? (?:last |latest |new )?" + MAIL + "(?: from (?<from>(?:my )?\\S+(?: (?!saying|that|and|to\\b|with)\\S+)?))?" + BODY + "$");
    private static final Pattern BACK = p("^e-?mail (?:him|her|them)(?: back)?(?:,? (?:(?:saying|that) )?(?<body>.+))?$|^(?:e-?mail|write) (?<who>(?:my )?\\S+(?: \\S+)?) back by e-?mail(?:,? (?:saying|that) (?<body2>.+))?$");

    private static final String LOOK = "(?:(?:read|show|check|open|see|hear|find|pull up|summari[sz]e|sum up|search(?: for)?|look for|get|what(?:'s| is| was| are| were| does| did| do)|any|are there(?: any)?|is there(?: an?| any)?|do i have|have i (?:got(?:ten)?|received)|did i (?:ever )?(?:get|receive)|i got|got)\\b)(?: me)?(?: (?:any|a|an|the|my|all|that|for))*";
    private static final Pattern FROM = p("^" + LOOK + " ?" + NEW + MAIL + "(?: (?:is|was|are|that|which|came|i got|in my inbox))* from (?<who>.+?)(?: (?:say|today|yet|yesterday|this morning|(?:about|with|regarding)(?: .+)?))?$");
    private static final Pattern WHOSE = p("^(?:read|show|check|find|summari[sz]e|sum up|what(?:'s| is| was)(?: in)?|what (?:does|did))\\b(?: me)? (?<who>(?!what|it|that|today)\\S+(?: \\S+){0,2}?)(?:'s|s') " + NEW + MAIL + "(?<say> (?:say|about|said|saying))?$");
    private static final Pattern DID = p("^(?:did|has|have) (?<who>(?!i |you |we )\\S+(?: \\S+){0,2}?) (?:e-?mail(?:ed)?(?: me)?|(?:sen[dt]|written|write) me (?:an? |any )?" + NEW + MAIL + "|(?:answer(?:ed)?|repl(?:y|ied) to) my e-?mail)(?: (?:back|yet|today|again|anything))*$");
    private static final Pattern SAY = p("^what did (?<who>(?!i |you |we )\\S+(?: \\S+){0,2}?) (?:just )?(?:e-?mail(?: me)?(?: about)?|(?:say|want|write)(?: to me)? in (?:his|her|their|the) e-?mail)$");
    private static final Pattern ABOUT = p("^" + LOOK + " ?" + NEW + MAIL + " (?:that (?:is|says|mentions) |i got )?(?:about|mentioning|regarding|with|on|(?<!what is the e-?mail |what's the e-?mail )for) (?!me$|today$|now$)(?<what>.+)$|^(?:search|look(?: through| in)?|check) (?:my |the )?(?:" + MAIL + "|inbox) for (?<what2>.+)$");
    private static final Pattern LATEST = p("^(?:read|show|open|what(?:'s| is| was| does| did))\\b(?: me)? (?:my |the )?(?:last|latest|newest|most recent) " + MAIL + "(?: (?:say|i got|about))?$|^(?:read|summari[sz]e|what does)(?: me)? (?:that|this|the) e-?mail(?: (?:again|say|to me))?$");
    private static final Pattern UNREAD = p("^(?:any|do i have|have i got(?:ten)?|i got|got|are there|is there|did i get|did i miss|have i missed|check|read|show|go through|catch me up on|summari[sz]e|sum up|how many|tell me about|run through|look at|what(?:'s| is| are| were)?|anything|something|see|hear)\\b(?! .*(?:'s|s') )(?!.*\\b(?:address|app|account|password|settings|apps)\\b)(?!.*\\bfor (?!me\\b|today\\b))(?: \\S+){0,7}? (?:" + MAIL + "|inbox)\\b(?: (?:today|now|this morning|yet|lately|waiting|for me|do i have|have i got|did i get|are there|to me|in my inbox|from (?:today|anyone|anybody)))*$"
            + "|^(?:did|has) (?:anyone|anybody|someone|somebody) e-?mail(?:ed)?(?: me)?(?: (?:back|today|yet|lately))*$|^who (?:just )?(?:e-?mailed|sent me (?:an? |any )?e-?mails?)(?: me)?(?: today)?$|^(?:my )?(?:e-?mails?|inbox)$");
    private static final Pattern CHANGE = p("^(?:delete|erase|trash|archive|forward|star|flag|mark|move|unsubscribe|block|snooze|label|report)\\b.*\\b(?:" + MAIL + "|inbox|newsletters?)\\b.*|^unsubscribe\\b.*");
    private static final Pattern ANYONE = p("^(?:anyone|anybody|someone|somebody|today|yesterday|this (?:morning|week)|last (?:night|week)|who)$");

    public static Move parse(String heard) {
        String t = CalWords.same(heard, true)[0].replaceAll("(?i)\\be mail", "email"), low = t.toLowerCase(Locale.US);
        Move r = rundown(PhoneRules.bare(PhoneRules.spoken(heard)));
        if (r != null) return r;
        if (!low.matches(".*\\b(?:e-?mail(?:s|ed)?|gmails?|inbox|unsubscribe|newsletters?)\\b.*")) return null;
        if (low.matches("(?:open|launch|start|go to|pull up|bring up|show me) (?:up )?(?:my |the )?(?:e-?mails?|gmail|inbox)(?: app)?")) return null;              // the app itself
        Matcher m;
        if (CHANGE.matcher(t).matches()) return new Move("not_yet").arg("what", "mail_change");
        if ((m = REPLY.matcher(t)).matches()) return new Move("mail").arg("action", "reply").arg("who", person(m.group("whose") != null ? m.group("whose") : m.group("from"))).arg("body", body(m));
        if ((m = BACK.matcher(t)).matches()) return new Move("mail").arg("action", "reply").arg("who", person(m.group("who"))).arg("body", end(m.group("body") != null ? m.group("body") : m.group("body2")));
        if ((m = FROM.matcher(t)).matches() || (m = WHOSE.matcher(t)).matches() && (m.group("say") != null || !low.matches("(?:what|find|show|check).*")) || (m = DID.matcher(t)).matches() || (m = SAY.matcher(t)).matches()) {
            String who = person(m.group("who"));
            return who == null || ANYONE.matcher(who).matches() ? new Move("mail").arg("action", "unread") : who.matches("(?i)he|she|they|him|her|them") ? new Move("mail").arg("action", "latest") : new Move("mail").arg("action", "from").arg("who", who);
        }
        if ((m = LATEST.matcher(t)).matches()) return new Move("mail").arg("action", "latest").arg("that", low.matches(".*\\b(?:last|latest|newest|most recent)\\b.*") ? null : true);
        if (UNREAD.matcher(t).matches()) return new Move("mail").arg("action", "unread");
        if ((m = ABOUT.matcher(t)).matches()) return new Move("mail").arg("action", "about").arg("what", end(m.group("what") != null ? m.group("what") : m.group("what2")));
        if ((m = WRITE.matcher(t)).matches()) return write(m);
        return null;
    }

    private static Move write(Matcher m) {
        Move w = new Move("mail").arg("action", "write");
        String rest = m.group("rest") != null ? m.group("rest") : m.group("who") != null ? m.group("who") : m.group("to") != null ? m.group("to") + (m.group("more") == null ? "" : m.group("more")) : null;
        if (rest == null) return w;
        Matcher t;
        if (rest.matches("(?i)(?:about|saying|that|asking)\\b.*")) return w.arg(rest.matches("(?i)about\\b.*") ? "about" : "body", end(rest.replaceFirst("(?i)^(?:about|saying|that) ", "")));
        if ((t = TO.matcher(rest)).matches() && (t.group("about") != null || body(t) != null || rest.split(" ").length <= 2)) return w.arg("who", person(t.group("who"))).arg("about", end(t.group("about"))).arg("body", body(t));
        if ((t = PLAIN.matcher(rest)).matches()) return w.arg("who", person(t.group("who"))).arg("body", end(t.group("body")));
        String[] a = rest.split(" ", 3);
        return a.length < 3 ? w.arg("who", person(rest)) : w.arg("who", person(a[0].equalsIgnoreCase("my") ? a[0] + " " + a[1] : a[0])).arg("body", end(a[0].equalsIgnoreCase("my") ? a[2] : a[1] + " " + a[2]));
    }

    private static String body(Matcher m) {
        return end(m.group("body") != null ? m.group("body") : m.group("asks") == null ? null : m.group("asks").replaceFirst("(?i)^(?:and|to) ", ""));
    }

    private static String end(String s) {
        return s == null || s.isBlank() ? null : s.strip();
    }

    private static String person(String s) {
        if (s == null) return null;
        s = s.strip().replaceFirst("(?i)^to ", "").replaceFirst("(?i)(?:,? (?:today|yet|please|again|lately|this morning|back|just now))+$", "").replaceFirst("[,.!?]+$", "").replaceFirst("(?i)'s$", "");
        return s.isEmpty() || s.matches("(?i)that|this|it|the|an?") ? null : s;
    }

    // ------------------------------------------------------------------ the draft on the screen

    private static final Pattern EDIT = p("^(?:make (?:it|that|this|the (?:e-?mail|draft|message|subject)) .+|(?:a (?:bit|little) )?(?:shorter|longer|friendlier|warmer|nicer|(?:more|less) \\w+)|(?:also )?(?:add|mention|include|say|tell (?:him|her|them)|ask (?:him|her|them)?) .+|(?:change|replace|fix|rewrite|reword|rephrase|shorten)\\b.*|"
            + "(?:take out|remove|drop|delete|leave out|cut|don't (?:say|mention)) .+|sign it .+|start (?:it )?with .+|end (?:it )?with .+|try again|start over)$");

    /** While a draft is open: what to change in it, "send" for words that would send it, "drop" to throw it away; else null. */
    public static String change(String heard) {
        String t = CalWords.same(heard, true)[0], low = t.toLowerCase(Locale.US).replaceAll("[.!?]+$", "");
        if (low.matches("(?:okay |ok |yes |yeah |now )*(?:send|send (?:it|that|this|the e-?mail)|(?:looks |sounds )?(?:good|great|perfect)(?:,? send it)?)(?: now)?")) return "send";
        if (low.matches("(?:cancel|never ?mind|forget it|throw (?:it|that) away|(?:cancel|discard|delete) (?:it|that|this|the (?:draft|e-?mail)))")) return "drop";
        return EDIT.matcher(t).matches() ? t : null;
    }

    // ------------------------------------------------------------------ the morning rundown

    private static final String RUN = "(?:rundown|run down|briefing|morning brief|daily brief|morning update|morning report|morning summary)";
    private static final Pattern RUN_OFF = p("^(?:turn off|switch off|stop|disable|cancel|no more|quit|don't (?:give|send|do|show)).*\\b" + RUN + "\\b.*");
    private static final Pattern RUN_AT = p("^(?:set|give me|do|change|move|schedule|read me|send me|i(?:'d)? (?:want|like)|have|start|turn on|remind me|make|put)\\b.*\\b" + RUN + "s?\\b.*\\b(?:at|for|to) (?=\\d|one|two|three|four|five|six|seven|eight|nine|ten|eleven|twelve|half|quarter|noon).*");
    private static final Pattern RUN_NOW = p("^(?:(?:my |the |a )?(?:morning |daily )?|(?:give|read|tell|run|start|do|what|let|play|show|hear|get|can i|i'd|i want|my|the|ready for|time for)\\b.*\\b)" + RUN + "\\b(?: (?:now|for today|today))?$");

    static Move rundown(String t) {
        t = t.replaceAll("[.!?]+$", "").replaceFirst("(?:,? (?:please|thanks|thank you|nyx))+$", "");
        if (t.matches("(?:good morning|morning|mornin'?)(?:,? (?:nyx|nix|beautiful|gorgeous|sunshine|babe|love|sweetie|dear|honey|girl))?")) return new Move("rundown").arg("action", "give").arg("hello", true);
        if (RUN_OFF.matcher(t).matches()) return new Move("rundown").arg("action", "off");
        if (RUN_AT.matcher(t).matches()) {
            CalWords.Time w = CalWords.time(t.replaceFirst("\\b" + RUN + "s?\\b", " ") + (t.matches(".*\\b(?:[ap]\\.?m|noon|evening|afternoon|night)\\b.*") ? "" : " in the morning"));
            LocalTime at = w == null ? null : w.at();
            return new Move("rundown").arg("action", "set").arg("time", at == null ? null : at.toString());
        }
        return RUN_NOW.matcher(t).matches() ? new Move("rundown").arg("action", "give") : null;
    }
}
