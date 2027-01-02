package house.owl.nyx.voice;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Exact sounds for her own voice (Kokoro), which knows one sound for each spelling. {@link #lexicon} is a third dictionary with
 * spellings of our own, and {@link #pick} writes those where the words around call for them: "I have read" becomes "I have red".
 * Only {@link TextNorm#guard} uses this: the other voices work it out themselves. Without the dictionary nothing changes.
 */
public final class Sounds {
    private Sounds() {
    }

    /** Our spelling = its sound (misaki's letters: A as in day, I as in my, O as in go, W as in now), then the words it stands for, if any. */
    private static final String[] OWN = {
            "livv=lˈɪv", "livvz=lˈɪvz", "rikord=ɹəkˈɔɹd", "kloze=klˈOz", "wyndz=wˈIndz",
            "eyedee=ˌIdˈi", "eyedeez=ˌIdˈiz", "yuess=jˌuˈɛs", "eyetee=ˌItˈi", "deeemvee=dˌiˌɛmvˈi dmv", "vinn=vˈɪn vin",
            "shivawn=ʃəvˈɔn siobhan", "tuwilla=tuˈɪlə tooele", "wakeen=wɑkˈin joaquin", "kanabb=kənˈæb kanab", "verkinn=vˈɜɹkɪn verkin",
            "halapainyo=hˌɑləpˈAnjO jalapeño jalapeno", "kremm=kɹˈɛm crème creme", "brulay=bɹulˈA brûlée brulee", "rezumay=ɹˈɛzəmˌA résumé resumé", "pinyata=pɪnjˈɑɾə piñata pinata",
            "feeonsay=fˌiɑnsˈA fiancé fiancée fiance fiancee", "beeonsay=biˈɑnsˌA beyoncé beyonce", "ontray=ˈɑntɹˌA entrée entree", "tooshay=tuʃˈA touché", "sawtay=sɔtˈA sauté saute",
            "kleeshay=kliʃˈA cliché cliche", "protajay=pɹˈOɾəʒˌA protégé protege", "swaray=swɑɹˈA soirée soiree", "neenyo=nˈinjO niño", "neenya=nˈinjə niña", "manyana=mənjˈɑnə mañana manana",
            "senyorita=sˌAnjəɹˈiɾə señorita senorita", "espanyol=ˌɛspɑnjˈOl español espanol", "rozay=ɹOzˈA rosé", "oober=ˈubəɹ über uber", "sowsao=sˈW são", "powlo=pˈWlO paulo"};

    private static final Map<String, String> SAID = new HashMap<>();
    private static final List<String> LINES = new ArrayList<>();
    private static final Set<String> NAMES = new HashSet<>();

    static {
        for (String o : OWN) {
            String[] p = o.split("[= ]");
            NAMES.add(p[0]);
            LINES.add(p[0] + " " + String.join(" ", p[1].split("")));
            if (p.length > 2) {                                 // and more than one of it, or its 's
                NAMES.add(p[0] + "z");
                LINES.add(p[0] + "z " + String.join(" ", p[1].split("")) + " z");
            }
            for (int i = 2; i < p.length; i++) SAID.put(p[i], p[0]);
        }
    }

    /** The lines of the third dictionary, as sherpa-onnx wants them: a word, then its sounds. */
    public static List<String> lexicon() {
        return LINES;
    }

    /** The spellings in {@link #lexicon}. */
    public static Set<String> words() {
        return NAMES;
    }

    /** Our spelling of a word, or of several, or with its 's; null when it has none. */
    static String of(String w, Set<String> words) {
        String l = w.toLowerCase(Locale.US), own = SAID.get(l);
        if (own == null && l.endsWith("s") && (own = SAID.get(l.replaceFirst("['’]?s$", ""))) != null) own += "z";
        return own != null && words.contains(own) ? own : null;
    }

    /** Say `word` as `say` where the words before it end in `before` and not in `not`, and the ones after it begin with `after`. */
    private record Rule(String word, String say, Pattern before, Pattern not, Pattern after) {
        boolean fits(String pre, String post) {
            return (before == null || before.matcher(pre).find()) && (not == null || !not.matcher(pre).find()) && (after == null || after.matcher(post).lookingAt());
        }
    }

    private static final String AUX = "(?:to|will|can|could|would|should|shall|may|might|must|do|does|did|don't|doesn't|didn't|won't|can't|cannot|couldn't|wouldn't|shouldn't|please|let's|i'll|you'll|we'll|they'll|i'd|you'd|we'd|they'd)",
            WHO = "(?:i|you|we|they)", SOME = "(?: (?:also|just|now|always|never|still|only|really|all|both|already|usually|often|even|automatically|actually))?",
            PAST = "\\b(?:yesterday|last (?:night|week|month|year|summer|winter|spring|fall|time|[a-z]{3,6}day)|(?:days?|weeks?|months?|years?|hours?|minutes?|while) ago|earlier|this morning)\\b",
            SHOWN = "(?! (?:music|tv|television|streams?|streaming|shows?|chat|video|radio|events?|sports?|updates?|audio|news|feeds?|concerts?|performances?|data|view|wire|tests?|bands?|recordings?|coverage|captions?)\\b)",
            START = "(?:^|[,;:.!?] )", HERE = " (?:in|at|near|with|on|here|there|alone|together|next|across|far|nearby|by|upstairs|downstairs)\\b";

    private static final List<Rule> RULES = new ArrayList<>();
    private static final Pattern WORDS = Pattern.compile("\\b(?:read|lead|lives?|winds?|tear|record|close)\\b", Pattern.CASE_INSENSITIVE);

    private static Pattern re(String p) {
        return p == null ? null : Pattern.compile(p, Pattern.CASE_INSENSITIVE);
    }

    private static void rule(String word, String say, String before, String not, String after) {
        RULES.add(new Rule(word, say, before == null ? null : re("(?:^|[^a-z'])(?:" + before + ")$"), not == null ? null : re("(?:^|[^a-z'])(?:" + not + ")$"), re(after)));
    }

    static {
        // read, as in red: have read, was read, she read, read it last year
        rule("read", "red", "(?:have|has|had|having|i've|you've|we've|they've|haven't|hasn't|hadn't|is|are|was|were|been|being|be|isn't|aren't|wasn't|weren't)(?: (?:i|you|we|they|he|she|it|been))?" + SOME + " ", null, "(?!-)");
        rule("read", "red", "as ", null, " ?(?:$|[.,;!?]|and\\b|or\\b)");
        rule("read", "red", "(?:he|she) ", "(?:" + AUX + "|let|make|makes|made|help|helps|helped|hear|heard|watch|if|when) (?:he|she) ", null);
        rule("read", "red", WHO + SOME + " ", "(?:" + AUX + "|let|if|when) " + WHO + SOME + " ", "(?:(?! read\\b)[^.;!?])*?" + PAST);
        rule("read", "red", PAST + ",? (?:i|we|you|they) ", null, null);
        // lead, the metal
        rule("lead", "led", null, null, "[ -](?:pipes?|paints?|poisoning|acid|free|pencils?|shot|solder|weights?|sinkers?|bullets?|apron|dust|levels?|contamination|exposure|service lines?)\\b");
        rule("lead", "led", "(?:made of|contains?|containing|traces of|contain any|molten|amount of|high in) ", null, null);
        // live, as in give: I live, to live, people live in
        rule("live", "livv", "(?:" + AUX + "|" + WHO + "|who|people|folks)" + SOME + " ", null, SHOWN + "(?!-)");
        rule("live", "livv", "(?:do|does|did)(?: [\\w']+){1,3} ", null, "(?=$|[.,;!?]|" + HERE + "| now\\b)");
        rule("live", "livv", "[\\w']{2,20}s ", "(?:is|was|goes|plays|this|news|it's|that's|streams|sings|airs|runs|comes|always|as|its|broadcasts|performs|appears) ", "(?! on\\b)(?=" + HERE + ")");
        rule("lives", "livvz", "(?:he|she|it|who|that|still|also|now|never|always) ", null, null);
        rule("lives", "livvz", null, "(?:our|their|your|my|his|her|the|many|other|own|of|these|those|human|people's|save|saved|saves|saving|lost|two|three|nine|new|daily) ", "(?=" + HERE + ")");
        // wind, as in kind: wind up the hose
        rule("wind", "wined", START + "|(?:" + AUX + "|" + WHO + ") ", null, " (?:up|down|back|it|the|your|my|this|that|around)\\b");
        rule("wind", "wined", "(?:and|so|then) ", null, " (?:up|down|back|it)\\b");
        rule("winds", "wyndz", "(?:it|road|path|trail|river|stream|canyon|street|highway) ", null, " (?:through|around|along|up|down|its|past)\\b");
        // tear, as in care: a tear in her dress, tear it up
        rule("tear", "tare", "(?:a|the|small|little|big|tiny|long|another) ", null, " (?:in|on|along) (?!(?:\\w+ )?(?:eyes?|cheeks?|face)\\b)");
        rule("tear", "tare", "(?:" + AUX + "|" + WHO + "|wear and|muscle|ligament|meniscus|tendon|cuff|acl|and) ", null, "(?! (?:gas|drops?|ducts?|up (?:when|at|every|a little))\\b)");
        rule("tear", "tare", START, null, " (?:it|up|down|off|apart|out|open|along|the|a)\\b");
        // record, what one does
        rule("record", "rikord", "(?:" + AUX + "|" + WHO + "|me to)" + SOME + " ", null,
                "(?! (?:player|label|store|high|highs|low|lows|number|time|book|keeping|year|holder|deal|of|breaking|heat|cold|rain|snow|temperatures?|collection|company)\\b)");
        rule("record", "rikord", START, null, " (?:a|an|the|it|this|that|your|my|me|some|video|audio|everything|what)\\b");
        // close, what one does to a door
        rule("close", "kloze", "(?:" + AUX + "|" + WHO + "|it|automatically)" + SOME + " ", "(?:are|were) " + WHO + SOME + " |not |(?:is|was|keep|kept|hold|get|got|bring|put|pull|has|have) it" + SOME + " ", "(?! (?:to|by|enough|behind|together|friends?|calls?|family|range)\\b)");
        rule("close", "kloze", START + "|(?:and|then) ", null, " (?:the|a|all|it|this|that|both|every|your|my|any)\\b");
    }

    /** Capitals that are said letter by letter, though the dictionary has a word spelled the same. */
    private static final Pattern IDS = Pattern.compile("\\bID(s?)\\b"), US = Pattern.compile("\\b(the|The|in|a|from|to|across|of|and|our|for) US\\b"), US_A = Pattern.compile("\\bUS(?= (?:citizen|dollar|president|government|army|navy|state|mail|market|econom|senat|congress|passport|open|customs))"),
            IT = Pattern.compile("\\b(the|The|in|an|our|your|my|for|from|ask|call|of) IT\\b"), IT_A = Pattern.compile("\\bIT(?= (?:department|support|team|guy|person|manager|staff|help|job|security|people|desk|admin)\\b)");

    /** The sentence with the spellings that have the right sound. */
    static String pick(String s, Set<String> words) {
        if (!words.contains("livv")) return s;
        s = IDS.matcher(s).replaceAll(m -> m.group(1).isEmpty() ? "eyedee" : "eyedeez");
        s = US_A.matcher(US.matcher(s).replaceAll("$1 yuess")).replaceAll("yuess");
        s = IT_A.matcher(IT.matcher(s).replaceAll("$1 eyetee")).replaceAll("eyetee");
        StringBuilder b = new StringBuilder();
        Matcher m = WORDS.matcher(s);
        int at = 0;
        while (m.find()) {
            String pre = s.substring(0, m.start()), post = s.substring(m.end());
            for (Rule r : RULES)
                if (r.word.equalsIgnoreCase(m.group()) && r.fits(pre, post)) {
                    b.append(s, at, m.start()).append(r.say);
                    at = m.end();
                    break;
                }
        }
        return b.append(s.substring(at)).toString();
    }

    /** Prints {@link #lexicon}, for the living room's voice. */
    public static void main(String[] a) {
        java.io.PrintStream out = new java.io.PrintStream(new java.io.FileOutputStream(java.io.FileDescriptor.out), true, java.nio.charset.StandardCharsets.UTF_8);
        LINES.forEach(out::println);
    }
}
