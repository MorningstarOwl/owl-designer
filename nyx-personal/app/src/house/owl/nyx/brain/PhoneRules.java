package house.owl.nyx.brain;

import java.time.LocalDateTime;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * What the personal Nyx does by rule, before any model: the clock, the flashlight, the volume, media, apps, calls and
 * Google Maps. It sits in this package to borrow the bedroom Nyx's parsing of numbers, lengths and times (Rules,
 * AlarmWords). Plain Java, no Android: tests/phase1.tsv is its exam.
 */
public final class PhoneRules {
    /** What day it is, for "tomorrow" and "Friday"; an exam sets its own. */
    public static java.util.function.Supplier<LocalDateTime> clock = LocalDateTime::now;

    private PhoneRules() {
    }

    private static Pattern p(String re) {
        return Pattern.compile(re);
    }

    private static boolean has(Pattern p, String s) {
        return p.matcher(s).find();
    }

    private static final String ASK = "^(?:(?:please|can you|could you|would you|will you|go ahead and|okay|ok|hey|now|just|"
            + "i want you to|i need you to|i'd like you to)[, ]+)*";
    private static final Pattern TAIL = p("(?:[, ]+(?:please|now|thanks|thank you|for me|nyx|real quick))+$");

    /** One request. Never null: what no rule knows is "chat". */
    public static Move parse(String heard) {
        String t = bare(heard);
        Move m = one(heard, t);
        if (!m.tool.equals("chat")) return m;
        // "I need to call the vet", "let's call Linda": the same request with a wish in front
        String bare = WISH.matcher(t).replaceFirst("");
        return bare.equals(t) || bare.isEmpty() ? m : one(heard, bare);
    }

    /** Without "could you" and "please". */
    /** What was said without the politeness around it. */
    public static String plain(String heard) {
        return bare(heard);
    }

    static String bare(String heard) {
        return TAIL.matcher(spoken(Rules.clean(heard)).replaceFirst(ASK, "")).replaceFirst("").trim();
    }

    private static final Pattern PAST = p("\\b(?:a )?(quarter|half|five|ten|twenty(?:[ -]five)?|5|10|15|20|25)(?: minutes?)? (to|till|til|before|of|past|after) "
            + "(one|two|three|four|five|six|seven|eight|nine|ten|eleven|twelve|noon|midnight|1[0-2]|[1-9])\\b(?! ?(?::|minutes?|hours?|seconds?|%|percent))");
    private static final java.util.List<String> HOURS = java.util.List.of("", "one", "two", "three", "four", "five", "six", "seven", "eight", "nine", "ten", "eleven", "twelve");

    /** "quarter to seven" -> "6:45", "half past six" -> "6:30": Rules.clock would hear only the hour. */
    static String spoken(String t) {
        Matcher m = PAST.matcher(t);
        if (!m.find()) return t;
        String n = m.group(1), h = m.group(3);
        int mins = n.equals("quarter") ? 15 : n.equals("half") ? 30 : n.startsWith("twenty") && n.length() > 6 ? 25
                : n.equals("twenty") ? 20 : n.equals("ten") ? 10 : n.equals("five") ? 5 : Integer.parseInt(n);
        boolean past = m.group(2).matches("past|after");
        int hour = h.equals("noon") || h.equals("midnight") ? 12 : h.matches("\\d+") ? Integer.parseInt(h) : HOURS.indexOf(h);
        if (!past) {
            hour = hour == 1 ? 12 : hour - 1;
            mins = 60 - mins;
        }
        String part = h.equals("noon") ? past ? " pm" : " am" : h.equals("midnight") ? past ? " am" : " pm" : "";
        return t.substring(0, m.start()) + String.format("%d:%02d", hour, mins) + part + t.substring(m.end());
    }

    private static final Pattern WISH = p("^(?:(?:i|we) (?:want|need|have|would like|'d like|wanna|gotta)(?: to)?|i'd (?:like|love)(?: to)?|i wanna|i gotta|let's|let me|help me|start(?= .*\\bdirections))\\s+");

    /** A question stays a question: "text Sam are you coming?" unless it was she who was asked ("can you text Sam I'm late?"). */
    private static Move asked(Move m, String heard) {
        String body = m.str("body");
        if (body != null && heard.strip().endsWith("!") && !body.endsWith("!")) m.arg("body", body + "!");
        if (body != null && heard.strip().endsWith("?") && !body.endsWith("?") && !heard.strip().matches("(?i)(?:(?:hey |ok |okay )?nyx,? )?(?:can|could|will|would) you\\b.*")) m.arg("body", body + "?");
        return m;
    }

    private static Move one(String heard, String t) {
        Move m;
        String said = CalWords.same(heard)[0];
        if ((m = WakeWords.parse(heard)) != null) return m;
        if ((m = LookWords.parse(heard)) != null) return m;
        if ((m = StyleWords.parse(heard)) != null) return m;
        if ((m = SettingWords.parse(heard)) != null) return m;
        if ((m = KioskWords.parse(t)) != null) return m;
        if ((m = MailWords.parse(heard)) != null) return m;
        if ((m = PeopleWords.change(t)) != null) return m;
        if ((m = PeopleWords.reply(CalWords.same(heard, true)[0])) != null) return asked(m, heard);
        if ((m = PeopleWords.read(said)) != null) return m;
        if ((m = text(heard, t)) != null) return asked(m, heard);
        if ((m = stop(t)) != null) return m;
        if ((m = PeopleWords.contact(said)) != null) return m;
        if (t.matches("(?:should|do) i (?:need to )?charge(?: (?:my|the|this) phone)?|(?:does|is) (?:my|the|this) phone (?:need charging|charged)")) return new Move("battery");
        if (has(HOUSE, t)) return new Move("not_yet").arg("what", "home");
        if (has(WEB, t)) return new Move("not_yet").arg("what", "web");
        if (has(EMAIL, t)) return new Move("not_yet").arg("what", "email");
        if (has(THROW, t)) return new Move("not_yet").arg("what", "other");
        if ((m = timer(t)) != null) return m;
        if ((m = alarm(t)) != null) return m;
        if ((m = PlaceWords.hours(t)) != null) return m;
        if ((m = CalWords.parse(heard, clock.get())) != null) return m;
        if ((m = phone(t)) != null) return m;
        if ((m = call(t)) != null) return m;
        if ((m = media(t)) != null) return m;
        if ((m = open(t.startsWith("take me to my ") || t.matches("^take me to .+ app$") ? t : "")) != null) return m;
        if ((m = navigate(t)) != null) return m;
        if ((m = open(t)) != null) return m;
        if ((m = find(t)) != null) return m;
        if (has(WHEN, t) || Rules.time(t) != null) return new Move("time").arg("date", !t.matches(".*\\b(?:time|late|past|before|after)\\b.*"));
        return new Move("chat");
    }

    // ---- messages to send; PeopleWords has reading and replying
    private static final Pattern READ = p("\\b(?:read|what'?s|what is|what was|play)\\b.*\\b(?:texts?|messages?)\\b");
    private static final Pattern TEXT = Pattern.compile("^(?:(?:hey |ok |okay )?nyx,? )?(?:please |can you |could you |will you )*"
            + "(?:(?:send|write) (?:an? )?(?:new )?(?:text message|text|message|sms) to|(?:send|write)(?= \\S.* an? (?:text|message))"
            + "|text|message) (.+?)(?: an? (?:text message|text|message))?(?:,? (?:saying|that says|to say|and say|and tell (?:him|her|them)|that) (.+))?$",
            Pattern.CASE_INSENSITIVE);

    /** "tell Jessica I'll be there", "let Emma know I'm late": a text, unless it is her who should be told or know. */
    private static final Pattern TELL = Pattern.compile("^(?:(?:hey |ok |okay )?nyx,? )?(?:please |can you |could you |will you )*"
            + "(?:tell (?!me\\b|us\\b|you\\b|nyx\\b|the time)((?:my )?[\\p{L}'-]+(?: [\\p{Lu}][\\p{L}'-]+)?)(?: that)?"
            + "|let (?!me\\b|us\\b)((?:my )?[\\p{L}'-]+(?: [\\p{Lu}][\\p{L}'-]+)?) know(?: that)?) "
            + "((?:i|i'm|i'll|i've|i'd|we|we're|we'll|we've|he|he's|she|she's|they|they're|it|it's|the|my|our|dinner|happy|thanks|to)\\b.+)$", Pattern.CASE_INSENSITIVE);
    /** "text Mom I'm on my way": the words start where a name can't go on. */
    private static final Pattern BODY = Pattern.compile("^((?:my )?\\S+(?: \\S+){0,2}?),? ((?:i|i'm|i'll|i've|i'd|we|we're|we'll|we've|you|you're|he's|she's|they're|it's|"
            + "happy|merry|good|thanks|thank you|sorry|yes|no|okay|can|could|are|is|do|did|don't|will|what|what's|when|where|how|why|let's|call me|come|"
            + "be|love|on my way|running late|see you)\\b.*)$", Pattern.CASE_INSENSITIVE);
    private static final Pattern MY_WHO = Pattern.compile("^(my (?:sister|brother|mom|mother|dad|father|wife|husband|partner|girlfriend|boyfriend|son|daughter|boss|roommate)) (?!in[ -]law)(.+)$", Pattern.CASE_INSENSITIVE);
    private static final Pattern ASKS = Pattern.compile("^(.+?),? and ask (?:him |her |them )?(?:if|whether) (?:he|she|they)(?: (wants?|needs?|has|have|likes?|can|could|will|is|are)|('s|'re)) (.+)$", Pattern.CASE_INSENSITIVE);
    private static final Pattern NEWS = p("\\b(?:any|got|have) (?:new |unread |recent )*(?:texts?|messages?)\\b|\\b(?:did|has) (?:anyone|anybody|someone|somebody) (?:text|message)(?:ed|d)?\\b|^who (?:just )?(?:texted|messaged)\\b");

    static Move text(String heard, String t) {
        String said = heard.strip().replaceAll(CalWords.END, "").replaceFirst("^((?:\\S+ ){1,6}?\\S+): ", "$1, ").replace('’', '\'');
        Matcher m = TEXT.matcher(said);
        if (m.matches()) {
            String who = m.group(1).strip().replaceAll(",$", ""), body = m.group(2);
            Matcher ask = ASKS.matcher(said.substring(m.start(1)));
            Matcher split = BODY.matcher(who), whole = BODY.matcher(said.substring(m.start(1)));
            if (ask.matches()) {
                // "ask if he wants to get lunch" -> "Do you want to get lunch?"
                who = ask.group(1);
                String verb = ask.group(2) == null ? "are" : ask.group(2).toLowerCase(java.util.Locale.US);
                body = (verb.matches("can|could|will") ? verb + " you " : verb.matches("is|are") ? "are you "
                        : "do you " + (verb.equals("has") ? "have" : verb.replaceFirst("s$", "")) + " ") + ask.group(4) + "?";
            } else if (body != null && who.contains(" ") && whole.matches() && whole.group(1).length() < who.length()) {
                who = whole.group(1);                       // "text Jessica yes that works for me"
                body = whole.group(2);
            } else if (body == null && split.matches()) {
                who = split.group(1);
                body = split.group(2);
            }
            Matcher rel = MY_WHO.matcher(who);
            if (rel.matches()) {                            // "message my sister the code is 4 5 2 1"
                who = rel.group(1);
                body = body == null ? rel.group(2) : said.substring(m.start(1)).substring(who.length()).replaceFirst("(?i)^[, ]*(?:saying |that says |to say |that )?", "");
            }
            return new Move("text").arg("who", who.replaceFirst("[,:]$", "")).arg("body", body);
        }
        m = TELL.matcher(said);
        if (m.matches()) return new Move("text").arg("who", m.group(1) != null ? m.group(1) : m.group(2)).arg("body", m.group(3).replaceFirst("(?i)^to ", ""));
        return has(READ, t) || has(NEWS, t) ? new Move("read_messages") : null;
    }

    private static final Pattern WHEN = p("\\bwhat (?:day|date|month|year)\\b.*\\b(?:is it|today|of the week)\\b|\\b(?:do you have|have you got|got|tell me|give me) the (?:time|date)\\b|^(?:the )?time$");

    /** Never guessed at by the small model: it makes scores up. */
    private static final Pattern WEB = p("^(?:search|check|look on|look up on) (?:the )?(?:web|internet|google(?! maps))\\b|^google (?!maps\\b)|^who(?:'s| is|'d| did)? (?:won|winning|win)\\b|^did .+ win\\b|\\b(?:final )?score of\\b");
    private static final Pattern EMAIL = p("^(?:did|do|does|has|have|any|anything|check|read|what|what's|who|send|write|reply|answer|is there|are there)\\b.*\\be-?mail(?:s|ed)?\\b|^e-?mail (?!app\\b)\\S");
    /** The small model once answered "delete that photo" with the flashlight. */
    private static final Pattern THROW = p("^(?:delete|erase|throw (?:away|out)|trash|get rid of) (?:that|this|the|my|those|these|all|a|an) (?!.*\\b(?:timers?|alarms?|calendar|appointment|meeting|event)\\b).*\\b(?:photos?|pictures?|pics?|videos?|files?|notes?|screenshots?|messages?|texts?|contacts?|apps?|numbers?)\\b");
    /** The house comes in a later phase; until then these must not reach the flashlight or Maps. */
    private static final Pattern HOUSE = p("^(?:turn|switch|shut|dim|brighten|set|put|flip) .*\\b(?:lights|(?:room|kitchen|hall|hallway|porch|bathroom|garage|ceiling|desk|bed ?side) light|lamps?|fan|thermostat|heater|heat|a ?c|air conditioning|tv|television|plug|coffee maker)\\b"
            + "|^(?:lock|unlock) .*\\b(?:door|doors|house|garage)\\b|^(?:open|close) the (?:garage|front door|back door|blinds|curtains)\\b");
    private static final Pattern STOP = p("^(?:(?:no|okay|ok|oh)[, ]+)?(?:never ?mind|stop|cancel|forget it|nothing|go away|close|quiet|hush|shut up|"
            + "that's (?:all|it|enough)|(?:thanks|thank you)(?:[, ]+that's (?:all|it))?|no thanks|bye|goodbye|dismiss)(?: it| that)?$|^(?:nothing[, ]+)?never ?mind$|^that(?:'ll| will) be all$|^(?:be|stay) quiet$|^(?:no|stop)[, ]+(?:stop|no|never ?mind)$");

    static Move stop(String t) {
        return t.isEmpty() || has(STOP, t) ? new Move("stop") : null;
    }

    // ---- the Samsung clock: it takes a new timer or alarm, and shows the rest
    private static final Pattern TIMER = p("\\btimers?\\b|\\bcounting down\\b|\\bon the clock\\b|\\bcount(?:down| down)\\b|\\bremind me (?:to .+ )?in \\b|"
            + "^(?:let me know|tell me|warn me|ping me|buzz me) (?:in|when|after) .*\\b(?:minutes?|hours?|seconds?)\\b");
    private static final Pattern TIMER_OTHER = p("\\b(?:cancel|stop|delete|remove|clear|kill|pause|resume|unpause|add|extend|left|how (?:much|long)|"
            + "check|status|show|see|turn off|dismiss|end|restart|what's my|do i have)\\b");

    static Move timer(String t) {
        if (!has(TIMER, t)) return null;
        if (has(TIMER_OTHER, t.replaceAll("\\bto check\\b", "to"))) return new Move("timer").arg("action", "show");
        Integer secs = Rules.duration(t);
        if (secs == null) return new Move("timer").arg("action", "need_time");
        String label = Rules.label(t);
        return new Move("timer").arg("action", "set").arg("seconds", secs).arg("label", label);
    }

    private static final Pattern UP_BY = p("\\b(?:need|have|want|got) to (?:get|be|wake) up\\b|\\bget up at\\b");

    static Move alarm(String t) {
        if (has(UP_BY, t)) t = "wake me " + t.replaceFirst("^.*?\\bup\\b", "");
        if (t.contains("snooze")) return new Move("alarm").arg("action", "snooze");
        return Rules.alarm(t);
    }

    // ---- the phone itself
    private static final Pattern BATTERY = p("\\bbattery\\b|\\b(?:is|are)\\b.*\\b(?:charged|charging)\\b|\\bhow charged\\b|\\bcharge (?:do i have )?left\\b|\\bpercent (?:is|am|do) (?:my|the|i|this)\\b(?!.*\\bvolume\\b)");
    private static final Pattern FLASH = p("\\b(?:flashlight|flash light|torch)\\b|^(?:i need|need|give me|get me|shine|turn on) (?:some |a |the )?light$");
    private static final Pattern OFF = p("\\b(?:off|out|stop|disable|kill)\\b");
    private static final Pattern VOLUME = p("\\bvolume\\b|\\b(?:louder|quieter|softer|too loud|too quiet)\\b|\\bun ?mute\\b|\\bmute\\b|"
            + "^turn (?:it|that|this|the (?:music|sound|song)) (?:up|down)\\b|^turn (?:up|down) the (?:music|sound|song)\\b|\\bcan't hear\\b|^silence (?:the |my )?(?:phone|sound|music)$");
    private static final Pattern DOWN = p("\\b(?:down|quieter|softer|too loud|lower|decrease|reduce)\\b");

    static Move phone(String t) {
        if (has(BATTERY, t)) return new Move("battery");
        if (has(FLASH, t)) return new Move("flashlight").arg("on", !has(OFF, t));
        if (!has(VOLUME, t)) return null;
        Integer n = Rules.percent(t);
        if (n != null) return new Move("volume").arg("level", n);
        if (t.matches(".*\\b(?:all the way up|max(?:imum)?|full|loudest)\\b.*")) return new Move("volume").arg("level", 100);
        if (t.matches(".*\\b(?:all the way down)\\b.*") || t.matches("(?:.* )?(?:mute|silence)\\b.*") && !t.matches(".*\\bun ?mute\\b.*")) return new Move("volume").arg("level", 0);
        return new Move("volume").arg("by", has(DOWN, t) ? -20 : 20);
    }

    // ---- calls
    private static final Pattern CALL = p("^(?:make (?:a )?(?:phone )?call to|place a call to|(?:video|speed) (?:call|dial)|call up|dial up|call|phone|ring up|ring|dial|facetime|talk to|speak (?:to|with)) (.+)$");
    private static final Pattern GIVE = p("^(?:give) (.+?) (?:a )?(?:call|ring|buzz)(?: .*)?$|^get (.+?) on the (?:phone|line)$");
    private static final Pattern SPEAKER = p(",? (?:and (?:put|set) (?:it|her|him|them) )?(?:on|with|using|through) (?:the )?(?:speaker ?phone|speaker)\\b");
    private static final Pattern WHICH = p(",? (?:(?:on|at) )?(?:(?:his|her|their|the|my) )?(mobile|cell(?: ?phone)?|home|house|work|office)(?: (?:number|phone|line))?$");

    static Move call(String t) {
        Matcher m = CALL.matcher(t);
        String who = null;
        if (m.find()) who = m.group(1);
        else if ((m = GIVE.matcher(t)).find()) who = m.group(1) != null ? m.group(1) : m.group(2);
        if (who == null || who.matches("(?:me|it|that|this)\\b.*")) return null;
        Move out = new Move("call");
        boolean speaker = has(SPEAKER, who);
        who = SPEAKER.matcher(who).replaceFirst("");
        String number = Rules.digits(who).replaceAll("[\\s().+-]", "");
        if (number.matches("\\d{3,15}")) return out.arg("number", number).arg("speaker", speaker ? true : null);
        Matcher w = WHICH.matcher(who);
        String type = null;
        if (w.find() && w.start() > 0) {
            type = w.group(1).startsWith("cell") ? "mobile" : w.group(1).equals("house") ? "home" : w.group(1).equals("office") ? "work" : w.group(1);
            who = who.substring(0, w.start());
        }
        if (type != null) who = who.replaceFirst("'s?$", "");           // "Jessica Smith's cell"
        who = who.replaceFirst("^the ", "").replaceFirst("(?<=\\S) about (?:it|that|this|the|my|her|his|their|our)\\b.*$", "");
        return out.arg("who", who.trim()).arg("type", type).arg("speaker", speaker ? true : null);
    }

    // ---- whatever is playing
    private static final String IT = "(?: (?:the |this |my |that )?(?:music|song|track|podcast|video|audio|playback|audiobook|show|it|this|that|one))?";
    private static final Pattern PAUSE = p("^(?:pause|stop|hold)" + IT + "$|^(?:stop|quit) playing" + IT + "$");
    private static final Pattern PLAY = p("^(?:resume|play|unpause|continue|keep playing|start)" + IT + "$|^(?:put on|start|play) (?:some )?music$");
    private static final Pattern NEXT = p("^(?:skip|next)(?: (?:the |this |to the next )?(?:song|track|one|episode|ad))?$|^(?:play|go to|skip to|move to) the next (?:song|track|one|episode)$|^i (?:don't like|hate) this (?:song|one|track)$");
    private static final Pattern PREV = p("^(?:play|repeat) (?:that|it|this|the)(?: (?:last|same))?(?: (?:song|one|track))? again$|^repeat (?:that|this)(?: song)?$|^(?:previous|last)(?: (?:song|track|one))$|^(?:play|go(?: back)?(?: to)?|skip back(?: to)?|back) (?:a|one|the previous|the last|that|the) (?:song|track|one)(?: again)?$");
    private static final Pattern PLAY_THIS = p("^(?:play|put on|shuffle|listen to|start playing|hear)(?: me)?(?: some)?(?: more)? (.+)$");
    private static final Pattern MOOD = p("^(?:i'm |i am )?in the mood for (?:some |a little )?(.*\\b(?:music|jazz|rock|blues|country|pop|rap|hip hop|metal|classical|techno|disco|reggae|folk|punk|soul|funk|songs?))$");
    private static final Pattern ON_APP = p(" (?:on|in|with|using|from) (spotify|youtube music|yt music|youtube|pandora|apple music|amazon music|tidal|pocket casts|audible|plexamp)$");

    static Move media(String t) {
        if (has(PAUSE, t)) return new Move("media").arg("action", "pause");
        if (has(PLAY, t)) return new Move("media").arg("action", "play");
        if (has(NEXT, t)) return new Move("media").arg("action", "next");
        if (has(PREV, t)) return new Move("media").arg("action", "previous");
        if (t.matches("^(?:start|play|resume|put) (?:the )?music (?:again|back on|up again)$")) return new Move("media").arg("action", "play");
        Matcher m = MOOD.matcher(t);
        if (m.find()) return new Move("play").arg("what", m.group(1));
        m = PLAY_THIS.matcher(t);
        if (!m.find()) return null;
        String what = m.group(1), app = null;
        Matcher a = ON_APP.matcher(what);
        if (a.find()) {
            app = a.group(1);
            what = what.substring(0, a.start());
        }
        return new Move("play").arg("what", what).arg("app", app);
    }

    // ---- apps
    private static final Pattern OPEN = p("^(?:open(?: up)?|launch|start(?: up)?|pull up|bring up|go to|switch to|show me|show)(?: the| my| up)? (.+?)(?: app(?:lication)?)?$");

    static Move open(String t) {
        t = t.replaceFirst("^take me to (?=.+ app$)", "open ").replaceFirst("^look at (?=my (?:photos|pictures|calendar|contacts|messages|emails?)$)", "open ")
                .replaceFirst("^(?:fire|load|boot) up ", "open ").replaceFirst("^take me to (?=my (?:calendar|photos|contacts|messages|emails?|gallery|settings|notes)$)", "open ");
        Matcher m = OPEN.matcher(t);
        if (!m.find()) return null;
        String what = m.group(1);
        if (what.matches(".*\\b(?:directions|navigation|navigating)\\b.*")) return null;
        boolean sure = t.matches("^(?:open|launch|start|pull up|bring up|switch to)\\b.*") || t.matches("^show me (?:my|the) (?:calendar|photos|contacts|messages|emails?|gallery|settings|notes)$") || t.matches(".*\\bapp$");
        if (!sure && !t.startsWith("go to") || has(NEAR, t)) return null;
        // "go to" may be an app or a place: the phone's list of apps decides (Hands)
        return new Move("open").arg("app", what).arg("maybe_place", sure ? null : true);
    }

    // ---- Google Maps
    private static final Pattern GO = p("^(?:navigate|navigation|get (?:me )?(?:walking |driving |biking |bike |cycling |transit )?directions|(?:walking |driving |biking |bike )?directions|"
            + "take me|drive me|drive|get me|head|bike me|bike|cycle|walk me|walk|go(?= home$)|go(?= to work$)|(?:what(?:'s| is) the )?(?:fastest|quickest|best|shortest) (?:way|route)|how (?:do|can|would) (?:i|we) get|show me the way|"
            + "let's (?:go|head|drive)|i (?:want|need|have) to (?:go|get|drive|be)|bring me|route me|start navigation)(?: back| over)? (?:to |at )?(.+)$");
    private static final Pattern FAR = p("^(?:how far(?: away)? is|how long (?:does|will|would) it take to (?:get|drive|go) to|how long to get to) (?:it to )?(.+?)(?: from here)?$");

    static Move navigate(String t) {
        Matcher m = GO.matcher(t);
        String where;
        if (m.find()) where = m.group(1);
        else if ((m = FAR.matcher(t)).find()) where = m.group(1);
        else return null;
        where = where.replaceFirst("^(?:over|on over) to ", "");
        // "I need to get milk", "take me through it"
        if (!t.matches(".*\\b(?:to|navigate|home|directions|at)\\b.*")
                || t.matches("^i (?:want|need|have) to (?:get|be) (?!to\\b).*")) return null;
        String mode = t.matches(".*\\b(?:walk|walking|on foot)\\b.*") ? "walking" : t.matches(".*\\b(?:bike|biking|bicycle|cycle|cycling)\\b.*") ? "bicycling"
                : t.matches(".*\\b(?:bus|train|transit)\\b.*") ? "transit" : null;
        where = where.replaceFirst("(?: (?:by|on|via) (?:foot|bike|bicycle|bus|train|transit|car))$", "").replaceFirst("^(?:the|my|a|an) ", "");
        return new Move("navigate").arg("where", where).arg("mode", mode);
    }

    private static final Pattern NEAR = p("\\b(?:near(?: me| here|by| us)?|nearest|closest|around here|close by|in the area|on the map|on maps?)\\b(?! (?:to )?(?:the|my|a) )");
    private static final Pattern FIND = p("^(?:find|(?:search|look|check) (?:on )?(?:google )?(?:maps )?for|look(?:ing)? for|look up|show me|locate|where(?:'s| is| are| can i (?:find|get|buy))|is there|are there|"
            + "do you know|any|i'm (?:hungry|thirsty|looking|craving)(?: for)?|i'm in the mood for|i could go for|what(?:'s| is| are)(?: some)?(?= .*(?:near|place|restaurant)))"
            + "(?: (?:me|us|for))?(?: any| some| a| an| the)?(?: (?:nearest|closest))? (.+)$");
    private static final Pattern GOOD_FOR = p("^(?:what'?s?|where'?s?)(?: is)? (?:a |the |some )?(?:good|best|nice|great) (?:place|spot|restaurant)s? (?:for|to (?:get|eat|have|grab)) (?:some |a |an )?(.+)$");
    private static final Pattern DONE_TO = p("^where can i (?:get|have) (?:my |a |the )?(car|hair|nails|phone|bike|tires?|oil|dog) (.+)$");

    /** "Nearest Starbucks", "coffee near me", "I need gas", "where can I park". */
    private static final Pattern JUST = p("^(?:the )?(?:nearest|closest) (.+)$|^((?!what|who|where|when|why|how|is |are |do |tell |text )[a-z' -]{3,40}?) (?:near me|nearby|near here|around here|near us)$|"
            + "^i need (gas|coffee|food|groceries|parking|a (?:pharmacy|bathroom|restroom|gas station|hotel|charger|charging station|mechanic|doctor|hospital))$|"
            + "^(?:where can i|find somewhere to|i need to) park\\b.*$");

    /** "What restaurants are open right now". */
    private static final Pattern STILL = p("^(?:what|which) (.+?) (?:is|are) (?:still )?open\\b.*$");

    static Move find(String t) {
        Matcher m;
        String what;
        if ((m = STILL.matcher(t)).find()) what = m.group(1);
        else if ((m = GOOD_FOR.matcher(t)).find()) what = m.group(1);
        else if ((m = DONE_TO.matcher(t)).find()) what = m.group(1) + " " + m.group(2).replaceFirst("^washed$", "wash").replaceFirst("^cut$", "cut")
                .replaceFirst("^(?:fixed|repaired)$", "repair").replaceFirst("^changed$", "change").replaceFirst("^done$", "salon").replaceFirst("^groomed$", "grooming");
        else if ((m = FIND.matcher(t)).find() && !t.matches("^where can i park\\b.*")) what = m.group(1);
        else if ((m = JUST.matcher(t)).find()) what = m.group(1) != null ? m.group(1) : m.group(2) != null ? m.group(2) : m.group(3) != null ? m.group(3) : "parking";
        else return null;
        // facts and lost things aren't places
        if (what.matches("(?:anywhere|somewhere|a place|any place) to charge (?:my|the|a) car.*")) what = "car charging station";
        if (what.matches("(?:my|your) .*") || t.matches("^(?:any|is there|are there|do you know)\\b.*") && !has(NEAR, t)) return null;
        what = NEAR.matcher(what).replaceAll("").trim().replaceFirst("(?: (?:that's|that is|that are|which is|which are))?(?: still)? (?:open|open now)(?: right(?: now)?| late| tonight| today)?$", "").replaceFirst("^(?:still )?open\\b.*$", "restaurants").replaceFirst("^(?:a|an|the|some|any) ", "")
                .replaceAll("\\s+", " ").trim();
        return what.isEmpty() ? null : new Move("find").arg("what", what);
    }
}
