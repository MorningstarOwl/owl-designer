package house.owl.nyx.brain;

import java.time.DayOfWeek;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.LocalTime;
import java.time.YearMonth;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * What's said about the calendar, as a move: read a day, find an event, are you free, add, move, remove. Plain Java, no
 * Android: tests/phase2.tsv is its exam. Titles keep the capitals the recognizer gave them.
 *
 * <p>Her reading of a time with no am or pm is only a guess (1 to 6 is the afternoon, 7 to 11 the morning, dinner is
 * the evening), so every change is shown on a card with the full date and time before it is made.
 */
public final class CalWords {
    private CalWords() {
    }

    private static Pattern p(String re) {
        return Pattern.compile(re);
    }

    private static boolean has(Pattern p, String s) {
        return p.matcher(s).find();
    }

    // ------------------------------------------------------------------ days

    /** Some days: from and to are both included. part is morning, afternoon, evening or null. start and end say where the words were. */
    public record Days(LocalDate from, LocalDate to, String part, int start, int end) {
        public boolean one() {
            return from.equals(to);
        }
    }

    private static final String WD = "(monday|tuesday|wednesday|thursday|friday|saturday|sunday)";
    private static final String MONTHS = "(january|february|march|april|may|june|july|august|september|october|november|december|"
            + "jan|feb|mar|apr|jun|jul|aug|sept?|oct|nov|dec)";
    private static final List<String> ORDINALS = List.of("", "first", "second", "third", "fourth", "fifth", "sixth", "seventh", "eighth", "ninth",
            "tenth", "eleventh", "twelfth", "thirteenth", "fourteenth", "fifteenth", "sixteenth", "seventeenth", "eighteenth", "nineteenth", "twentieth",
            "twenty first", "twenty second", "twenty third", "twenty fourth", "twenty fifth", "twenty sixth", "twenty seventh", "twenty eighth",
            "twenty ninth", "thirtieth", "thirty first");
    private static final String NTH = "(\\d{1,2}(?:st|nd|rd|th)|(?:twenty|thirty)[ -](?:first|second|third|fourth|fifth|sixth|seventh|eighth|ninth)|first|second|third|fourth|fifth|"
            + "sixth|seventh|eighth|ninth|tenth|eleventh|twelfth|thirteenth|fourteenth|fifteenth|sixteenth|seventeenth|eighteenth|nineteenth|twentieth|thirtieth)";
    private static final String PART = "(?: (?:in the )?(morning|afternoon|evening|night)\\b)?";
    private static final String N = "(\\d{1,2}|a|an|one|two|three|four|five|six|seven|eight|nine|ten)";

    private static final Pattern AHEAD = p("\\b(?:in )?" + N + " (days?|weeks?|months?) (from (?:now|today|tomorrow|(?:this |next )?" + WD + "))\\b|\\bin " + N + " (days?|weeks?|months?)\\b");
    private static final Pattern TOMORROW = p("\\b(the )?(day after )?tomorrow\\b" + PART);
    private static final Pattern TODAY = p("\\b(?:(today)\\b" + PART + "|(tonight)\\b|this (morning|afternoon|evening)\\b|later (today)\\b)");
    private static final Pattern MONTH_DAY = p("\\b" + MONTHS + "\\.? (?:the )?(?:" + NTH + "|(\\d{1,2})(?!\\d|:| ?[ap]m\\b))(?:,? (20\\d\\d))?" + PART);
    private static final Pattern DAY_MONTH = p("\\b(?:the )?" + NTH + " of " + MONTHS + "\\b" + PART);
    private static final Pattern THE_NTH = p("\\bthe " + NTH + "\\b(?! (?:time|one|street|avenue|floor|grade|of|quarter|birthday|anniversary))" + PART);
    private static final Pattern SLASH = p("\\b(1[0-2]|0?[1-9])/(3[01]|[12]\\d|0?[1-9])(?:/(?:20)?(\\d\\d))?\\b" + PART);
    private static final Pattern WEEKDAY = p("\\b(?:(this|next|this coming|coming|a week from) )?" + WD + "(?:'s|s)?\\b" + PART);
    private static final Pattern WEEKEND = p("\\b(?:(this|the|next|this coming) )?weekend\\b");
    private static final Pattern WEEK = p("\\b(?:(this|next|the rest of the|the|my) )week\\b");
    private static final Pattern MONTH = p("\\b(?:(this|next) month|(?:in|for|during) " + MONTHS + ")\\b(?! \\d)");
    private static final Pattern FEAST = p("\\b(christmas eve|christmas(?: day)?|new year's eve|new year's(?: day)?|valentine's(?: day)?|halloween)\\b");

    private static int number(String s) {
        if (s.matches("an?")) return 1;
        int i = List.of("", "one", "two", "three", "four", "five", "six", "seven", "eight", "nine", "ten", "eleven", "twelve").indexOf(s);
        return i > 0 ? i : Integer.parseInt(s);
    }

    private static int nth(String s) {
        int i = ORDINALS.indexOf(s.replace('-', ' '));
        return i > 0 ? i : Integer.parseInt(s.replaceAll("\\D", ""));
    }

    private static int month(String s) {
        return "janfebmaraprmayjunjulaugsepoctnovdec".indexOf(s.substring(0, 3)) / 3 + 1;
    }

    private static DayOfWeek weekday(String s) {
        return DayOfWeek.valueOf(s.toUpperCase(Locale.US));
    }

    private static Days day(LocalDate d, String part, Matcher m) {
        return new Days(d, d, "night".equals(part) ? "evening" : part, m.start(), m.end());
    }

    /** The date in the coming year, or null when there is no such day. */
    private static LocalDate coming(int month, int day, LocalDate today) {
        for (int y = today.getYear(); y < today.getYear() + 5; y++) {
            if (day > YearMonth.of(y, month).lengthOfMonth()) continue;
            LocalDate d = LocalDate.of(y, month, day);
            if (!d.isBefore(today)) return d;
        }
        return null;
    }

    /** The first day or days named in s (lower case), or null. */
    public static Days days(String s, LocalDate today) {
        Matcher m;
        if ((m = AHEAD.matcher(s)).find()) {
            boolean from = m.group(3) != null;
            int n = number(from ? m.group(1) : m.group(5));
            String unit = from ? m.group(2) : m.group(6);
            LocalDate at = today;
            if (from && m.group(3).endsWith("tomorrow")) at = today.plusDays(1);
            else if (from && m.group(4) != null) at = next(weekday(m.group(4)), today, m.group(3).contains("next"));
            return day(unit.startsWith("d") ? at.plusDays(n) : unit.startsWith("w") ? at.plusWeeks(n) : at.plusMonths(n), null, m);
        }
        if ((m = TOMORROW.matcher(s)).find()) return day(today.plusDays(m.group(2) != null ? 2 : 1), m.group(3), m);
        if ((m = MONTH_DAY.matcher(s)).find()) {
            int d = m.group(2) != null ? nth(m.group(2)) : Integer.parseInt(m.group(3)), mo = month(m.group(1));
            LocalDate at = null;
            if (m.group(4) == null) at = d < 1 || d > 31 ? null : coming(mo, d, today);
            else if (d >= 1 && d <= YearMonth.of(Integer.parseInt(m.group(4)), mo).lengthOfMonth()) at = LocalDate.of(Integer.parseInt(m.group(4)), mo, d);
            if (at != null) return day(at, m.group(5), m);
        }
        if ((m = DAY_MONTH.matcher(s)).find()) {
            LocalDate at = coming(month(m.group(2)), nth(m.group(1)), today);
            if (at != null) return day(at, m.group(3), m);
        }
        if ((m = SLASH.matcher(s)).find()) {
            int mo = Integer.parseInt(m.group(1)), d = Integer.parseInt(m.group(2));
            LocalDate at = m.group(3) == null ? coming(mo, d, today)
                    : d <= YearMonth.of(2000 + Integer.parseInt(m.group(3)), mo).lengthOfMonth() ? LocalDate.of(2000 + Integer.parseInt(m.group(3)), mo, d) : null;
            if (at != null) return day(at, m.group(4), m);
        }
        if ((m = FEAST.matcher(s)).find()) {
            String f = m.group(1);
            return day(f.equals("christmas eve") ? coming(12, 24, today) : f.startsWith("christmas") ? coming(12, 25, today)
                    : f.equals("new year's eve") ? coming(12, 31, today) : f.startsWith("new") ? coming(1, 1, today)
                    : f.startsWith("val") ? coming(2, 14, today) : coming(10, 31, today), null, m);
        }
        if ((m = WEEKDAY.matcher(s)).find()) {
            String how = m.group(1);
            LocalDate at = next(weekday(m.group(2)), today, "next".equals(how));
            return day("a week from".equals(how) ? at.plusWeeks(1) : at, m.group(3), m);
        }
        if ((m = THE_NTH.matcher(s)).find()) {
            int d = nth(m.group(1));
            if (d >= 1 && d <= 31) {
                YearMonth ym = YearMonth.from(today);
                while (d > ym.lengthOfMonth() || ym.atDay(d).isBefore(today)) ym = ym.plusMonths(1);
                return day(ym.atDay(d), m.group(2), m);
            }
        }
        if ((m = TODAY.matcher(s)).find())
            return day(today, m.group(3) != null ? "evening" : m.group(4) != null ? m.group(4) : m.group(2), m);
        LocalDate monday = today.minusDays(today.getDayOfWeek().getValue() - 1);
        if ((m = WEEKEND.matcher(s)).find()) {
            LocalDate sat = monday.plusDays("next".equals(m.group(1)) ? 12 : 5);
            return new Days(sat.isBefore(today) ? today : sat, sat.plusDays(1), null, m.start(), m.end());
        }
        if ((m = WEEK.matcher(s)).find()) {
            return "next".equals(m.group(1)) ? new Days(monday.plusDays(7), monday.plusDays(13), null, m.start(), m.end())
                    : new Days(today, monday.plusDays(6), null, m.start(), m.end());
        }
        if ((m = MONTH.matcher(s)).find()) {
            YearMonth ym = YearMonth.from(today);
            if ("next".equals(m.group(1))) ym = ym.plusMonths(1);
            else if (m.group(2) != null) while (ym.getMonthValue() != month(m.group(2))) ym = ym.plusMonths(1);
            LocalDate from = ym.atDay(1);
            return new Days(from.isBefore(today) ? today : from, ym.atEndOfMonth(), null, m.start(), m.end());
        }
        return null;
    }

    /** "Friday" is the one coming up (today counts); "next Friday" is the one in next week, Monday to Sunday. */
    private static LocalDate next(DayOfWeek d, LocalDate today, boolean nextWeek) {
        if (nextWeek) return today.minusDays(today.getDayOfWeek().getValue() - 1).plusDays(6 + d.getValue());
        return today.plusDays((d.getValue() - today.getDayOfWeek().getValue() + 7) % 7);
    }

    // ------------------------------------------------------------------ times

    /** A time, and an end when one was said. sure: am or pm was said, or it could only be one of them. */
    public record Time(LocalTime at, LocalTime end, boolean sure, int start, int stop) {
    }

    private static final String HOUR = "(\\d{1,2}|one|two|three|four|five|six|seven|eight|nine|ten|eleven|twelve)";
    private static final String MIN = "(?::(\\d\\d)| (fifteen|thirty|forty[ -]five|[1-5][05]|oh five)(?= ?[ap]m\\b|$|[ ,]))?";
    private static final String AP = "(?: ?(am|pm|o'clock)\\b)?";
    private static final String CLOCK = HOUR + MIN + AP + "(?!\\w|:|/|%| ?(?:minutes?|mins?|hours?|hrs?|days?|weeks?|months?|people|percent|guests|of us)\\b)";
    private static final Pattern NOON = p("\\b(?:at |to |by |around |until )?(noon|midday|midnight)\\b");
    private static final Pattern RANGE = p("\\b(?:from |between )?(?:(noon|midnight)|" + CLOCK + ") ?(?:to|until|till|and|-|–) ?(?:(noon|midnight)|" + CLOCK + ")");
    private static final Pattern AT = p("\\b(?:at|by|around|about|for|to|@) " + CLOCK);
    private static final Pattern BARE = p("\\b" + HOUR + "(?::(\\d\\d))? ?(am|pm|o'clock)\\b|\\b(\\d{1,2}):(\\d\\d)\\b");
    private static final Pattern MORNING = p("\\b(?:morning|breakfast|brunch|sunrise)\\b"), LATE = p("\\b(?:evening|tonight|night|dinner|supper|drinks|party|afternoon)\\b");

    private static int minutes(String digits, String words) {
        String m = digits != null ? digits : words;
        if (m == null) return 0;
        return m.matches("\\d+") ? Integer.parseInt(m) : m.equals("fifteen") ? 15 : m.equals("thirty") ? 30 : m.equals("oh five") ? 5 : 45;
    }

    private static LocalTime time(String hour, int min, String ap, String s) {
        int h = number(hour);
        if (h > 23 || min > 59 || h == 0 && ap != null) return null;
        if ("pm".equals(ap)) return LocalTime.of(h < 12 ? h + 12 : h, min);
        if ("am".equals(ap)) return LocalTime.of(h == 12 ? 0 : h, min);
        if (h > 12 || h == 0) return LocalTime.of(h, min);
        if (has(MORNING, s)) return LocalTime.of(h, min);
        if (has(LATE, s)) return LocalTime.of(h == 12 ? 12 : h + 12, min);
        return LocalTime.of(h < 7 ? h + 12 : h, min);
    }

    /** The first time of day said in s (lower case), or null. */
    public static Time time(String s) {
        Matcher m = RANGE.matcher(s);
        while (m.find()) {
            // "from", a colon, or an am or pm somewhere: "2 to 3" alone could be anything
            if (!m.group(0).matches("(?s)(?:from|between) .*|.*(?::\\d\\d|[ap]m|noon|midnight|o'clock).*")) continue;
            String ap2 = m.group(9), ap1 = m.group(5);
            LocalTime end = m.group(6) != null ? named(m.group(6)) : time(m.group(7) != null ? m.group(7) : "0", minutes(m.group(8), null), ap2, s);
            LocalTime at = m.group(1) != null ? named(m.group(1)) : time(m.group(2), minutes(m.group(3), m.group(4)), ap1, s);
            if (at == null || end == null) continue;
            if (ap1 == null && ap2 != null && m.group(2) != null && !ap2.startsWith("o")) {
                // "2 to 4 pm", "11 to 1 pm": the last such time before the end
                LocalTime same = time(m.group(2), at.getMinute(), ap2, s);
                at = same != null && same.isBefore(end) ? same : time(m.group(2), at.getMinute(), "pm".equals(ap2) ? "am" : "pm", s);
            } else if (ap2 == null && m.group(6) == null && !end.isAfter(at) && end.getHour() < 12) end = end.plusHours(12);
            return new Time(at, end, ap1 != null || ap2 != null, m.start(), m.end());
        }
        if ((m = NOON.matcher(s)).find()) return new Time(named(m.group(1)), null, true, m.start(), m.end());
        m = BARE.matcher(s);
        if (m.find()) {
            LocalTime at = m.group(1) != null ? time(m.group(1), minutes(m.group(2), null), m.group(3), s) : time(m.group(4), Integer.parseInt(m.group(5)), null, s);
            int from = m.start();
            Matcher before = p("\\b(?:at|by|around|about|for|to) $").matcher(s.substring(0, from));
            if (before.find()) from = before.start();
            if (at != null) return new Time(at, null, m.group(3) != null && !m.group(3).startsWith("o"), from, m.end());
        }
        m = AT.matcher(s);
        while (m.find()) {
            LocalTime at = time(m.group(1), minutes(m.group(2), m.group(3)), m.group(4), s);
            if (at != null) return new Time(at, null, false, m.start(), m.end());
        }
        return null;
    }

    private static LocalTime named(String s) {
        return s.equals("midnight") ? LocalTime.MIDNIGHT : LocalTime.NOON;
    }

    // ------------------------------------------------------------------ what was asked

    private static final String CAL = "(?:calendar|schedule|agenda)";
    private static final String KIND = "(?:appointments?|meetings?|events?|plans|reservations?|interviews?|classes|class|lessons?|sessions?|practices?|check ?ups?)";
    /** Things a person has at a time; "cancel my pizza order" and "when is Easter" aren't. */
    private static final Pattern THING = p("\\b(?:appointment|appt|meeting|event|reservation|interview|class|lesson|session|practice|check ?up|lunch|dinner|breakfast|brunch|coffee|drinks|"
            + "party|date|dentist|doctor|vet|haircut|therapy|physical|call|game|match|concert|recital|show|movie|flight|trip|visit|rehearsal|review|standup|one on one|workshop|wedding|funeral|birthday)s?\\b");
    private static final Pattern NOT_MINE = p("\\b(?:alarms?|timers?|battery|music|song|playlist|volume|lights?|texts?|messages?|emails?|subscription|order|download)\\b");
    private static final Pattern OPENING = p("^(?:open(?: up)?|launch|pull up|bring up|go to|switch to|start) (?:my |the )?(?:google |samsung )?calendar(?: app)?$|^(?:show me|show|look at|take me to) (?:my |the )?calendar(?: app)?$");
    private static final Pattern OTHER = p("^(?:use|switch(?: to)?|change|choose|pick|select|set) (?:to )?(?:a |another |my |the |which )?(?:different |other |default |new )*calendars?(?: (?:you|to) (?:use|add).*)?$|^which calendar (?:do|are) you (?:use|using|add|adding)\\b");
    private static final Pattern READ = p("^(?:what'?s?|show|read|check|tell me|look at|list|give me|how'?s?|is there|do i|did i|have i|any|anything|run through|go over|see|hear)\\b.*\\b" + CAL + "\\b"
            + "|^(?:(?:what'?s|how'?s|what does|what will|how does|how is|what is) (?:my |the )?(?:day|week|weekend|morning|afternoon|evening|month|tomorrow|today|tonight|" + WD + ")\\b.*\\b(?:look|looking|look like|like|shaping|hold)\\b)"
            + "|^what(?:'s| is| are) (?:my |the |our )?(?:plans|(?:meetings|appointments|events))\\b"
            + "|^what (?:meetings|appointments|events|plans) (?:do|have) i\\b"
            + "|^(?:do i have|have i got|i have|are there|is there|any|got) (?:any |a |an )?(?:other |more )?" + KIND + "\\b"
            + "|^(?:do i have|have i got|is there|have we got|do we have) (?:anything|something|much|a lot)\\b(?=.*\\b(?:on|planned|scheduled|going on|coming up|to do|happening|today|tonight|tomorrow|week|weekend|month|" + WD + ")\\b)"
            + "|^anything (?:on|going on|planned|scheduled|happening|coming up)\\b");
    /** These need a day, or they could be about anything. */
    private static final Pattern READ_DAY = p("^what (?:do|have|am|are|did) (?:i|we) (?:have|got|doing|have going on|have on|have planned|have scheduled|supposed to do|need to do)\\b(?! to (?:eat|wear|say))"
            + "|^what(?:'s| is) (?:happening|going on|planned|scheduled|coming up|on)\\b|^do (?:i|we) have\\b.*\\bplans\\b");
    private static final Pattern FREE = p("^(?:am i|are we|will i be|i'm) (?:free|busy|available|open|booked|doing anything|tied up)\\b|^do i have (?:any )?(?:free )?(?:time|room|an opening|a free)\\b|^when am i (?:free|available)\\b|^is my (?:.*)(?:free|open|clear)\\b");
    private static final Pattern NEXT = p("^(?:what'?s?|when'?s?|where'?s?|who'?s?)(?: is| are)? (?:up )?(?:my |the )?next(?: " + KIND + "| thing| on my " + CAL + "| on the " + CAL + ")?(?: (?:on my |on the |in my )" + CAL + ")?$|^what do i have (?:next|coming up)$|^what(?:'s| is) coming up$");
    private static final Pattern WHEN = p("^(?:when|what time|what day|where)(?:'s| is| are| do i (?:have|see|meet|go to)| am i (?:seeing|meeting|supposed to (?:be at|meet|see))| does)? (?:(my|the|our|that) )?(.+?)(?: (?:start|end|happening|scheduled|at|on|again))?$");

    private static final Pattern ADD_CAL = p("^(?:add|put|stick|throw|place|pencil|enter|write|mark|schedule|create|make|book|save)\\b.*\\b(?:to|on|in|into) (?:my |the |our )?" + CAL + "\\b");
    private static final Pattern ADD = p("^(?:schedule|pencil in|(?:create|add|make|new|set up|book|plan) (?:me )?(?:a |an |the )?(?:new )?(?:all day )?(?:calendar )?(?:.*)?(?:event|appointment|meeting|entry|reservation|interview|session|lesson|class|"
            + "lunch|dinner|breakfast|brunch|coffee|drinks|haircut|call|party|date|check ?up)|new (?:event|appointment|meeting))\\b");
    private static final Pattern HAVE = p("^(?:i have|i've got|i got|we have|we've got|there's|there is) (?:a |an |my |our )(?=.)");
    private static final Pattern MOVE = p("^(?:move|reschedule|push|change|shift|bump|postpone|delay|switch|slide) (?:back |up )?(.+)$");
    private static final Pattern SHIFT = p("^(.*?) ?\\b(?:(back|later|forward|up|earlier|out|ahead)\\b(?: by)? ?(.*(?:minute|min|hour|hr|day|week)s?\\b.*)|(?:by )?((?:half )?(?:an?|\\d+|one|two|three|four|five|ten|fifteen|twenty|thirty|forty[ -]five|half) (?:minute|min|hour|hr|day|week|an hour)s?(?: and a half)?) ?(back|later|forward|up|earlier|out|ahead)?)$");
    private static final Pattern REMOVE = p("^(?:cancel|delete|remove|clear|take|drop|get rid of|scrap|erase) (?:my |the |our )?(.+)$");
    private static final Pattern FROM_CAL = p(" (?:from|off|off of|out of|on|in|to|into) (?:my |the |our )?(?:google |samsung )?" + CAL + "\\b");

    /** What the words ask of the calendar, or null when they are about something else. heard keeps its capitals. */
    static Move parse(String heard, LocalDateTime now) {
        String[] both = same(heard);
        String said = both[0], s = both[1];
        LocalDate today = now.toLocalDate();
        if (s.isEmpty() || has(OPENING, s)) return null;
        if (has(OTHER, s)) return new Move("calendar").arg("action", "choose");
        Move m;
        if ((m = remove(s, today)) != null) return m;
        if ((m = move(s, now)) != null) return m;
        if ((m = add(said, s, now)) != null) return m;
        return look(s, today);
    }

    private static final Pattern FRONT = p("^(?:(?:hey|hi|okay|ok|um|uh|so|and|also|please|nyx|nix|can you|could you|would you|will you|go ahead and|just|i (?:need|want|have) (?:you )?to|i'd like (?:you )?to|i wanna|i gotta|let's|help me|"
            + "remember that|remember|don't forget|note that)[, ]+)+");
    private static final Pattern BACK = p("(?:[, ]+(?:please|thanks|thank you|for me|nyx))+$");

    /** The words tidied twice, with capitals and without, letter for letter the same length. */
    static String[] same(String heard) {
        return same(heard, false);
    }

    /** The stop at the end, but not the one in "5 p.m." */
    static final String END = "(?<!\\b[aApP]\\.[mM])[.!?]+$";

    /** whole: a message keeps your words as they were said, "thanks" and "quarter to seven" too. */
    static String[] same(String heard, boolean whole) {
        String c = heard.strip().replace('’', '\'').replace('‘', '\'').replaceAll("[\"“”]", "").replaceAll("\\s+", " ").replaceAll(END, "").strip();
        if (!whole) {
            c = c.replaceAll("(?i)\\b([ap])\\.\\s?m\\b\\.?", "$1m").replaceAll("(?i)\\bo ?clock\\b", "o'clock").replaceAll("(?i)(\\d)(?: o'clock)? in the morning\\b", "$1 am")
                    .replaceAll("(?i)(\\d)(?: o'clock)? (?:in the (?:afternoon|evening)|at night)\\b", "$1 pm");
        }
        String s = c.toLowerCase(Locale.US);
        if (s.length() != c.length()) c = s;
        String told = whole ? s : PhoneRules.spoken(s);     // "quarter to seven" -> "6:45"
        if (!told.equals(s)) {
            int a = 0, z = 0;
            while (a < s.length() && a < told.length() && s.charAt(a) == told.charAt(a)) a++;
            while (z < s.length() - a && z < told.length() - a && s.charAt(s.length() - 1 - z) == told.charAt(told.length() - 1 - z)) z++;
            c = c.substring(0, a) + told.substring(a, told.length() - z) + c.substring(c.length() - z);
            s = told;
        }
        Matcher m = FRONT.matcher(s);
        if (m.find()) {
            c = c.substring(m.end());
            s = s.substring(m.end());
        }
        m = BACK.matcher(s);
        if (!whole && m.find()) {
            c = c.substring(0, m.start());
            s = s.substring(0, m.start());
        }
        return new String[]{c, s};
    }

    private static Move when(Move m, Days d) {
        return d == null ? m : m.arg("from", d.from.toString()).arg("to", d.to.toString()).arg("part", d.part);
    }

    private static Move look(String s, LocalDate today) {
        Days d = days(s, today);
        Time t = time(s);
        if (has(FREE, s)) {
            Move m = when(new Move("calendar").arg("action", "free"), d == null ? new Days(today, today, null, 0, 0) : d);
            return t == null ? m : m.arg("time", t.at.toString()).arg("until", t.end == null ? null : t.end.toString());
        }
        if (has(NEXT, s)) return new Move("calendar").arg("action", "next");
        Matcher one = p("^(?:do i have|have i got|did i make) an? (.+? (?:appointment|lesson|class|reservation|interview)s?)$").matcher(d == null ? s : cut(s, d.start, d.end).replaceFirst(" (?:on|for|at|in)$", ""));
        if (one.matches()) return when(new Move("calendar").arg("action", "when").arg("what", one.group(1)), d);
        if (has(READ, s) || d != null && has(READ_DAY, s)) {
            // "do I have a meeting with Sam tomorrow" is about one thing; "do I have any meetings" is about the day
            Matcher w = p("\\bmeeting with (.+)$|\\b(?:do i have|have i got) an? (.+? (?:appointment|lesson|class))\\b").matcher(d == null ? s : cut(s, d.start, d.end));
            if (w.find()) return when(new Move("calendar").arg("action", "when").arg("what", w.group(1) != null ? w.group(1).trim() : w.group(2)), d);
            return when(new Move("calendar").arg("action", "read"), d == null ? new Days(today, today, null, 0, 0) : d);
        }
        Matcher m = WHEN.matcher(s);
        if (m.find() && !has(NOT_MINE, s)) {
            String what = m.group(2);
            if (d != null) what = without(s, what, d);
            boolean mine = "my".equals(m.group(1)) || "our".equals(m.group(1)) || s.contains(" i ") || what.matches("(?:dinner|lunch|breakfast|brunch|coffee|practice|rehearsal|therapy)\\b.*");
            if (has(THING, what) && !what.contains("birthday") && (mine || has(p("\\b(?:appointment|meeting|reservation|interview)\\b"), what)))
                return when(new Move("calendar").arg("action", "when").arg("what", what.replaceFirst("^next ", "")), d);
        }
        return null;
    }

    private static String cut(String s, int a, int b) {
        return (s.substring(0, a) + " " + s.substring(b)).replaceAll("\\s+", " ").trim();
    }

    private static String without(String s, String what, Days d) {
        return what.replace(s.substring(d.start, d.end), " ").replaceAll("\\s+", " ").trim().replaceAll(" (?:on|for|at)$", "");
    }

    // ---- adding

    private static final Pattern LONG = p("\\b(?:for|lasting) ((?:about )?(?:an?|half an?|\\d+|one|two|three|four|five|ten|fifteen|twenty|thirty|forty[ -]five|ninety)\\b[ a-z0-9]*?(?:minutes?|mins?|hours?|hrs?)(?: and a half)?)\\b");
    private static final Pattern ALL_DAY = p("\\b(?:as )?(?:an? )?all[ -]day(?: event)?\\b");
    private static final Pattern LEAD = p("^(?:add|put|stick|throw|place|pencil in|pencil|enter|write|mark|schedule|create|make|book|save|set up|new|plan)\\b(?: down| in| me)?(?: that)?\\s*");
    private static final Pattern NAMED = p("\\b(?:called|named|titled|labeled|that says)\\s+");
    private static final Pattern EMPTY = p("^(?:an?|the|my|new|calendar|event|entry|something|appointment|meeting|it|this|that|one|\\s)*$");

    private static Move add(String said, String s, LocalDateTime now) {
        Days d = days(s, now.toLocalDate());
        Time t = time(s);
        boolean told = has(HAVE, s) && d != null && t != null;                      // "I have a dentist appointment Friday at 3"
        if (s.matches("^(?:make|place) (?:a |an )?(?:phone |quick )*call\\b.*")) return null;                // on the phone
        if (!has(ADD_CAL, s) && !(has(ADD, s) && !has(NOT_MINE, s)) && !told) return null;
        boolean[] gone = new boolean[s.length()];
        if (d != null) drop(gone, d.start, d.end);
        if (t != null) drop(gone, t.start, t.stop);
        Matcher m = LONG.matcher(s);
        Integer mins = null;
        if (m.find()) {
            Integer secs = Rules.duration(m.group(1).replaceAll("forty[ -]five", "45").replace("ninety", "90"));
            if (secs != null) {
                mins = secs / 60;
                drop(gone, m.start(), m.end());
            }
        }
        boolean allDay = false;
        if ((m = ALL_DAY.matcher(s)).find()) {
            allDay = true;
            drop(gone, m.start(), m.end());
        }
        if ((m = FROM_CAL.matcher(s)).find()) drop(gone, m.start(), m.end());
        if ((m = (told ? HAVE : LEAD).matcher(s)).find()) drop(gone, m.start(), m.end());
        StringBuilder b = new StringBuilder();
        for (int i = 0; i < gone.length; i++) b.append(gone[i] ? '\u0001' : said.charAt(i));
        String title = title(b.toString());
        Move out = new Move("calendar").arg("action", "add").arg("title", title);
        if (d != null && d.one()) out.arg("from", d.from.toString());
        if (t != null) {
            out.arg("time", t.at.toString());
            if (d == null) out.arg("from", (t.at.isAfter(now.toLocalTime()) ? now.toLocalDate() : now.toLocalDate().plusDays(1)).toString());
            if (t.end != null) mins = (int) ((ChronoUnit.MINUTES.between(t.at, t.end) + 1440) % 1440);
        }
        return out.arg("minutes", mins != null && mins > 0 ? mins : null).arg("all_day", allDay && t == null ? true : null);
    }

    private static void drop(boolean[] gone, int a, int b) {
        for (int i = a; i < b; i++) gone[i] = true;
    }

    /** What is left once the day, the time and the command are taken out; null when that is nothing. */
    private static String title(String left) {
        String x = left;
        Matcher n = Pattern.compile(NAMED.pattern(), Pattern.CASE_INSENSITIVE).matcher(x);
        if (n.find() && !x.substring(n.end()).replace('\u0001', ' ').isBlank()) x = x.substring(n.end());
        // the small words that joined it to what was taken out
        x = x.replaceAll("(?i)[ ,]*\\b(?:on|at|for|from|by|in|to|and|is|starting|beginning|,)?[ ,]*\u0001+", "\u0001").replaceAll("\u0001+(?=[ ,]*\u0001)", "");
        x = x.replace('\u0001', ' ').replaceAll("\\s+", " ").replaceAll("^[ ,]+|[ ,]+$", "");
        x = x.replaceAll("(?i)^(?:(?:a|an|the|my|our|new|for|that|to|is|calendar event|event|entry)\\s+)+(?=\\S)", "").replaceAll("(?i)\\s+(?:on|at|for|from|by|to|in|and|is|scheduled)$", "").trim();
        if (x.isEmpty()) return null;
        boolean plain = EMPTY.matcher(x.toLowerCase(Locale.US)).matches();
        if (plain && !x.toLowerCase(Locale.US).matches(".*\\b(?:appointment|meeting)\\b.*")) return null;
        return x.substring(0, 1).toUpperCase(Locale.US) + x.substring(1);
    }

    // ---- moving and removing

    private static Move remove(String s, LocalDate today) {
        Matcher m = REMOVE.matcher(s);
        if (!m.matches() || has(NOT_MINE, s)) return null;
        String what = m.group(1);
        boolean cal = has(FROM_CAL, " " + what);
        what = FROM_CAL.matcher(what).replaceAll("");
        Days d = days(what, today);
        Time t = time("at " + what);
        if (!cal && !has(THING, what) && !(t != null && what.matches("\\d.*|.*o'clock.*"))) return null;
        return which(new Move("calendar").arg("action", "remove"), what, today);
    }

    /** Which event: its words, and the day or time it was called by ("my 3 o'clock", "Friday's lunch"). */
    private static Move which(Move m, String what, LocalDate today) {
        what = what.trim().replaceFirst("^(?:my|the|our|that) ", "");
        Days d = days(what, today);
        if (d != null) {
            m.arg("on", d.from.toString()).arg("on_to", d.one() ? null : d.to.toString());
            what = cut(what, d.start, d.end);
        }
        Matcher hour = p("^(?:the |my )?(" + HOUR.substring(1, HOUR.length() - 1) + ")(?::(\\d\\d))?(?: ?(am|pm|o'clock))?(?= |$)(?! (?:on|person|day|hour|minute))").matcher(what);
        Time t = null;
        if (hour.find()) {
            LocalTime at = time(hour.group(1), minutes(hour.group(2), null), hour.group(3), what);
            if (at != null) t = new Time(at, null, true, hour.start(), hour.end());
        } else t = time(what);
        if (t != null) {
            m.arg("at", t.at.toString());
            what = cut(what, t.start, t.stop);
        }
        what = what.replaceFirst("^'s\\b", "").replaceAll("^(?:on|at|for|from|in) | (?:on|at|for|from|in|is)$", "").trim();
        return m.arg("what", what.isEmpty() ? null : what);
    }

    private static Move move(String s, LocalDateTime now) {
        LocalDate today = now.toLocalDate();
        Matcher m = MOVE.matcher(s);
        if (!m.matches() || has(NOT_MINE, s)) return null;
        String rest = FROM_CAL.matcher(m.group(1)).replaceAll("");
        boolean back = s.matches("^\\w+ back .*"), up = s.matches("^\\w+ up .*");
        // to a day or time: the last "to" with one after it
        for (int i = rest.length(); (i = rest.lastIndexOf(" to ", i - 1)) > 0; ) {
            String to = rest.substring(i + 4), what = rest.substring(0, i).replaceFirst(" (?:back|up|forward|out)$", "");
            Days d = days(to, today);
            Time t = time("at " + to);
            if (d == null && t == null) continue;
            // "change my flight to London on Friday"
            if (d != null && !d.one() || !to.matches("(?:(?:the |this |next |a )?(?:" + NTH.substring(1, NTH.length() - 1) + "|\\d.*|" + HOUR.substring(1, HOUR.length() - 1)
                    + "|noon|midnight|today|tonight|tomorrow|day after|morning|afternoon|evening|week|christmas|new year|" + MONTHS.substring(1, MONTHS.length() - 1) + "|"
                    + WD.substring(1, WD.length() - 1) + ")\\b.*|quarter .*)")) continue;
            Move out = which(new Move("calendar").arg("action", "move"), what, today);
            if (d != null) out.arg("to_day", d.from.toString());
            if (t != null) out.arg("to_time", t.at.toString()).arg("sure", t.sure || has(MORNING, to) || has(LATE, to) ? true : null);
            return has(THING, what) || out.str("at") != null || out.str("on") != null || s.startsWith("reschedule") ? out : null;
        }
        Matcher x = SHIFT.matcher(rest);
        if (x.matches()) {
            String by = x.group(3) != null ? x.group(3) : x.group(4), way = x.group(2) != null ? x.group(2) : x.group(5);
            Integer mins = far(by);
            if (mins != null && (has(THING, x.group(1)) || x.group(1).matches(".*(?:\\d|o'clock).*"))) {
                boolean earlier = way != null ? way.matches("up|earlier|forward|ahead") : up;
                if (way == null && !back && !up && !s.matches("^(?:push|postpone|delay|bump)\\b.*")) return null;
                return which(new Move("calendar").arg("action", "move"), x.group(1), today).arg("by", earlier ? -mins : mins);
            }
        }
        // "reschedule my dentist appointment": to when?
        if (s.matches("^(?:reschedule|move|postpone) .*") && has(THING, rest)) return which(new Move("calendar").arg("action", "move"), rest, today);
        return null;
    }

    private static Integer far(String by) {
        String t = by.replaceAll("forty[ -]five", "45");
        Matcher m = p("\\b" + N + " (day|week)s?\\b").matcher(t);
        if (m.find()) return number(m.group(1)) * (m.group(2).equals("day") ? 1440 : 10080);
        Integer secs = Rules.duration(t);
        return secs == null ? null : secs / 60;
    }

    // ------------------------------------------------------------------ her own questions

    /** Puts the answer to "what day, and what time?" into the move. False when it had neither. */
    public static boolean fill(Move m, String answer, LocalDateTime now) {
        String s = same(answer)[1];
        Days d = days(s, now.toLocalDate());
        Time t = time("at " + s);
        boolean all = has(ALL_DAY, s), add = "add".equals(m.str("action"));
        if (d != null && d.one()) m.arg(add ? "from" : "to_day", d.from.toString());
        if (t != null) m.arg(add ? "time" : "to_time", t.at.toString()).arg("sure", t.sure ? true : null);
        if (t != null && t.end != null && add) m.arg("minutes", (int) ((ChronoUnit.MINUTES.between(t.at, t.end) + 1440) % 1440));
        if (all && add) m.arg("all_day", true);
        if (add && m.str("from") == null && t != null) m.arg("from", (t.at.isAfter(now.toLocalTime()) ? now.toLocalDate() : now.toLocalDate().plusDays(1)).toString());
        return d != null && d.one() || t != null || all && add;
    }

    /** "Move dinner to 8": with no am or pm said, the 8 nearer to when it is now. */
    public static LocalTime near(LocalTime said, LocalTime old) {
        LocalTime other = said.plusHours(12);
        return Math.abs(ChronoUnit.MINUTES.between(old, other)) < Math.abs(ChronoUnit.MINUTES.between(old, said)) ? other : said;
    }

    // ------------------------------------------------------------------ finding an event by its words

    private static final java.util.Set<String> SMALL = java.util.Set.of("my", "the", "a", "an", "our", "with", "at", "for", "on", "in", "of", "to", "and", "appointment", "appt", "meeting", "event",
            "reservation", "thing", "next", "is", "session");

    private static List<String> words(String s) {
        List<String> out = new ArrayList<>();
        for (String w : s.toLowerCase(Locale.US).replaceAll("'s\\b", "").split("[^\\p{L}\\p{N}]+")) if (!w.isEmpty()) out.add(w);
        return out;
    }

    /** Does this event answer to those words? "dentist appointment" finds "Dentist"; "my meeting" finds only a title that says meeting. */
    public static boolean called(String title, String what) {
        if (what == null) return true;
        List<String> have = words(title == null ? "" : title), want = words(what), big = new ArrayList<>(want);
        big.removeAll(SMALL);
        if (big.isEmpty()) {
            big = new ArrayList<>(want);
            big.removeIf(w -> !w.matches("appointment|appt|meeting|event|reservation|session"));
            if (big.contains("event") || big.isEmpty()) return true;
        }
        for (String w : big) if (have.stream().noneMatch(h -> like(h, w))) return false;
        return true;
    }

    private static boolean like(String a, String b) {
        if (a.equals(b)) return true;
        String x = a.replaceAll("(?:es|s)$", ""), y = b.replaceAll("(?:es|s)$", "");
        return x.length() > 2 && x.equals(y) || Math.min(a.length(), b.length()) >= 4 && (a.startsWith(b) || b.startsWith(a));
    }

    // ------------------------------------------------------------------ saying it

    /** One thing on the calendar. all day: start and end are midnights, the end not included. */
    public record Event(long id, long begin, String title, LocalDateTime start, LocalDateTime end, boolean allDay, String place, boolean repeats, boolean others) {
        public String name() {
            return title == null || title.isBlank() ? "something with no title" : title.strip();
        }
    }

    private static final int MOST = 6;

    static boolean within(Event e, String part) {
        if (part == null || e.allDay) return true;
        LocalTime from = part.equals("morning") ? LocalTime.MIN : part.equals("afternoon") ? LocalTime.NOON : LocalTime.of(17, 0);
        LocalTime to = part.equals("morning") ? LocalTime.NOON : part.equals("afternoon") ? LocalTime.of(17, 0) : LocalTime.MAX;
        return e.start.toLocalTime().isBefore(to) && (e.end.toLocalTime().isAfter(from) || e.end.toLocalDate().isAfter(e.start.toLocalDate()));
    }

    /** "today", "tomorrow", "on Friday", "on Friday, January 8th": the date itself once a weekday alone could be the wrong one. */
    public static String day(LocalDate d, LocalDate today) {
        long n = ChronoUnit.DAYS.between(today, d);
        return n == 0 ? "today" : n == 1 ? "tomorrow" : n > 1 && n < 7 ? "on " + d.getDayOfWeek().getDisplayName(java.time.format.TextStyle.FULL, Locale.US) : "on " + Say.date(d);
    }

    private static String span(LocalDate from, LocalDate to, String part, LocalDate today) {
        if (from.equals(to)) {
            String d = day(from, today);
            if (part == null) return d;
            return d.equals("today") ? part.equals("evening") ? "tonight" : "this " + part : d + " " + part;
        }
        LocalDate monday = today.minusDays(today.getDayOfWeek().getValue() - 1);
        if (to.equals(monday.plusDays(6))) return from.isBefore(monday.plusDays(5)) ? "this week" : "this weekend";
        if (to.equals(monday.plusDays(13))) return from.isBefore(monday.plusDays(12)) ? "next week" : "next weekend";
        if (to.equals(YearMonth.from(to).atEndOfMonth()))
            return YearMonth.from(to).equals(YearMonth.from(today)) ? "this month" : "in " + to.getMonth().getDisplayName(java.time.format.TextStyle.FULL, Locale.US);
        return "from " + Say.date(from) + " to " + Say.date(to);
    }

    /** What's on, in the order of the day. */
    public static String agenda(List<Event> all, LocalDate from, LocalDate to, String part, LocalDateTime now) {
        LocalDate today = now.toLocalDate();
        List<Event> on = new ArrayList<>();
        for (Event e : all) if (within(e, part)) on.add(e);
        String when = span(from, to, part, today);
        boolean left = from.equals(today) && to.equals(today);
        if (left) on.removeIf(e -> !e.allDay && !e.end.isAfter(now));
        if (on.isEmpty()) return left && !all.isEmpty() && part == null ? "Nothing else today. You're all mine." : "You have nothing " + when + ".";
        StringBuilder b = new StringBuilder("You have " + (on.size() == 1 ? "one thing " : on.size() + " things ") + (left && part == null && on.size() < all.size() ? "left today" : when) + ". ");
        LocalDate said = from.equals(to) ? from : null;
        for (Event e : on.subList(0, Math.min(MOST, on.size()))) {
            LocalDate d = e.start.toLocalDate().isBefore(from) ? from : e.start.toLocalDate();
            if (!d.equals(said)) {
                String x = day(d, today).replaceFirst("^on ", "");
                b.append(Character.toUpperCase(x.charAt(0))).append(x.substring(1)).append(": ");
                said = d;
            }
            b.append(e.name()).append(e.allDay ? ", all day" : e.start.toLocalDate().isBefore(d) ? ", until " + Say.clock(e.end.toLocalTime()) : " at " + Say.clock(e.start.toLocalTime())).append(". ");
        }
        if (on.size() > MOST) b.append("And ").append(on.size() - MOST).append(" more.");
        return b.toString().trim();
    }

    /** One event with its day, time and place. */
    public static String about(Event e, LocalDateTime now) {
        String d = day(e.start.toLocalDate(), now.toLocalDate());
        String place = e.place == null || e.place.isBlank() || e.place.startsWith("http") ? "" : ", at " + e.place.strip().split("\\n")[0];
        if (!e.allDay && !e.start.isAfter(now) && e.end.isAfter(now)) return e.name() + " is on now, until " + Say.clock(e.end.toLocalTime()) + place + ".";
        return e.name() + " is " + d + (e.allDay ? ", all day" : " at " + Say.clock(e.start.toLocalTime())) + place + ".";
    }

    /** Free at a time, or in a part of a day, or all of some days. All-day events are mentioned but don't make you busy. */
    public static String free(List<Event> all, LocalDate from, LocalDate to, String part, LocalTime at, LocalTime until, LocalDateTime now) {
        LocalDate today = now.toLocalDate();
        String when = span(from, to, part, today);
        List<Event> busy = new ArrayList<>(), day = new ArrayList<>();
        for (Event e : all) {
            if (e.allDay) day.add(e);
            else if (at != null) {
                LocalDateTime a = from.atTime(at), z = until == null ? a.plusHours(1) : until.isAfter(at) ? from.atTime(until) : from.plusDays(1).atTime(until);
                if (e.start.isBefore(z) && e.end.isAfter(a)) busy.add(e);
            } else if (within(e, part) && e.end.isAfter(now)) busy.add(e);
        }
        String note = day.isEmpty() ? "" : " " + (day.size() == 1 ? day.get(0).name() + " is down as all day, though." : "There are " + day.size() + " all-day things, though.");
        if (at != null) {
            String t = " at " + Say.clock(at);
            if (busy.isEmpty()) return "You're free " + when + t + "." + note;
            Event e = busy.get(0);
            return "Not then. " + e.name() + " is " + when + " from " + Say.clock(e.start.toLocalTime()) + " to " + Say.clock(e.end.toLocalTime()) + ".";
        }
        if (busy.isEmpty()) return "You're free " + when + "." + note;
        StringBuilder b = new StringBuilder("Not completely. ");
        LocalDate said = from.equals(to) ? from : null;
        for (Event e : busy.subList(0, Math.min(MOST, busy.size()))) {
            LocalDate d = e.start.toLocalDate();
            if (!d.equals(said) && !from.equals(to)) {
                String x = day(d, today).replaceFirst("^on ", "");
                b.append(Character.toUpperCase(x.charAt(0))).append(x.substring(1)).append(": ");
                said = d;
            }
            b.append(e.name()).append(", ").append(Say.clock(e.start.toLocalTime())).append(" to ").append(Say.clock(e.end.toLocalTime())).append(". ");
        }
        if (busy.size() > MOST) b.append("And ").append(busy.size() - MOST).append(" more.");
        return b.toString().trim();
    }

    /** For the card: Friday, January 8th, 3 PM to 4 PM. */
    public static String card(LocalDateTime start, LocalDateTime end, boolean allDay) {
        String d = Say.date(start.toLocalDate()) + (start.getYear() != LocalDate.now().getYear() ? ", " + start.getYear() : "");
        return allDay ? d + "\nAll day" : d + "\n" + Say.clock(start.toLocalTime()) + " to " + Say.clock(end.toLocalTime());
    }
}
