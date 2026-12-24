package house.owl.nyx.brain;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * A name her voice's dictionary lacks, respelled in syllables it has: "marzano" -> "mar sah noh". Rough, but a name; the
 * other way is to spell it letter by letter. Spanish and Italian names read as written, which suits most of the gaps.
 */
public final class Names {
    private static final String ON = "(?:sch|scr|shr|spl|spr|squ|str|thr|tch|bl|br|ch|cl|cr|dr|fl|fr|gh|gl|gr|kl|kn|kr|ll|ph|pl|pr|qu|rr|sc|sh|sk|sl|sm|sn|sp|st|sw|th|tr|ts|tw|wh|wr|[bcdfghjklmnpqrstvwxyz])",
            VO = "(?:augh|eau|igh|oo|ee|ea|ou|ow|oi|oy|au|aw|ai|ay|ei|ey|ie|oa|ue|[aeiouy])";
    private static final Pattern SYLLABLE = Pattern.compile("(" + ON + "?)(" + VO + ")((?:(?!" + ON + VO + ")[bcdfghjklmnpqrstvwxyz])*)");
    private static final Map<String, String[]> OPEN = Map.ofEntries(e("a", "ah a uh ar"), e("e", "eh ay e ey ee"), e("i", "ee e ea i"), e("o", "oh oe o ow"), e("u", "oo ue ew u"),
            e("y", "ee y ie"), e("ie", "ee ie ey e i"), e("ei", "ay ey ei"), e("augh", "aw ah"), e("ou", "oo ou ow"), e("ai", "ai ay y"), e("ue", "ue oo ay"));
    private static final Map<String, String[]> SHUT = Map.ofEntries(e("a", "a ah"), e("e", "e eh ea u"), e("i", "i ee ea"), e("o", "o oh oa"), e("u", "u oo"), e("y", "i y"), e("ai", "ai a"));
    private static final Map<String, String[]> FIRST = Map.ofEntries(e("c", "k c"), e("rr", "r"), e("ll", "y l"), e("x", "z s"), e("ph", "f"), e("gh", "g"), e("kn", "n"), e("wr", "r"),
            e("wh", "w wh"), e("sc", "sk sc"), e("z", "z s"), e("ts", "ts s"), e("sch", "sh sk"), e("kl", "cl"), e("kr", "cr"), e("cr", "cr kr"), e("tch", "ch"), e("k", "k c"), e("q", "k"));

    private Names() {
    }

    private static Map.Entry<String, String[]> e(String k, String v) {
        return Map.entry(k, v.split(" "));
    }

    /** The name in known syllables, or null when it can't be done, or looks like initials. */
    public static String say(String name, Set<String> known) {
        if (name.length() < 4 || name.equals(name.toUpperCase(java.util.Locale.US)) || !name.matches("[A-Za-z']+")) return null;
        String w = name.toLowerCase(java.util.Locale.US).replace("'", "");
        w = w.replaceAll("([bcdfgkmnpstz])\\1", "$1").replaceFirst("(?<=[^aeiouyl])le?(s?)$", "el$1");
        if (w.length() > 4 && !w.endsWith("se") && !w.endsWith("ce")) w = w.replaceFirst("(?<=[aeiou][bdfgkmnpstz])e$", "");
        List<String> out = new ArrayList<>();
        List<String[]> parts = new ArrayList<>();
        Matcher m = SYLLABLE.matcher(w);
        for (int i = 0; i < w.length(); ) {
            if (m.find(i) && m.start() == i) {
                parts.add(new String[]{m.group(1), m.group(2), m.group(3)});
                i = m.end();
            } else {
                if (!parts.isEmpty()) parts.get(parts.size() - 1)[2] += w.charAt(i);
                i++;                                     // "qdoba": the q goes
            }
        }
        for (String[] p : parts) {
            String s = piece(p[0], p[1], p[2], known);
            if (s == null) return null;
            out.add(s);
        }
        return out.isEmpty() ? null : String.join(" ", out);
    }

    private static String piece(String a, String v, String c, Set<String> known) {
        boolean soft = "eiy".indexOf(v.charAt(0)) >= 0;
        String[] first = soft && a.equals("c") ? new String[]{"s", "c"} : soft && a.equals("sc") ? new String[]{"s", "sc"} : FIRST.getOrDefault(a, new String[]{a});
        List<String> last = new ArrayList<>(List.of(c));
        if (c.endsWith("k") || c.endsWith("c")) last.add(c.substring(0, c.length() - 1) + "ck");
        if (c.length() == 1 && "zsflr".contains(c)) last.add(c + c);
        if (c.length() > 1) last.add(c.substring(0, c.length() - 1));
        if (!c.isEmpty()) last.add(c + "e");
        for (String x : first)
            for (String y : (c.isEmpty() ? OPEN : SHUT).getOrDefault(v, new String[]{v}))
                for (String z : last) if ((x + y + z).length() > 1 && known.contains(x + y + z)) return x + y + z;
        return c.isEmpty() ? null : piece(a, v, "", known);
    }
}
