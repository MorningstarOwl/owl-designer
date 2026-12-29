import house.owl.nyx.brain.HermesWords;
import house.owl.nyx.brain.MemoryWords;
import house.owl.nyx.face.NightLight;

/** The bedside clock's dimming, and that nothing in front of PhoneRules takes "kiosk mode" for the house or the web. */
public final class KioskExam {
    static int ok, all;

    static void is(String what, Object got, Object want) {
        all++;
        if (got.equals(want)) ok++;
        else System.out.println("  " + what + ": wanted " + want + ", got " + got);
    }

    static int at(int h, int m, long due, boolean sees, boolean black) {
        return NightLight.level(1_000_000_000L, h * 60 + m, 22 * 60, 7 * 60, due, sees, black);
    }

    public static void main(String[] a) {
        long now = 1_000_000_000L;
        is("noon", at(12, 0, 0, true, false), 0);
        is("a dark room at noon", at(12, 0, 0, true, true), 2);
        is("a minute before ten", at(21, 59, 0, true, false), 0);
        is("ten, light on", at(22, 0, 0, true, false), 1);
        is("ten, no sensor", at(22, 0, 0, false, false), 2);
        is("three, dark", at(3, 0, 0, true, true), 2);
        is("a minute before seven", at(6, 59, 0, true, false), 1);
        is("seven", at(7, 0, 0, true, false), 0);
        is("the alarm, in the dark", at(6, 30, now, true, true), 0);
        is("nine minutes after it", at(6, 30, now - 9 * 60_000, true, true), 0);
        is("eleven minutes after it", at(6, 30, now - 11 * 60_000, true, true), 2);
        is("an alarm still to come", at(6, 30, now + 1000, true, true), 2);
        is("no night hours", NightLight.level(now, 100, 420, 420, 0, true, false), 0);
        is("hours in one day", NightLight.level(now, 14 * 60, 13 * 60, 15 * 60, 0, true, false), 1);
        is("bright is the phone's own", NightLight.brightness(0, true), -1f);
        is("dark", NightLight.brightness(2, false), .02f);
        is("dark with buttons", NightLight.brightness(2, true), .15f);
        for (String s : new String[]{"kiosk mode", "turn on kiosk mode", "turn off kiosk mode", "Nyx, kiosk mode", "show me the bedside clock", "turn the night clock off", "exit kiosk mode"}) {
            is(s + " (house)", String.valueOf(HermesWords.house(s)), "null");
            is(s + " (model)", String.valueOf(HermesWords.model(s)), "null");
            is(s + " (first)", HermesWords.first(s), false);
            is(s + " (memory)", String.valueOf(MemoryWords.parse(s)), "null");
        }
        System.out.println(ok + " of " + all);
        System.exit(ok == all ? 0 : 1);
    }
}
