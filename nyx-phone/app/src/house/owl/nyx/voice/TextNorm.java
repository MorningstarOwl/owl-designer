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
 * 1. normalize(): markdown, emoji and odd symbols out; numbers, times, years, money, °, %, units, ordinals,
 *    fractions and common abbreviations into words; quotes, brackets and dashes into the punctuation sherpa splits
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
    private static final Pattern MONEY = Pattern.compile("([$£€])\\s?((?:\\d{1,3}(?:,\\d{3})+|\\d+))(?:\\.(\\d{1,2}))?(\\s?(?:k|K|million|billion)\\b)?");
    private static final Pattern DEGREES = Pattern.compile("(-?(?:\\d{1,3}(?:,\\d{3})+|\\d+)(?:\\.\\d+)?)\\s?°\\s?([FC])?\\b|(-?(?:\\d{1,3}(?:,\\d{3})+|\\d+)(?:\\.\\d+)?)\\s?°");
    private static final Pattern PERCENT = Pattern.compile("(-?(?:\\d{1,3}(?:,\\d{3})+|\\d+)(?:\\.\\d+)?)\\s?%");
    private static final Pattern ORDINAL = Pattern.compile("\\b(\\d+)(st|nd|rd|th)\\b", Pattern.CASE_INSENSITIVE);
    private static final Pattern FRACTION = Pattern.compile("\\b(\\d{1,3})/(\\d{1,3})\\b");
    private static final Pattern YEAR = Pattern.compile("\\b(1[5-9]\\d\\d|20\\d\\d)(s)?\\b");
    private static final Pattern UNIT = Pattern.compile(
            "((?:\\d{1,3}(?:,\\d{3})+|\\d+)(?:\\.\\d+)?)\\s?(km/h|kph|mph|km|kg|lbs|lb|cm|mm|ml|mi|ft|hrs|hr|mins|min|secs|sec|oz)\\b");
    private static final Pattern NUMBER = Pattern.compile("(?<![\\w.])-?(?:\\d{1,3}(?:,\\d{3})+|\\d+)(?:\\.\\d+)?(?![\\w])|\\d+");
    private static final Pattern RANGE = Pattern.compile("(\\d)(?:\\s?–\\s?|-)(?=\\d)");

    private static final String[][] ABBREV = {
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
        s = s.replaceAll("```[\\s\\S]*?```", " ").replaceAll("[*_`#>~|]+", " ");
        for (String[] a : ABBREV) s = s.replaceAll(a[0], a[1]);

        s = RANGE.matcher(s).replaceAll("$1 to ");            // 2–3 pm: before the times eat "3 pm"
        s = replace(s, TIME, m -> {
            int h = Integer.parseInt(m.group(1)), min = Integer.parseInt(m.group(2));
            String w = number(h) + (min == 0 ? (m.group(3) == null ? " o'clock" : "")
                    : min < 10 ? " oh " + number(min) : " " + number(min));
            return m.group(3) == null ? w : w + (m.group(3).equalsIgnoreCase("a") ? " a m" : " p m");
        });
        s = replace(s, HOUR_AMPM, m -> number(Integer.parseInt(m.group(1)))
                + (m.group(2).equalsIgnoreCase("a") ? " a m" : " p m"));
        s = replace(s, MONEY, m -> {
            String unit = m.group(1).equals("$") ? "dollar" : m.group(1).equals("£") ? "pound" : "euro";
            String big = m.group(4) == null ? "" : m.group(4).trim();
            if (big.equalsIgnoreCase("k")) big = "thousand";
            String whole = m.group(2).replace(",", "");
            boolean one = whole.equals("1") && big.isEmpty();
            String w = bigNumber(whole) + (big.isEmpty() ? "" : " " + big) + " " + unit + (one ? "" : "s");
            if (m.group(3) != null && Integer.parseInt(m.group(3)) > 0) {
                int c = Integer.parseInt(m.group(3).length() == 1 ? m.group(3) + "0" : m.group(3));
                w += " " + number(c) + (unit.equals("dollar") ? (c == 1 ? " cent" : " cents") : "");
            }
            return w;
        });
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

    /** Sentences, for synthesis one at a time (the first short, so she starts talking sooner). */
    public static List<String> sentences(String s) {
        List<String> out = new ArrayList<>();
        Matcher m = Pattern.compile("[^.!?]+[.!?]*").matcher(s);
        while (m.find()) {
            String t = m.group().trim();
            if (t.isEmpty()) continue;
            if (t.replaceAll("[.!?,;: ]", "").isEmpty()) {          // stray punctuation: onto the last one
                if (!out.isEmpty()) out.set(out.size() - 1, out.get(out.size() - 1) + t);
                continue;
            }
            // a long first sentence: break at its first comma after 3+ words, so the first audio comes sooner
            if (out.isEmpty()) {
                int c = t.indexOf(", ");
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
