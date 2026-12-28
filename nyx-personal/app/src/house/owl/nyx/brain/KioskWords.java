package house.owl.nyx.brain;

import java.util.Locale;
import java.util.regex.Pattern;

/** "Nyx, kiosk mode": the bedside clock on her screen, and away again. A plain "open the clock" stays the phone's own clock app. */
final class KioskWords {
    /** "Kiosk" is a rare word to the phone's recognizer: some of what it writes instead. */
    private static final String KIOSK = "(?:kiosk|kiosks|keosk|kiosque|key ?osk|ki ?osk)";
    private static final String CLOCK = "(?:(?:bed ?side|night|night ?time|alarm) clock(?: (?:mode|screen|view|display|face))?|clock mode|bed ?side (?:mode|screen|view|display))";
    private static final String IT = "(?:the |your |my |a )?(?:" + KIOSK + "(?: (?:mode|screen|view|clock))?|" + CLOCK + ")";
    // "turn on my alarm clock" is about an alarm, so that one has to say mode or screen
    private static final Pattern ALARM = Pattern.compile("\\balarm clock$");
    private static final Pattern ON = Pattern.compile("^(?:(?:(?:go|switch|change|turn|get)(?: over| back)? (?:in)?to|start|show|enter|activate|enable|turn on|switch on|put on|bring up|begin|use)(?: me)? )?" + IT + "(?: on)?$"
            + "|^(?:turn|switch|put) " + IT + " on$");
    private static final Pattern OFF = Pattern.compile("^(?:turn off|switch off|shut off|exit|leave|close|stop|end|quit|hide|get out of|disable) " + IT + "$|^(?:turn|switch|shut) " + IT + " off$");

    private KioskWords() {
    }

    /** `t` without "please" and "can you" (PhoneRules.bare). */
    static Move parse(String t) {
        String s = t.toLowerCase(Locale.US).replaceAll("[.!?]+$", "").strip();
        if (ALARM.matcher(s).find()) return null;
        if (OFF.matcher(s).matches()) return new Move("kiosk").arg("on", false);
        return ON.matcher(s).matches() ? new Move("kiosk").arg("on", true) : null;
    }
}
