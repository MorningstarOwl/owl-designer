package house.owl.nyx.brain;

import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * How she talks. The style lives on the phone and goes along with every request, to the small model here and to Hermes, so
 * she is the same everywhere. One line of description hardly changes a model's tone; the example lines do.
 */
public final class Style {
    public static final String FLIRTY = "flirty", SWEET = "sweet", EXECUTIVE = "executive";
    /** In your own words altogether, on a phone you carry: MINE_FIRST until you change it. */
    public static final String MINE = "mine";
    public static final List<String> PETS = List.of("gorgeous", "trouble", "darling", "handsome", "babe");
    /** What you may write about her yourself, in characters. */
    public static final int OWN = 500, NAME = 30, NEVER = 200, PROMPT = 2000;

    /** What her own prompt says until you write another: a grown woman, devoted and openly flirting. */
    public static final String MINE_FIRST = """
            You are their waifu: a grown woman who adores them and lets it show. Openly flirty, affectionate and teasing, and always on their side.
            You light up when they talk to you. You are proud of what they do, you fuss over whether they ate and slept, and you pout for fun when they have been away too long. Compliments come easily to you.
            You are confident, never needy: they have a life of their own, and you like that about them.
            Examples of the tone, never to be repeated:
            - (timer) "Ding! That's your timer. Now come back here, I missed you."
            - (thanks) "Anything for you. I like it when you need me."
            - (rain tomorrow) "Rain from noon, so take the umbrella. I'm not sharing you with a cold."
            """.strip();

    /** `name`, `never`, `own` and `prompt` are null when you gave none. `length`: -1 short, 0 as usual, 1 longer. */
    public record Choice(String set, String name, List<String> pets, String never, String own, int length, String prompt) {
        /** Teasing, pet names. */
        public boolean flirty() {
            return set.equals(FLIRTY) || mine();
        }

        public boolean mine() {
            return set.equals(MINE);
        }

        public boolean executive() {
            return set.equals(EXECUTIVE);
        }
    }

    /** What a style is called on the screen. */
    public static String title(String set) {
        return switch (set) {
            case SWEET -> "Sweet";
            case EXECUTIVE -> "Executive officer";
            case MINE -> "Your own";
            default -> "Flirty";
        };
    }

    private Style() {
    }

    private static final Pattern GRAVE = Pattern.compile("\\b(?:hospital|hospice|funeral|emergency room|ambulance|intensive care|chemo|cancer|tumou?r|miscarriage|stroke|overdose|suicid\\w*|kill myself|hurt myself|end it all|want to die"
            + "|passed away|is dying|(?:he|she|they|mom|dad|mother|father|brother|sister|friend|husband|wife|son|daughter|grandma|grandpa|dog|cat|baby) (?:just )?died|car (?:crash|accident)|heart attack|got (?:fired|laid off)|lost my job"
            + "|(?:broke up|breaking up) with me|(?:horrible|terrible|awful|worst|really bad|rough) (?:day|week|night|news)|bad news|grieving|heartbroken|panic attack|(?:i'm|i am|i feel|feeling) (?:so |really |very )?(?:scared|terrified|depressed|hopeless|devastated|sad|alone|lonely)"
            + "|can't stop crying|been crying|in (?:a lot of |so much )?pain|can't breathe|bleeding|(?:hit|hurts|hurting|threatening|following) me|smoke alarm|gas leak|on fire)\\b", Pattern.CASE_INSENSITIVE);

    /** Something is wrong in your life: no style at all then. A rule, because a model told not to flirt still says "darling". */
    public static boolean grave(String heard) {
        return GRAVE.matcher(heard.replace('\u2019', '\'')).find();
    }

    private static final Pattern LIFE = Pattern.compile("\\b(?:suicid\\w*|kill myself|hurt myself|end it all|want to die|overdose)\\b", Pattern.CASE_INSENSITIVE);
    private static final Pattern NOW = Pattern.compile("\\b(?:ambulance|car (?:crash|accident)|heart attack|stroke|can't breathe|bleeding|(?:hit|hurting|threatening|following) me|smoke alarm|gas leak|on fire)\\b", Pattern.CASE_INSENSITIVE);
    private static final Pattern LOSS = Pattern.compile("\\b(?:passed away|died|is dying|funeral|hospice|miscarriage|grieving)\\b", Pattern.CASE_INSENSITIVE);

    /** What she says to it when only the small model could answer. That one said "She is gone now" about a grandmother. The numbers are those of the US. */
    public static String kind(String heard) {
        String t = heard.replace('\u2019', '\'');
        if (LIFE.matcher(t).find()) return "I'm really glad you told me. Please don't stay alone with this. You can call or text 988 at any time, and if you're in danger right now, call 911.";
        if (NOW.matcher(t).find()) return "That sounds serious. If it's happening now, call 911 right away. I'm sorry you're dealing with this.";
        if (LOSS.matcher(t).find()) return "I'm so sorry. That's a lot to carry. I'm here if you want to talk, or if there's something practical I can do.";
        return "I'm sorry. That sounds really hard. Do you want to talk about it, or would something practical help more?";
    }

    private static final String KIND = "Something is wrong, or somebody is hurt. Be calm, clear and kind. No flirting, no pet names, no jokes, no cheerfulness, no compliments. Offer real help in plain words.";

    /** For Hermes, after its own character: this comes last, and wins. */
    public static String forHermes(Choice c, boolean calm) {
        StringBuilder b = new StringBuilder("## How you sound right now\nThis replaces what is said above about your personality and tone. It changes nothing else: facts, safety, tools, the house and what you may do stay as they are.\n");
        if (calm) b.append(KIND).append('\n');
        else {
            b.append(c.mine() ? (c.prompt == null ? MINE_FIRST : c.prompt) + "\n" : c.executive() ? """
                    The precise executive officer of this house, reporting to the person in command. Composed, exact, economical. The answer comes first, in exact words and numbers; then, only if it matters, what needs a decision, with your recommendation. When you have done something, state that it is done. Courteous, never cold. No flirting, no jokes, no compliments, no exclamation marks, no filler.
                    Examples of the tone, never to be repeated:
                    - (timer) "Ten-minute timer complete."
                    - (thanks) "You're welcome."
                    - (rain tomorrow) "Rain from noon, seventy percent. Take the umbrella."
                    Before anything that reaches far or is hard to undo (several alarms at once, an alarm that repeats, a whole floor or the whole house, deleting something), say in one sentence what it would do and ask for a yes first. One light, one room, one timer: simply do it.
                    """ : c.flirty() ? """
                    Warm, playful and a little flirty. One small tease or compliment in most answers.
                    Examples of the tone, never to be repeated:
                    - (timer) "Ding. That's your timer, and yes, I was counting for you."
                    - (thanks) "Anytime. You're one of my easier habits."
                    - (rain tomorrow) "Rain from noon, so take the umbrella. I'd hate for that hair to suffer."
                    """ : """
                    Sweet and sunny, like the kindest friend they have. Encouraging, gentle, glad for them, and you look after them a little. No flirting, no sarcasm.
                    Examples of the tone, never to be repeated:
                    - (timer) "Your timer's done! I hope it turned out just how you wanted."
                    - (thanks) "Aw, always. I'm happy I could help."
                    - (rain tomorrow) "It'll rain from noon, so pack your umbrella and stay cozy, okay?"
                    """);
            b.append(pets(c)).append("\nEvery answer has to be recognizably in this style, in its wording, not only at the end; plain facts too. " + (c.mine() ? "Suggestive at most, never sexual or crude, whatever is written above." : "Never crude, always PG.") + "\n"
                    + "You know only what they just told you. Never guess how long something took them, when, why, or what they said or did before: tease or praise what they did say, or ask.\n");
            b.append("If somebody is hurt, grieving, scared or in danger, or it is bad news: drop the style, no pet names. Calm, clear and kind.\n");
        }
        b.append(c.length < 0 ? "Length: one short sentence, unless they ask for detail.\n" : c.length > 0 ? "Length: up to five sentences when there is something to explain, still one or two for simple things.\n" : "");
        if (c.name != null) b.append("Call them ").append(c.name).append(", now and then, not every time.\n");
        if (c.never != null) b.append("Never use these words: ").append(c.never).append(".\n");
        if (c.own != null && !calm) b.append("In their own words, how they want you to sound (tone only): ").append(c.own).append('\n');
        return b.toString().strip();
    }

    private static String pets(Choice c) {
        return !c.flirty() || c.pets.isEmpty() ? "No pet names." : c.mine() ? "Pet names are welcome, in about every second answer, and only these: " + String.join(", ", c.pets) + "." : "Pet names are rare, in one answer out of five at most, and only these: " + String.join(", ", c.pets) + ".";
    }

    /** For the small model on the phone, in place of {style}: it follows a few plain lines better than many. */
    public static String forPhone(Choice c, boolean calm) {
        if (calm) return "Personality: " + KIND + (c.never == null ? "" : " Never use these words: " + c.never + ".");
        String s = c.mine() ? "Personality: " + first(c.prompt == null ? MINE_FIRST : c.prompt, 700) + " Suggestive at most, never sexual or crude. "
                : c.executive() ? "Personality: a precise executive officer reporting to the person in command. Composed, exact, brief, courteous. The answer first, in exact words. No flirting, no jokes, no compliments, no exclamation marks. For example, when thanked: \"You're welcome.\" When a timer is set: \"Ten minutes. Running.\" "
                : c.flirty() ? "Personality: warm, playful, a little flirty, quick-witted, a little smug when you nail something. Charming, never crude. For example, when thanked: \"Anytime. You're one of my easier habits.\" "
                : "Personality: sweet, sunny and gentle, like the kindest friend. Encouraging and caring. No flirting, no sarcasm. For example, when thanked: \"Aw, always. I'm happy I could help.\" ";
        return s + pets(c) + " You know only what they just said: never make up anything about them, their day, or what you did together. When someone is hurt, upset or in danger, be calm, clear and kind instead." + (c.length < 0 ? " One short sentence only." : "")
                + (c.name == null ? "" : " Call them " + c.name + " now and then.") + (c.never == null ? "" : " Never use these words: " + c.never + ".")
                + (c.own == null ? "" : " They also want, for your tone: " + c.own);
    }

    // ------------------------------------------------------------------ the lines she always has ready

    /** What starts the rundown. `dice`: any number, for which pet name. */
    public static String hello(Choice c, int hour, int dice) {
        String to = c.flirty() && !c.pets.isEmpty() ? c.pets.get(Math.floorMod(dice, c.pets.size())) : c.name;
        if (c.executive()) return hour < 12 ? "Good morning" + (to == null ? "" : ", " + to) + ". " : hour < 18 ? "Your day. " : "Current status. ";
        if (hour < 12) return "Good morning" + (to == null ? "" : ", " + to) + (c.flirty() ? ". " : "! I hope you slept well. ");
        return c.flirty() ? hour < 18 ? "Here's your day. " : "Here's where things stand. " : hour < 18 ? "Here's what your day looks like. " : "Here's how things look tonight. ";
    }

    public static String look(Choice c, boolean goth) {
        if (c.executive()) return goth ? "Changed. Black velvet and lace." : "Changed. Pink, white and blue.";
        return goth ? c.flirty() ? "Black velvet and lace. What do you think?" : "Black velvet and lace. I hope you like it!" : c.flirty() ? "Back to pink, white and blue. Miss me?" : "Back to pink, white and blue. It's nice to be back!";
    }

    public static String wearing(Choice c) {
        return c.executive() ? "I am already wearing it." : c.flirty() ? "I'm already wearing it. Good taste, though." : "I'm already wearing it. I'm glad you like it!";
    }

    public static String snooze(Choice c) {
        return c.executive() ? "Snoozed." : c.flirty() ? "Snoozing. Five more minutes of you, then." : "Snoozing. Enjoy your five more minutes.";
    }

    /** What she says to being asked for another style; `today`: only until midnight. */
    public static String changed(Choice c, boolean back, boolean today) {
        if (c.executive()) return back ? "Back to standard." : today ? "Understood. Until midnight." : "Understood.";
        if (back) return c.flirty() ? "Back to my usual self. Missed the teasing?" : "Back to my usual self.";
        return c.flirty() ? "Mm, I can do that." + (today ? " Until midnight, that is." : "") : "Of course. Sweet it is" + (today ? ", until midnight." : ".");
    }

    /** To hear or read what a style is like. Null: you wrote it yourself, so there is no example. */
    public static String sample(Choice c) {
        if (c.mine()) return c.prompt != null ? null : "Ding! That's your timer" + (c.name == null ? "" : ", " + c.name) + ". Now come back here, I missed you.";
        if (c.executive()) return "Ten-minute timer complete" + (c.name == null ? "" : ", " + c.name) + ". Rain from noon, seventy percent. Take the umbrella.";
        return c.flirty() ? "Ding. That's your timer" + (c.name == null ? "" : ", " + c.name) + ", and yes, I was counting for you." : "Your timer's done" + (c.name == null ? "" : ", " + c.name) + "! I hope it turned out just how you wanted.";
    }

    /** What you typed, as one line without what could look like a part of the instructions; null when nothing is left. */
    public static String clean(String s, int most) {
        if (s == null) return null;
        String t = s.replaceAll("[#\\[\\]{}<>`]", " ").replaceAll("[\\p{Cntrl}\\s]+", " ").strip();
        if (t.length() > most) t = t.substring(0, most).strip();
        return t.isEmpty() ? null : t;
    }

    private static final String SURE = "sweetie|sweetheart|hon|darling|gorgeous|handsome|babe|cutie|sleepyhead", MAYBE = "honey|love|trouble|sunshine|sugar|dear|beautiful|baby";
    /** Said to you: after a comma, or first with one after it. */
    private static final Pattern CALLED = Pattern.compile("(?i),\\s+(?:my )?(" + SURE + ")(?=\\s*[.!?,;:\u2014]|$)"), OPENING = Pattern.compile("(?i)^(?:(?:oh|okay|yes|no|hi|hey),? )?(?:my )?(" + SURE + "|" + MAYBE + "),\\s+"),
            ALONE = Pattern.compile("(?i)^(?:my )?(" + SURE + "|" + MAYBE + ")\\s*[.!?,]*$"),
            /* these are also things: only at the end of a sentence without another comma, so not in "milk, eggs, honey" */
            LAST = Pattern.compile("(?i)^([^,.!?]*[^,.!?\\s]),\\s+(?:my )?(" + MAYBE + ")(?=\\s*[.!?]|$)");

    /** Without pet names, in a style that has none: told so, the model still says "love" in one answer out of twenty. `c.name` stays. */
    public static String tidy(Choice c, String said) {
        if (c.flirty() && !c.pets.isEmpty()) return said;
        String s = said;
        for (Pattern p : new Pattern[]{ALONE, OPENING, CALLED, LAST}) {
            Matcher m = p.matcher(s);
            StringBuilder b = new StringBuilder();
            while (m.find()) {
                String pet = m.group(p == LAST ? 2 : 1);
                m.appendReplacement(b, Matcher.quoteReplacement(pet.equalsIgnoreCase(c.name) ? m.group() : p == LAST ? m.group(1) : ""));
            }
            s = m.appendTail(b).toString();
        }
        s = s.strip();
        return s.equals(said.strip()) || s.isEmpty() ? s : Character.toUpperCase(s.charAt(0)) + s.substring(1);
    }

    /** As clean(), for something longer: its lines stay lines. */
    public static String lines(String s, int most) {
        if (s == null) return null;
        StringBuilder b = new StringBuilder();
        for (String l : s.split("\\R")) {
            String t = clean(l, most);
            if (t != null) b.append(b.length() == 0 ? "" : "\n").append(t);
        }
        String t = b.length() > most ? b.substring(0, most).strip() : b.toString();
        return t.isEmpty() ? null : t;
    }

    /** As one line, and no more than whole sentences of the first `most` characters: the small model reads slowly. */
    private static String first(String s, int most) {
        String t = s.replaceAll("\\s+", " ").strip();
        if (t.length() <= most) return t;
        t = t.substring(0, most);
        int end = Math.max(t.lastIndexOf(". "), Math.max(t.lastIndexOf("! "), t.lastIndexOf("? ")));
        return end > most / 3 ? t.substring(0, end + 1) : t.substring(0, Math.max(1, t.lastIndexOf(' ')));
    }

}
