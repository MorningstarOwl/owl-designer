import house.owl.nyx.brain.*;
/** What comes back from Hermes: the words to say and what is handed to the phone. */
public final class HermesExam {
    static int ok, n;
    static void is(Object got, Object want) { n++; if (java.util.Objects.equals(got, want)) ok++; else System.out.println("X got {" + got + "} wanted {" + want + "}"); }
    static String tool(String a) { Move m = HermesWords.handed(a); return m == null ? null : m.tool; }
    public static void main(String[] x) throws Exception {
        var r = HermesWords.reply("It came out in **2016**. Want me to send it?\n[[do: text Sam saying it came out in 2016. Want me to send it?]]");
        is(r.text(), "It came out in 2016. Want me to send it?"); is(r.action(), "text Sam saying it came out in 2016.");
        is(HermesWords.reply("[[do: text Sam are you coming tonight?]]").action(), "text Sam are you coming tonight?");
        is(HermesWords.reply("See [the page](https://a.b/c) at https://x.y/z now").text(), "See the page at now");
        is(HermesWords.reply("Hi 😘 [[do: call").text(), "Hi"); is(HermesWords.reply("Hi").action(), null);
        is(tool("text Sam saying hi"), "text"); is(tool("set a timer for 7 minutes"), "timer"); is(tool("take me to Rosa's Cafe"), "navigate");
        is(tool("turn off the kitchen lights"), null); is(tool("unlock the front door"), null); is(tool("read my messages"), null); is(tool("use Haiku"), null); is(tool("what's Jessica's number"), null);
        is(HermesWords.safe("my bank code is 482913 is that safe"), "my bank code is [number] is that safe"); is(HermesWords.safe("what happened in 1066"), "what happened in 1066");
        is(HermesWords.yes("Yes, please"), true); is(HermesWords.yes("yes but later"), false);
        for (String q : new String[]{"use qwen4", "switch to Qwen 4", "use Quen four", "go back to the Qwen4 model"}) is(HermesWords.model(q).str("which"), "qwen4");
        is(HermesWords.model("use Qwen").str("which"), "qwen"); is(HermesWords.name("qwen4-128k"), "Qwen4"); is(HermesWords.model("call Gwen"), null);
        for (String a : new String[]{"nyx.example.com/p/nyx", " https://NYX.example.com/p/nyx/ ", "https://nyx.example.com/p/nyx/v1/responses", "nyx.example.com/p/nyx/v1/"}) is(HermesWords.address(a), "https://nyx.example.com/p/nyx");
        for (String[] a : new String[][]{{"nyx.example.com", "my-nyx"}, {"nyx.example.com/", " /p/my-nyx/ "}, {"nyx.example.com/p/other", "my-nyx"}, {"nyx.example.com/p/my-nyx", ""}}) is(HermesWords.address(a[0], a[1]), "https://nyx.example.com/p/my-nyx");
        is(HermesWords.address("nyx.example.com", ""), "https://nyx.example.com"); is(HermesWords.address("nyx.example.com", "my nyx"), null); is(HermesWords.address("nyx.example.com", "../x"), null);
        is(HermesWords.agent("https://nyx.example.com/p/my-nyx"), "my-nyx"); is(HermesWords.agent("https://nyx.example.com"), ""); is(HermesWords.agent(null), "");
        is(HermesWords.address("nyx.example.com:8443"), "https://nyx.example.com:8443"); is(HermesWords.host("https://nyx.example.com:8443/p/a"), "nyx.example.com:8443"); is(HermesWords.host(null), null);
        for (String a : new String[]{"", "nyx", "http://nyx.example.com", "ftp://a.example.com", "https://me:pw@nyx.example.com", "nyx.example.com/?a=b", "nyx.example.com/../x", "nyx example.com", "nyx.example.com#x"}) is(HermesWords.address(a), null);
        is(HermesWords.model("use Haiku").str("which"), "haiku"); is(HermesWords.model("switch to the WiseOwl model").str("which"), "home"); is(HermesWords.model("use the flashlight"), null); is(HermesWords.model("try again"), null);
        is(HermesWords.model("switch to Gemini").str("which"), "gemini"); is(HermesWords.name("gemini-3.8-flash"), "Gemini 3.8 Flash");
        is(HermesWords.name("claude-haiku-5-5"), "Claude Haiku 5.5"); is(HermesWords.name("inkling-2-mini-64k"), "Inkling 2 Mini"); is(HermesWords.name("deepseek-v4.1-flash:cloud"), "Deepseek V4.1 Flash"); is(HermesWords.name("claude-sonnet-4-5-20250929"), "Claude Sonnet 4.5");
        is(HermesWords.door("unlock the front door"), "unlock");
        is(HermesWords.door("can you unlock the door please"), "unlock");
        is(HermesWords.door("Hey Nyx, unlock the front door"), "unlock");
        is(HermesWords.door("lock the front door"), "lock");
        is(HermesWords.door("lock up the house"), "lock");
        is(HermesWords.door("make sure the front door is locked"), "lock");
        is(HermesWords.door("please lock the door"), "lock");
        is(HermesWords.door("is the front door locked"), "state");
        is(HermesWords.door("is the door unlocked"), "state");
        is(HermesWords.door("did I lock the door"), "state");
        is(HermesWords.door("don't unlock the front door"), "state");
        is(HermesWords.door("check if the door is locked"), "state");
        is(HermesWords.door("never unlock the front door"), "state");
        is(HermesWords.door("was the front door unlocked"), "state");
        is(HermesWords.door("the door needs to be unlocked"), "state");
        is(HermesWords.door("lock the back door"), "other");
        is(HermesWords.door("unlock the garage door"), "other");
        is(HermesWords.door("is the side door locked"), "other");
        for (String l : java.nio.file.Files.readAllLines(java.nio.file.Path.of("tests/house.tsv"))) {
            if (l.startsWith("#")) continue;
            String[] w = l.split("\t"), got = {HermesWords.house(w[0])};
            if (!(got[0] == null ? "-" : got[0]).equals(w[1])) System.out.println("X " + w[0]);
            is(got[0] == null ? "-" : got[0], w[1]);
        }
        // nothing the phone does itself may be taken for the house
        for (java.io.File f : new java.io.File("tests").listFiles((d, k) -> k.endsWith(".tsv") && !k.equals("house.tsv")))
            for (String l : java.nio.file.Files.readAllLines(f.toPath())) {
                String[] w = l.split("\t");
                if (l.startsWith("#") || w.length < 2 || HermesWords.house(w[0]) == null || w[1].contains("not_yet") || w[1].matches("hermes|house|lock")) continue;
                System.out.println("X " + f.getName() + ": " + l);
                is("house", w[1]);
            }
        System.out.println(ok + " of " + n);
    }
}
