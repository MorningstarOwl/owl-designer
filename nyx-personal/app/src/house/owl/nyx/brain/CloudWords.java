package house.owl.nyx.brain;

import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * The parts of talking to Claude, ChatGPT and Gemini with your own key that need no network: whose key it is, which of their models
 * can hold a conversation, and where in an answer a source belongs. Plain Java: tests/brains-exam.sh.
 */
public final class CloudWords {
    public static final String CLAUDE = "claude", OPENAI = "openai", GEMINI = "gemini";
    public static final List<String> ALL = List.of(CLAUDE, OPENAI, GEMINI);

    /** A page she used. */
    public record Source(String title, String url) {
        /** "nytimes.com". */
        public String site() {
            return url.replaceFirst("^https?://(?:www\\.)?", "").replaceFirst("[/?#:].*$", "");
        }
    }

    /** Text [start, end) that rests on a source; `cut` when those characters only name the source and go. */
    public record Cite(int start, int end, Source source, boolean cut) {
    }

    private CloudWords() {
    }

    public static String name(String who) {
        return switch (who) {
            case CLAUDE -> "Claude";
            case OPENAI -> "ChatGPT";
            default -> "Gemini";
        };
    }

    public static String company(String who) {
        return switch (who) {
            case CLAUDE -> "Anthropic";
            case OPENAI -> "OpenAI";
            default -> "Google";
        };
    }

    /** Null when it can be that company's key; else what is wrong with it. A key pasted in the wrong box must not go to another company. */
    public static String wrongKey(String who, String key) {
        String of = key.startsWith("sk-ant-") ? CLAUDE : key.startsWith("sk-") ? OPENAI : key.startsWith("AIza") || key.startsWith("AQ.") ? GEMINI : null;
        if (of != null && !of.equals(who)) return "That looks like a key from " + company(of);
        if (!key.matches("[\\w.-]{20,300}") || of == null && !who.equals(GEMINI)) return "That isn't a whole key from " + company(who);
        return null;
    }

    /** Can this one hold a conversation the way she asks for it? Their lists also have models for pictures, sound and code. */
    public static boolean fits(String who, String id) {
        String s = id.toLowerCase(Locale.US);
        return switch (who) {
            case CLAUDE -> s.matches("claude-[a-z]+-\\d.*") && Prices.version(s) >= 405;
            case OPENAI -> s.matches("gpt-\\d+(?:\\.\\d+)?(?:-(?:luna|terra|sol|astra))") && Prices.version(s) >= 600;
            default -> s.matches("gemini-(?:\\d+(?:\\.\\d+)?-)?[a-z]+(?:-lite)?(?:-preview)?") && !s.matches(".*(?:image|tts|audio|live|embedding|robotics|computer|latest|omni).*") && (s.equals("gemini-helium") || Prices.version(s) >= 301);
        };
    }

    // ------------------------------------------------------------------ sources

    /** One character for source number n, 1 to 99, which no answer has by itself. It is shown as a small number and never spoken. */
    private static final char FIRST = '\uE100';

    public static char mark(int n) {
        return (char) (FIRST + n);
    }

    /** The number of a mark, or 0. */
    public static int number(char c) {
        return c > FIRST && c < FIRST + 100 ? c - FIRST : 0;
    }

    /** For her voice; null when she says nothing. */
    public static String spoken(String s) {
        return s == null ? null : s.replaceAll(" ?[\uE101-\uE163]+", "");
    }

    /** For the screen: "¹". */
    public static String shown(String s) {
        StringBuilder b = new StringBuilder();
        for (int k = 0; k < s.length(); k++) {
            int n = number(s.charAt(k));
            if (n == 0) b.append(s.charAt(k));
            else {
                if (k > 0 && number(s.charAt(k - 1)) > 0) b.append('\u2009');
                b.append(small(n));
            }
        }
        return b.toString();
    }

    public static String small(int n) {
        StringBuilder b = new StringBuilder();
        for (char c : String.valueOf(n).toCharArray()) b.append("⁰¹²³⁴⁵⁶⁷⁸⁹".charAt(c - '0'));
        return b.toString();
    }

    /** Puts a mark where each source belongs, and lists the sources in that order. A page used twice keeps its number. */
    public static String cite(String text, List<Cite> cites, List<Source> into) {
        List<Cite> all = new ArrayList<>(cites);
        all.removeIf(c -> c.start < 0 || c.end < c.start || c.end > text.length() || !c.source.url.matches("(?i)https?://\\S+"));
        all.sort((a, b) -> a.end != b.end ? Integer.compare(a.end, b.end) : Integer.compare(a.start, b.start));
        StringBuilder b = new StringBuilder();
        int at = 0;
        for (Cite c : all) {
            int n = 0;
            for (int k = 0; k < into.size(); k++) if (into.get(k).url.equals(c.source.url)) n = k + 1;
            if (n == 0) {
                if (into.size() >= 99) continue;
                into.add(c.source);
                n = into.size();
            }
            int stop = Math.max(at, c.cut ? c.start : c.end);
            b.append(text, at, stop);
            if (c.cut) while (b.length() > 0 && b.charAt(b.length() - 1) == ' ') b.setLength(b.length() - 1);
            at = Math.max(at, c.end);
            // twice the same number in a row says nothing more
            int back = b.length() - 1;
            boolean there = false;
            while (back >= 0 && number(b.charAt(back)) > 0) there |= number(b.charAt(back--)) == n;
            if (!there) b.append(mark(n));
        }
        return b.append(text.substring(at)).toString();
    }

    /** OpenAI counts whole characters, where Java counts some twice. */
    public static int fromPoints(String s, int points) {
        return points < 0 || points > s.codePointCount(0, s.length()) ? -1 : s.offsetByCodePoints(0, points);
    }

    /** Google counts bytes. -1 when that isn't the edge of a character. */
    public static int fromBytes(String s, int bytes) {
        int at = 0;
        for (int k = 0; k <= s.length(); ) {
            if (at == bytes) return k;
            if (k == s.length() || at > bytes) return -1;
            int p = s.codePointAt(k);
            at += p < 0x80 ? 1 : p < 0x800 ? 2 : p < 0x10000 ? 3 : 4;
            k += Character.charCount(p);
        }
        return -1;
    }

    /** Roughly how many tokens that is, for when nobody says: rather too many. */
    public static long tokens(String s) {
        return s.getBytes(StandardCharsets.UTF_8).length / 3 + 1;
    }
}
