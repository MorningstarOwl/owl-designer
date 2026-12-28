package house.owl.nyx.brain;

import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** "Open voice settings": which of her own settings pages you mean. What only the phone has (Wi-Fi, Bluetooth) stays the phone's. */
public final class SettingWords {
    private static final Pattern OPEN = Pattern.compile("^(?:open(?: up)?|show(?: me)?|go to|take me to|bring up|pull up|change)(?: (?<whose>your|nyx(?:'?s)?|her)| the| my)? (?:(?<what>.+?) )?(?:settings|preferences|options)(?: page)?$", Pattern.CASE_INSENSITIVE);

    private SettingWords() {
    }

    static Move parse(String heard) {
        String t = heard.strip().replaceAll("[.!?]+$", "").replace('’', '\'').replaceFirst("(?i)^(?:please|can you|could you|will you) ", "").replaceFirst("(?i),? (?:please|now|for me)$", "").strip();
        Matcher m = OPEN.matcher(t);
        if (!m.matches()) return null;
        boolean hers = m.group("whose") != null;
        String what = m.group("what") == null ? "" : m.group("what").toLowerCase(java.util.Locale.US);
        if (!hers && what.matches("(?:nyx|assistant)(?:'?s)?")) return new Move("settings");
        String page = page(what);
        if (page == null) return hers ? new Move("settings") : null;          // "your wifi settings": the nearest thing she has
        // the phone has a page of its own by these names
        if (!hers && what.matches("display|text|text size|screen|sound|accessibility|privacy|notifications?|car|theme|dark mode|connections?|apps?|permissions?|vibration|help|cast(?:ing)?|contrast|font(?: size)?")) return null;
        return page.isEmpty() ? hers ? new Move("settings") : null : new Move("settings").arg("page", page);
    }

    /** "" for no name at all, null for one she doesn't know. */
    static String page(String s) {
        if (s.isEmpty()) return "";
        if (s.matches("(?:voice|speech|speaking|talking|sound|quiet)")) return "voice";
        if (s.matches("(?:hey nyx|hey nix|wake word|listening|microphone)")) return "wake";
        if (s.matches("(?:personality|character|manner|tone|style|pet names?|flirting|name)")) return "manner";
        if (s.matches("(?:look|outfit|avatar|appearance|theme|dark mode|light mode)")) return "look";
        if (s.matches("(?:display|screen|text|text size|font|font size|accessibility|contrast|vibration)")) return "display";
        if (s.matches("(?:model|brain|ai)")) return "model";
        if (s.matches("(?:spending|spending limit|budget|limit|cost|costs|money)")) return "spend";
        if (s.matches("(?:rundown|morning rundown|morning)")) return "rundown";
        if (s.matches("(?:cards?|today|today cards?|home screen)")) return "cards";
        if (s.matches("(?:kiosk|kiosk mode|bedside(?: clock| screen)?|night clock)")) return "kiosk";
        if (s.matches("(?:car|driving|drive|android auto)")) return "car";
        if (s.matches("(?:home assistant|house|smart home|lights?)")) return "house";
        if (s.matches("(?:setup|connections?|hermes|gmail|email|permissions?|maps|front door)")) return "connect";
        if (s.matches("(?:privacy|history|privacy and history|chat history)")) return "privacy";
        if (s.matches("(?:memory|notes|what you remember|what i remember)")) return "memory";
        return null;
    }
}
