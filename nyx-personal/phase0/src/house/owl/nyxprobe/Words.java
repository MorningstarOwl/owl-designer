package house.owl.nyxprobe;

import java.util.Locale;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** What was asked, from plain words. A handful of phrasings for the test app; Phase 1 brings nyx-phone's real rules. */
final class Words {
    enum Kind { TIMER, ALARM, READ, TEXT, FIND, NAVIGATE, NONE }

    /** seconds for TIMER; hour and minute for ALARM; what for FIND and NAVIGATE; what (who) and body for TEXT. */
    record Ask(Kind kind, int seconds, int hour, int minute, String what, String body) {
        static Ask of(Kind k, String what) {
            return new Ask(k, 0, 0, 0, what, null);
        }
    }

    private static final Ask NONE = Ask.of(Kind.NONE, null);
    private static final String[] ONES = {"zero", "one", "two", "three", "four", "five", "six", "seven", "eight", "nine",
            "ten", "eleven", "twelve", "thirteen", "fourteen", "fifteen", "sixteen", "seventeen", "eighteen", "nineteen"};
    private static final String[] TENS = {"twenty", "thirty", "forty", "fifty", "sixty", "seventy", "eighty", "ninety"};
    private static final Pattern SPAN = Pattern.compile("(\\d+)( and a half)? ?(hour|minute|second)s?( and a half)?");
    private static final Pattern CLOCK = Pattern.compile("\\b(?:at|for|to) (\\d{1,2})(?:[: ](\\d{2}))?(?: o'?clock)? ?(am|pm)?\\b");
    private static final Pattern READ = Pattern.compile("\\b(read|what'?s|what is|what was|show|play)\\b.*\\b(text|texts|message|messages)\\b");
    private static final Pattern GO = Pattern.compile("\\b(?:navigate|directions|take me|drive|get me) to (.+)");
    private static final Pattern FIND = Pattern.compile(
            "\\b(?:find|search for|look for|show me|where'?s|where is|where are)(?: me)?(?: the)?(?: nearest| closest)? (.+)");

    /** "Text Sam", "send a message to Sam saying I'm late". The words keep the case they were heard in. */
    private static final Pattern TEXT = Pattern.compile("^(?:(?:hey |ok |okay )?nyx,? )?(?:please |can you |could you |will you )*"
            + "(?:(?:send|write) (?:an? )?(?:new )?(?:text message|text|message|sms) to|(?:send|write)(?= \\S.* an? (?:text|message))"
            + "|text|message) (.+?)(?: an? (?:text message|text|message))?(?:,? (?:saying|that says|to say|and say|and tell (?:him|her|them)|that) (.+))?$",
            Pattern.CASE_INSENSITIVE);

    private Words() {
    }

    static Ask parse(String heard) {
        String s = digits(heard.toLowerCase(Locale.US).replaceAll("([ap])\\.? ?m\\b\\.?", "$1m").replaceAll("[.,!?]", " ")
                .replace('-', ' ').replaceAll("\\s+", " ").trim());
        Matcher t = TEXT.matcher(heard.strip().replaceAll("[.!?]+$", ""));
        if (t.matches()) return new Ask(Kind.TEXT, 0, 0, 0, t.group(1).strip().replaceAll(",$", ""), t.group(2));
        if (s.matches(".*\\btimer\\b.*")) {
            int sec = span(s);
            return sec > 0 && sec <= 86_400 ? new Ask(Kind.TIMER, sec, 0, 0, null, null) : NONE;
        }
        if (s.matches(".*\\b(alarm|wake me)\\b.*")) return alarm(s);
        if (READ.matcher(s).find()) return Ask.of(Kind.READ, null);
        Matcher m = GO.matcher(s);
        if (m.find()) return Ask.of(Kind.NAVIGATE, m.group(1).trim());
        m = FIND.matcher(s);
        if (m.find()) {
            String what = m.group(1).replaceAll("\\b(near me|nearby|around here|close by|near here)\\b", "").replaceAll("^(a|an|some) ", "").trim();
            if (!what.isEmpty()) return Ask.of(Kind.FIND, what);
        }
        return NONE;
    }

    private static int span(String s) {
        s = s.replaceAll("\\bhalf an hour\\b", "30 minutes").replaceAll("\\b(a|an) (hour|minute|second)\\b", "1 $2");
        int total = 0;
        Matcher m = SPAN.matcher(s);
        while (m.find()) {
            int unit = m.group(3).equals("hour") ? 3600 : m.group(3).equals("minute") ? 60 : 1;
            total += Integer.parseInt(m.group(1)) * unit + (m.group(2) != null || m.group(4) != null ? unit / 2 : 0);
        }
        return total;
    }

    /** Needs am, pm or a 24-hour time: a guess could make you late. */
    private static Ask alarm(String s) {
        Matcher m = CLOCK.matcher(s);
        if (!m.find()) return NONE;
        int h = Integer.parseInt(m.group(1)), min = m.group(2) == null ? 0 : Integer.parseInt(m.group(2));
        String half = m.group(3);
        if (half == null && s.contains("morning")) half = "am";
        if (half == null && s.matches(".*\\b(evening|tonight|afternoon)\\b.*")) half = "pm";
        if (min > 59 || h > 23 || half != null && (h < 1 || h > 12) || half == null && h >= 1 && h <= 12) return NONE;
        if (half != null) h = h % 12 + (half.equals("pm") ? 12 : 0);
        return new Ask(Kind.ALARM, 0, h, min, null, null);
    }

    /** "twenty five" to "25": the recognizer writes small numbers either way. */
    private static String digits(String s) {
        StringBuilder b = new StringBuilder();
        int tens = -1;
        for (String w : s.split(" ")) {
            int one = at(ONES, w), ten = at(TENS, w);
            if (tens >= 0 && one > 0 && one < 10) {
                b.append(tens + one).append(' ');
                tens = -1;
                continue;
            }
            if (tens >= 0) b.append(tens).append(' ');
            tens = ten >= 0 ? (ten + 2) * 10 : -1;
            if (ten < 0) b.append(one >= 0 ? Integer.toString(one) : w).append(' ');
        }
        if (tens >= 0) b.append(tens);
        return b.toString().trim();
    }

    private static int at(String[] a, String w) {
        for (int i = 0; i < a.length; i++) if (a[i].equals(w)) return i;
        return -1;
    }

    static String spoken(int seconds) {
        int h = seconds / 3600, m = seconds / 60 % 60, s = seconds % 60;
        StringBuilder b = new StringBuilder();
        part(b, h, "hour");
        part(b, m, "minute");
        part(b, s, "second");
        return b.toString();
    }

    private static void part(StringBuilder b, int n, String unit) {
        if (n > 0) b.append(b.length() > 0 ? " " : "").append(n).append(' ').append(unit).append(n == 1 ? "" : "s");
    }
}
