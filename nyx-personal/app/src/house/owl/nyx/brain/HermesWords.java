package house.owl.nyx.brain;

import java.util.Locale;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * What goes to Hermes and what comes back: which questions skip the phone's small model, "use Haiku", the one line by
 * which Hermes hands something to the phone, and an answer made fit to be spoken. Plain Java: tests/hermes.tsv.
 */
public final class HermesWords {
    /** An answer: what she says, and the request it hands to the phone, or null. */
    public record Reply(String text, String action) {
    }

    private HermesWords() {
    }

    private static final Pattern SWITCH = Pattern.compile("^(?:use|switch to|change to|try|go (?:back )?to|switch back to) (?:the |your )?(.+?)(?: (?:model|brain))?$");
    private static final Pattern NAMES = Pattern.compile("\\b(?:inkling|haiku|sonnet|opus|fable|claude|deep ?seek|ergo|mistral|nemotron|qwen4?|gemini|gpt|chat ?gpt)\\b|^(?:my )?(?:own )?(?:open ?ai|anthropic|google)(?: ai)?(?: api)?(?: key)?$");
    private static final Pattern SPENT = Pattern.compile("^how much (?:have|did|do) (?:i|we|you) (?:spent?|cost)(?: me)?(?: (?:on|for) (?:ai|you|nyx|(?:the )?(?:cloud|models?|cloud models?|claude|gemini|chat ?gpt)))?(?: (?:so far|this month|so far this month))?$"
            + "|^(?:what|how much) (?:have|did|do) you cost(?: me)?(?: (?:so far|this month))?$|^how much (?:is left )?(?:of )?(?:my |the )?(?:ai|cloud|model) (?:budget|limit)(?: (?:is|do i have) left)?$");
    private static final Pattern WHICH = Pattern.compile("^(?:what|which)(?:'s| is)? (?:your )?(?:model|brain)\\b.*|^(?:what|which) (?:model|brain) are you.*|^(?:show|change|pick|choose|switch) (?:me )?(?:your |the )?(?:models?|brain)$");
    /** Questions, and asking for words: the small model guesses at these, so they go straight to Hermes. */
    private static final Pattern ASKS = Pattern.compile("^(?:who|whose|what|what's|whats|when|when's|where|where's|why|why's|how|how's|which|is|are|was|were|does|did|do|can|could|should|would|will|has|have)\\b.*"
            + "|^(?:tell me|explain|describe|define|look up|search|google|find out|compare|recommend|suggest|give me|write|draft|summari[sz]e|translate|convert|calculate|solve|spell|teach me|help me|come up with|brainstorm|name|list|remember|forget)\\b.*");
    /** About her, or how someone is: conversation. A question about these still goes to Hermes, but only when the phone has nothing better. */
    private static final Pattern PHONEY = Pattern.compile("\\b(?:my (?:phone|battery|calendar|day|schedule|messages?|texts?|alarms?|timers?)|flashlight|volume|too (?:loud|quiet|dark)|(?:can't|cannot) (?:hear|see))\\b");

    private static final Pattern QUESTION = Pattern.compile("^(?:who|what|when|where|why|how|which|is|are|was|were|does|did|do|can|could|should|would|will|has|have)");
    private static final Pattern MINE = Pattern.compile("\\b(?:i|i'm|i'll|i've|me|my|mine|you|your|we|us|our|nearby|near here|around here|close by)\\b");

    /** Know-how and opinions, though they say "I" or "you". "How do I get to…" is directions. */
    private static final Pattern KNOW = Pattern.compile("^how (?:do|does|can|should|would) (?:i|you|we|one) (?!(?:get|go|drive|walk) (?:home|to|there|back|from)\\b)|^how (?:long|much|many|often) (?:do|does|should|would|can) (?:i|you|we|it)\\b"
            + "|^why\\b|^what (?:should|could|can|would) (?:i|we) (?:make|cook|bake|wear|give|buy|watch|read|write|say|name|get|do|bring|serve)\\b|^(?:do|did|are|would|will|can) you (?:like|love|think|know|believe|feel|dream|ever|want|a|an|real|human|happy|sleep|eat)\\b|^what(?:'s| is| are) (?:you|your)\\b");
    private static final Pattern HELLO = Pattern.compile("^(?:good (?:morning|afternoon|evening|night)|hi|hello|hey there|merry christmas|happy new year)\\b(?!.*\\b(?:alarm|wake|timer|text|call|tell)\\b)");
    private static final Pattern FIRST = Pattern.compile("^(?:look up|find out|read up on|research) (?!.*\\b(?:near|nearby|around here|closest|nearest|close by|directions|numbers?|address|restaurants?|stores?|shops?|hours)\\b)"
            + "|^what(?:'s| is|'re| are) (?:the |a |an )?(?:best|good|easiest|right|quickest|proper|time difference)\\b(?: ways?)? (?:between|to) (?!(?:get|go|drive|walk|eat|stay|shop|park)\\b)"
            + "|^what(?:'s| is)? (?:the )?(?:time|day|date)(?: is it| it is)?(?: right now| now)? in (?!the\\b|\\d|an? |one |two |three |five |ten )\\S");

    /** Even before the rules, once Hermes is there: "look up hiking boots" isn't a place, "the time in Tokyo" isn't yours. */
    public static boolean first(String heard) {
        return FIRST.matcher(PhoneRules.bare(heard)).find();
    }

    /** "use Haiku" -> a "model" move; "which model are you using" -> the same without a name; else null. */
    public static Move model(String heard) {
        String t = PhoneRules.bare(heard);
        if (WHICH.matcher(t).matches()) return new Move("model");
        if (SPENT.matcher(t).matches()) return new Move("model").arg("which", "spend");
        Matcher m = SWITCH.matcher(t);
        if (!m.matches()) return null;
        String which = m.group(1).replaceAll("\\b(?:qwen|quen|kwen)(?: ?(?:4|four))\\b", "qwen4").replaceAll("\\b(?:quen|kwen)\\b", "qwen");     // as it is heard
        if (which.matches("(?:wise ?owl|home|local|private)(?:'s)?(?: one)?")) return new Move("model").arg("which", "home");
        if (!NAMES.matcher(which).find()) return null;
        boolean own = which.matches("(?:my |own )?(?:own )?.* key") || t.matches(".*\\bmy (?:own )?.* key$");
        which = which.replaceAll("\\b(?:chat ?gpt|open ?ai)\\b", "gpt").replace("anthropic", "claude").replace("google", "gemini").replaceAll("\\b(?:my|own|api|key|a|ai|with)\\b", " ").replaceAll(" +", " ").strip();
        return new Move("model").arg("which", own ? "own " + which : which);
    }

    private static final String ROOM = "(?:living room|bedroom|kitchen|hallway|foyer|entry ?way|bathroom|office|basement|dining room|laundry room)";
    private static final String THING = "(?:lights?|lamps?|chandelier|(?:christmas |xmas )tree|thermostats?|heat|heater|heating|furnace|air conditioning|air conditioner|a ?c|fans?|sprinklers?|humidifier|terrarium"
            + "|tv|tvs|television|speakers?|dryer|washer|washing machine|laundry|fridge|refrigerator|freezer|blinds|curtains|garage(?: door)?)";
    private static final Pattern HOUSE = Pattern.compile("^(?:please |can you |could you |will you )?(?:(?:turn|switch|shut|put|set|dim|brighten|start|stop|run|pause|resume|mute|unmute|raise|lower|open|close|activate|make|bump|crank)\\b.*\\b(?:" + THING + "|(?:in|on|off) the " + ROOM + "|the " + ROOM + " (?:on|off))\\b"
            + "|play\\b.*\\b(?:in the " + ROOM + "|on the (?:" + ROOM + " )?(?:tv|television|speakers?))\\b"
            + "|(?:is|are|did i leave|did (?:we|someone|anyone) leave|what's|whats|what is|how|how's)\\b.*\\b(?:the|my) (?:[\\w']+ ){0,3}" + THING + "\\b"
            + "|(?:is|are|did i leave) (?:the |my )?(?:front |back |side |garage )?(?:door|doors|gate) (?:still )?(?:open|closed|shut)\\b"
            + "|(?:what's|whats|what is|how|how's) (?:the )?(?:temperature|temp|humidity|warm is it|cold is it|hot is it)\\b.*\\b(?:inside|indoors|in the house|at home|in the " + ROOM + ")\\b"
            + "|(?:who's|whos|who is|is anyone|is anybody|is someone) (?:at )?home\\b|.*\\bmovie night (?:mode|scene)\\b)");
    /** Words that make it something else: a place, a clock, a message, a purchase, know-how. */
    private static final Pattern NOT_HOUSE = Pattern.compile("\\b(?:near|nearby|nearest|closest|stores?|shops?|repair|buy|cost|price|worth|alarm|timer|remind|reminder|calendar|appointment|meeting|lunch|dinner|text|message|call|directions|navigate|flashlight|traffic|app)\\b|^how (?:do|does|did|can|should|much|many|often) \\b|\\bbest\\b");
    private static final Pattern LOCK = Pattern.compile("^(?!how\\b|why\\b|what\\b|find\\b|search\\b|text\\b|tell\\b|remind\\b|call\\b)(?:.*\\b(?:un)?lock(?:s|ed|ing)?\\b.*\\bdoors?\\b.*|.*\\bdoors?\\b.*\\b(?:un)?lock(?:s|ed)?\\b.*|.*\\bdeadbolt\\b.*|(?:please )?(?:un)?lock (?:up|the house|up the house|everything))$");

    /** "lock" for the front door lock, which the phone's agent can't reach; "house" for the rest of the house; else null. */
    public static String house(String heard) {
        String t = PhoneRules.bare(heard);
        if (LOCK.matcher(t).matches() && !t.matches(".*\\bcar\\b.*")) return "lock";
        return HOUSE.matcher(t).find() && !NOT_HOUSE.matcher(t).find() ? "house" : null;
    }

    /** For a request about a door lock: "lock", "unlock", "state" to only look, "other" for a door without a lock of its own. In doubt it only looks. */
    public static String door(String heard) {
        String t = PhoneRules.bare(heard).replaceFirst("^(?:please |can you |could you |will you |would you |go ahead and |i need you to |i want you to )+", "");
        if (t.matches(".*\\b(?:back|side|garage|bedroom|bathroom|patio|basement|cellar|shed)\\b.*\\bdoors?\\b.*")) return "other";
        if (t.matches(".*\\b(?:don't|dont|do not|never|not|if|whether|when|who)\\b.*")) return "state";
        if (t.matches("^unlock\\b.*")) return "unlock";
        return t.matches("^lock\\b.*|^make sure (?:that )?(?:the |my )?(?:front )?door(?:'s| is| gets)? locked$") ? "lock" : "state";
    }

    /** Straight to Hermes, without asking the phone's small model what was meant. */
    public static boolean direct(String heard) {
        String t = PhoneRules.bare(heard);
        if (HELLO.matcher(t).find()) return true;
        if (!ASKS.matcher(t).matches() || PHONEY.matcher(t).find()) return false;
        if (KNOW.matcher(t).find()) return true;
        // "should I charge", "did I miss anything", "what's for dinner nearby": the phone may have something better
        return !QUESTION.matcher(t).find() || !MINE.matcher(t).find();
    }

    private static final Pattern YES = Pattern.compile("^(?:yes|yeah|yep|yup|sure|ok|okay|please|do it|do that|go ahead|go for it|sounds good|yes please|sure thing|absolutely)(?:[, ]+(?:please|do it|do that|go ahead|nyx|thanks|thank you))*$");

    public static boolean yes(String heard) {
        return YES.matcher(Rules.clean(heard)).matches();
    }

    private static final Pattern DO = Pattern.compile("\\[\\[\\s*do:\\s*([^\\[\\]\\n]{3,300}?)\\s*\\]\\]");
    private static final java.util.Set<String> MAY = java.util.Set.of("text", "call", "navigate", "find", "timer", "alarm", "calendar", "play", "open");

    /** Splits off the line for the phone. More than one: only the first counts. */
    public static Reply reply(String raw) {
        Matcher m = DO.matcher(raw);
        // its own question to you doesn't belong in the message
        String action = m.find() ? m.group(1).replaceFirst("(?i)(?<=[.!?,\\s])\\s*(?:want me to|do you want me to|shall i|should i|ready to|sound good)\\b[^?]*\\?$", "").strip() : null;
        String t = raw.replaceAll("(?s)<think>.*?</think>", "").replaceAll("\\[\\[[^\\]]*(?:\\]\\]|$)", "");
        t = t.replaceAll("\\[([^\\]]+)\\]\\((?:https?://)[^)]*\\)", "$1").replaceAll("https?://\\S+", "").replaceAll("(?m)^\\s*(?:[-*•]|#{1,6})\\s+", "")
                .replaceAll("[*_`]{1,3}(?=\\S)|(?<=\\S)[*_`]{1,3}", "").replaceAll("[\\x{1F000}-\\x{1FAFF}\\x{2600}-\\x{27BF}\\x{FE0F}]", "")
                .replaceAll("[ \\t]+", " ").replaceAll(" ?\\n\\s*", "\n").strip();
        return new Reply(t, action);
    }

    /** What the phone would do for that line, by rule only; null when it isn't something Hermes may hand over. */
    public static Move handed(String action) {
        if (action == null) return null;
        Move m = PhoneRules.parse(action);
        return MAY.contains(m.tool) ? m : null;
    }

    private static final Pattern SECRET = Pattern.compile("(?i)\\b(code|pin|passcode|password|passwort|security number|social|card number|account number)\\b(.*)");

    /** Codes and long numbers said next to "code", "pin", "password" don't leave the phone. */
    public static String safe(String heard) {
        Matcher m = SECRET.matcher(heard);
        return m.find() ? heard.replaceAll("\\d(?:[ -]?\\d){3,}", "[number]") : heard;
    }

    private static final Pattern PLACE = Pattern.compile("([a-z0-9](?:[a-z0-9-]*[a-z0-9])?(?:\\.[a-z0-9](?:[a-z0-9-]*[a-z0-9])?)+(?::\\d{1,5})?)((?:/[\\w.~-]+)*)", Pattern.CASE_INSENSITIVE);

    /** The address you typed -> "https://host[:port][/path]", without the end she adds herself; null when it isn't one, or isn't encrypted. */
    public static String address(String typed) {
        String s = typed.strip().replaceFirst("(?i)^https://", "").replaceFirst("/+$", "").replaceFirst("/v1(?:/responses)?$", "").replaceFirst("/+$", "");
        Matcher m = PLACE.matcher(s);
        return m.matches() && !s.contains("/..") ? "https://" + m.group(1).toLowerCase(Locale.US) + m.group(2) : null;
    }

    /** The same with the agent's name typed by itself: Hermes keeps each at /p/name. An address that already has one gets the new one; null when it isn't a name. */
    public static String address(String typed, String agent) {
        String a = address(typed), who = agent.strip().replaceFirst("^/?(?:p/)?", "").replaceFirst("/+$", "");
        if (a == null || who.isEmpty()) return a;
        return who.matches("\\w[\\w.-]*") ? a.replaceFirst("/p/[^/]+$", "") + "/p/" + who : null;
    }

    /** The agent's name in an address, or "". */
    public static String agent(String address) {
        Matcher m = Pattern.compile("/p/([^/]+)$").matcher(address == null ? "" : address);
        return m.find() ? m.group(1) : "";
    }

    /** The computer in such an address. A key goes to no other than the one it was given for. */
    public static String host(String address) {
        return address == null ? null : address.replaceFirst("^https://", "").replaceFirst("/.*$", "");
    }

    /** "inkling-2-mini-64k" -> "Inkling 2 Mini". */
    public static String name(String id) {
        String s = id.replaceFirst("^.*/", "").replaceFirst(":(?:latest|cloud)$", "").replaceFirst("-\\d+k$", "").replaceFirst("-20\\d{6}$", "").replaceAll("(?<=-\\d)-(?=\\d(?:-|$))", ".");
        StringBuilder b = new StringBuilder();
        for (String w : s.split("[-_ ]+")) if (!w.isEmpty()) b.append(b.length() == 0 ? "" : " ").append(w.length() == 3 && w.equals("gpt") ? "GPT" : w.substring(0, 1).toUpperCase(Locale.US) + w.substring(1));
        return b.toString();
    }
}
