package house.owl.nyx.brain;

import java.time.LocalDate;
import java.util.Locale;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * What a question to a cloud model costs, by the companies' own price lists of 26 December 2026. An estimate, and rather too
 * high than too low: nothing is taken off for what they keep in their cache, or for free searches. Plain Java: tests/brains-exam.sh.
 */
public final class Prices {
    /** Dollars for a million tokens (so also millionths of a dollar for one). `known` is false for a model that isn't in this list: then it counts as the dearest of its kind. */
    public record Price(double in, double out, boolean known) {
    }

    public static final LocalDate AS_OF = LocalDate.of(2026, 12, 26);

    private Prices() {
    }

    /** "anthropic/claude-haiku-5.5", "claude-haiku-4-5-20251001" -> "claude-haiku-5-5", "claude-haiku-4-5". */
    private static String plain(String id) {
        return id.toLowerCase(Locale.US).replaceFirst("^.*/", "").replaceFirst(":.*$", "").replace('.', '-').replaceFirst("-20\\d{6}$", "");
    }

    public static Price of(String id, LocalDate day) {
        String s = plain(id);
        if (s.startsWith("claude")) return claude(s);
        if (s.startsWith("gpt")) return gpt(s);
        if (s.startsWith("gemini")) return gemini(s, !day.isBefore(LocalDate.of(2027, 1, 1)));
        return new Price(10, 50, false);
    }

    private static Price at(double in, double out) {
        return new Price(in, out, true);
    }

    private static Price claude(String s) {
        return switch (s) {
            case "claude-haiku-5-5" -> at(.1, .5);
            case "claude-haiku-4-5" -> at(1, 5);
            case "claude-sonnet-5", "claude-sonnet-5-5", "claude-sonnet-5-6" -> at(2, 10);
            case "claude-sonnet-4", "claude-sonnet-4-5", "claude-sonnet-4-6" -> at(3, 15);
            case "claude-opus-5-5", "claude-opus-5-6" -> at(4, 20);
            case "claude-opus-5", "claude-opus-4-5", "claude-opus-4-6", "claude-opus-4-7", "claude-opus-4-8" -> at(5, 25);
            case "claude-opus-4", "claude-opus-4-1" -> at(15, 75);
            case "claude-fable-5-2" -> at(8, 40);
            case "claude-fable-5", "claude-fable-5-1" -> at(10, 50);
            default -> new Price(15, 75, false);
        };
    }

    private static Price gpt(String s) {
        return switch (s) {
            case "gpt-6-luna" -> at(.1, .5);
            case "gpt-6-1-terra" -> at(1, 5);
            case "gpt-6-2-sol" -> at(2, 10);
            case "gpt-6-3-astra" -> at(8, 40);
            default -> new Price(8, 40, false);
        };
    }

    private static Price gemini(String s, boolean next) {
        return switch (s) {
            case "gemini-3-8-flash" -> next ? at(1.5, 7.5) : at(.75, 3.75);
            case "gemini-3-5-flash-lite" -> at(.3, 2.5);
            case "gemini-3-1-flash-lite" -> at(.25, 1.5);
            case "gemini-3-1-pro-preview" -> at(2, 12);
            case "gemini-4-carbon" -> at(4, 20);
            case "gemini-4-neon" -> at(3, 15);
            case "gemini-helium", "gemini-4-hydrogen" -> at(1.5, 7.5);
            default -> new Price(4, 20, false);
        };
    }

    /** One search on the web by the company itself, in millionths of a dollar. */
    static long search(String id) {
        return plain(id).startsWith("gemini") ? 14_000 : 10_000;
    }

    /** In millionths of a dollar, rounded up. */
    public static long cost(String id, LocalDate day, long in, long out, int searches) {
        Price p = of(id, day);
        return (long) Math.ceil(in * p.in + out * p.out - 1e-6) + searches * search(id);
    }

    /** "$0.42", "less than 1 cent", "$0". */
    public static String dollars(long micro) {
        return micro <= 0 ? "$0" : micro < 10_000 ? "less than 1 cent" : String.format(Locale.US, "$%.2f", micro / 1e6);
    }

    /** "Quick" or "Smarter" for the two worth offering of each company, else null. The newest of each kind is picked by `newer`. */
    public static String kind(String id) {
        String s = plain(id);
        if (s.matches("claude-haiku-.*|gpt-.*-luna|gemini-\\d(?:-\\d)?-flash")) return "Quick";
        return s.matches("claude-sonnet-.*|gpt-.*-sol|gemini-\\d+-carbon") ? "Smarter" : null;
    }

    private static final Pattern NUMBER = Pattern.compile("(?<=-)(\\d{1,2})(?:-(\\d{1,2}))?(?=-|$)");

    /** The version in a name, to compare: 5.6 -> 506. */
    public static int version(String id) {
        Matcher m = NUMBER.matcher(plain(id));
        return m.find() ? Integer.parseInt(m.group(1)) * 100 + (m.group(2) == null ? 0 : Integer.parseInt(m.group(2))) : 0;
    }
}
