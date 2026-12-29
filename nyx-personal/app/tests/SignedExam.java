import java.nio.charset.StandardCharsets;

import house.owl.nyx.brain.Signed;
import house.owl.nyx.brain.StayGate;

/** The kiosk's signed requests, and what its mind may ask of the house. */
public class SignedExam {
    static int n, bad;

    static void ok(String what, boolean is) {
        n++;
        if (!is) {
            bad++;
            System.out.println("FAILED " + what);
        }
    }

    static String head(byte[] key, String m, String to, long t, String once, String body) {
        return "Nyx " + t + "." + once + "." + body + "." + Signed.sign(key, Signed.words(m, to, "" + t, once, body));
    }

    static boolean gate(String m, String p, String b, String text) {
        return StayGate.may(m, p, b, text);
    }

    public static void main(String[] a) {
        byte[] key = "0123456789abcdef0123456789abcdef".getBytes(StandardCharsets.UTF_8), other = "0123456789abcdef0123456789abcdeX".getBytes(StandardCharsets.UTF_8);
        String none = "e3b0c44298fc1c149afbf4c8996fb92427ae41e4649b934ca495991b7852b855", w = "aaaabbbbccccdddd";
        long now = 1_800_000_000L;
        Signed s = new Signed(now - 10);
        // python: hmac.new(b"0123456789abcdef0123456789abcdef", b"GET\n/admin/info\n1800000000\naaaabbbbccccdddd\n"+none, "sha256")
        ok("the same sum as the computer's", Signed.sign(key, Signed.words("GET", "/admin/info", "1800000000", w, none)).equals(a[0]));
        ok("a good one", s.check(key, "GET", "/admin/info", head(key, "GET", "/admin/info", now, w, none), now) != null);
        ok("not twice", s.check(key, "GET", "/admin/info", head(key, "GET", "/admin/info", now, w, none), now) == null);
        ok("not twice later either", s.check(key, "GET", "/admin/info", head(key, "GET", "/admin/info", now, w, none), now + 119) == null);
        ok("another word", s.check(key, "GET", "/admin/info", head(key, "GET", "/admin/info", now, w + "2", none), now) != null);
        ok("another key", s.check(key, "GET", "/admin/info", head(other, "GET", "/admin/info", now, w + "3", none), now) == null);
        ok("another address", s.check(key, "GET", "/admin/logcat", head(key, "GET", "/admin/info", now, w + "4", none), now) == null);
        ok("another method", s.check(key, "DELETE", "/admin/info", head(key, "GET", "/admin/info", now, w + "5", none), now) == null);
        ok("another body", s.check(key, "GET", "/admin/info", head(key, "GET", "/admin/info", now, w + "6", none).replace(none, none.replace('e', 'f')), now) == null);
        ok("too old", s.check(key, "GET", "/", head(key, "GET", "/", now, w + "7", none), now + 121) == null);
        ok("from the future", s.check(key, "GET", "/", head(key, "GET", "/", now + 200, w + "8", none), now) == null);
        ok("a clock a minute off", s.check(key, "GET", "/", head(key, "GET", "/", now + 60, w + "9", none), now) != null);
        ok("from before a restart", new Signed(now).check(key, "GET", "/", head(key, "GET", "/", now - 5, w, none), now) == null);
        ok("a refused one isn't used up", s.check(key, "GET", "/b", head(key, "GET", "/b", now, w + "4", none), now) != null);
        for (String h : new String[]{null, "", "Bearer x", "Nyx ", "Nyx 1.2.3.4", "Bearer " + new String(key)}) ok("odd: " + h, s.check(key, "GET", "/", h, now) == null);
        ok("no key", s.check(null, "GET", "/", head(key, "GET", "/", now, w + "a", none), now) == null);
        ok("a short key", s.check(new byte[8], "GET", "/", head(new byte[8], "GET", "/", now, w + "b", none), now) == null);

        String light = "{\"entity_id\":\"light.bedroom_lamp\"}", two = "{\"entity_id\":[\"light.a\",\"light.b\"],\"brightness_pct\":40}";
        ok("looks", gate("GET", "/api/states", null, null) && gate("GET", "/api/states/weather.home", null, null));
        ok("not elsewhere", !gate("GET", "/api/config", null, null) && !gate("GET", "/api/states/../config", null, null) && !gate("DELETE", "/api/states/light.a", null, null) && !gate("POST", "/api/states/light.a", light, null));
        ok("lights and fans", gate("POST", "/api/services/light/turn_on", light, null) && gate("POST", "/api/services/light/turn_on", two, null) && gate("POST", "/api/services/fan/turn_off", "{\"entity_id\":\"fan.ceiling\"}", null));
        ok("the weather", gate("POST", "/api/services/weather/get_forecasts?return_response", "{}", null));
        for (String p : new String[]{"lock/unlock", "cover/open_cover", "alarm_control_panel/alarm_disarm", "switch/turn_on", "homeassistant/turn_on", "script/turn_on", "light/reload", "shell_command/x"})
            ok("never " + p, !gate("POST", "/api/services/" + p, light, null));
        ok("a lock dressed as a light", !gate("POST", "/api/services/light/turn_on", "{\"entity_id\":\"lock.front_door\"}", null));
        ok("one among lights", !gate("POST", "/api/services/light/turn_on", "{\"entity_id\":[\"light.a\",\"lock.front_door\"]}", null));
        ok("said twice", !gate("POST", "/api/services/light/turn_on", "{\"entity_id\":\"light.a\",\"entity_id\":\"lock.front_door\"}", null));
        ok("nothing named", !gate("POST", "/api/services/light/turn_on", "{}", null) && !gate("POST", "/api/services/light/turn_on", null, null));
        for (String t : new String[]{"turn off the bedroom lamp", "what's the temperature in the kitchen", "turn off the clock light", "set the fan to 40 percent", "close the blinds"})
            ok("says " + t, gate("POST", "/api/conversation/process", "{}", t));
        for (String t : new String[]{"unlock the front door", "open the garage", "lock up", "disarm the alarm", "open the gate", "turn off the security system", "turn on the garage light"})
            ok("not " + t, !gate("POST", "/api/conversation/process", "{}", t));
        ok("no sentence", !gate("POST", "/api/conversation/process", "{}", null));
        System.out.println("signed: " + (n - bad) + " of " + n + " checks passed");
        if (bad > 0) System.exit(1);
    }
}
