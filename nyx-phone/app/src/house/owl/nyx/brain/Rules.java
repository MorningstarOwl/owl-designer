package house.owl.nyx.brain;

import java.time.LocalTime;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Sentence rules: the first two tiers of her mind (plan.md §3), decided before any model runs.
 *
 * - **Reflexes**: time, timers, alarms, the phone's own controls, the house's lights and states, the weather,
 *   memory, the camera. Their arguments are parsed here (durations, clock times, levels).
 * - **Big-brain routes**: what a small model can't do well or safely and which the bake-off showed it won't
 *   escalate by itself: locks, doors, the alarm system, cameras, house administration, music, anything current
 *   (news, scores, prices, opening hours), writing and code, real arithmetic, plans and shopping, medicine, repairs,
 *   facts about the world that change or need looking up, and "think hard" / "ask the big brain".
 *
 * parse() returns the moves (two for "set a timer and turn off the lights"), or an empty list when the local model
 * should decide. Plain Java, no Android: tested on WiseOwl against tests/ and bakeoff/ sets.
 */
public final class Rules {
    private Rules() {
    }

    // ------------------------------------------------------------------ the text

    private static final Pattern WAKE = Pattern.compile("^(?:(?:hey|hi|okay|ok)[, ]+)?(?:nyx|nix|nicks|nick|knicks)\\b[,.!]?\\s*");

    /** The recognizer writes a time as "six-thirty" ("twenty-five" keeps its hyphen). */
    private static final Pattern SPOKEN_TIME = Pattern.compile("\\b(one|two|three|four|five|six|seven|eight|nine|ten|eleven|twelve)-"
            + "(oh|o|ten|eleven|twelve|\\w+teen|twenty|thirty|forty|fifty)\\b");

    /** The end of "Nyx" heard as a word in front of a command: "S clock mode", "It's cancel my alarm". */
    private static final Pattern TAIL_OF_NYX = Pattern.compile("^(?:'?s|x|ks|its|it's|next)[,.]? +(?=(?:(?:alarm )?clock mode|show(?:nicks|nyx|nix)?|wake me|set|cancel(?:led)?|good ?night"
            + "|turn|switch|snooze|change|skip|go|stop|what)\\b)");

    /** Lower case, plain apostrophes, no "Hey Nyx," in front, no closing punctuation, digit commas gone. */
    public static String clean(String s) {
        String t = s.toLowerCase(Locale.US).replace('’', '\'').replace('‘', '\'').trim();
        t = t.replaceAll("(\\d),(\\d{3})", "$1$2");
        t = WAKE.matcher(t).replaceFirst("");
        t = t.replaceAll("[\"“”]", "");
        t = t.replaceAll("\\bto-(morrow|night|day)\\b", "to$1");
        t = t.replaceAll("\\bweek-(days?|ends?)\\b", "week$1");
        t = SPOKEN_TIME.matcher(t).replaceAll("$1 $2");
        t = TAIL_OF_NYX.matcher(t).replaceFirst("").replaceFirst("^cancelled (?=(?:my|the|all|to|mon|tue|wed|thu|fri|sat|sun))", "cancel ");
        t = t.replaceAll("[.!?]+$", "").replaceAll("\\s+", " ").trim();
        return t;
    }

    private static Pattern p(String re) {
        return Pattern.compile(re);
    }

    private static boolean has(Pattern p, String s) {
        return p.matcher(s).find();
    }

    // ------------------------------------------------------------------ the tiers

    /** Moves decided by rule, or empty for the local model. */
    public static List<Move> parse(String heard) {
        String t = clean(heard);
        List<Move> out = new ArrayList<>();
        if (t.isEmpty()) return out;
        // two requests in one: "set a timer for 3 minutes and turn on the kitchen lights"
        String[] parts = SPLIT.split(t);
        if (parts.length >= 2) {
            // "wake me at 7 on weekdays and 9 on weekends": the second time is another alarm
            for (int i = 1; i < parts.length; i++) {
                String p = parts[i].trim().replaceFirst("^(?:(?:another|one|another one|a second one) )?(?:at|for) ", "");
                if (has(ALARM, parts[i - 1]) && !has(ALARM, p) && p.matches("\\S+.*") && clock("at " + p) != null
                        && one(p) == null && "set".equals(alarmAction(parts[i - 1]))) parts[i] = "wake me at " + p;
            }
            List<Move> all = new ArrayList<>();
            boolean ok = true;
            for (String part : parts) {
                Move m = one(part.trim());
                if (m == null || m.tool.equals("none") || m.tool.equals("ask_big_brain")) {
                    ok = false;
                    break;
                }
                all.add(m);
            }
            if (ok) return all;
        }
        Move m = one(t);
        if (m != null) out.add(m);
        return out;
    }

    private static final Pattern SPLIT = p("\\s*(?:,\\s*)?\\b(?:and then|and also|and|then also|then|also)\\b\\s*");

    /** One request, or null for the model. */
    static Move one(String t) {
        Move m;
        // "schedule an alarm" is an alarm, not one of the house's schedules
        if (has(ALARM, t)) t = t.replaceFirst("^((?:(?:please|can you|could you) )*)schedule\\b", "$1set");
        if (leaves && has(LEAVE, t)) return new Move("leave_kiosk");
        if ((m = clockMode(t)) != null) return m;
        String look = Looks.asked(t);
        if (look != null) return new Move("wear").arg("look", look);       // ("look" is what her eyes will do)
        if ((m = explicitBig(t)) != null) return m;
        if ((m = camera(t)) != null) return m;
        if ((m = emergency(t)) != null) return m;
        if ((m = securityAndAdmin(t)) != null) return m;
        if ((m = timer(t)) != null) return m;
        if ((m = alarm(t)) != null) return m;
        if ((m = time(t)) != null) return m;
        if ((m = music(t)) != null) return m;
        if ((m = current(t)) != null) return m;
        if ((m = weather(t)) != null) return m;
        if ((m = phone(t)) != null) return m;
        if ((m = house(t)) != null) return m;
        if ((m = memory(t)) != null) return m;
        if ((m = bigTopics(t)) != null) return m;
        if ((m = hush(t)) != null) return m;
        return null;
    }

    /** The app has a way out of the kiosk that she can open (Site.leave). */
    public static volatile boolean leaves;

    // ---- the alarm clock on her screen, and herself back
    private static final String ASK = "^(?:(?:please|can you|could you|would you|will you|go ahead and|let's|okay|ok|hey|now|just|"
            + "i want(?: you)? to|i'd like(?: you)? to)[, ]+)*";
    private static final String DONE = "(?:[, ]+(?:please|now|thanks|thank you|nyx|for me|again|instead))*$";
    private static final String FACE = " (?:mode|face|screen|view|display)", HER = "(?:nyx|nix|nicks|nick|knicks)";
    private static final Pattern CLOCK_ON = p(ASK + "(?:(?:(?:go|switch|change|turn|get|go back|switch back)(?: over| back)? (?:in)?to|show|open|"
            + "start|enter|use|activate|enable|turn on|switch on|put on|bring up|bring back|be|become|do|display)(?: me)? )?"
            + "(?:the |your |my |an? )?(?:alarm |bedside |night )?clock(?:" + FACE + ")?(?: on| up)?" + DONE
            + "|" + ASK + "(?:turn|switch|put) (?:the |your )?(?:alarm )?clock(?:" + FACE + ")? (?:back )?on" + DONE);
    // "turn off the alarm clock" means the alarm; "turn off alarm clock mode" and "turn off the clock" mean the screen
    private static final Pattern CLOCK_OFF = p(ASK + "(?:turn off|switch off|exit|leave|close|stop|end|quit|hide|get rid of|get out of|no more|disable) "
            + "(?:the |your )?(?:(?:alarm |bedside |night )?clock" + FACE + "|clock)" + DONE
            + "|" + ASK + "(?:turn|switch) (?:the |your )?(?:(?:alarm )?clock" + FACE + "|clock) off" + DONE
            + "|" + ASK + "(?:show|bring back|bring up|(?:switch |go |change |turn )?(?:back )?to|return to|get)(?: me)? " + HER + "(?: back)?(?: mode)?" + DONE
            + "|" + ASK + "show" + HER + DONE + "|" + ASK + "bring " + HER + " back" + DONE
            + "|" + ASK + "(?:show|let) (?:me )?(?:see )?(?:yourself|you|your face)" + DONE + "|^i want to see (?:you|your face)" + DONE
            + "|" + ASK + "(?:(?:go |switch )?(?:back )?to )?(?:" + HER + "|avatar|normal) mode" + DONE
            + "|" + ASK + "(?:come back|be yourself)" + DONE + "|^mode$");       // "Nyx mode", her name taken off

    private static final Pattern LEAVE = p(ASK + "(?:(?:turn off|switch off|exit|leave|close|stop|end|quit|get out of|disable) (?:the |your )?kiosk(?: mode)?"
            + "|(?:turn|switch) (?:the |your )?kiosk(?: mode)? off)" + DONE);

    // what the recognizer makes of two short words (five voices, 2026-12-23): "Pluck mode", "Fluke mode", "Chonix"
    private static final Pattern HEARD_CLOCK = p("\\b[cpfbg]l[oua]c?ke? (?:mode|mood|mowed|moad|mold|mod|mote)\\b");
    private static final Pattern HEARD_SHOW = p("^(?:(?:ch|sh)o ?n[iey]x|show ?n[aeiy]\\w{0,2}(?:x|xt|ks|kes|ck|cks|cs|ck's|k's))(?= |$)");

    static Move clockMode(String t) {
        t = HEARD_CLOCK.matcher(t).replaceAll("clock mode");
        t = HEARD_SHOW.matcher(t).replaceFirst("show nyx");
        if (has(CLOCK_OFF, t)) return new Move("clock_mode").arg("on", false);
        return has(CLOCK_ON, t) ? new Move("clock_mode").arg("on", true) : null;
    }

    private static final Pattern GOOD_NIGHT = p("^(?:(?:okay|ok|alright|all right|well|and|so|oh|thanks|thank you|that's all|i'm going to bed|"
            + "time for bed|bed time|bedtime)[,. ]+)*(?:good ?night|night[, ]+night|nighty[- ]night)\\b(?!'s| (?:moon|sleep|routine|scene|story|gesture))"
            + "|[,.] (?:good ?night|night night)(?:[, ]+" + HER + ")?$");

    /** "Good night": she answers it as she always does, and then becomes the clock (Mind). */
    public static boolean goodNight(String heard) {
        return has(GOOD_NIGHT, clean(heard));
    }

    private static Move big(String why) {
        Move m = new Move("ask_big_brain");
        m.why = why;
        return m;
    }

    // ---- "think hard", "ask the big brain"
    private static final Pattern EXPLICIT = p("\\b(?:think (?:hard|harder|carefully|it through)|big brain|bigger brain|ask hermes|"
            + "look (?:it|that) up|search (?:the web|online|for)|google)\\b");

    static Move explicitBig(String t) {
        return has(EXPLICIT, t) ? big("asked for") : null;
    }

    // ---- her eyes
    private static final Pattern READ = p("\\b(?:read (?:this|that|it|the|me (?:this|the|that))|what does (?:this|that|it) say|"
            + "what(?:'s| is) written)\\b");
    private static final Pattern LOOK = p("\\b(?:look at (?:me|this|that|my)|what am i holding|what(?:'s| is) (?:this|that) (?:thing )?(?:i'm|i am) holding|"
            + "what do you see|can you see|what is this(?: thing)?$|how do i look|how does (?:my|this) [a-z ]+ look|"
            + "what do you think of (?:my|this)|something in my teeth|do i look)\\b");
    private static final Pattern SELF_LOOK = p("\\b(?:me|my (?:hair|outfit|face|teeth|dress|shirt|makeup|look))\\b|do i look|how do i look");

    static Move camera(String t) {
        if (has(READ, t)) return new Move("read_text");
        if (has(LOOK, t)) return new Move("look").arg("camera", has(SELF_LOOK, t) ? "front" : "back").arg("question", t);
        return null;
    }

    // ---- smoke, gas, someone hurt: she answers at once, calm (the model with the safety note), no flirting
    private static final Pattern EMERGENCY = p("\\b(?:smell(?:s|ing)? (?:gas|smoke|burning)|gas leak|(?:smoke|fire|carbon monoxide|co) alarm (?:is )?(?:going off|beeping|ringing)|"
            + "on fire|there'?s a fire|not breathing|isn't breathing|stopped breathing|unconscious|passed out|bleeding|heart attack|"
            + "stroke|choking|overdos|i fell|fell down|(?:is|my [a-z]+ is|think (?:it'?s|my [a-z]+ is)) broken|call (?:911|an ambulance)|emergency|"
            + "i'?m (?:hurt|scared|afraid)|someone'?s hurt)\\b");

    static Move emergency(String t) {
        if (!has(EMERGENCY, t)) return null;
        Move m = new Move("none");
        m.safety = true;
        // she says a fixed, checked line for each kind: a small model once said "stay inside" to a smoke alarm
        m.why = t.matches(".*\\b(?:gas|carbon monoxide|co alarm)\\b.*") ? "gas"
                : t.matches(".*\\b(?:smoke|fire|burning)\\b.*") ? "fire"
                : t.matches(".*\\b(?:scared|afraid)\\b.*") ? "scared" : "medical";
        return m;
    }

    // ---- locks, doors, the alarm system, cameras, the house's administration: always Hermes (it confirms them)
    private static final Pattern SECURITY = p("\\b(?:lock|locks|locked|unlock|unlocked|deadbolt|door|doors|garage|gate|"
            + "alarm system|security|burglar|(?:arm|disarm)(?:ed)?|cameras?|doorbell|intruder|break(?:ing)? in|get(?:ting)? in|"
            + "thermostat|hvac|furnace|automations?|scenes?|routines?|schedules?|home assistant|zigbee|z-wave|add-?ons?|integrations?|"
            + "vacuum|robot vacuum|sprinklers?|blinds|shades|curtains)\\b");

    static Move securityAndAdmin(String t) {
        if (!has(SECURITY, t)) return null;
        // "turn off my alarm" is a wake-up alarm; "camera" when it's hers is caught above
        return big("house: locks, doors, security, cameras, climate or automations");
    }

    // ---- timers
    private static final Pattern TIMER = p("\\btimers?\\b|\\bremind me (?:to .+ )?in \\b|\\bcount(?:down| down)\\b");
    private static final Pattern LIST = p("\\b(?:how (?:much|long)|what'?s left|time left|left on|is there|do i have|any|status|check|"
            + "what (?:timers|alarms)|which|did i set|list|when (?:is|does) my)\\b");
    private static final Pattern CANCEL = p("\\b(?:cancel|stop|delete|remove|clear|kill|turn off|switch off|end|never mind the|get rid of|dismiss)\\b");

    private static final Pattern PAUSE = p("\\b(?:pause|hold)\\b");
    private static final Pattern RESUME = p("\\b(?:resume|unpause|un-pause|continue|keep (?:it )?going|start (?:it |the timer )?(?:back up|again|up again))\\b");
    private static final Pattern MORE = p("\\b(?:add|another|more|extend|longer)\\b");
    private static final Pattern LESS = p("\\b(?:take\\b.*\\b(?:off|away)|subtract|less|shorter|knock\\b.*\\boff)\\b");

    static Move timer(String t) {
        if (!has(TIMER, t)) return null;
        Integer secs = duration(t.replaceAll("\\b(?:more|extra)\\s+", ""));    // "two more minutes"
        String label = label(t);
        Move m;
        if (secs != null && has(LESS, t)) m = new Move("timer").arg("action", "add").arg("seconds", -secs);
        else if (secs != null && has(MORE, t) && !has(p("\\b(?:set|start|new)\\b"), t))
            m = new Move("timer").arg("action", "add").arg("seconds", secs);
        else if (has(PAUSE, t)) m = new Move("timer").arg("action", "pause");
        else if (has(RESUME, t)) m = new Move("timer").arg("action", "resume");
        // "cancel the ten minute timer": the length picks which one (it doesn't set one)
        else if (has(CANCEL, t)) m = new Move("timer").arg("action", "cancel");
        else m = null;
        if (m != null) {
            if (label != null) m.arg("label", label);
            if (secs != null && !m.str("action").equals("add")) m.arg("length", secs);
            return m;
        }
        if (secs != null) {
            m = new Move("timer").arg("action", "set").arg("seconds", secs);
            if (label != null) m.arg("label", label);
            return m;
        }
        if (has(LIST, t)) return new Move("timer").arg("action", "list");
        return new Move("timer").arg("action", "list");
    }

    private static final Pattern LABEL = p("\\b(?:for (?:the |my )?([a-z]+)(?= timer)|([a-z]+) timer|remind me to (.+?)(?: in \\b.*)?$)");

    static String label(String t) {
        Matcher m = LABEL.matcher(t);
        while (m.find()) {
            String l = m.group(1) != null ? m.group(1) : m.group(2) != null ? m.group(2) : m.group(3);
            if (l == null) continue;
            if (l.matches("a|an|the|my|this|that|set|start|minute|second|hour|kitchen|new|\\d+|" + NUMBER_WORD)) continue;
            return l.trim();
        }
        return null;
    }

    // ---- alarms
    private static String alarmAction(String t) {
        Move m = alarm(t);
        return m == null ? null : m.str("action");
    }

    private static final Pattern ALARM = p("\\balarms?\\b|\\bwake me\\b|\\bget me up\\b");
    private static final Pattern NOT_MY_ALARM = p("\\b(?:alarm system|security alarm|burglar alarm|smoke alarm|fire alarm|car alarm|co alarm|arm|disarm)\\b");

    static Move alarm(String t) {
        if (t.contains("snooze") && AlarmTimes.word(t) == AlarmTimes.Word.SNOOZE) return new Move("alarm").arg("action", "snooze");
        if (!has(ALARM, t) || has(NOT_MY_ALARM, t)) return null;
        return AlarmWords.move(t, java.time.LocalDateTime.now());
    }

    // ---- the clock
    private static final Pattern TIME = p("\\b(?:what(?:'s| is) the (?:time|date|day)|what time is it|time is it|got the time|"
            + "what day is (?:it|today)|what(?:'s| is) today(?:'s date)?$|what(?:'s| is) today'?s date|what(?:'s| is) the date|"
            + "what date is it|what year is it|what month is it|is it (?:past|after|before|almost|nearly) (?:midnight|noon|\\w+ o'?clock|\\d+)|"
            + "is it (?:still )?(?:morning|afternoon|evening|night|the weekend|a weekday)|how late is it|is it late)\\b");

    static Move time(String t) {
        return has(TIME, t) ? new Move("get_time") : null;
    }

    // ---- music and media: Music Assistant lives with Hermes
    private static final Pattern MUSIC = p("^(?:(?:please|can you|could you|would you|will you|go ahead and|let's) )?(?:play|queue|shuffle|skip|resume|pause)\\b|"
            + "\\b(?:play (?:some|me|the|my|a|an|it|that|music|something|songs?|by)|put on (?:some|my|the|a)|queue up|"
            + "next (?:song|track)|previous (?:song|track)|(?:pause|stop|resume|skip|turn (?:up|down)) (?:the |this )?(?:music|song|track|playlist|podcast|radio)|"
            + "playlist|album|spotify|podcast|audiobook|radio station|what(?:'s| is) (?:this|that) song|what song is)\\b");

    static Move music(String t) {
        return has(MUSIC, t) ? big("music") : null;
    }

    // ---- anything current: news, sports, markets, prices, hours, events, warnings
    private static final Pattern CURRENT = p("\\b(?:news|headlines?|score|scores|who won|won the|winning|standings|playoffs?|super bowl|world series|"
            + "game (?:last night|tonight|today)|stock|stocks|market|bitcoin|crypto|ethereum|dow|nasdaq|price|prices|cost|costs|"
            + "how much (?:is|are|does|do|would|will)|cheapest|deals?|on sale|open (?:right )?now|open today|still open|(?:is|are) [a-z' ]+ open|"
            + "close tonight|closes?|closing|opening hours|hours (?:for|of|at)|traffic|commute|flights?|delayed|election|elected|"
            + "warnings?|alerts?|advisory|watch for|evacuat|earthquake|wildfire|outage|playing (?:this|tonight|near|at)|"
            + "showtimes?|concerts?|events? (?:this|tonight|near)|this (?:weekend|year)|next (?:year|month|week)|last (?:year|month|week|night)|"
            + "right now in|latest|currently|recent(?:ly)?|trending|release date|come out)\\b");

    private static final Pattern MY_NEWS = p("\\b(?:(?:i|we|i've|i have|i just|just|i got) (?:got|have|had|heard|received)\\b.*\\bnews|"
            + "(?:bad|good|great|sad|terrible|awful|exciting|wonderful|some|big) news (?:for you|today\\b.*\\bi|from (?:my|the doctor)))|"
            + "\\b(?:bad|good|great|sad|terrible|awful|exciting|wonderful) news\\b");

    static Move current(String t) {
        if (!has(CURRENT, t)) return null;
        if (has(MY_NEWS, t)) return null;                // "I just got some bad news": theirs, not the world's
        // "next week" in a weather or alarm question is theirs; "how much time is left" is a timer's
        if (has(WEATHER, t) && !has(WARNING, t)) return null;
        return big("current information");
    }

    // ---- the weather
    private static final Pattern WEATHER = p("\\b(?:weather|forecast|rain|raining|rainy|snow|snowing|snowy|umbrella|sunny|cloudy|"
            + "windy|wind|storm(?:y|s)?|hail|freez(?:e|ing)|frost|jacket|coat|sunscreen|outside|outdoors|temperature out|"
            + "how (?:hot|cold|warm|chilly) (?:is it|will it be|is it going to be)(?! in (?:here|the))|degrees out|high today|low tonight)\\b");
    private static final Pattern WARNING = p("\\b(?:warnings?|alerts?|advisory|watch for)\\b");
    private static final Pattern INDOORS = p("\\b(?:in here|inside|indoors|in the (?:house|living room|bedroom|kitchen|office|bathroom|basement|garage|nursery)|"
            + "upstairs|downstairs|(?:living room|bedroom|kitchen|office|bathroom|basement|nursery)'?s?)\\b");

    // "the weather in Tokyo": somewhere else's weather is the big brain's (hers is only the house's own)
    private static final Pattern AWAY = p("\\b(?:in|for|over|at) (?!(?:here|there|town|case|general|the (?:morning|afternoon|evening|night|"
            + "house|yard|garden|backyard|next|week|weekend|area|neighbou?rhood)|a (?:bit|while|few|minute|second|couple)|an hour|"
            + "this|that|our|my|the|today|tonight|tomorrow|later|now|now|\\d|one|two|three|four|five|six|seven|eight|nine|ten|"
            + "monday|tuesday|wednesday|thursday|friday|saturday|sunday|morning|work|school|bed|the day)\\b)[a-z]{3,}");

    static Move weather(String t) {
        if (!has(WEATHER, t)) return null;
        if (has(INDOORS, t) && !t.contains("outside")) return null;            // a room's temperature: the house
        if (has(AWAY, t)) return big("weather somewhere else");
        String when = t.matches(".*\\b(?:week|weekend|next few days|coming days|days ahead|ten day|10 day|five day|5 day)\\b.*") ? "week"
                : t.contains("tomorrow") ? "tomorrow"
                : t.matches(".*\\b(?:today|tonight|this (?:morning|afternoon|evening)|later)\\b.*") ? "today" : "now";
        return new Move("weather").arg("when", when);
    }

    // ---- the phone's own light, volume and screen
    private static final Pattern FLASH = p("\\b(?:flashlight|flash light|torch|your (?:light|lamp|flash))\\b");
    private static final Pattern VOLUME = p("\\b(?:volume|louder|quieter|softer|too loud|speak up|turn (?:yourself|it) (?:up|down)|mute yourself|unmute)\\b");
    private static final Pattern SCREEN = p("\\b(?:your screen|the screen|your display|screen brightness|brightness)\\b");
    private static final Pattern OFF = p("\\b(?:off|out|stop|disable|kill)\\b");

    static Move phone(String t) {
        if (has(FLASH, t)) return new Move("flashlight").arg("on", !has(OFF, t));
        if (has(VOLUME, t) && !has(p("\\b(?:tv|television|speaker in|music|song)\\b"), t)) {
            Integer n = percent(t);
            int level;
            if (n != null) level = n;
            else if (t.matches(".*\\b(?:all the way up|max(?:imum)?|full|loudest)\\b.*")) level = 100;
            else if (t.matches(".*\\b(?:mute|silent|all the way down)\\b.*")) level = 0;
            else level = t.matches(".*\\b(?:down|quieter|softer|too loud|lower)\\b.*") ? -20 : 20;   // relative
            Move m = new Move("set_volume").arg("level", level);
            if (n == null && level != 100 && level != 0) m.arg("relative", true);
            return m;
        }
        if (has(SCREEN, t) || has(p("\\b(?:dim|brighten) (?:your|the) (?:screen|display)\\b|\\b(?:dim|brighten) yourself\\b"), t)) {
            Integer n = percent(t);
            Move m = new Move("set_brightness");
            if (n != null) return m.arg("level", n);
            boolean down = t.matches(".*\\b(?:dim|dimmer|darker|down|lower|too bright|less)\\b.*");
            return m.arg("level", down ? -25 : 25).arg("relative", true);
        }
        return null;
    }

    // ---- the house: lights, fans, switches; a room's state
    private static final String DEVICE = "(?:lights?|lamps?|fans?|switch(?:es)?|plugs?|outlets?|coffee maker|kettle|heater|space heater|"
            + "humidifier|dehumidifier|purifier|air purifier|tv|television|christmas tree|tree lights|led strip|strip|bulbs?|chandelier|sconces?)";
    private static final Pattern DEVICE_P = p("\\b" + DEVICE + "\\b");
    private static final Pattern ON_OFF = p("\\b(?:turn|switch|flip|shut|power|put)(?: [a-z']+){0,5}? (?:on|off|up|down)\\b|\\b(?:on|off)\\b(?: [a-z']+){0,3}$|"
            + "^(?:[a-z']+ ){0,3}" + DEVICE + " (?:on|off)\\b|\\b(?:dim|brighten|set|start|stop|kill|cut)\\b");
    private static final Pattern STATE_Q = p("^(?:is|are|was|were|did|do|does|have|has)\\b|\\b(?:still on|left on|still off|status of|state of)\\b");
    private static final Pattern ROOM_READING = p("\\b(?:temperature|how (?:hot|cold|warm|chilly|humid)|humidity|humid|air quality|co2)\\b");

    static Move house(String t) {
        boolean device = has(DEVICE_P, t);
        if (device && has(STATE_Q, t) && !t.matches("^(?:can|could|would|will) you\\b.*")) return new Move("ha_state").arg("entity", t);
        if (has(ROOM_READING, t) && (has(INDOORS, t) || !has(WEATHER, t))) return new Move("ha_state").arg("entity", t);
        if (device && has(ON_OFF, t)) {
            Integer pct = percent(t);
            String action;
            if (pct != null || t.matches(".*\\b(?:dim|brighten)\\b.*")) action = "set_brightness";
            else if (t.matches(".*\\b(?:off|out|kill|cut|stop|down)\\b.*")) action = "turn_off";
            else action = "turn_on";
            Move m = new Move("ha_call").arg("entity", t).arg("action", action);
            if (pct != null) m.arg("brightness_pct", pct);
            else if (action.equals("set_brightness")) m.arg("brightness_pct", t.contains("dim") ? 30 : 80);
            return m;
        }
        return null;
    }

    // ---- her own memory
    private static final Pattern REMEMBER = p("^(?:(?:please|can you|could you|would you|will you|nyx) )*(?:remember|don't forget|do not forget|make a note|note|keep in mind|"
            + "write down|save (?:this|that))\\b(?: that| this)?[:,]?\\s*(.*)$");
    private static final Pattern RECALL = p("\\b(?:do you remember|did i (?:tell|say|mention)|what did i (?:tell|say)|where did i (?:say|tell|put|leave)|"
            + "remind me (?:what|when|where|who|how)|what do you know about (?:me|my)|what have i told you)\\b");

    static Move memory(String t) {
        Matcher m = REMEMBER.matcher(t);
        if (m.find() && !m.group(1).isEmpty() && !m.group(1).startsWith("me ") && !t.startsWith("remember when")) {
            return new Move("remember").arg("fact", m.group(1).trim());
        }
        if (has(RECALL, t)) return new Move("recall").arg("query", t);
        return null;
    }

    // ---- beyond a small model
    private static final Pattern WRITING = p("\\b(?:write|draft|compose|rewrite|proofread|edit my|essay|cover letter|resume|poem|limerick|"
            + "email|e-mail|letter to|speech for|toast for|script|code|coding|program|python|javascript|bash|sql|regex|function that|"
            + "summari[sz]e|summary of|translate|translation|explain|in detail|step by step|pros and cons|compare|difference between)\\b");
    private static final Pattern PLANS = p("\\b(?:plan (?:a|an|my|our|the)|itinerary|road trip|vacation|trip to|weekend in|book (?:a|me|us|an)|reserve|reservation|"
            + "order (?:more|some|a|an|me|us)|buy|purchase|add .+ to (?:my|the) (?:cart|list|shopping)|shopping list|deliver|delivery|"
            + "find (?:me|us|a|an|some)|recommend (?:a|an|some)|recipe|(?:best|easiest|right) way to|tips (?:for|on)|how (?:do|should|can) i (?:cook|bake|roast|boil|grill|make|fix|repair|clean|get rid|remove|unclog|get .{1,40} out (?:of|from))|"
            + "how long (?:do|should|does|to) (?:i |you )?(?:cook|bake|roast|boil|grill|steep|microwave))\\b");
    private static final Pattern HEALTH = p("\\b(?:side effects?|interact(?:ion)?s?|medicine|medication|meds|pills?|ibuprofen|advil|tylenol|"
            + "acetaminophen|aspirin|dosage|dose|mg|symptoms?|rash|fever|allerg(?:y|ic)|pregnan\\w*|diagnos\\w*|blood pressure|insulin|vaccine)\\b");
    private static final Pattern REPAIR = p("\\b(?:error code|error message|fault code|won't (?:start|turn on|work|connect)|doesn't work|not working|"
            + "broken|troubleshoot|warranty|manual for)\\b");
    private static final Pattern MONEY = p("\\b(?:mortgage|refinanc\\w*|loan|interest rate|invest\\w*|retire\\w*|401k|ira|taxes|tax return|budget|"
            + "lease or buy|insurance|savings? account|credit card)\\b");
    private static final Pattern WORLD = p("\\b(?:population|capital city of|gdp|president|prime minister|governor|mayor|senator|ceo of|king of|queen of|"
            + "who (?:wrote|sang|sings|directed|invented|discovered|founded|painted|built|composed|starred|played|owns|is the (?:current|new))|"
            + "who'?s the (?:current|new)|when (?:is|does|did|was|will) [a-z' ]+ (?:start|end|begin|open|close|happen|released?|born|die|founded)|"
            + "when is (?:easter|thanksgiving|passover|ramadan|hanukkah|diwali|mother's day|father's day|labor day|memorial day|election day|daylight saving)|"
            + "how old is|how tall is|how far is|how far away is (?!the moon)|how many people|tallest|largest|biggest|smallest|fastest|"
            + "longest|richest|history of|what happened (?:to|in|at)|tell me about the history|what is the meaning of life|"
            + "distance (?:to|from|between)|time (?:in|is it in) [a-z]+|what time is it in|convert|exchange rate|in (?:euros|pounds|yen|dollars))\\b");
    private static final Pattern MATH_OP = p("\\b(?:plus|minus|times|multiplied|divided|over|percent|percentage|squared|cubed|square root|"
            + "cube root|root of|to the power|factorial|average of|sum of)\\b|[+*/x×÷^%-]");
    private static final Pattern NUM = p("\\b\\d+(?:\\.\\d+)?\\b");

    static Move bigTopics(String t) {
        if (has(WRITING, t)) return big("writing, code or explaining");
        if (has(PLANS, t)) return big("plans, shopping, recipes or how-to");
        if (has(HEALTH, t)) return big("health");
        if (has(REPAIR, t)) return big("repairs");
        if (has(MONEY, t)) return big("money");
        if (has(WORLD, t)) return big("facts about the world");
        if (has(MATH_OP, t)) {
            // "what's two plus two" is hers; bigger sums, or more than one step, need the big brain
            List<Double> ns = numbers(t);
            int ops = 0;
            Matcher m = MATH_OP.matcher(t);
            while (m.find()) ops++;
            boolean bigNumber = false;
            for (double n : ns) if (n > 12 || n != Math.floor(n)) bigNumber = true;
            if (ns.size() >= 2 && (bigNumber || ops >= 2 || ns.size() >= 3)) return big("arithmetic");
            if (ns.size() >= 1 && t.matches(".*\\b(?:percent|percentage|root|squared|cubed|power|factorial|average)\\b.*")) return big("arithmetic");
        }
        return null;
    }

    // ---- "stop", "never mind": nothing to do, she lets it go
    private static final Pattern HUSH = p("^(?:(?:oh|okay|ok|um|uh|no|nah|actually|please)[, ]+)*(?:stop|stop it|stop talking|never ?mind|nevermind|forget it|"
            + "forget about it|cancel|cancel that|nothing|not now|shush|hush|shh+|quiet|be quiet|that's all|that's it|"
            + "i'?m good|nothing else|no thanks|no thank you|go to sleep|go away|leave me alone)(?: (?:please|thanks|nyx))?$");

    static Move hush(String t) {
        if (!has(HUSH, t)) return null;
        Move m = new Move("none");
        m.why = "hush";
        return m;
    }

    // ------------------------------------------------------------------ numbers, durations, clock times

    private static final String NUMBER_WORD = "zero|one|two|three|four|five|six|seven|eight|nine|ten|eleven|twelve|thirteen|fourteen|"
            + "fifteen|sixteen|seventeen|eighteen|nineteen|twenty|thirty|forty|fifty|sixty|seventy|eighty|ninety|hundred|a|an|half|a couple of|couple|few";
    private static final Map<String, Integer> SMALL = new HashMap<>();
    private static final Map<String, Integer> TENS = new HashMap<>();

    static {
        String[] s = {"zero", "one", "two", "three", "four", "five", "six", "seven", "eight", "nine", "ten", "eleven", "twelve",
                "thirteen", "fourteen", "fifteen", "sixteen", "seventeen", "eighteen", "nineteen"};
        for (int i = 0; i < s.length; i++) SMALL.put(s[i], i);
        String[] t = {"twenty", "thirty", "forty", "fifty", "sixty", "seventy", "eighty", "ninety"};
        for (int i = 0; i < t.length; i++) TENS.put(t[i], 20 + 10 * i);
    }

    /** Spelled-out numbers into digits: "forty five" → "45", "a hundred" → "100", "one hundred twenty" → "120". */
    static String digits(String t) {
        String[] w = t.split(" ");
        StringBuilder out = new StringBuilder();
        int i = 0;
        while (i < w.length) {
            int j = i, val = -1, cur = 0;
            boolean any = false;
            while (j < w.length) {
                String x = w[j].replaceAll("[^a-z-]", "");
                String[] hy = x.split("-");
                if (hy.length == 2 && TENS.containsKey(hy[0]) && SMALL.containsKey(hy[1])) {
                    if (any && cur % 100 != 0) break;               // "six forty-five": two numbers
                    cur += TENS.get(hy[0]) + SMALL.get(hy[1]);
                } else if (TENS.containsKey(x)) {
                    if (any && cur % 100 != 0) break;               // "six thirty": two numbers
                    cur += TENS.get(x);
                } else if (SMALL.containsKey(x)) {
                    if (any && cur % 10 != 0 && cur < 100) break;      // "six thirty" stays two numbers below
                    if (any && cur >= 20 && cur % 10 == 0) cur += SMALL.get(x);
                    else if (any) break;
                    else cur += SMALL.get(x);
                } else if (x.equals("hundred") && any) {
                    cur *= 100;
                } else if (x.equals("hundred") && !any && j > 0 && w[j - 1].matches("a|one")) {
                    cur = 100;
                } else if (x.equals("and") && any && cur >= 100 && j + 1 < w.length
                        && (SMALL.containsKey(w[j + 1]) || TENS.containsKey(w[j + 1]))) {
                    j++;
                    continue;
                } else break;
                any = true;
                val = cur;
                j++;
            }
            if (any) {
                if (out.length() > 0) out.append(' ');
                // "a hundred": the "a" was already written; take it back
                if (val == 100 && i > 0 && w[i - 1].matches("a|one") && out.toString().endsWith(w[i - 1] + " ")) {
                    out.setLength(out.length() - w[i - 1].length() - 1);
                }
                out.append(val);
                // keep the punctuation that ended the last word
                String last = w[j - 1];
                String tail = last.replaceAll("^.*?([^a-z-]*)$", "$1");
                out.append(tail);
                i = j;
            } else {
                if (out.length() > 0) out.append(' ');
                out.append(w[i]);
                i++;
            }
        }
        return out.toString();
    }

    private static final Pattern DUR = p("(\\d+(?:\\.\\d+)?|an?|half an?|a half|a couple of|couple of|a few|few)\\s*(?:and a half\\s*)?"
            + "(seconds?|secs?|minutes?|mins?|hours?|hrs?)\\b(\\s*and a half)?");

    /** "ten minutes" → 600, "an hour and a half" → 5400, "1 hour 30 minutes" → 5400, "half an hour" → 1800. */
    static Integer duration(String t0) {
        String t = digits(t0);
        Matcher m = DUR.matcher(t);
        double total = 0;
        boolean any = false;
        while (m.find()) {
            String n = m.group(1);
            double v;
            if (n.startsWith("half")) v = 0.5;
            else if (n.equals("a") || n.equals("an")) v = 1;
            else if (n.contains("couple")) v = 2;
            else if (n.contains("few")) v = 3;
            else if (n.equals("a half")) v = 0.5;
            else v = Double.parseDouble(n);
            if (m.group(0).contains("and a half")) v += 0.5;
            String u = m.group(2);
            int mult = u.startsWith("h") ? 3600 : u.startsWith("m") ? 60 : 1;
            total += v * mult;
            any = true;
        }
        return any && total > 0 ? (int) Math.round(total) : null;
    }

    private static final Pattern CLOCK = p("\\b(\\d{1,2})(?::(\\d{2})|\\s+(\\d{2})\\b|\\s+o'?clock)?\\s*(a\\.?m\\.?|p\\.?m\\.?|in the morning|in the evening|at night|tonight|in the afternoon)?(?=\\W|$)");

    /** A clock time in what was said, as 24-hour HH:MM, or null. "six thirty" → 06:30 (with "wake"/"morning"). */
    static String clock(String t0) {
        String t = t0.replace("noon", "12 pm").replace("midnight", "12 am");
        t = t.replaceAll("\\bhalf past (\\w+)", "$1 30").replaceAll("\\bquarter past (\\w+)", "$1 15");
        t = digits(t.replaceAll("\\b(oh|o)-(?=\\w)", "$1 ")).replaceAll("\\b(\\d{1,2}) (?:oh|o) (\\d)\\b", "$1 0$2");      // "six oh five"
        Matcher m = CLOCK.matcher(t);
        while (m.find()) {
            int h = Integer.parseInt(m.group(1));
            String mm = m.group(2) != null ? m.group(2) : m.group(3);
            int min = mm == null ? 0 : Integer.parseInt(mm);
            if (h > 23 || min > 59) continue;
            // a bare number that's a duration or a percent isn't a time
            String after = t.substring(m.end()).trim();
            if (mm == null && m.group(4) == null && !m.group(0).contains("clock")
                    && (after.matches("^(?:minutes?|mins?|seconds?|hours?|percent|%|degrees?).*")
                    || !t.substring(0, m.start()).matches(".*\\b(?:at|for|to|by|around|until)\\s*$"))) continue;
            String ap = m.group(4);
            if (ap != null) {
                boolean pm = ap.startsWith("p") || ap.contains("evening") || ap.contains("night") || ap.contains("afternoon");
                if (pm && h < 12) h += 12;
                if (!pm && h == 12) h = 0;
            } else if (h <= 12 && t.matches(".*\\b(?:tonight|this evening|this afternoon)\\b.*")) {
                if (h < 12) h += 12;
            } else if (h <= 12 && !t.matches(".*\\b(?:wake|morning|get me up|tomorrow)\\b.*")) {
                // no am/pm said: the next time it comes round
                LocalTime now = LocalTime.now();
                LocalTime am = LocalTime.of(h % 12, min), pm = LocalTime.of(h % 12 + 12, min);
                if (am.isAfter(now)) h = h % 12;
                else if (pm.isAfter(now)) h = h % 12 + 12;
                else h = h % 12;
            } else if (h == 12 && t.matches(".*\\b(?:wake|morning)\\b.*")) {
                h = 0;
            }
            return String.format(Locale.US, "%02d:%02d", h, min);
        }
        return null;
    }

    /** "to 20 percent", "volume 30", "50%": a level 0-100, or null. */
    static Integer percent(String t0) {
        String t = digits(t0);
        Matcher m = p("(\\d{1,3})\\s*(?:percent|%)").matcher(t);
        if (m.find()) return Math.min(100, Integer.parseInt(m.group(1)));
        m = p("\\b(?:to|at|volume|brightness|level)\\s+(\\d{1,3})\\b(?!\\s*(?:minutes?|seconds?|hours?|degrees?))").matcher(t);
        if (m.find()) return Math.min(100, Integer.parseInt(m.group(1)));
        return null;
    }

    static List<Double> numbers(String t0) {
        String t = digits(t0);
        List<Double> out = new ArrayList<>();
        Matcher m = NUM.matcher(t);
        while (m.find()) out.add(Double.parseDouble(m.group()));
        return out;
    }

    /** For tests: the moves as JSON. */
    public static String json(List<Move> ms) {
        StringBuilder b = new StringBuilder("[");
        for (int i = 0; i < ms.size(); i++) {
            if (i > 0) b.append(',');
            b.append(ms.get(i).json());
        }
        return b.append(']').toString();
    }

    static List<String> words(String... w) {
        return Arrays.asList(w);
    }
}
