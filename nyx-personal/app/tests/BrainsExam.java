import house.owl.nyx.brain.*;
import java.time.LocalDate;
import java.util.*;
/** Prices, keys, which models are offered, and sources in an answer. */
public class BrainsExam {
    static int n, ok;
    static void t(String what, Object got, Object want) { n++; if (Objects.equals(got, want)) ok++; else System.out.println("X " + what + ": " + got + ", not " + want); }
    public static void main(String[] a) {
        LocalDate d = LocalDate.of(2026, 12, 27), j = LocalDate.of(2027, 1, 1);
        t("haiku", Prices.cost("claude-haiku-5-5", d, 10_000, 1_000, 0), 1_500L);
        t("haiku and a search", Prices.cost("claude-haiku-5-5", d, 10_000, 1_000, 2), 21_500L);
        t("openrouter's spelling", Prices.of("anthropic/claude-haiku-5.5", d).in(), .1);
        t("dated", Prices.of("claude-haiku-4-5-20251001", d).in(), 1.0);
        t("flash now", Prices.of("gemini-3.8-flash", d).out(), 3.75); t("flash next year", Prices.of("gemini-3.8-flash", j).out(), 7.5);
        t("gemini search", Prices.cost("gemini-helium", d, 0, 0, 1), 14_000L);
        for (String s : "claude-opus-9 claude-new-6 gpt-7-luna gemini-5-xenon grok-9".split(" ")) t(s + " unknown", Prices.of(s, d).known(), false);
        t("an unknown one isn't cheap", Prices.of("claude-haiku-6", d).in() >= 10, true);
        t("rounded up", Prices.cost("claude-haiku-5-5", d, 1, 0, 0), 1L);
        t("$", Prices.dollars(0) + Prices.dollars(9_999) + Prices.dollars(420_000), "$0less than 1 cent$0.42");
        t("version", List.of(Prices.version("claude-opus-5-6"), Prices.version("claude-opus-5"), Prices.version("gpt-6.2-sol"), Prices.version("gemini-4-carbon"), Prices.version("claude-haiku-4-5-20251001")), List.of(506, 500, 602, 400, 405));
        t("kinds", List.of(Prices.kind("claude-haiku-5-5"), Prices.kind("gpt-6-luna"), Prices.kind("gemini-3.8-flash"), Prices.kind("claude-sonnet-5-6"), Prices.kind("gpt-6.2-sol"), Prices.kind("gemini-4-carbon")), List.of("Quick", "Quick", "Quick", "Smarter", "Smarter", "Smarter"));
        t("no kind", Prices.kind("gemini-3.5-flash-lite"), null);
        String x = "x".repeat(40);
        t("claude key", CloudWords.wrongKey("claude", "sk-ant-api03-" + x), null); t("openai key", CloudWords.wrongKey("openai", "sk-proj-" + x), null); t("gemini key", CloudWords.wrongKey("gemini", "AIza" + x), null); t("gemini, new kind", CloudWords.wrongKey("gemini", "AQ." + x), null);
        for (String[] w : new String[][]{{"openai", "sk-ant-api03-" + x}, {"claude", "sk-proj-" + x}, {"gemini", "sk-ant-" + x}, {"gemini", "sk-" + x}, {"claude", "AIza" + x}, {"claude", "sk-ant-"}, {"openai", "hello"}, {"claude", x}, {"gemini", "AIza " + x}, {"openai", "sk-" + x + "\nHost: a"}}) t("refused " + w[0], CloudWords.wrongKey(w[0], w[1]) != null, true);
        for (String s : "claude-opus-5-6 claude-haiku-4-5-20251001 claude-fable-5-2 claude-sonnet-6".split(" ")) t(s, CloudWords.fits("claude", s), true);
        for (String s : "claude-3-5-sonnet-20241022 claude-opus-4-20250514 claude-instant".split(" ")) t(s, CloudWords.fits("claude", s), false);
        for (String s : "gpt-6-luna gpt-6.1-terra gpt-6.2-sol gpt-6.3-astra gpt-7-luna".split(" ")) t(s, CloudWords.fits("openai", s), true);
        for (String s : "gpt-4o gpt-5 gpt-image-2 gpt-6-luna-audio gpt-6-sol-2026-10-01 whisper-1 text-embedding-3-small".split(" ")) t(s, CloudWords.fits("openai", s), false);
        for (String s : "gemini-3.8-flash gemini-3.5-flash-lite gemini-3.1-pro-preview gemini-4-carbon gemini-helium".split(" ")) t(s, CloudWords.fits("gemini", s), true);
        for (String s : "gemini-2.5-flash gemini-flash-latest gemini-3.1-flash-image-preview gemini-3-pro-image-preview gemini-embedding-001 gemini-3.8-flash-tts nano-banana-3 gemma-4".split(" ")) t(s, CloudWords.fits("gemini", s), false);
        CloudWords.Source p = new CloudWords.Source("P", "https://www.p.org/a?b"), q = new CloudWords.Source("Q", "https://q.net");
        t("site", p.site() + " " + q.site(), "p.org q.net");
        List<CloudWords.Source> s = new ArrayList<>();
        String c = CloudWords.cite("Owls fly. They hoot. Bye.", List.of(new CloudWords.Cite(10, 20, q, false), new CloudWords.Cite(0, 9, p, false), new CloudWords.Cite(10, 20, p, false), new CloudWords.Cite(10, 20, q, false)), s);
        t("shown", CloudWords.shown(c), "Owls fly.¹ They hoot.²\u2009¹ Bye."); t("spoken", CloudWords.spoken(c), "Owls fly. They hoot. Bye."); t("nothing said", CloudWords.spoken(null), null); t("sources", s, List.of(p, q));
        s.clear(); String o = "Owls 🦉 fly ([p.org](https://www.p.org/a?b)). Bye.";
        int from = o.indexOf(" ("), to = o.indexOf(")).") + 2; int f = o.codePointCount(0, from + 1), e = o.codePointCount(0, to);
        t("openai's", CloudWords.shown(CloudWords.cite(o, List.of(new CloudWords.Cite(CloudWords.fromPoints(o, f), CloudWords.fromPoints(o, e), p, true)), s)), "Owls 🦉 fly¹. Bye.");
        s.clear(); t("nonsense places", CloudWords.cite("Hi", List.of(new CloudWords.Cite(-1, 2, p, false), new CloudWords.Cite(0, 9, p, false), new CloudWords.Cite(0, 2, new CloudWords.Source("J", "javascript:alert(1)"), false)), s) + s.size(), "Hi0");
        t("marks survive cleaning", CloudWords.shown(HermesWords.reply("**Owls** fly." + CloudWords.mark(1) + "\n[[do: text Sam owls fly]]").text()), "Owls fly.¹");
        t("bytes", List.of(CloudWords.fromBytes("é🦉b", 2), CloudWords.fromBytes("é🦉b", 6), CloudWords.fromBytes("é🦉b", 7), CloudWords.fromBytes("é🦉b", 3), CloudWords.fromBytes("é🦉b", 9), CloudWords.fromBytes("", 0), CloudWords.fromBytes("a", -1)), List.of(1, 3, 4, -1, -1, 0, -1));
        t("points", CloudWords.fromPoints("ab", 3), -1); t("eleven", CloudWords.small(11), "¹¹");
        for (String w : "use my claude key|switch to chatgpt|use gpt|use openai".split("\\|")) t(w, HermesWords.model(w) != null, true);
        t("chatgpt", String.valueOf(HermesWords.model("switch to ChatGPT").str("which")), "gpt"); t("own", String.valueOf(HermesWords.model("use my Claude key").str("which")), "own claude");
        for (String w : "how much have I spent on AI this month|what have you cost me this month|how much of my AI budget is left|how much have you spent".split("\\|")) t(w, HermesWords.model(w) == null ? null : HermesWords.model(w).str("which"), "spend");
        for (String w : "how much have I spent on groceries|how much does a puppy cost|what is my budget|how much is the new iPhone".split("\\|")) t(w, HermesWords.model(w), null);
        for (String u : "http://127.0.0.1:11434/v1 http://localhost:1234 https://192.168.1.5/v1 http://[::1]:80/v1 http://10.0.0.2 http://nas.local:8080/v1 http://172.20.0.1/".split(" ")) t("near " + u, ModelList.near(u), true);
        for (String u : "https://ollama.com/v1 https://api.openai.com http://127.0.0.1.evil.com/v1 http://localhost@evil.com http://192.168.1.5.nip.io http://172.40.0.1 http://10.evil.com http://localhost:80@evil.com/".split(" ")) t("far " + u, ModelList.near(u), false);
        t("no address", ModelList.near(null), false);
        ModelList.Shop home = new ModelList.Shop("ollama-launch", "Ollama", true, false, List.of("nomic-embed-text", "giant-9", "qwen4-128k", "qwen4-128k:latest", "small-1", "kimi:cloud"), Set.of("giant-9")),
                ant = new ModelList.Shop("anthropic", "Anthropic", false, false, List.of("claude-opus-5-6", "claude-sonnet-5-5", "claude-sonnet-5-6", "claude-haiku-5-5", "claude-haiku-4-5-20251001"), Set.of()),
                router = new ModelList.Shop("openrouter", "OpenRouter", false, false, List.of("anthropic/claude-haiku-5.5"), Set.of()), own = new ModelList.Shop("own:openai", "OpenAI, your key", false, true, List.of("gpt-6-luna", "gpt-6.2-sol", "gpt-6.3-astra"), Set.of());
        List<String> list = new ArrayList<>(), top = new ArrayList<>();
        for (ModelList.Item i : ModelList.of(List.of(router, ant, home, own), "ollama-launch", "qwen4-128k")) { list.add(i.id()); if (i.first()) top.add(i.id()); if (i.id().equals("kimi:cloud")) t("their cloud isn't home", i.home() + " " + (i.note() != null), "false true"); if (i.id().equals("giant-9")) t("warned", i.note() != null, true); }
        t("short list", top, List.of("qwen4-128k", "claude-haiku-5-5", "claude-sonnet-5-6", "gpt-6-luna", "gpt-6.2-sol"));
        t("order", list, List.of("qwen4-128k", "claude-haiku-5-5", "claude-sonnet-5-6", "gpt-6-luna", "gpt-6.2-sol", "small-1", "giant-9", "gpt-6.3-astra", "claude-opus-5-6", "claude-sonnet-5-5", "claude-haiku-4-5-20251001", "anthropic/claude-haiku-5.5", "kimi:cloud"));
        t("only a key", ModelList.of(List.of(own), null, null).size(), 3); t("nothing", ModelList.of(List.of(), null, null), List.of());
        t("a big one is never the first pick", ModelList.of(List.of(new ModelList.Shop("o", "O", true, false, List.of("giant-9"), Set.of("giant-9"))), "o", "giant-9").get(0).first(), false);
        System.out.println("brains " + ok + "/" + n); if (ok < n) System.exit(1);
    }
}
