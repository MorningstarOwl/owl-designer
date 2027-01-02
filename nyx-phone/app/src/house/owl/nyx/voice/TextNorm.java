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
            "\\b(\\d{1,2}):(\\d{2})(?:\\s*([aApP])(?:\\.\\s?[mM]\\b\\.?|\\s?[mM]\\b))?(?![\\w:])(?=(\\s(?:left|remaining|long|minutes|into|in)\\b)?)");
    // the dot of "2 p.m." goes with it; the one after "2 PM" ends the sentence
    private static final Pattern HOUR_AMPM = Pattern.compile("\\b(\\d{1,2})\\s*([aApP])(?:\\.\\s?[mM]\\b\\.?|\\s?[mM]\\b)");
    private static final String NUM = "(?:\\d{1,3}(?:,\\d{3})+|\\d+)(?:\\.\\d+)?",
            SCALE = "(?:\\s?(?:thousand|million|billion|trillion)|[kKMB]|bn)\\b";
    private static final Pattern MONEY = Pattern.compile("([$£€])\\s?(" + NUM + ")(" + SCALE + ")?(?:\\s?/\\s?(month|mo|year|yr|week|wk|day|night|hour|hr|person|gal|lb|kWh|GB|sq\\s?ft)\\b)?");
    private static final Pattern MONEY_RANGE = Pattern.compile("([$£€])\\s?(" + NUM + ")(" + SCALE + ")?\\s?[–-]\\s?(?:\\1\\s?)?(" + NUM + ")(" + SCALE + ")?(?![\\w-])(?:\\s?/\\s?(month|mo|year|yr|week|wk|day|night|hour|hr|person|gal|lb|kWh|GB|sq\\s?ft)\\b)?");
    private static final Pattern DEGREES = Pattern.compile("(-?(?:\\d{1,3}(?:,\\d{3})+|\\d+)(?:\\.\\d+)?)\\s?°\\s?([FC])?\\b|(-?(?:\\d{1,3}(?:,\\d{3})+|\\d+)(?:\\.\\d+)?)\\s?°");
    private static final Pattern PERCENT = Pattern.compile("(-?(?:\\d{1,3}(?:,\\d{3})+|\\d+)(?:\\.\\d+)?)\\s?%");
    private static final Pattern ORDINAL = Pattern.compile("\\b(\\d+)(st|nd|rd|th)\\b", Pattern.CASE_INSENSITIVE);
    private static final Pattern FRACTION = Pattern.compile("\\b(\\d{1,3})/(\\d{1,3})\\b");
    private static final Pattern YEAR = Pattern.compile("\\b(1[5-9]\\d\\d|20\\d\\d)(s)?\\b");
    /** The number, its unit, "/s", and what shows that it describes the next word: "a 2 TB disk". "in" needs more than the word: "5 in the morning". */
    private static final String UNITS = "(km/h|kph|mph|km|kg|lbs|lb|cm|mm|m[lL]|mi|ft|hrs|hr|mins|min|secs|sec|oz"
            + "|[kK]B|MB|GB|TB|PB|[Kk]bps|Mbps|Gbps|[kMG]?Hz|[kM]?W|[kM]?Wh|mAh|mA|[mk]?V|mg|mcg|[µμ]g|g|tsp|tbsp|L|ms|(?:sq|cu)\\.?\\s?(?:ft|mi|in|yd|km|cm|m)|yds?|gal|qt|psi|rpm|RPM|fps|FPS|dB|m(?=/s)"
            + "|(?<=\\d)(?<![2-9]0)s(?!\\w)|(?<=\\d)s(?=\\s(?:timer|countdown|delay|later|ago)\\b)|m(?=\\s+(?:tall|wide|long|deep|high|away|above|below)\\b)|in\u0001|in(?=\\.(?:\\s*$|\\s+[A-Z])|\\s+(?:wide|tall|long|deep|high|thick|x|by)\\b))";
    private static final Pattern UNIT = Pattern.compile("(\\b[Aa]n?\\s+)?((?<![\\w.-])-)?((?<![\\p{L}\\d.])(?:\\d{1,3}(?:,\\d{3})+|\\d+)(?:\\.\\d+)?)\\s{0,2}" + UNITS
            + "(?:/(s|sec|min|h|hr|day|kg|L|dL|mL|GB|kWh))?(?![\\p{L}\\p{N}])(?=(\\s+\\p{L})?)");
    /** 1/2 mi, 1 and 3/4 tsp; but 440/660 Hz are two. */
    private static final Pattern PART_UNIT = Pattern.compile("(\\sand\\s+)?(?<![\\w./])(\\d{1,4})/(\\d{1,4})\\s{0,2}(?=" + UNITS + "(?![\\p{L}\\p{N}]))" + UNITS);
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
    private static final Pattern MONTH_DOT = Pattern.compile("\\b(Jan|Feb|Mar|Apr|Jun|Jul|Aug|Sept?|Oct|Nov|Dec)\\.?\\s?(?=\\d)");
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
            {"\\bMr\\.", "mister"}, {"\\bMrs\\.", "missus"}, {"\\bMs\\.", "miz"},
            {"\\bvs\\.?", "versus"}, {"\\be\\.g\\.", "for example"}, {"\\bi\\.e\\.", "that is"},
            {"\\betc\\.", "and so on"}, {"\\bapprox\\.", "about"}, {"(?<=\\dx)/(?=day|week|month|year)", " a "}, {"\\bw/o\\b", "without"}, {"\\bw/", "with "}, {"\\bOK\\b", "okay"},
    };

    // ------------------------------------------------------------------ places

    private static final String[][] STREETS = {{"St", "street"}, {"Ave", "avenue"}, {"Blvd", "boulevard"}, {"Rd", "road"}, {"Dr", "drive"}, {"Ln", "lane"}, {"Ct", "court"},
            {"Pl", "place"}, {"Pkwy", "parkway"}, {"Cir", "circle"}};
    private static final String NAME = "(?:[A-Z][\\p{L}'’]+|\\d{1,3}(?:st|nd|rd|th))\\s+", DIR = "(N|S|E|W|NE|NW|SE|SW)",
            STREET = "(St|Ave|Blvd|Rd|Dr|Ln|Ct|Pl|Pkwy|Cir)\\b(?:\\.(?=\\s?[,;:)]))?",
            STREET_ANY = "(?:St|Ave|Blvd|Rd|Dr|Ln|Ct|Pl|Pkwy|Cir|Way|Street|Avenue|Boulevard|Road|Drive|Lane|Court|Place|Parkway|Circle|Trail|Terrace)\\b";
    private static final Pattern GRID = Pattern.compile("(?<![\\w.,$£€-])(\\d{1,5})\\s+([NSEW])(?:\\.?,?\\s+|\\.?\\s+and\\s+)(\\d{1,5})\\s+([NSEW])\\b"),      // 400 W 200 N
            GRID_ONE = Pattern.compile("\\b([NSEW])\\s+(\\d{2,5})\\s+([NSEW])\\b"),                                             // N 400 W
            GRID_ON = Pattern.compile("((?<!\\bup )\\b(?:[Oo]n|[Nn]ear|[Pp]ast|[Tt]o)\\s)(\\d{1,3}00)\\s([NSEW])\\b"),              // on 400 W; "draws 400 W" is watts
            DIR_NAME = Pattern.compile("\\b" + DIR + "\\s+(?=(?:" + NAME + "){1,3}" + STREET_ANY + ")"),
            HOUSE = Pattern.compile("(?<![\\w.,$£€/:-])(\\d{1,5})(?=\\s+(?:(?:North|South|East|West|Northeast|Northwest|Southeast|Southwest)\\s+)?(?:" + NAME + "){1,3}?" + STREET_ANY + ")"),
            HOUSE_STREET = Pattern.compile("(\u0002\\s+(?:" + NAME + "){1,4}?)" + STREET),
            SURE_STREET = Pattern.compile("(" + NAME + ")(Ave|Blvd|Rd|Ln|Ct|Pkwy|Cir)\\b(?:\\.(?=\\s?[,;:)]))?"),
            KNOWN_STREET = Pattern.compile("(\\b(?:Main|Center|Market|State|Church|Park|Oak|Elm|Maple|Pine|Cedar|Bluff|Washington|\\d{1,3}(?:st|nd|rd|th))\\s+)(St|Dr)\\b(?:\\.(?=\\s?[,;:)]))?"),
            MAYBE_STREET = Pattern.compile("(" + NAME + ")(St|Dr)\\b(?:\\.(?=\\s?[,;:)]))?(?!\\s+(?!(?:St|N|S|E|W|Apt|Ste|Suite|Unit)\\b)[A-Z])"),
            NUMBERED_PLACE = Pattern.compile("\\b(room|rm|suite|ste|apt|apartment|unit|flight(?:\\s[A-Z]{2})?|gate|highway|hwy|route|rte|interstate|exit|building|bldg)\\s+(number\\s+)?(\\d{1,5})([A-Z]?)\\b(?![.,]\\d|[:/%°-])", Pattern.CASE_INSENSITIVE),
            LETTER_NUMBER = Pattern.compile("(?<![\\w-])([A-Z]{1,4})-(\\d{1,4})(?![\\w-]|[.,]\\d)");                                   // I-15, F-150
    private static final java.util.Map<String, String> STATES = new java.util.HashMap<>();
    static {
        for (String x : ("AL Alabama,AK Alaska,AZ Arizona,AR Arkansas,CA California,CO Colorado,CT Connecticut,DE Delaware,FL Florida,GA Georgia,HI Hawaii,ID Idaho,IL Illinois,IN Indiana,IA Iowa,"
                + "KS Kansas,KY Kentucky,LA Louisiana,ME Maine,MD Maryland,MA Massachusetts,MI Michigan,MN Minnesota,MS Mississippi,MO Missouri,MT Montana,NE Nebraska,NV Nevada,NH New Hampshire,"
                + "NJ New Jersey,NM New Mexico,NY New York,NC North Carolina,ND North Dakota,OH Ohio,OK Oklahoma,OR Oregon,PA Pennsylvania,RI Rhode Island,SC South Carolina,SD South Dakota,"
                + "TN Tennessee,TX Texas,UT Utah,VT Vermont,VA Virginia,WA Washington,WV West Virginia,WI Wisconsin,WY Wyoming").split(",")) STATES.put(x.substring(0, 2), x.substring(3));
    }
    private static final Set<String> WORDS_TOO = Set.of("OK", "IN", "ME", "OR", "HI", "MD", "ID");        // a state only with its ZIP: "Sure, OK."
    private static final Pattern STATE = Pattern.compile("(?<=\\p{L}),\\s+(" + String.join("|", STATES.keySet()) + ")\\b(?:\\s+(\\d{5})(?![\\d-])|(?=[.,;:!?)]|\\s*$|\\s+(?:\\d{5}-|(?:is|was|has|and|or|to|for|on|in|at|from|by|will|with|near|today|tonight|tomorrow)\\b)))"),
            STATE_ZIP = Pattern.compile("(,\\s+(?:" + String.join("|", STATES.values()) + ")\\s+)(\\d{5})(?![\\d-]|[.,]\\d)");

    private static String street(String s) {
        for (String[] x : STREETS) if (x[0].equals(s)) return x[1];
        return s;
    }

    private static String way(String d) {
        String w = d.startsWith("N") ? "North" : d.startsWith("S") ? "South" : d.equals("E") ? "East" : "West";
        return d.length() == 1 ? w : w + (d.endsWith("E") ? "east" : "west");
    }

    /** A number that names a place, in pairs: 1204 → twelve oh four, 215 → two fifteen, 300 → three hundred. */
    static String place(String digits) {
        int n = Integer.parseInt(digits);
        if (digits.startsWith("0")) return digits(digits);
        if (n <= 100 || n % 1000 == 0) return number(n);
        if (n >= 10000) return n % 1000 < 100 ? digits(digits) : number(n / 1000) + " " + place("" + n % 1000);
        if (n % 100 == 0) return number(n / 100) + " hundred";
        return number(n / 100) + (n % 100 < 10 ? " oh " : " ") + number(n % 100);
    }

    /** Streets, house and room numbers, states. Dots that end no sentence are gone by now (undot). */
    private static String places(String s) {
        s = replace(s, GRID, m -> place(m.group(1)) + " " + way(m.group(2)) + " " + (m.group().contains(" and ") ? "and " : "") + place(m.group(3)) + " " + way(m.group(4)));
        s = replace(s, GRID_ONE, m -> way(m.group(1)) + " " + place(m.group(2)) + " " + way(m.group(3)));
        s = replace(s, GRID_ON, m -> m.group(1) + place(m.group(2)) + " " + way(m.group(3)));
        s = replace(s, DIR_NAME, m -> way(m.group(1)));
        s = replace(s, HOUSE, m -> place(m.group(1)) + "\u0002");
        s = replace(s, HOUSE_STREET, m -> m.group(1) + (m.group(2).equals("St") || m.group(2).equals("Dr") ? street(m.group(2)) : m.group(2)));
        s = s.replace("\u0002", "");
        s = replace(s, SURE_STREET, m -> m.group(1) + street(m.group(2)));
        s = replace(s, KNOWN_STREET, m -> m.group(1) + street(m.group(2)));
        s = replace(s, MAYBE_STREET, m -> m.group(1) + street(m.group(2)));
        s = s.replaceAll("\\bDr\\b", "doctor").replaceAll("\\bSt\\b(?=\\s+[A-Z])", "saint").replaceAll("\\bSt\\b", "street")
                .replaceAll("\\bJr\\b", "junior").replaceAll("\\bSr\\b", "senior");
        s = replace(s, STATE, m -> WORDS_TOO.contains(m.group(1)) && m.group(2) == null ? m.group() : ", " + STATES.get(m.group(1)) + (m.group(2) == null ? "" : " " + digits(m.group(2))));
        s = replace(s, STATE_ZIP, m -> m.group(1) + digits(m.group(2)));
        s = replace(s, NUMBERED_PLACE, m -> {
            String w = m.group(1);
            switch (w.toLowerCase(Locale.US)) {
                case "rm": w = "room"; break;
                case "ste": w = "suite"; break;
                case "apt": w = "apartment"; break;
                case "hwy": w = "highway"; break;
                case "rte": w = "route"; break;
                case "bldg": w = "building"; break;
                default:
            }
            return w + " " + (m.group(2) == null ? "" : m.group(2)) + place(m.group(3)) + " " + m.group(4);
        });
        s = s.replaceAll("\\bHwy\\b", "highway").replaceAll("\\bApt\\b", "apartment");
        return replace(s, LETTER_NUMBER, m -> m.group(1) + " " + place(m.group(2)));
    }

    // ------------------------------------------------------------------ symbols and sizes

    private static final String[][] SYMBOLS = {
            {"</?(?:b|i|em|strong|u|s|br|p|a|img|span|div|code|pre|sub|sup|ul|ol|li|table|t[dhr]|h[1-6]|hr)(?:\\s[^<>\\n]*)?/?>", " "}, {"(?m)^\\s*>+\\s?", " "},                                                   // tags, quoted lines
            {"(?<=\\d)\\s?−\\s?(?=\\d)", " minus "}, {"−", "-"}, {"(?<=\\d)\\s-\\s(?=[\\d.,]+\\s?=)", " minus "}, {"±|\\+/-", " plus or minus "},
            {"(?<=\\d)\\s?>\\s?(?=[$£€\\d])", " greater than "}, {"(?<![\\w<])<3(?=\\s*(?:$|[.!,?]|you\\b|this\\b|it\\b|my\\b))", " "}, {"(?<![<=-])(?:>=|≥)\\s?(?=[$£€\\d-])", " at least "}, {"(?:<=|≤)\\s?(?=[$£€\\d-])", " at most "},
            {"(?<![<=-])>\\s?(?=[$£€\\d])", " more than "}, {"<\\s?(?=[$£€\\d])", " less than "},
            {"(?<=[\\p{L})])(?<!\\b(?:and|or|the))\\s+(?:>|→)\\s+(?=\\p{L})", ", "}, {"(?<![\\w~/])[~≈]\\s?(?=[$£€\\d])", " about "},
            {"(?<=\\d)½", " 1/2"}, {"½", "1/2"}, {"(?<=\\d)¼", " 1/4"}, {"¼", "1/4"}, {"(?<=\\d)¾", " 3/4"}, {"¾", "3/4"}, {"(?<=\\d)⅓", " 1/3"}, {"⅓", "1/3"},
            {"(?<=\\d)⅔", " 2/3"}, {"⅔", "2/3"}, {"(?<=\\d)⅛", " 1/8"}, {"⅛", "1/8"}, {"\\b(ft|mi|km|cm|m|in)²", "sq $1"},
            // 6'2", and the decades: 1990's, the 90s, in her 20s
            {"(?<![\\w.])(\\d{1,2})\\s?['’′]\\s?(1[01]|\\d)(?:\\s?(?:[\"”″]|''))?(?![\\w])", " $1 ft $2 in\u0001 "}, {"(?<![\\w.])(\\d+)(?:′|['’](?=\\s?(?:wide|tall|long|deep|high|x|×|by)\\b))", "$1 ft "},
            {"\\b((?:1[5-9]|20)\\d0)['’]s\\b", "$1s"},
    };
    private static final Pattern DECADE = Pattern.compile("(\\b(?:the|early|late|mid|his|her|their|my|your|our)[\\s-])['’]?([2-9]0)['’]?s\\b", Pattern.CASE_INSENSITIVE);
    private static final Pattern EQUATION = Pattern.compile("(?<=\\d)\\s?[x×*]\\s?(?=\\d[\\d.,]*\\s?=)"),
            SCREEN = Pattern.compile("(?<![\\w.,])(\\d{3,4})\\s?[x×]\\s?(\\d{3,4})(?![\\w]|[.,]\\d)"), BY = Pattern.compile("(?<=\\d|\\u0001|\\sft|\\scm|\\smm)(?:\\s+[x×]\\s+|[x×])(?=\\d)"),
            LINES = Pattern.compile("\\b(480|720|1080|1440|2160)([pi])\\b"), FOLD = Pattern.compile("(?<=\\d)[x×](?![\\w-])");
    private static final String HALF = "\\d{1,2}(?::\\d\\d)?\\s?[aApP]\\.?[mM]\\b\\.?", MON = "(?:January|February|March|April|May|June|July|August|September|October|November|December)",
            DAY3 = "(Mon|Tue|Tues|Wed|Thu|Thur|Thurs|Fri|Sat|Sun)(?:day|sday|nesday|rsday|urday)?";
    private static final Pattern HALF_RANGE = Pattern.compile("(" + HALF + ")\\s?[–—-]\\s?(?=" + HALF + "|noon\\b|midnight\\b)"),
            CLOCK_RANGE = Pattern.compile("(?<=\\d:\\d\\d)\\s-\\s(?=\\d{1,2}:\\d\\d)"),
            DATE_RANGE = Pattern.compile("(?<=\\d|\\d(?:st|nd|rd|th))\\s*[–-]\\s*(?=" + MON + "\\s\\d)|(?<=\\d(?:st|nd|rd|th))\\s?[–-]\\s?(?=\\d{1,2}(?:st|nd|rd|th)\\b)"),
            DAY_AT = Pattern.compile("\\b(Mon|Tues?|Wed|Thu|Thurs?|Fri|Sat|Sun)\\.?,?\\s+(?=(?:at\\s)?\\d{1,2}(?::\\d\\d|\\s?[aApP]\\.?[mM]\\b)|" + MON + "\\s)"), DAY_RANGE = Pattern.compile("\\b" + DAY3 + "\\s?[–-]\\s?" + DAY3 + "\\b");
    private static final Pattern VERSE = Pattern.compile("\\b(Genesis|Exodus|Leviticus|Deuteronomy|Joshua|Samuel|Kings|Job|Psalms?|Proverbs|Ecclesiastes|Isaiah|Jeremiah|Ezekiel|Daniel|Matthew|Mark|Luke|John|Acts|Romans"
            + "|Corinthians|Galatians|Ephesians|Philippians|Colossians|Thessalonians|Timothy|Hebrews|James|Peter|Revelation|Nephi|Mosiah|Alma|Helaman|Mormon|Ether|Moroni)\\s(\\d{1,3}):(\\d{1,3})\\b");
    private static final Pattern RATIO = Pattern.compile("(?<![\\d:.])(\\d{1,3}):(\\d)(?![\\w:.]\\d|\\w|:)|(?<=\\b(?:won|lost|win|lose|leads?|leading|score|score of|score is|ratio of|tied)\\s)(\\d{1,3}):(\\d{1,3})(?![\\w:])");
    /** As many as, not the year: "it has 2050 seats"; 2020 to 2039 stay years. */
    private static final Pattern MANY = Pattern.compile("(\\b(?:has|have|had|with|about|nearly|almost|over|than|only|another|around|roughly|all)\\s)(?!20[23]\\d)(1[5-9]\\d\\d|20\\d\\d)(?=\\s(?!is\\b|was\\b|has\\b|as\\b|its\\b|this\\b)[a-z]+s\\b)");

    private static String dayName(String d) {
        switch (d.substring(0, 3)) {
            case "Mon": return "Monday";
            case "Tue": return "Tuesday";
            case "Wed": return "Wednesday";
            case "Thu": return "Thursday";
            case "Fri": return "Friday";
            case "Sat": return "Saturday";
            default: return "Sunday";
        }
    }

    private static final Pattern CLOCK_END = Pattern.compile("\\d:\\d\\d$");

    /** 65" → 65 in, unless the mark closes a quotation: said "take 5". */
    private static String inches(String s) {
        StringBuilder b = new StringBuilder();
        boolean open = false;
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            boolean mark = c == '"' || c == '”';
            if (c == '″' || mark && !open && i > 0 && Character.isDigit(s.charAt(i - 1)) && !CLOCK_END.matcher(b).find() && !s.startsWith(", \"", i + 1)) {
                b.append(" in\u0001");
                continue;
            }
            if (c == '\n') open = false;
            else if (c == '“') open = true;
            else if (mark) open = c == '"' && !open;
            b.append(c);
        }
        return b.toString();
    }

    private static String symbols(String s) {
        for (String[] a : SYMBOLS) s = s.replaceAll(a[0], a[1]);
        s = replace(s, DECADE, m -> m.group(1) + number(Long.parseLong(m.group(2))).replaceFirst("y$", "ies"));
        s = inches(s);
        s = replace(s, EQUATION, m -> "times");
        s = replace(s, LINES, m -> place(m.group(1)) + " " + m.group(2));
        s = replace(s, SCREEN, m -> place(m.group(1)) + " by " + place(m.group(2)));
        return s;
    }

    private static String unitWord(String u, boolean one) {
        String w;
        if (u.matches("(?:sq|cu).*")) {
            String in = u.replaceFirst("^..\\.?\\s?", "");
            return (u.startsWith("sq") ? "square " : "cubic ") + unitWord(in.equals("in") ? "in\u0001" : in, one);
        }
        switch (u) {                                          // capitals count: MB, Mb, mA
            case "kB": case "KB": w = "kilobyte"; break;
            case "MB": w = "megabyte"; break;
            case "GB": w = "gigabyte"; break;
            case "TB": w = "terabyte"; break;
            case "PB": w = "petabyte"; break;
            case "Kbps": case "kbps": return "kilobit" + (one ? "" : "s") + " per second";
            case "Mbps": return "megabit" + (one ? "" : "s") + " per second";
            case "Gbps": return "gigabit" + (one ? "" : "s") + " per second";
            case "Hz": return "hertz";
            case "kHz": return "kilohertz";
            case "MHz": return "megahertz";
            case "GHz": return "gigahertz";
            case "W": w = "watt"; break;
            case "kW": w = "kilowatt"; break;
            case "MW": w = "megawatt"; break;
            case "Wh": w = "watt hour"; break;
            case "kWh": w = "kilowatt hour"; break;
            case "MWh": w = "megawatt hour"; break;
            case "mAh": w = "milliamp hour"; break;
            case "mA": w = "milliamp"; break;
            case "V": w = "volt"; break;
            case "mV": w = "millivolt"; break;
            case "kV": w = "kilovolt"; break;
            case "mg": w = "milligram"; break;
            case "mcg": case "µg": case "μg": w = "microgram"; break;
            case "g": w = "gram"; break;
            case "L": w = "liter"; break;
            case "ms": w = "millisecond"; break;
            case "m": w = "meter"; break;
            case "s": w = "second"; break;
            case "tsp": w = "teaspoon"; break;
            case "tbsp": w = "tablespoon"; break;
            case "yd": case "yds": w = "yard"; break;
            case "gal": w = "gallon"; break;
            case "qt": w = "quart"; break;
            case "dB": w = "decibel"; break;
            case "psi": return "P S I";
            case "rpm": case "RPM": return "R P M";
            case "fps": case "FPS": return "frames per second";
            case "in": case "in\u0001": return one ? "inch" : "inches";
            default: w = null;
        }
        if (w != null) return one ? w : w + "s";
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

    private static String perUnit(String u) {
        switch (u == null ? "" : u) {
            case "": return "";
            case "s": case "sec": return " per second";
            case "min": return " per minute";
            case "h": case "hr": return " per hour";
            case "dL": return " per deciliter";
            case "mL": return " per milliliter";
            case "day": return " per day";
            default: return " per " + unitWord(u, true);
        }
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
            case "kWh": return " a kilowatt hour";
            case "GB": return " a gigabyte";
            default: return u.startsWith("sq") ? " a square foot" : " a " + u;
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

    /** 3/4 → three quarters. */
    private static String part(int a, int b) {
        if (b == 2) return a == 1 ? "one half" : number(a) + " halves";
        if (b == 4) return number(a) + (a == 1 ? " quarter" : " quarters");
        if (b > 2 && b < 100) return number(a) + " " + ordinal(b) + (a == 1 ? "" : "s");
        return number(a) + " over " + number(b);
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
        s = java.text.Normalizer.normalize(s, java.text.Normalizer.Form.NFC);           // an n and a loose ~ are one letter
        s = MD_LINK.matcher(s).replaceAll("$1");
        s = URL.matcher(s).replaceAll(" a link ");
        s = s.replaceAll("```[\\s\\S]*?```", " ");
        s = replace(s, EMAIL, m -> site(m.group()));
        s = replace(s, SITE, m -> site(m.group()));
        for (String[] a : ABBREV) s = s.replaceAll(a[0], a[1]);
        s = symbols(s);
        s = s.replaceAll("(?<=\\d)[ \u00a0\u202f](?=000\\b(?![ -]\\d{4}))", "");       // 35 000
        s = s.replaceAll("[*_`#>~|]+", " ");
        s = replace(s, MONTH_DOT, m -> {
            for (String w : MONTHS) if (w.startsWith(m.group(1).substring(0, 3))) return w;
            return m.group();
        });
        s = places(undot(s));

        s = replace(s, MONEY_RANGE, m -> {
            boolean plain = m.group(3) == null && (m.group(2) + m.group(4)).indexOf('.') < 0 || m.group(3) == null && m.group(5) != null;
            return (plain ? decimal(m.group(2)) : money(m.group(1), m.group(2), m.group(3))) + " to " + money(m.group(1), m.group(4), m.group(5)) + per(m.group(6));
        });
        s = replace(s, MONEY, m -> money(m.group(1), m.group(2), m.group(3)) + per(m.group(4)));
        s = exact(s);
        s = replace(s, IP, m -> String.join(" dot ", java.util.Arrays.stream(m.group(1).split("\\.")).map(TextNorm::digits).toArray(String[]::new))
                + (m.group(2) == null ? "" : ", port " + digits(m.group(2))));
        s = replace(s, VERSION, m -> String.join(" point ", java.util.Arrays.stream(m.group().split("\\.")).map(x -> x.contains("-") ? bigNumber(x.replaceFirst("-.*", "")) + " dash " + bigNumber(x.replaceFirst(".*-", "")) : bigNumber(x)).toArray(String[]::new)));
        s = replace(s, OUT_OF, m -> decimal(m.group(1) != null ? m.group(1) : m.group(3)) + (m.group(1) == null || TOP.contains(m.group(2)) ? " out of " : " over ") + (m.group(1) != null ? m.group(2) : m.group(4)));
        s = replace(s, MIXED, m -> Integer.parseInt(m.group(2)) < Integer.parseInt(m.group(3)) ? number(Long.parseLong(m.group(1))) + " and " : m.group());

        s = replace(s, HALF_RANGE, m -> m.group(1) + " to");
        s = replace(s, CLOCK_RANGE, m -> "to");
        s = replace(s, DATE_RANGE, m -> "to");
        s = replace(s, DAY_RANGE, m -> dayName(m.group(1)) + " to " + dayName(m.group(2)));
        s = replace(s, DAY_AT, m -> dayName(m.group(1)));
        s = replace(s, VERSE, m -> m.group(1) + " " + decimal(m.group(2)) + " " + decimal(m.group(3)));
        s = replace(s, RATIO, m -> m.group(1) != null ? decimal(m.group(1)) + " to " + decimal(m.group(2)) : decimal(m.group(3)) + " to " + decimal(m.group(4)));
        s = replace(s, BY, m -> "by");
        s = replace(s, FOLD, m -> " times");
        s = s.replaceAll("(?<=\\p{L})-(?=\\d)", " ");            // mid-2026: no "minus", no loose hyphen
        s = RANGE.matcher(s).replaceAll("$1 to ");            // 2–3 pm: before the times eat "3 pm"
        s = replace(s, TIME, m -> {
            int h = Integer.parseInt(m.group(1)), min = Integer.parseInt(m.group(2));
            boolean half = m.group(3) != null, day = !half && min < 60 && (h > 12 && h < 24 || m.group(1).equals("00")) && !(m.group(4) != null);
            if (day) return number(h == 0 ? 12 : h - 12) + (min == 0 ? "" : min < 10 ? " oh " + number(min) : " " + number(min)) + (h == 0 ? " a m" : " p m");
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
        s = replace(s, PART_UNIT, m -> {
            int a = Integer.parseInt(m.group(2)), b = Integer.parseInt(m.group(3));
            if (a >= b || b > 16) return (m.group(1) == null ? "" : "and ") + number(a) + " over " + number(b) + " " + unitWord(m.group(5), false);
            return m.group(1) != null ? "and " + part(a, b) + " " + unitWord(m.group(5), false) : part(a, b) + (a == 1 ? " " : " of a ") + unitWord(m.group(5), true);
        });
        s = replace(s, UNIT, m -> (m.group(1) == null ? "" : m.group(1)) + (m.group(2) == null ? "" : "minus ") + decimal(m.group(3)) + " "
                + unitWord(m.group(4), m.group(3).equals("1") || m.group(1) != null && m.group(6) != null) + perUnit(m.group(5)));
        s = s.replace("\u0001", "");
        s = replace(s, ORDINAL, m -> ordinal(Long.parseLong(m.group(1))));
        s = replace(s, FRACTION, m -> {
            return part(Integer.parseInt(m.group(1)), Integer.parseInt(m.group(2)));
        });
        s = replace(s, MANY, m -> m.group(1) + decimal(m.group(2)));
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
                .replaceAll("(?:[,;:]\\s*)+([,.!?;:])", "$1").replaceAll("^[\\s,.;:]+", "").replaceAll("\\s+", " ").trim();
        return s;
    }

    // ------------------------------------------------------------------ where a sentence ends

    private static final Set<String> TITLES = Set.of("mr", "mrs", "ms", "dr", "st", "prof", "mt", "lt", "sgt", "capt", "gen", "rev", "hon", "sen", "rep", "gov", "jr", "sr", "vs", "e.g", "i.e", "approx"),
            LOWER = Set.of("vs", "e.g", "i.e", "approx"),                 // the others need their capital: "5 ms." is no title
            NUMBERED = Set.of("no", "nos", "fig", "vol", "ch", "pg", "pp", "apt", "ste", "hwy", "jan", "feb", "mar", "apr", "jun", "jul", "aug", "sep", "sept", "oct", "nov", "dec"),
            UNIT_DOTS = Set.of("in", "ft", "lb", "lbs", "oz", "tsp", "tbsp", "min", "mins", "hr", "hrs", "sec", "secs", "sq", "cu", "yd", "yds", "gal", "qt", "mi"),       // after a number
            STREET_DOTS = Set.of("ave", "blvd", "rd", "ln", "ct", "pl", "pkwy", "cir"), AFTER_STREET = Set.of("apt", "ste", "suite", "unit", "st", "n", "s", "e", "w"),
            DAYS = Set.of("monday", "tuesday", "wednesday", "thursday", "friday", "saturday", "sunday", "january", "february", "march", "april", "may", "june", "july", "august",
                    "september", "october", "november", "december"),
            STARTS = Set.of("i", "i'm", "i'll", "i've", "i'd", "he", "he's", "she", "she's", "it", "it's", "we", "we're", "we'll", "you", "you're", "you'll", "they", "they're", "the", "this", "that",
                    "that's", "these", "those", "there", "there's", "here", "here's", "a", "an", "and", "but", "so", "or", "if", "in", "on", "at", "for", "to", "my", "your", "his", "her", "our", "their",
                    "what", "what's", "when", "where", "who", "why", "how", "do", "don't", "did", "is", "are", "was", "can", "would", "should", "let", "let's", "please", "then", "no", "yes", "not",
                    "maybe", "just", "now", "also", "ask", "take", "call", "after", "before", "want", "be", "bring", "turn", "go", "look", "stop", "leave", "come");

    /**
     * Whether the dot at `dot`, with white space after it, ends a sentence: 1 yes, 0 no ("Dr. Smith", "2 p.m. tomorrow", "No. 5"),
     * -1 not to be said yet, the next word isn't all there. `all`: nothing comes after `s`.
     */
    static int ends(CharSequence s, int dot, boolean all) {
        int a = dot;
        while (a > 0 && !Character.isWhitespace(s.charAt(a - 1))) a--;
        String w = s.subSequence(a, dot).toString().replaceAll("^[^\\p{L}\\p{N}]+", ""), low = w.toLowerCase(Locale.US);
        boolean dotted = low.matches("\\p{L}(?:\\.\\p{L})+"), letter = w.length() == 1 && Character.isUpperCase(w.charAt(0)) && !w.equals("I");
        int q = a;                                           // the word before
        while (q > 0 && Character.isWhitespace(s.charAt(q - 1))) q--;
        int p = q;
        while (p > 0 && !Character.isWhitespace(s.charAt(p - 1))) p--;
        boolean counted = q > p && (Character.isDigit(s.charAt(q - 1)) || s.subSequence(p, q).toString().startsWith("sq")) || low.matches("\\d[\\d.,]*[a-z]+");
        boolean unit = counted && UNIT_DOTS.contains(low.replaceFirst("^[\\d.,]+", "")), street = STREET_DOTS.contains(low) && q > p && (Character.isUpperCase(s.charAt(p)) || Character.isDigit(s.charAt(p)));
        boolean title = TITLES.contains(low) && (Character.isUpperCase(w.charAt(0)) || LOWER.contains(low)), numbered = NUMBERED.contains(low) && !w.equals("no");      // "He said no. 5 people left."
        if (!dotted && !letter && !title && !numbered && !unit && !street) return 1;
        int b = dot + 1;
        while (b < s.length() && Character.isWhitespace(s.charAt(b))) {
            if (s.charAt(b) == '\n') return 1;
            b++;
        }
        if (b >= s.length()) return all ? 1 : -1;
        char c = s.charAt(b);
        if (numbered) return Character.isDigit(c) ? 0 : 1;
        if (Character.isLowerCase(c)) return 0;
        if (unit) return Character.isDigit(c) ? 0 : 1;              // 5 ft. 2 in.
        boolean compass = letter && "nsew".contains(low);
        if (compass && Character.isDigit(c)) return 0;              // N. 400 W.
        int e = b;
        while (e < s.length() && (Character.isLetter(s.charAt(e)) || s.charAt(e) == '\'' || s.charAt(e) == '’')) e++;
        if (e >= s.length() && !all) return -1;
        String next = s.subSequence(b, e).toString().toLowerCase(Locale.US).replace('’', '\'');
        if (street) return AFTER_STREET.contains(next) ? 0 : 1;
        // "Main St." and "Oak Dr." are streets, "John F." has a name coming
        boolean name = q > p && Character.isUpperCase(s.charAt(p)) && p > 0;
        if (low.equals("st") || low.equals("dr") || low.equals("jr") || low.equals("sr")) return name && STARTS.contains(next) ? 1 : 0;
        if (title) return 0;
        if (low.equals("a.m") || low.equals("p.m")) return DAYS.contains(next) || Character.isDigit(c) ? 0 : 1;
        if (letter && a > 0 && !(compass && counted) && !(q > p && Character.isUpperCase(s.charAt(p)))) return 1;       // vitamin C. Take one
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

    /** Words the dictionary lacks with or without their accents, in syllables it has; "résumé" and "rosé" need their accents, or they are other words. */
    private static final java.util.Map<String, String> ACCENTED = new java.util.HashMap<>();
    static {
        for (String x : ("jalapeño=hah la pain yo,résumé=rez uh may,piñata=pin yah ta,fiancé=fee on say,fiancée=fee on say,beyoncé=bee on say,entrée=on tray,touché=too shay,sauté=saw tay,"
                + "cliché=clee shay,protégé=pro ta jay,soirée=swa ray,niño=knee no,niña=knee nah,mañana=mon yah na,señorita=sen yo re ta,español=es pan yo,rosé=row say,über=ooh ber,são=sah oh,paulo=pow low").split(",")) {
            String[] w = x.split("=");
            ACCENTED.put(w[0], w[1]);
            ACCENTED.putIfAbsent(bare(w[0]), w[1]);
        }
    }

    /** "café" → cafe: the letters without their marks, ß as ss and so on. */
    static String bare(String w) {
        return java.text.Normalizer.normalize(w, java.text.Normalizer.Form.NFD).replaceAll("\\p{M}+", "").replace("ß", "ss").replace("æ", "ae").replace("Æ", "Ae")
                .replace("œ", "oe").replace("Œ", "Oe").replace("ø", "o").replace("Ø", "O").replace("ł", "l").replace("Ł", "L").replace("đ", "d").replace("ð", "th").replace("þ", "th");
    }

    /** A word the dictionary lacks: its own syllables, or it without its accents; null when neither helps. */
    private static String accented(String t, Set<String> words) {
        String plain = bare(t), l = t.toLowerCase(Locale.US).replaceFirst("'s$", ""), said = ACCENTED.get(l);
        if (said == null && l.endsWith("s")) said = ACCENTED.get(l.substring(0, l.length() - 1));
        if (said != null && words.containsAll(List.of(said.split(" ")))) return said;
        return plain.equals(t) ? null : fixWord(plain, words);
    }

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
        String marked = accented(t, words);
        if (marked != null) return marked;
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
