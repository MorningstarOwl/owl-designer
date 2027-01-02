package house.owl.nyx.voice;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.function.Consumer;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Text → what Kokoro can say. sherpa-onnx 2.x has no espeak: a word that isn't in Kokoro's dictionary
 * (lexicon-us-en.txt plus our lexicon-nyx.txt) is silently skipped. So:
 *
 * 1. normalize(): markdown, emoji and odd symbols out; phone numbers and codes digit by digit; numbers, dates,
 *    times, years, money, °, %, units, ordinals, fractions, addresses on the internet and common abbreviations
 *    into words (tests/spoken.tsv has them all); quotes, brackets and dashes into the punctuation sherpa splits
 *    on (space , . ! ? ; :), since anything else glued to a word makes it a miss.
 * 2. guard(): every word checked against the dictionary. A miss becomes a known stem ("snoozled" → "snoozle"),
 *    two known halves ("smartwatch" → "smart watch"), or its letters spelled out, and is reported so the
 *    dictionary can grow (tools/grow-lexicon.py).
 */
public final class TextNorm {
    private TextNorm() {
    }

    // ------------------------------------------------------------------ numbers

    private static final String[] ONES = {"zero", "one", "two", "three", "four", "five", "six", "seven", "eight",
            "nine", "ten", "eleven", "twelve", "thirteen", "fourteen", "fifteen", "sixteen", "seventeen", "eighteen",
            "nineteen"};
    private static final String[] TENS = {"", "", "twenty", "thirty", "forty", "fifty", "sixty", "seventy", "eighty",
            "ninety"};
    private static final String[][] SCALES = {{"trillion", "1000000000000"}, {"billion", "1000000000"},
            {"million", "1000000"}, {"thousand", "1000"}};

    static String number(long n) {
        if (n < 0) return "minus " + number(-n);
        if (n < 20) return ONES[(int) n];
        if (n < 100) return TENS[(int) (n / 10)] + (n % 10 != 0 ? " " + ONES[(int) (n % 10)] : "");
        if (n < 1000) return ONES[(int) (n / 100)] + " hundred" + (n % 100 != 0 ? " " + number(n % 100) : "");
        for (String[] s : SCALES) {
            long v = Long.parseLong(s[1]);
            if (n >= v) return number(n / v) + " " + s[0] + (n % v != 0 ? " " + number(n % v) : "");
        }
        return Long.toString(n);
    }

    /** 1999 → nineteen ninety nine, 2005 → two thousand five, 2026 → twenty twenty six. */
    static String year(int y) {
        if (y >= 2000 && y < 2010) return number(y);
        if (y % 100 == 0) return number(y / 100) + " hundred";
        return number(y / 100) + " " + (y % 100 < 10 ? "oh " + number(y % 100) : number(y % 100));
    }

    static String ordinal(long n) {
        String w = number(n);
        int sp = w.lastIndexOf(' ');
        String head = sp < 0 ? "" : w.substring(0, sp + 1), last = w.substring(sp + 1);
        switch (last) {
            case "one": return head + "first";
            case "two": return head + "second";
            case "three": return head + "third";
            case "five": return head + "fifth";
            case "eight": return head + "eighth";
            case "nine": return head + "ninth";
            case "twelve": return head + "twelfth";
            default:
                if (last.endsWith("y")) return head + last.substring(0, last.length() - 1) + "ieth";
                return head + last + "th";
        }
    }

    /** "3.75" → three point seven five; "1,250" → one thousand two hundred fifty. */
    static String decimal(String s) {
        s = s.replace(",", "");
        int dot = s.indexOf('.');
        String whole = dot < 0 ? s : s.substring(0, dot);
        StringBuilder b = new StringBuilder(whole.isEmpty() ? "zero" : bigNumber(whole));
        if (dot >= 0 && dot < s.length() - 1) {
            b.append(" point");
            for (char c : s.substring(dot + 1).toCharArray()) b.append(' ').append(ONES[c - '0']);
        }
        return b.toString();
    }

    private static String bigNumber(String digits) {
        if (digits.length() > 15) {                       // read long codes digit by digit
            StringBuilder b = new StringBuilder();
            for (char c : digits.toCharArray()) b.append(b.length() > 0 ? " " : "").append(ONES[c - '0']);
            return b.toString();
        }
        return number(Long.parseLong(digits));
    }

    // ------------------------------------------------------------------ normalize

    private static final Pattern URL = Pattern.compile("\\bhttps?://\\S+|\\bwww\\.\\S+");
    private static final Pattern MD_LINK = Pattern.compile("\\[([^\\]]+)\\]\\([^)]*\\)");
    private static final Pattern TIME = Pattern.compile(
            "\\b(\\d{1,2}):(\\d{2})(?:\\s*([aApP])(?:\\.\\s?[mM]\\b\\.?|\\s?[mM]\\b))?(?![\\w:])");
    // the dot of "2 p.m." goes with it; the one after "2 PM" ends the sentence
    private static final Pattern HOUR_AMPM = Pattern.compile("\\b(\\d{1,2})\\s*([aApP])(?:\\.\\s?[mM]\\b\\.?|\\s?[mM]\\b)");
    private static final String NUM = "(?:\\d{1,3}(?:,\\d{3})+|\\d+)(?:\\.\\d+)?",
            SCALE = "(?:\\s?(?:thousand|million|billion|trillion)|[kKMB]|bn)\\b";
    private static final Pattern MONEY = Pattern.compile("([$£€])\\s?(" + NUM + ")(" + SCALE + ")?(?:\\s?/\\s?(month|mo|year|yr|week|wk|day|night|hour|hr|person|gal|lb)\\b)?");
    private static final Pattern MONEY_RANGE = Pattern.compile("([$£€])\\s?(" + NUM + ")(" + SCALE + ")?\\s?[–-]\\s?(?:\\1\\s?)?(" + NUM + ")(" + SCALE + ")?(?![\\w-])");
    private static final Pattern DEGREES = Pattern.compile("(-?(?:\\d{1,3}(?:,\\d{3})+|\\d+)(?:\\.\\d+)?)\\s?°\\s?([FC])?\\b|(-?(?:\\d{1,3}(?:,\\d{3})+|\\d+)(?:\\.\\d+)?)\\s?°");
    private static final Pattern PERCENT = Pattern.compile("(-?(?:\\d{1,3}(?:,\\d{3})+|\\d+)(?:\\.\\d+)?)\\s?%");
    private static final Pattern ORDINAL = Pattern.compile("\\b(\\d+)(st|nd|rd|th)\\b", Pattern.CASE_INSENSITIVE);
    private static final Pattern FRACTION = Pattern.compile("\\b(\\d{1,3})/(\\d{1,3})\\b");
    private static final Pattern YEAR = Pattern.compile("\\b(1[5-9]\\d\\d|20\\d\\d)(s)?\\b");
    private static final Pattern UNIT = Pattern.compile(
            "((?:\\d{1,3}(?:,\\d{3})+|\\d+)(?:\\.\\d+)?)\\s?(km/h|kph|mph|km|kg|lbs|lb|cm|mm|ml|mi|ft|hrs|hr|mins|min|secs|sec|oz)\\b");
    private static final Pattern NUMBER = Pattern.compile("(?<![\\w.])-?(?:\\d{1,3}(?:,\\d{3})+|\\d+)(?:\\.\\d+)?(?![\\w])|\\d+");
    private static final Pattern RANGE = Pattern.compile("(\\d)(?:\\s?–\\s?|-)(?=\\d)");

    // said digit by digit, or as a date, before RANGE makes "435 to 555" of them
    private static final Pattern PHONE = Pattern.compile("(?<![\\w.,$£€-])(?:\\+?(1)[\\s.-]?)?(?:\\(([2-9]\\d\\d)\\)\\s?|([2-9]\\d\\d)[\\s.–-]?)([2-9]\\d\\d)[\\s.–-]?(\\d{4})"
            + "(?:,?\\s?(?:x|ext\\.?|extension)\\s?(\\d{1,6}))?(?![\\w-]|[.,]\\d)");
    private static final Pattern ABROAD = Pattern.compile("(?<![\\w.,-])\\+(\\d{1,3}(?:[ -]\\(?\\d{1,5}\\)?){2,5}|\\d{8,15})(?![\\w-]|[.,]\\d)");
    private static final String CALL = "\\b(?:call|dial|text|phone|number(?: is|'s|:)|reach \\w{1,12} at)\\s";
    /** Seven digits are a phone number after such a word, or with a 0 that no range has; 500-1000 is a range. */
    private static final Pattern LOCAL = Pattern.compile("(?<![\\w.,$£€-])([2-9]\\d\\d)[–-](0\\d{3})(?![\\w-]|[.,]\\d)|(" + CALL + ")([2-9]\\d\\d)[–-](\\d{4})(?![\\w-]|[.,]\\d)", Pattern.CASE_INSENSITIVE);
    private static final Pattern SHORT = Pattern.compile("(\\b(?:call|dial|text|phone)\\s)([2-9]11|988)(?![\\w-]|[.,]\\d)|(\\btext \\w{1,12} to )(\\d{5,6})(?![\\w-]|[.,]\\d)", Pattern.CASE_INSENSITIVE);
    private static final Pattern CODE = Pattern.compile("(?<![\\w.,:/$£€-])()(0\\d{2,})(?![\\w:/%°-]|[.,]\\d)"
            + "|(\\b(?:code|passcode|pin|zip|(?:confirmation|order|account|tracking|case) number)(?: is|:)?\\s#?)(\\d{4,})(?![\\w:/%°-]|[.,]\\d)", Pattern.CASE_INSENSITIVE);
    private static final Pattern CHAIN = Pattern.compile("(?<![\\w.-])(?:\\d+(?:-\\d+){2,}|\\d{5}-\\d{4})(?![\\w-])");
    private static final Pattern DATE_ISO = Pattern.compile("(?<![\\w./-])((?:19|20)\\d\\d)-(0[1-9]|1[0-2])-(0[1-9]|[12]\\d|3[01])(?![\\w-])");
    private static final Pattern DATE = Pattern.compile("(?<![\\w./-])(\\d{1,2})(?:/(\\d{1,2})/((?:19|20)\\d\\d|\\d\\d)|-(\\d{1,2})-((?:19|20)\\d\\d))(?![\\w/-])");
    private static final String WEEKDAY = "(?:mon|tues|wednes|thurs|fri|satur|sun)day";
    /** "3/4" is a date only where a date would be: due 3/4, on 12/29, Friday 1/8; but "on 3/4 of them" and "by 1/2" are amounts. */
    private static final Pattern DATE_SHORT = Pattern.compile("(\\b(?:on|due|due by|due on|until|" + WEEKDAY + ",?)\\s|\\bby\\s(?![1-3]/[2-4]\\b))(1[0-2]|0?[1-9])/(3[01]|[12]\\d|0?[1-9])"
            + "(?![\\w/-]|\\s(?:of|cups?|inch|inches|miles?|tsp|tbsp|teaspoons?|tablespoons?)\\b)", Pattern.CASE_INSENSITIVE);
    private static final String[] MONTHS = {"January", "February", "March", "April", "May", "June", "July", "August", "September",
            "October", "November", "December"};
    private static final Pattern MONTH_DOT = Pattern.compile("\\b(Jan|Feb|Mar|Apr|Jun|Jul|Aug|Sept?|Oct|Nov|Dec)\\.\\s?(?=\\d)");
    // dots and slashes that are said
    private static final Pattern EMAIL = Pattern.compile("(?<![\\w.+-])[\\w+-]+(?:\\.[\\w+-]+)*@[\\w-]+(?:\\.[\\w-]+)+");
    private static final Pattern SITE = Pattern.compile("(?<![\\w@.-])(?:[A-Za-z0-9-]+\\.)+(?:com|org|net|gov|edu|io|app|dev|info|local)\\b(?:/[\\w/-]*\\w)?(?!@)");
    private static final Pattern IP = Pattern.compile("(?<![\\w.])(\\d{1,3}\\.\\d{1,3}\\.\\d{1,3}\\.\\d{1,3})(?::(\\d{2,5}))?(?![\\w:]|\\.\\d)");
    private static final Pattern VERSION = Pattern.compile("(?<![\\w.])\\d{1,4}(?:\\.\\d{1,4}){2,}(?:-\\d{1,4})?(?!\\w|[.-]\\d)");
    private static final Pattern OUT_OF = Pattern.compile("(?<![\\w./])(\\d+\\.\\d+)/(\\d{1,3})(?![\\w/]|\\.\\d)|(?<=\\b(?:rated|rating|score|scored|rating of|score of)\\s)(\\d{1,3})/(5|10|100)(?![\\w/]|\\.\\d)", Pattern.CASE_INSENSITIVE);
    private static final Set<String> TOP = Set.of("4", "5", "10", "20", "100");          // what ratings are out of
    private static final Pattern MIXED = Pattern.compile("(?<![\\w./])(\\d{1,3})\\s(?=([1-9])/([2-9]|1[0-6])(?![\\w/]|\\.\\d))");

    private static final String[][] ABBREV = {
            {"\\bNo\\.\\s?(?=\\d)", "number "}, {"#(?=\\d)", "number "}, {"\\b24/7\\b", "twenty four seven"},
            {"\\bMr\\.", "mister"}, {"\\bMrs\\.", "missus"}, {"\\bMs\\.", "miz"}, {"\\bDr\\.", "doctor"},
            {"\\bSt\\.", "saint"}, {"\\bvs\\.?", "versus"}, {"\\be\\.g\\.", "for example"}, {"\\bi\\.e\\.", "that is"},
            {"\\betc\\.", "and so on"}, {"\\bapprox\\.", "about"}, {"\\bw/", "with "}, {"\\bOK\\b", "okay"},
    };

    private static String unitWord(String u, boolean one) {
        String w;
        switch (u.toLowerCase(Locale.US)) {
            case "km/h": case "kph": return "kilometers an hour";
            case "mph": return "miles an hour";
            case "km": w = "kilometer"; break;
            case "kg": w = "kilogram"; break;
            case "lb": case "lbs": w = "pound"; break;
            case "cm": w = "centimeter"; break;
            case "mm": w = "millimeter"; break;
            case "ml": w = "milliliter"; break;
            case "mi": w = "mile"; break;
            case "ft": return one ? "foot" : "feet";
            case "hr": case "hrs": w = "hour"; break;
            case "min": case "mins": w = "minute"; break;
            case "sec": case "secs": w = "second"; break;
            case "oz": w = "ounce"; break;
            default: return u;
        }
        return one ? w : w + "s";
    }

    /** "0106" → zero one zero six. */
    private static String digits(String s) {
        StringBuilder b = new StringBuilder();
        for (char c : s.toCharArray()) if (c >= '0' && c <= '9') b.append(b.length() > 0 ? " " : "").append(ONES[c - '0']);
        return b.toString();
    }

    /** December twenty ninth, twenty twenty six; no year: null. */
    private static String date(int month, int day, String year) {
        String w = MONTHS[month - 1] + " " + ordinal(day);
        if (year == null) return w;
        int y = Integer.parseInt(year);
        return w + ", " + year(year.length() > 2 ? y : y < 50 ? 2000 + y : 1900 + y);
    }

    private static String scale(String s) {
        switch (s == null ? "" : s.trim()) {
            case "": return "";
            case "k": case "K": return " thousand";
            case "M": return " million";
            case "B": case "bn": return " billion";
            default: return " " + s.trim();
        }
    }

    /** "$", "1.5", " million" → one point five million dollars; "3.50" → three dollars fifty cents. */
    private static String money(String sign, String n, String scale) {
        String unit = sign.equals("$") ? "dollar" : sign.equals("£") ? "pound" : "euro", big = scale(scale);
        n = n.replace(",", "");
        int dot = n.indexOf('.');
        if (!big.isEmpty() || (dot >= 0 && n.length() - dot > 3)) return decimal(n) + big + " " + unit + "s";
        String whole = dot < 0 ? n : n.substring(0, dot);
        int c = dot < 0 ? 0 : Integer.parseInt((n.substring(dot + 1) + "0").substring(0, 2));
        String small = number(c) + (sign.equals("£") ? " pence" : c == 1 ? " cent" : " cents");
        if (c > 0 && whole.matches("0+")) return small;
        return bigNumber(whole) + " " + unit + (whole.equals("1") ? "" : "s") + (c == 0 ? "" : sign.equals("$") ? " " + small : " " + number(c));
    }

    private static String per(String u) {
        if (u == null) return "";
        switch (u) {
            case "mo": return " a month";
            case "yr": return " a year";
            case "wk": return " a week";
            case "hr": case "hour": return " an hour";
            case "gal": return " a gallon";
            case "lb": return " a pound";
            default: return " a " + u;
        }
    }

    /** An address on the internet, its dots and slashes as words. */
    private static String site(String s) {
        return s.replace("@", " at ").replace(".", " dot ").replace("/", " slash ").replace("_", " underscore ").replace("-", " dash ").replace("+", " plus ");
    }

    /** Numbers that are no amounts: phone numbers, codes, dates. */
    private static String exact(String s) {
        s = replace(s, PHONE, m -> (m.group(1) == null ? "" : "one, ") + digits(m.group(2) != null ? m.group(2) : m.group(3)) + ", " + digits(m.group(4)) + ", "
                + digits(m.group(5)) + (m.group(6) == null ? "" : ", extension " + digits(m.group(6))));
        s = replace(s, ABROAD, m -> {
            StringBuilder b = new StringBuilder("plus ");
            for (String p : m.group(1).split("[ -]")) b.append(b.length() > 5 ? ", " : "").append(digits(p));
            return b.toString();
        });
        s = replace(s, LOCAL, m -> m.group(1) != null ? digits(m.group(1)) + ", " + digits(m.group(2)) : m.group(3) + digits(m.group(4)) + ", " + digits(m.group(5)));
        s = replace(s, SHORT, m -> m.group(1) != null ? m.group(1) + digits(m.group(2)) : m.group(3) + digits(m.group(4)));
        s = replace(s, DATE_ISO, m -> date(Integer.parseInt(m.group(2)), Integer.parseInt(m.group(3)), m.group(1)));
        s = replace(s, DATE, m -> {
            int a = Integer.parseInt(m.group(1)), b = Integer.parseInt(m.group(2) != null ? m.group(2) : m.group(4));
            String y = m.group(3) != null ? m.group(3) : m.group(5);
            if (a > 12) { int t = a; a = b; b = t; }              // 29/12/2026: the day first
            return a < 1 || a > 12 || b < 1 || b > 31 ? m.group().replaceAll("[/-]", " ") : date(a, b, y);
        });
        s = replace(s, DATE_SHORT, m -> m.group(1) + date(Integer.parseInt(m.group(2)), Integer.parseInt(m.group(3)), null));
        s = replace(s, CHAIN, m -> {
            String[] p = m.group().split("-");
            boolean small = true;                                // a record of 10-5-2 is three numbers, a code is digits
            for (String x : p) small &= x.length() < 3;
            StringBuilder b = new StringBuilder();
            for (String x : p) b.append(b.length() > 0 ? ", " : "").append(small ? number(Long.parseLong(x)) : digits(x));
            return b.toString();
        });
        return replace(s, CODE, m -> m.group(2) != null ? digits(m.group(2)) : m.group(3) + digits(m.group(4)));
    }

    private interface Rep {
        String apply(Matcher m);
    }

    private static String replace(String s, Pattern p, Rep r) {
        Matcher m = p.matcher(s);
        StringBuilder b = new StringBuilder();
        while (m.find()) m.appendReplacement(b, Matcher.quoteReplacement(" " + r.apply(m) + " "));
        m.appendTail(b);
        return b.toString();
    }

    public static String normalize(String s) {
        if (s == null) return "";
        s = MD_LINK.matcher(s).replaceAll("$1");
        s = URL.matcher(s).replaceAll(" a link ");
        s = s.replaceAll("```[\\s\\S]*?```", " ");
        s = replace(s, EMAIL, m -> site(m.group()));
        s = replace(s, SITE, m -> site(m.group()));
        for (String[] a : ABBREV) s = s.replaceAll(a[0], a[1]);
        s = s.replaceAll("(?<=\\d)[ \u00a0\u202f](?=000\\b(?![ -]\\d{4}))", "");       // 35 000
        s = s.replaceAll("[*_`#>~|]+", " ");
        s = replace(s, MONTH_DOT, m -> {
            for (String w : MONTHS) if (w.startsWith(m.group(1).substring(0, 3))) return w;
            return m.group();
        });
        s = undot(s);

        s = replace(s, MONEY_RANGE, m -> {
            boolean plain = m.group(3) == null && (m.group(2) + m.group(4)).indexOf('.') < 0 || m.group(3) == null && m.group(5) != null;
            return (plain ? decimal(m.group(2)) : money(m.group(1), m.group(2), m.group(3))) + " to " + money(m.group(1), m.group(4), m.group(5));
        });
        s = replace(s, MONEY, m -> money(m.group(1), m.group(2), m.group(3)) + per(m.group(4)));
        s = exact(s);
        s = replace(s, IP, m -> String.join(" dot ", java.util.Arrays.stream(m.group(1).split("\\.")).map(TextNorm::digits).toArray(String[]::new))
                + (m.group(2) == null ? "" : ", port " + digits(m.group(2))));
        s = replace(s, VERSION, m -> String.join(" point ", java.util.Arrays.stream(m.group().split("\\.")).map(x -> x.contains("-") ? bigNumber(x.replaceFirst("-.*", "")) + " dash " + bigNumber(x.replaceFirst(".*-", "")) : bigNumber(x)).toArray(String[]::new)));
        s = replace(s, OUT_OF, m -> decimal(m.group(1) != null ? m.group(1) : m.group(3)) + (m.group(1) == null || TOP.contains(m.group(2)) ? " out of " : " over ") + decimal(m.group(1) != null ? m.group(2) : m.group(4)));
        s = replace(s, MIXED, m -> Integer.parseInt(m.group(2)) < Integer.parseInt(m.group(3)) ? number(Long.parseLong(m.group(1))) + " and " : m.group());

        s = RANGE.matcher(s).replaceAll("$1 to ");            // 2–3 pm: before the times eat "3 pm"
        s = replace(s, TIME, m -> {
            int h = Integer.parseInt(m.group(1)), min = Integer.parseInt(m.group(2));
            String w = number(h) + (min == 0 ? (m.group(3) == null ? " o'clock" : "")
                    : min < 10 ? " oh " + number(min) : " " + number(min));
            return m.group(3) == null ? w : w + (m.group(3).equalsIgnoreCase("a") ? " a m" : " p m");
        });
        s = replace(s, HOUR_AMPM, m -> number(Integer.parseInt(m.group(1)))
                + (m.group(2).equalsIgnoreCase("a") ? " a m" : " p m"));
        s = replace(s, DEGREES, m -> {
            String num = m.group(1) != null ? m.group(1) : m.group(3);
            String scale = m.group(2) == null ? "" : m.group(2).equals("F") ? " fahrenheit" : " celsius";
            boolean neg = num.startsWith("-");
            return (neg ? "minus " : "") + decimal(neg ? num.substring(1) : num)
                    + (num.equals("1") ? " degree" : " degrees") + scale;
        });
        s = replace(s, PERCENT, m -> decimal(m.group(1)) + " percent");
        s = replace(s, UNIT, m -> decimal(m.group(1)) + " " + unitWord(m.group(2), m.group(1).equals("1")));
        s = replace(s, ORDINAL, m -> ordinal(Long.parseLong(m.group(1))));
        s = replace(s, FRACTION, m -> {
            int a = Integer.parseInt(m.group(1)), b = Integer.parseInt(m.group(2));
            if (b == 2) return a == 1 ? "one half" : number(a) + " halves";
            if (b == 4) return number(a) + (a == 1 ? " quarter" : " quarters");
            if (b > 2 && b < 100) return number(a) + " " + ordinal(b) + (a == 1 ? "" : "s");
            return number(a) + " over " + number(b);
        });
        s = replace(s, YEAR, m -> {
            String y = year(Integer.parseInt(m.group(1)));
            if (m.group(2) == null) return y;
            return y.endsWith("y") ? y.substring(0, y.length() - 1) + "ies" : y + "s";      // the 1990s
        });
        s = replace(s, NUMBER, m -> decimal(m.group().replace("-", "")).replaceFirst("^",
                m.group().startsWith("-") ? "minus " : ""));

        s = s.replace("&", " and ").replace("+", " plus ").replace("=", " equals ").replace("@", " at ")
                .replace("/", " ").replace("\\", " ");
        // punctuation sherpa splits on; everything else glued to a word would make it a miss
        s = s.replace('…', '.').replaceAll("\\.{2,}", ".").replaceAll("[—–]", ", ").replaceAll("\\s-+\\s", ", ")
                .replaceAll("[()\\[\\]{}]", ", ").replaceAll("[\"“”«»]", " ").replace('’', '\'').replace('‘', '\'');
        // emoji and other symbols: anything that isn't a letter, digit, apostrophe, hyphen or sentence punctuation
        s = s.replaceAll("[^\\p{L}\\p{N}'\\-\\s,.!?;:]", " ");
        s = s.replaceAll("\\s+([,.!?;:])", "$1").replaceAll("([,.!?;:])(?=[^\\s,.!?;:])", "$1 ")
                .replaceAll("[,;:]\\s*([,.!?;:])", "$1").replaceAll("^[\\s,.;:]+", "").replaceAll("\\s+", " ").trim();
        return s;
    }

    // ------------------------------------------------------------------ where a sentence ends

    private static final Set<String> TITLES = Set.of("mr", "mrs", "ms", "dr", "st", "prof", "mt", "lt", "sgt", "capt", "gen", "rev", "hon", "sen", "rep", "gov", "vs", "e.g", "i.e", "approx"),
            LOWER = Set.of("vs", "e.g", "i.e", "approx"),                 // the others need their capital: "5 ms." is no title
            NUMBERED = Set.of("no", "nos", "fig", "vol", "ch", "pg", "pp", "apt", "ste", "hwy", "jan", "feb", "mar", "apr", "jun", "jul", "aug", "sep", "sept", "oct", "nov", "dec"),
            DAYS = Set.of("monday", "tuesday", "wednesday", "thursday", "friday", "saturday", "sunday", "january", "february", "march", "april", "may", "june", "july", "august",
                    "september", "october", "november", "december"),
            STARTS = Set.of("i", "i'm", "i'll", "i've", "i'd", "he", "he's", "she", "she's", "it", "it's", "we", "we're", "we'll", "you", "you're", "you'll", "they", "they're", "the", "this", "that",
                    "that's", "these", "those", "there", "there's", "here", "here's", "a", "an", "and", "but", "so", "or", "if", "in", "on", "at", "for", "to", "my", "your", "his", "her", "our", "their",
                    "what", "what's", "when", "where", "who", "why", "how", "do", "don't", "did", "is", "are", "was", "can", "would", "should", "let", "let's", "please", "then", "no", "yes", "not",
                    "maybe", "just", "now", "also", "ask", "take", "call", "after", "before", "want");

    /**
     * Whether the dot at `dot`, with white space after it, ends a sentence: 1 yes, 0 no ("Dr. Smith", "2 p.m. tomorrow", "No. 5"),
     * -1 not to be said yet, the next word isn't all there. `all`: nothing comes after `s`.
     */
    static int ends(CharSequence s, int dot, boolean all) {
        int a = dot;
        while (a > 0 && !Character.isWhitespace(s.charAt(a - 1))) a--;
        String w = s.subSequence(a, dot).toString().replaceAll("^[^\\p{L}\\p{N}]+", ""), low = w.toLowerCase(Locale.US);
        boolean dotted = low.matches("\\p{L}(?:\\.\\p{L})+"), letter = w.length() == 1 && Character.isUpperCase(w.charAt(0)) && !w.equals("I");
        boolean title = TITLES.contains(low) && (Character.isUpperCase(w.charAt(0)) || LOWER.contains(low)), numbered = NUMBERED.contains(low) && !w.equals("no");      // "He said no. 5 people left."
        if (!dotted && !letter && !title && !numbered) return 1;
        int b = dot + 1;
        while (b < s.length() && Character.isWhitespace(s.charAt(b))) {
            if (s.charAt(b) == '\n') return 1;
            b++;
        }
        if (b >= s.length()) return all ? 1 : -1;
        char c = s.charAt(b);
        if (numbered) return Character.isDigit(c) ? 0 : 1;
        if (Character.isLowerCase(c)) return 0;
        int e = b;
        while (e < s.length() && (Character.isLetter(s.charAt(e)) || s.charAt(e) == '\'' || s.charAt(e) == '’')) e++;
        if (e >= s.length() && !all) return -1;
        String next = s.subSequence(b, e).toString().toLowerCase(Locale.US).replace('’', '\'');
        // the word before: "Main St." and "Oak Dr." are streets, "John F." has a name coming
        int q = a;
        while (q > 0 && Character.isWhitespace(s.charAt(q - 1))) q--;
        int p = q;
        while (p > 0 && !Character.isWhitespace(s.charAt(p - 1))) p--;
        boolean name = q > p && Character.isUpperCase(s.charAt(p)) && p > 0;
        if (low.equals("st") || low.equals("dr")) return name && STARTS.contains(next) ? 1 : 0;
        if (title) return 0;
        if (low.equals("a.m") || low.equals("p.m")) return DAYS.contains(next) || Character.isDigit(c) ? 0 : 1;
        if (letter && a > 0 && !(q > p && Character.isUpperCase(s.charAt(p)))) return 1;       // vitamin C. Take one
        return STARTS.contains(next) ? 1 : 0;
    }

    private static final Pattern INITIALS = Pattern.compile("\\b(?:[A-Z]\\.){2,}");

    /** Without the dots that end no sentence, so that nothing after this takes a breath there; "U.S." becomes "U S". */
    private static String undot(String s) {
        StringBuilder b = new StringBuilder(s);
        for (int i = s.length() - 2; i > 0; i--)                 // from the end: what is before stays where it was
            if (s.charAt(i) == '.' && Character.isWhitespace(s.charAt(i + 1)) && s.charAt(i - 1) != '.' && ends(s, i, true) == 0
                    && !HALF_DAY.matcher(s.substring(Math.max(0, i - 4), i)).find()) b.setCharAt(i, ' ');
        s = b.toString();
        Matcher m = INITIALS.matcher(s);
        b.setLength(0);
        int at = 0;
        while (m.find()) {
            boolean stop = m.end() == s.length() || Character.isWhitespace(s.charAt(m.end()));     // a dot still there ends the sentence
            b.append(s, at, m.start()).append(m.group().replace('.', ' ').trim()).append(stop ? "." : Character.isLetterOrDigit(s.charAt(m.end())) ? " " : "");
            at = m.end();
        }
        s = b.append(s.substring(at)).toString();
        return LAST_INITIAL.matcher(s).replaceAll(r -> r.group().replace('.', ' '));
    }

    private static final Pattern HALF_DAY = Pattern.compile("(?<![\\p{L}])[aApP]\\.[mM]$");       // 2 p.m.: TIME and HOUR_AMPM take its dots
    private static final Pattern LAST_INITIAL = Pattern.compile("\\b(?:[A-Z]\\.)+[A-Z](?=\\s)");    // "U.S" when its last dot is gone

    // ------------------------------------------------------------------ guard

    private static final Pattern TOKEN = Pattern.compile("[^\\s,.!?;:]+");

    /**
     * Every word Kokoro will see must be in `words`; misses are rewritten (see the class comment) and passed to
     * `missed`. Returns the text to synthesize.
     */
    public static String guard(String s, Set<String> words, Consumer<String> missed) {
        Matcher m = TOKEN.matcher(s);
        StringBuilder b = new StringBuilder();
        while (m.find()) {
            String w = m.group();
            String fix = fixWord(w, words);
            if (!fix.equals(w)) missed.accept(w.toLowerCase(Locale.US));
            m.appendReplacement(b, Matcher.quoteReplacement(fix));
        }
        m.appendTail(b);
        return b.toString().replaceAll("\\s+", " ").trim();
    }

    /** Another way to say a word nothing else fits, before it is spelled out; null: none (the bedroom phone). */
    public static volatile java.util.function.BiFunction<String, Set<String>, String> unknown;

    static String fixWord(String w, Set<String> words) {
        String t = w.replaceAll("^['\\-]+|['\\-]+$", "");
        if (t.isEmpty()) return "";
        String lower = t.toLowerCase(Locale.US);
        if (words.contains(lower)) return t;
        if (t.indexOf('-') > 0) {                              // sherpa splits hyphenated misses itself
            List<String> parts = new ArrayList<>();
            for (String p : t.split("-+")) if (!p.isEmpty()) parts.add(fixWord(p, words));
            return String.join(" ", parts);
        }
        // a known stem: possessive, plural, -ed, -ing, -ly, -er, -est (misaki's rules make most of these, so a
        // miss here is a rare word: say the stem rather than nothing)
        String[][] suffixes = {{"'s", ""}, {"s'", ""}, {"'d", ""}, {"'ll", ""}, {"'re", ""}, {"'ve", ""}, {"ies", "y"},
                {"es", ""}, {"s", ""}, {"ied", "y"}, {"ed", ""}, {"ed", "e"}, {"d", ""}, {"ing", ""}, {"ing", "e"},
                {"ly", ""}, {"ily", "y"}, {"er", ""}, {"est", ""}, {"ness", ""}};
        for (String[] sf : suffixes) {
            if (lower.length() > sf[0].length() + 2 && lower.endsWith(sf[0])) {
                String stem = lower.substring(0, lower.length() - sf[0].length()) + sf[1];
                if (words.contains(stem)) return stem;
            }
        }
        String core = lower.replace("'", "");
        if (words.contains(core)) return core;
        // two known words run together
        for (int i = 3; i <= core.length() - 3; i++) {
            if (words.contains(core.substring(0, i)) && words.contains(core.substring(i)))
                return core.substring(0, i) + " " + core.substring(i);
        }
        String named = unknown == null ? null : unknown.apply(t, words);
        if (named != null) return named;
        // spell it out (letters are all in the dictionary)
        StringBuilder b = new StringBuilder();
        for (char c : core.toCharArray()) {
            String l = String.valueOf(c);
            if (Character.isDigit(c)) l = ONES[c - '0'];
            else if (!words.contains(l)) continue;
            b.append(b.length() > 0 ? " " : "").append(l);
        }
        return b.toString();
    }

    private static final String DIGIT_WORD = "(?:zero|one|two|three|four|five|six|seven|eight|nine)";
    private static final Pattern NUMBER_LEFT = Pattern.compile("(?:\\d|\\b" + DIGIT_WORD + "|\\b(?:\\w+th|first|second|third))$"),
            NUMBER_RIGHT = Pattern.compile("^, (?:\\d|" + DIGIT_WORD + " " + DIGIT_WORD + "\\b|(?:nineteen|twenty|two thousand)\\b|extension\\b)");

    /** A comma between two parts of a phone number, a code or a date, in digits or in words. */
    private static boolean inNumber(String t, int comma) {
        return NUMBER_LEFT.matcher(t.substring(0, comma)).find() && NUMBER_RIGHT.matcher(t.substring(comma)).find();
    }

    /** Sentences, for synthesis one at a time (the first short, so she starts talking sooner). */
    public static List<String> sentences(String s) {
        List<String> out = new ArrayList<>();
        for (int from = 0, to; from < s.length(); from = to) {
            for (to = from; to < s.length(); ) {
                char c = s.charAt(to++);
                if (c != '.' && c != '!' && c != '?') continue;
                int dot = to - 1;
                while (to < s.length() && ".!?".indexOf(s.charAt(to)) >= 0) to++;
                if (to == s.length() || Character.isWhitespace(s.charAt(to)) && (to - dot > 1 || c != '.' || ends(s, dot, true) == 1)) break;
            }
            String t = s.substring(from, to).trim();
            if (t.isEmpty()) continue;
            if (t.replaceAll("[.!?,;: ]", "").isEmpty()) {          // stray punctuation: onto the last one
                if (!out.isEmpty()) out.set(out.size() - 1, out.get(out.size() - 1) + t);
                continue;
            }
            // a long first sentence: break at its first comma after 3+ words, so the first audio comes sooner
            if (out.isEmpty()) {
                int c = t.indexOf(", ");
                while (c > 0 && inNumber(t, c)) c = t.indexOf(", ", c + 1);
                if (c > 0 && t.substring(0, c).split(" ").length >= 3 && t.split(" ").length > 10) {
                    out.add(t.substring(0, c + 1));
                    t = t.substring(c + 2);
                }
            }
            // very short sentences ride along with the next ("Mm. Okay." stays one chunk) except the first
            if (out.size() > 1 && out.get(out.size() - 1).split(" ").length < 3) {
                out.set(out.size() - 1, out.get(out.size() - 1) + " " + t);
            } else {
                out.add(t);
            }
        }
        return out;
    }
}
