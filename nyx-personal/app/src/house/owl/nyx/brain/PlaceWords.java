package house.owl.nyx.brain;

import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Places from Google Maps, in words: which few to offer, how she says them, and what "the second one", "call it" or
 * "text Sam the address" mean afterwards. Plain Java, no Android: tests/places.tsv is its exam.
 */
public final class PlaceWords {
    /** `open` is null when Google doesn't know the hours; `opens` and `closes` are the next such time, if there is one. */
    public record Place(String id, String name, String address, double lat, double lng, double rating, int count,
                        Boolean open, Instant opens, Instant closes, String phone, String uri, List<String> week) {
    }

    /** Where you are; null when the phone doesn't know. */
    public record Here(double lat, double lng) {
    }

    private PlaceWords() {
    }

    private static Pattern p(String re) {
        return Pattern.compile(re);
    }

    // ------------------------------------------------------------------ what was asked for

    private static final Pattern OPEN = p("\\b(?:open|still serving)\\b(?! (?:the|a|my)\\b)");
    private static final Pattern NEAREST = p("\\b(?:nearest|closest)\\b");
    private static final Pattern BEST = p("\\b(?:best|top[- ]rated|highest[- ]rated)\\b");

    public static boolean open(String heard) {
        return OPEN.matcher(Rules.clean(heard)).find();
    }

    public static boolean nearest(String heard) {
        return NEAREST.matcher(Rules.clean(heard)).find();
    }

    public static boolean best(String heard) {
        return BEST.matcher(Rules.clean(heard)).find();
    }

    private static final Pattern HOURS = p("^(?:is|are) (?:the )?(.+?) (?:still )?open(?: right)?(?: (?:late|today|tonight|tomorrow))?$"
            + "|^(?:what time|when|how late) (?:does|do|will|is|are) (?:the )?(.+?) (?:close|open|be open)(?: (?:until|till|up|today|tonight|at))*$"
            + "|^(?:what are|what's|what is) (?:the )?(?:hours (?:for|of|at) (?:the )?(.+)|(.+?)'?s? hours)$");
    /** Things that are open or shut but aren't on a map, and days, which are the calendar's. */
    private static final Pattern NOT_PLACE = p("\\b(?:my|your|our|his|her|their|door|doors|window|windows|gate|garage|blinds|curtains|lock|fridge|oven|app|file|tab|it|that|this|there|they|anything|"
            + "everything|something|i|we|you|calendar|schedule|monday|tuesday|wednesday|thursday|friday|saturday|sunday|today|tomorrow|tonight|morning|afternoon|evening|market|school|flower|eyes)\\b");

    /** "Is Target still open", "what time does Costco close". */
    static Move hours(String t) {
        if (SHUT.matcher(t).find()) return new Move("not_yet").arg("what", "home");
        LocalDate today = PhoneRules.clock.get().toLocalDate(), day = null;
        Matcher d = DAY.matcher(t);
        if (d.find()) {
            day = day(d.group(1), today);
            t = t.substring(0, d.start());
        }
        Matcher m = HOURS.matcher(t);
        if (!m.matches()) return null;
        String what = null;
        for (int g = 1; g <= m.groupCount() && what == null; g++) what = m.group(g);
        return what == null || NOT_PLACE.matcher(what).find() ? null : new Move("find").arg("what", what).arg("hours", true).arg("day", day == null || day.equals(today) ? null : day.toString());
    }

    private static final Pattern SHUT = p("^(?:is|are|did i leave) (?:the |my )?(?:front |back |garage |side |bedroom )*(?:door|garage|gate|blinds|curtains)s? (?:still )?(?:open|closed|locked|unlocked)\\b");
    private static final Pattern DAY = p("(?: on)? (tomorrow|(?:mon|tues|wednes|thurs|fri|satur|sun)day|christmas(?: day| eve)?|new year'?s(?: day| eve)?)$");

    private static LocalDate day(String s, LocalDate today) {
        if (s.equals("tomorrow")) return today.plusDays(1);
        if (s.startsWith("christmas")) return next(today, 12, s.endsWith("eve") ? 24 : 25);
        if (s.startsWith("new")) return s.endsWith("eve") ? next(today, 12, 31) : next(today, 1, 1);
        LocalDate d = today;
        while (!d.getDayOfWeek().name().equalsIgnoreCase(s)) d = d.plusDays(1);
        return d;
    }

    private static LocalDate next(LocalDate today, int month, int day) {
        LocalDate d = LocalDate.of(today.getYear(), month, day);
        return d.isBefore(today) ? d.plusYears(1) : d;
    }

    /** "closed tomorrow", "open on Friday, 9 AM to 5 PM"; empty when Google doesn't say. Its list covers the next seven days, holidays included. */
    public static String on(Place x, LocalDate day, LocalDate today) {
        if (day.isAfter(today.plusDays(6))) return "";
        String name = day.getDayOfWeek().getDisplayName(java.time.format.TextStyle.FULL, Locale.US), said = day.equals(today.plusDays(1)) ? "tomorrow" : "on " + name;
        for (String w : x.week()) {
            if (!w.startsWith(name + ":")) continue;
            String h = w.substring(name.length() + 1).replaceAll("[\\u202f\\u2009\\u00a0]", " ").strip();
            if (h.equalsIgnoreCase("closed")) return "closed " + said;
            if (h.equalsIgnoreCase("open 24 hours")) return "open all day " + said;
            return "open " + said + ", " + h.replaceAll(":00\\b", "").replaceAll(" *[–-] *", " to ").replace(", ", " and ");
        }
        return "";
    }

    // ------------------------------------------------------------------ which to offer

    /** Google's own order, but open ones first, then those that open later today; the nearest or the best first when that was asked. */
    public static List<Place> order(List<Place> all, boolean nearest, boolean best, Here here, LocalDateTime now) {
        List<Place> out = new ArrayList<>(all);
        if (nearest && here != null) out.sort(Comparator.comparingDouble(x -> miles(here, x)));
        else if (best) out.sort(Comparator.comparingDouble(x -> -score(x)));
        // the best pizza may open at eleven; one that stays shut today doesn't help
        out.sort(Comparator.comparingInt(x -> !Boolean.FALSE.equals(x.open()) ? 0 : later(x, now) ? best ? 0 : 1 : 2));
        return out;
    }

    private static boolean later(Place x, LocalDateTime now) {
        return x.opens() != null && LocalDateTime.ofInstant(x.opens(), ZoneId.systemDefault()).toLocalDate().equals(now.toLocalDate());
    }

    /** One perfect review isn't better than a thousand good ones. */
    static double score(Place x) {
        return (x.rating() * x.count() + 4.0 * 50) / (x.count() + 50);
    }

    /** As the crow flies: the drive is longer. */
    /** Google's best match; when it's a chain, the closest of that name. */
    public static Place one(List<Place> all, Here here) {
        Place x = all.get(0);
        if (here != null) for (Place y : all) if (y.name().equalsIgnoreCase(x.name()) && miles(here, y) < miles(here, x)) x = y;
        return x;
    }

    public static double miles(Here a, Place b) {
        double la = Math.toRadians(a.lat()), lb = Math.toRadians(b.lat()), dx = Math.toRadians(b.lng() - a.lng()), dy = lb - la;
        double h = Math.pow(Math.sin(dy / 2), 2) + Math.cos(la) * Math.cos(lb) * Math.pow(Math.sin(dx / 2), 2);
        return 3958.8 * 2 * Math.asin(Math.min(1, Math.sqrt(h)));
    }

    // ------------------------------------------------------------------ how she says them

    private static final String[] NTH = {"First up", "Second", "Third"}, START = {"Here's what I found.", "Okay, here's what's close.", "I found a few."};

    /** Out loud, for up to three, in short sentences: her voice makes one at a time, and is silent until the first is done. */
    public static String spoken(List<Place> some, Here here, LocalDateTime now) {
        StringBuilder b = new StringBuilder(START[(int) (Math.random() * START.length)]);
        for (int k = 0; k < some.size(); k++)
            b.append(' ').append(some.size() > 1 ? NTH[k] + ", " : "").append(about(some.get(k), here, now, ". ")).append('.');
        return b.toString();
    }

    /** "Tacos Chiwas, 4.6 stars, about a mile away, open until 10 PM". */
    public static String about(Place x, Here here, LocalDateTime now, String after) {
        List<String> bits = new ArrayList<>();
        if (x.count() > 0) bits.add(stars(x.rating()) + (x.rating() == 1 ? " star" : " stars"));
        if (here != null && !far(miles(here, x)).isEmpty()) bits.add(far(miles(here, x)));
        if (x.open() != null) bits.add(hours(x, now));
        return x.name() + (bits.isEmpty() ? "" : after + String.join(", ", bits));
    }

    private static String stars(double r) {
        String s = String.format(Locale.US, "%.1f", r);
        return s.endsWith(".0") ? s.substring(0, s.length() - 2) : s;
    }

    public static String far(double mi) {
        if (mi > 50) return "";                          // asked about somewhere else
        if (mi < 0.15) return "right around the corner";
        if (mi < 0.38) return "about a quarter mile away";
        if (mi < 0.75) return "about half a mile away";
        if (mi < 1.25) return "about a mile away";
        if (mi < 1.75) return "about a mile and a half away";
        return "about " + Math.round(mi) + " miles away";
    }

    /** "open until 10 PM", "open", "closed, opens tomorrow at 9 AM". */
    public static String hours(Place x, LocalDateTime now) {
        if (x.open() == null) return "";
        Instant next = x.open() ? x.closes() : x.opens();
        if (next == null) return x.open() ? "open now" : "closed right now";
        LocalDateTime at = LocalDateTime.ofInstant(next, ZoneId.systemDefault());
        String clock = Say.clock(at.toLocalTime());
        if (x.open()) return Duration.between(now, at).toHours() >= 20 ? "open now" : "open until " + clock;
        LocalDate d = at.toLocalDate(), today = now.toLocalDate();
        return "closed right now, opens " + (d.equals(today) ? "at " : d.equals(today.plusDays(1)) ? "tomorrow at "
                : d.getDayOfWeek().getDisplayName(java.time.format.TextStyle.FULL, Locale.US) + " at ") + clock;
    }

    /** Two lines for a button: "Tacos Chiwas", "4.6 ★ (1,204) · 1.2 mi · open until 10 PM". */
    public static String label(Place x, Here here, LocalDateTime now) {
        List<String> bits = new ArrayList<>();
        if (x.count() > 0) bits.add(String.format(Locale.US, "%s ★ (%,d)", stars(x.rating()), x.count()));
        if (here != null && miles(here, x) <= 50) bits.add(String.format(Locale.US, "%.1f mi", miles(here, x)));
        if (x.open() != null) bits.add(hours(x, now).replaceFirst("^closed right now, ", "closed, "));
        return x.name() + (bits.isEmpty() ? "" : "\n" + String.join(" · ", bits));
    }

    // ------------------------------------------------------------------ and afterwards

    private static final String NTHS = "(?:the )?(?:first|second|third|last|1st|2nd|3rd|closest|nearest|best|top|best rated|top rated|highest rated)(?: (?:one|place|spot|option))|"
            + "(?:the )?(?:first|second|third|last|closest|nearest)|number (?:one|two|three|1|2|3|to|too)",
            IT = "it|there|that(?: one| place)?|this(?: one| place)?|them", REF = "(" + NTHS + "|" + IT + ")", NAMED = "(" + NTHS + ")";
    private static final String ADDRESS = "(?:the |its |their )?(?:address|location|info|details)";
    private static final Pattern GO = p("^(?:take me|drive me|drive|navigate|get me|go|let's (?:go|do|try|head)|head|walk me|walk|bike|route me|how do i get|"
            + "(?:give me |get me |get |show me |start )?(?:the )?(?:directions|navigation))(?: to| with)? " + REF + "(?: on foot)?$");
    private static final Pattern GO_BARE = p("^(?:take me|navigate|(?:give me |get me |get |start |yes )?(?:the )?(?:directions|navigation)|let's go|go|start)$");
    private static final Pattern CALL = p("^(?:call|phone|ring|dial)(?: up)? " + REF + "$"), CALL_BARE = p("^(?:call|give them a call|make a call)$");
    private static final Pattern SEND_WHO = p("^(?:text|send|message) (?!it\\b|that\\b|this\\b|the\\b)(?:to )?(.+?) (?:" + ADDRESS + "(?: (?:of|for|to) " + REF + ")?|" + NAMED + ")$");
    private static final Pattern SEND_IT = p("^(?:text|send|share|message) (?:" + ADDRESS + "(?: (?:of|for|to) " + REF + ")?|" + REF + ") (?:to|with) (.+)$");
    private static final Pattern NUMBER = p("^(?:(?:what's|what is|give me|tell me|get me) )?(?:the |its |their )?(?:phone )?number(?: (?:for|of) " + REF + ")?$");
    private static final Pattern WHERE = p("^(?:where's|where is) " + REF + "$|^(?:(?:what's|what is|give me|tell me) )?(?:the |its |their )?address(?: (?:of|for) " + REF + ")?$");
    private static final Pattern WHEN = p("^(?:is|are) " + REF + " (?:still )?open\\b.*$|^(?:what time|when|how late) (?:does|do|is|are) " + REF + " (?:close|open)\\b.*$");
    private static final Pattern MAP = p("^(?:show|open|see|put|look at)(?: me)?(?: " + REF + "| these| those| all of them| all)? (?:on|in) (?:the |google )?maps?$");
    private static final Pattern OTHERS = p("^(?:(?:do you have |have you got |got |are there |is there )?(?:any|what|show me|give me)(?: some)? (?:others?|more|else|other (?:ones|options|places)|more options)|"
            + "(?:what|anything|something) else(?: is there)?|others|more|more options|next|none of (?:them|those|these))$");
    private static final Pattern NO = p("^(?:no|nope|nah|no thanks|no thank you|nothing|none|never mind|nevermind|that's all|that's it|forget it|cancel|i'm good|stop)$");
    private static final Pattern PICK = p("^(?:i'll (?:take|do|go with) |let's (?:do|try) |i (?:want|like) |go with |how about |what about |tell me (?:more )?about |more about |maybe |what's )?" + REF + "$");
    /** Too common in names to mean one of them. */
    private static final Pattern COMMON = p("restaurant|grill|cafe|coffee|pizza|pizzeria|tacos?|taqueria|mexican|house|kitchen|shop|store|place|market|center|sushi|burgers?|station|hotel|pharmacy|express|company|"
            + "first|second|third|last|closest|nearest|best|call|text|send|take|more|open|directions|address|number|there|that|this|them|what|other|others|north|south|east|west|street");

    /**
     * What was said about the places on offer, or null when it's about something else. `chosen` is the one being talked
     * about, or -1. `asked`: she has just asked which one, so "the second" or "two" is enough.
     */
    public static Move follow(String heard, List<Place> some, int chosen, boolean asked) {
        if (some.isEmpty()) return null;
        String t = PhoneRules.bare(heard).replaceFirst("^(?:um|uh|oh|hmm|yes|yeah|yep|sure|okay|and|actually)[, ]+(?=\\S)", "");
        t = named(t, some, asked);
        if (asked && t.matches("(?:number )?(?:one|two|three|to|too|1|2|3)")) t = "number " + t.replaceFirst("^number ", "");
        Matcher m;
        if (asked && NO.matcher(t).matches()) return new Move("place").arg("action", "done");
        if (asked && OTHERS.matcher(t).matches()) return new Move("place").arg("action", "others");
        if ((m = MAP.matcher(t)).matches()) return m.group(1) == null ? asked ? act("map", -1) : null : at("map", m.group(1), some, chosen, asked);
        String mode = t.matches("^walk\\b.*|.*\\bon foot$") ? "walking" : t.startsWith("bike") ? "bicycling" : null;
        if ((m = GO.matcher(t)).matches()) {
            Move go = at("go", m.group(1), some, chosen, asked || m.group(1).equals("there"));
            return go == null ? null : go.arg("mode", mode);
        }
        if (asked && GO_BARE.matcher(t).matches()) return act("go", only(some, chosen));
        if ((m = CALL.matcher(t)).matches()) return at("call", m.group(1), some, chosen, asked);
        if (asked && CALL_BARE.matcher(t).matches()) return act("call", only(some, chosen));
        if ((m = SEND_IT.matcher(t)).matches()) {
            Move s = at("text", m.group(1) != null ? m.group(1) : m.group(2) != null ? m.group(2) : "it", some, chosen, asked);
            return s == null ? null : s.arg("who", m.group(3));
        }
        if ((m = SEND_WHO.matcher(t)).matches()) {
            Move s = at("text", m.group(2) != null ? m.group(2) : m.group(3) != null ? m.group(3) : "it", some, chosen, asked);
            return s == null ? null : s.arg("who", m.group(1));
        }
        if ((m = NUMBER.matcher(t)).matches()) return at("number", m.group(1) == null ? "it" : m.group(1), some, chosen, asked);
        if ((m = WHERE.matcher(t)).matches()) return at("address", m.group(1) != null ? m.group(1) : m.group(2) != null ? m.group(2) : "it", some, chosen, asked);
        if ((m = WHEN.matcher(t)).matches()) {
            Move w = at("hours", m.group(1) != null ? m.group(1) : m.group(2), some, chosen, asked);
            Matcher d = DAY.matcher(t);
            LocalDate today = PhoneRules.clock.get().toLocalDate();
            return w == null || !d.find() || day(d.group(1), today).equals(today) ? w : w.arg("day", day(d.group(1), today).toString());
        }
        if ((m = PICK.matcher(t)).matches() && (asked || !m.group(1).matches(IT + "|(?:the )?(?:first|second|third|last|closest|nearest)"))) return at("pick", m.group(1), some, chosen, asked);
        return null;
    }

    private static Move act(String action, int which) {
        return new Move("place").arg("action", action).arg("which", which);
    }

    private static int only(List<Place> some, int chosen) {
        return chosen >= 0 ? chosen : some.size() == 1 ? 0 : -1;
    }

    /** "It" with nothing chosen: she asks which one, or, if places weren't the subject any more, it isn't about them. */
    private static Move at(String action, String ref, List<Place> some, int chosen, boolean asked) {
        int k;
        if (ref.matches(IT)) {
            k = only(some, chosen);
            return k < 0 && !asked ? null : act(action, k);
        }
        String r = ref.replaceFirst("^the ", "").replaceFirst(" (?:one|place|spot|option)$", "").replaceFirst("^number ", "");
        k = switch (r) {
            case "first", "1st", "number", "one", "1", "top" -> 0;
            case "second", "2nd", "two", "to", "too", "2" -> 1;
            case "third", "3rd", "three", "3" -> 2;
            case "last" -> some.size() - 1;
            case "best", "best rated", "top rated", "highest rated" -> most(some, Comparator.comparingDouble(PlaceWords::score));
            default -> -2;                               // the closest: only the phone knows where it is
        };
        return k >= some.size() ? null : act(action, k);
    }

    private static int most(List<Place> some, Comparator<Place> by) {
        int best = 0;
        for (int k = 1; k < some.size(); k++) if (by.compare(some.get(k), some.get(best)) > 0) best = k;
        return best;
    }

    /** "The Chiwas one", "call Tacos Chiwas" -> "number 1". */
    private static String named(String t, List<Place> some, boolean asked) {
        List<String> names = new ArrayList<>();
        for (Place x : some) names.add(Rules.clean(x.name()).replaceFirst("^the ", ""));
        for (int k = 0; k < names.size(); k++) {
            String n = names.get(k);
            if (n.isEmpty() || names.indexOf(n) != names.lastIndexOf(n)) continue;       // three Starbucks: the name won't do
            String r = swap(t, n, k);
            if (!r.equals(t)) return r;
        }
        if (!asked) return t;
        for (int k = 0; k < names.size(); k++) {
            for (String w : names.get(k).split(" ")) {
                if (w.length() < 4 || COMMON.matcher(w).matches()) continue;
                boolean one = true;
                for (int j = 0; j < names.size(); j++) one &= j == k || !(" " + names.get(j) + " ").contains(" " + w + " ");
                String r = one ? swap(t, w, k) : t;
                if (!r.equals(t)) return r;
            }
        }
        return t;
    }

    private static String swap(String t, String name, int k) {
        return t.replaceFirst("(?<![\\w'])(?:the )?" + Pattern.quote(name) + "(?: (?:one|place))?(?![\\w'])", "number " + (k + 1));
    }
}
