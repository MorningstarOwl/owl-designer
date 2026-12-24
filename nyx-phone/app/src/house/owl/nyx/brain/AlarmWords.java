package house.owl.nyx.brain;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * What's said about wake-up alarms, as a move: which days, what time, and whether to set, change, skip or list. Text
 * comes as Rules.clean() leaves it. No Android imports (tests/clock.sh).
 *
 * <p>"Every Friday", "Fridays", "weekdays", "Monday to Friday" and two or more days named together repeat; "Friday",
 * "tomorrow" and "this weekend" are those dates only. She always says back what she set.
 */
public final class AlarmWords {
    private AlarmWords() {
    }

    private static final String DAY = "(monday|tuesday|wednesday|thursday|friday|saturday|sunday)";
    private static final Pattern NAMED = Pattern.compile("\\b" + DAY + "('?s)?\\b");
    private static final Pattern RANGE = Pattern.compile("\\b" + DAY + "s?\\s*(?:through|thru|to|until|till|-|–)\\s*" + DAY + "s?\\b");
    private static final Pattern EVERY = Pattern.compile("\\b(?:every|each)\\b");
    private static final Pattern DAILY = Pattern.compile("\\b(?:every ?day|each day|every single day|daily|seven days a week|7 days a week"
            + "|(?:every|each)(?: single)? (?:morning|night|evening|afternoon))\\b");
    private static final Pattern WEEKDAYS = Pattern.compile("\\b(?:week ?days?|work ?days?|school ?days?|(?:work|school) (?:mornings|nights))\\b");
    private static final Pattern WEEKENDS = Pattern.compile("\\bweek ?ends?\\b");
    private static final Pattern THIS_WEEKEND = Pattern.compile("\\bthis (?:coming )?week ?end\\b");
    private static final Pattern EXCEPT = Pattern.compile("\\b(?:except|apart from|other than|excluding|but)\\b(?: not)?(?: for| on)?(?= (?:every |the )?(?:"
            + DAY + "|week ?ends?|week ?days?))");
    private static final Pattern CANT = Pattern.compile("\\bevery (?:other|second|third|two|three|four|[2-9]) ?(?:days?|weeks?|" + DAY + ")?\\b"
            + "|\\b(?:bi-?weekly|fortnight\\w*|monthly|once a month|(?:every|each|next) month|next week|in (?:a|an|\\w+) (?:days?|weeks?|months?))\\b"
            + "|\\b(?:january|february|march|april|may|june|july|august|september|october|november|december) (?:the )?(?:\\d|first|second|third|"
            + "fourth|fifth|sixth|seventh|eighth|ninth|tenth|eleventh|twelfth|\\w+teenth|twent|thirt)"
            + "|\\bon the (?:\\d+(?:st|nd|rd|th)|first|second|third|\\w+th)\\b");

    /** The days said. `bits` as AlarmTimes has them. */
    static final class Days {
        int bits;
        boolean every;       // said as repeating: "every", "Fridays", "weekdays", a range
        boolean once;        // said as a date: "tomorrow", "this weekend"
        boolean today;       // the date is today's (or, in the small hours, "tomorrow" is the morning that's coming)
        boolean cant;        // something she has no alarm for: every other day, a date in a month
    }

    private static int bit(String day) {
        return 1 << (java.time.DayOfWeek.valueOf(day.toUpperCase(java.util.Locale.US)).getValue() - 1);
    }

    public static int bit(LocalDate d) {
        return 1 << (d.getDayOfWeek().getValue() - 1);
    }

    static Days days(String t, LocalDateTime now) {
        Days d = new Days();
        d.cant = CANT.matcher(t).find();
        Matcher x = EXCEPT.matcher(t);
        if (x.find()) {
            read(t.substring(0, x.start()), now, d);
            Days not = new Days();
            read(t.substring(x.end()), now, not);
            if (d.bits == 0) d.cant = true;
            d.bits &= ~not.bits;
            if (d.bits == 0) d.cant = true;
            d.every = true;
        } else read(t, now, d);
        return d;
    }

    private static void read(String t, LocalDateTime now, Days d) {
        if (DAILY.matcher(t).find()) {
            d.bits |= AlarmTimes.EVERY_DAY;
            d.every = true;
        }
        if (WEEKDAYS.matcher(t).find()) {
            d.bits |= AlarmTimes.WEEKDAYS;
            d.every = true;
        }
        if (WEEKENDS.matcher(t).find()) {
            d.bits |= AlarmTimes.WEEKENDS;
            if (THIS_WEEKEND.matcher(t).find()) d.once = true;
            else d.every = true;
        }
        Matcher r = RANGE.matcher(t);
        while (r.find()) {
            for (int b = bit(r.group(1)); ; b = b == 64 ? 1 : b << 1) {
                d.bits |= b;
                if (b == bit(r.group(2))) break;
            }
            d.every = true;
        }
        Matcher m = NAMED.matcher(t);
        while (m.find()) {
            d.bits |= bit(m.group(1));
            if ("s".equals(m.group(2))) d.every = true;
        }
        if (d.bits != 0 && EVERY.matcher(t).find()) d.every = true;
        if (d.bits != 0) return;
        if (t.contains("tomorrow")) {
            d.once = true;
            // after midnight "tomorrow" is the morning that's coming, not the one after it
            int ahead = (t.contains("day after tomorrow") ? 2 : 1) - (now.getHour() < 4 ? 1 : 0);
            d.today = ahead == 0;
            d.bits = bit(now.toLocalDate().plusDays(ahead));
        } else if (Pattern.compile("\\b(?:today|tonight|this (?:morning|afternoon|evening))\\b").matcher(t).find()) {
            d.once = d.today = true;
            d.bits = bit(now.toLocalDate());
        }
    }

    private static final Pattern EVENING = Pattern.compile("\\btonight\\b|\\b(?:every|each|weekday|weekend|this|in the|on|" + DAY
            + ") (?:single )?(?:night|evening|afternoon)s?\\b");
    private static final Pattern MORNING = Pattern.compile("\\b(?:wake|morning|mornings|get me up)\\b");

    /** The time said, HH:MM. With no am or pm: the morning for waking and for a named day, unless an evening was said. */
    static String time(String t, boolean dated) {
        String am = Rules.clock(t + " morning"), pm = Rules.clock(t + " this evening");
        if (am == null || am.equals(pm)) return am;                   // none, or am/pm was said
        if (EVENING.matcher(t).find()) return pm;
        if (!dated) return Rules.clock(t);
        if (am.startsWith("00")) return pm;                           // "Saturday at twelve" is noon
        return !MORNING.matcher(t).find() && am.compareTo("05:00") < 0 ? pm : am;
    }

    /** True if "seven" could be either half of the day. */
    private static boolean either(String t) {
        String am = Rules.clock(t + " morning");
        return am != null && !am.equals(Rules.clock(t + " this evening")) && !EVENING.matcher(t).find() && !t.contains("morning");
    }

    private static final Pattern OFF = Pattern.compile("\\b(?:cancel|stop|delete|remove|clear|kill|turn off|switch off|shut off|end|never mind the|"
            + "get rid of|dismiss|skip|disable|don't (?:wake|get) me|do not (?:wake|get) me|(?:turn|switch|shut)\\b.*\\boff)\\b|^no alarms?\\b");
    private static final Pattern ON = Pattern.compile("\\b(?:(?:turn|switch|put) on|(?:turn|switch|put)\\b.*\\balarms?\\b.*\\b(?:back on|on$|on again)"
            + "|back on|enable|re-?enable|reactivate|unskip)\\b");
    private static final Pattern CHANGE = Pattern.compile("\\b(?:change|move|push|reset|switch|bring|adjust|update|make)\\b(.*\\balarms?\\b.*) (?:to|for) (.+)$");
    private static final Pattern MAKE_NEW = Pattern.compile("\\bmake (?:me )?(?:an|a|another|some)\\b");
    private static final Pattern SETTING = Pattern.compile("^(?:(?:please|can you|could you|would you|will you|okay|ok|and|then|i want you to|i need you to)[, ]+)*"
            + "(?:set|make|create|add|wake me|get me up|i need|i want|i'd like|give me|new alarm)\\b");
    private static final Pattern IN = Pattern.compile("\\b(?:in|for)\\b");
    private static final Pattern RELATIVE = Pattern.compile("\\b(?:before|after|earlier|later|sooner)\\b");

    /** The move for a sentence about alarms (Rules has already seen that it is one). */
    public static Move move(String t, LocalDateTime now) {
        Move m = new Move("alarm");
        Matcher c = CHANGE.matcher(t);
        if (!OFF.matcher(t).find() && c.find() && !MAKE_NEW.matcher(t).find()) {
            String from = c.group(1), to = "at " + c.group(2);
            Days fd = days(from, now), td = days(to, now);
            String at = time(to, true);
            if (at != null || td.bits != 0) {
                if (td.cant) return m.arg("action", "cant");
                m.arg("action", "change").arg("from", time("at" + from.replaceAll("\\b(?:the|my|a|an)\\b", ""), true)).arg("time", at);
                if (at != null && either(to)) m.arg("either", true);
                if (fd.bits != 0) m.arg("from_days", fd.bits);
                if (td.bits != 0) put(m, td, td.every || !td.once && Integer.bitCount(td.bits) > 1);
                return m;
            }
        }
        Days d = days(t, now);
        if (OFF.matcher(t).find()) {
            String at = Rules.clock(t);
            // "all my alarms except Friday's": more than she can be sure of, so she says what there is
            if (EXCEPT.matcher(t).find()) return m.arg("action", "list");
            m.arg("action", "cancel").arg("time", at == null ? null : time(t, d.bits != 0));
            return d.bits == 0 ? m : put(m, d, d.every);
        }
        String at = time(t, d.bits != 0 && !d.today);
        if (ON.matcher(t).find()) {
            m.arg("action", "on").arg("time", at);
            return d.bits == 0 ? m : put(m, d, d.every);
        }
        boolean setting = SETTING.matcher(t).find();
        if (d.cant && (setting || at != null)) return m.arg("action", "cant");
        if (at != null) {
            m.arg("action", "set").arg("time", at);
            return d.bits == 0 || d.today ? m : put(m, d, d.every || !d.once && Integer.bitCount(d.bits) > 1);
        }
        Integer secs = Rules.duration(t);
        if (setting && secs != null && IN.matcher(t).find() && !RELATIVE.matcher(t).find()) {
            return m.arg("action", "set").arg("seconds", secs);        // "wake me in twenty minutes"
        }
        if (setting) return m.arg("action", "need_time");
        m.arg("action", "list");
        return d.bits == 0 || d.every ? m : put(m, d, false);
    }

    private static Move put(Move m, Days d, boolean repeat) {
        m.arg("days", d.bits).arg("repeat", repeat);
        return d.once ? m.arg("once", true) : m;
    }
}
