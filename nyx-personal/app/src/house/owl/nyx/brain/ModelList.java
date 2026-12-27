package house.owl.nyx.brain;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;

/** From what Hermes and the companies say they have to what is worth showing, in order. Plain Java: tests/brains-exam.sh. */
public final class ModelList {
    /** What one provider has. `home`: it runs on a computer of yours; `own`: with a key of yours, straight from the phone. */
    public record Shop(String slug, String name, boolean home, boolean own, List<String> ids, Set<String> big) {
    }

    /** `note` is a warning or null; `first`: on the short list; `kind`: "Quick", "Smarter" or null. */
    public record Item(Shop shop, String id, boolean home, String note, boolean first, String kind) {
    }

    private ModelList() {
    }

    /** An address in your own house, so nothing sent there leaves it. Anything else, or none, counts as the cloud. */
    public static boolean near(String url) {
        if (url == null) return false;
        String h = url.toLowerCase(Locale.US).replaceFirst("^https?://", "").replaceFirst("[/?#].*$", "");
        if (h.contains("@")) return false;
        h = h.startsWith("[") ? h.replaceFirst("\\].*$", "]") : h.replaceFirst(":\\d+$", "");
        return h.matches("localhost|\\[::1\\]|127\\.\\d+\\.\\d+\\.\\d+|10\\.\\d+\\.\\d+\\.\\d+|192\\.168\\.\\d+\\.\\d+|172\\.(?:1[6-9]|2\\d|3[01])\\.\\d+\\.\\d+|[a-z0-9-]+\\.local");
    }

    private static final String TOO_BIG = "Too big for your home computer's graphics memory: slow, and it can crash it", ELSEWHERE = "Through Ollama's cloud; not for anything personal";

    /** `now`: what Hermes uses by itself, on the short list when it is at home. */
    public static List<Item> of(List<Shop> shops, String nowSlug, String nowId) {
        List<Item> out = new ArrayList<>();
        for (Shop s : shops) {
            Set<String> ids = new HashSet<>(s.ids), seen = new HashSet<>();
            for (String id : s.ids) {
                String l = id.toLowerCase(Locale.US);
                if (l.matches(".*(?:embed|whisper|rerank|-ocr|-tts|-image|-audio|imagen|veo|lyria|live-|robotics|computer-use|nano-banana|dall-e|sora|realtime|transcribe|moderation).*") || !seen.add(id)) continue;
                if (id.endsWith(":latest") && ids.contains(id.substring(0, id.length() - 7))) continue;
                boolean cloud = l.endsWith(":cloud") || l.endsWith("-cloud"), home = s.home && !cloud;
                out.add(new Item(s, id, home, s.home && cloud ? ELSEWHERE : s.big.contains(id) ? TOO_BIG : null, false, home ? null : Prices.kind(id)));
            }
        }
        // the short list: what Hermes uses now, or the first at home, then of each company the newest quick one and the newest smarter one
        Set<Item> first = new HashSet<>();
        Item home = null;
        for (Item i : out) if (i.home && i.note == null && (home == null || i.shop.slug.equals(nowSlug) && i.id.equals(nowId))) home = i;
        if (home != null) first.add(home);
        for (Shop s : shops) {
            if (!s.own && !s.slug.matches("anthropic|openai(?:-api)?|gemini|google")) continue;       // the others sell the same ones again
            for (String kind : new String[]{"Quick", "Smarter"}) {
                Item best = null;
                for (Item i : out) if (i.shop == s && kind.equals(i.kind) && !i.id.matches(".*-\\d{8}$") && (best == null || Prices.version(i.id) > Prices.version(best.id))) best = i;
                if (best != null) first.add(best);
            }
        }
        List<Item> all = new ArrayList<>();
        for (Item i : out) all.add(first.contains(i) ? new Item(i.shop, i.id, i.home, i.note, true, i.kind) : i);
        // the quick one, which is also the cheap one, before the smarter one; sorting keeps the order they came in for the rest
        all.sort(Comparator.comparingInt((Item i) -> i.first ? shops.indexOf(i.shop) * 2 + ("Smarter".equals(i.kind) ? 1 : 0) : 0));
        all.sort(Comparator.comparingInt(i -> i.first && i.home ? 0 : i.first && !i.shop.own ? 1 : i.first ? 2 : i.home ? i.note == null ? 3 : 4 : i.shop.own ? 5 : i.shop.home ? 8 : i.shop.slug.matches("anthropic|openai|gemini") ? 6 : 7));
        return all;
    }
}
