package house.owl.nyx.brain;

import java.util.Locale;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * What the kiosk's own mind may ask of Home Assistant. It may look, turn lights and fans, and hand a sentence to Home Assistant's own
 * words, but nothing with a lock, a garage, a gate or an alarm system in it: anyone in the room can talk to it. Plain Java:
 * tests/SignedExam.java.
 */
public final class StayGate {
    private static final Pattern ID = Pattern.compile("\"entity_id\"\\s*:\\s*(\"[^\"]*\"|\\[[^\\]]*])"), ONE = Pattern.compile("\"([^\"]*)\"");
    private static final Set<String> DOES = Set.of("turn_on", "turn_off", "toggle", "set_percentage");

    private StayGate() {
    }

    /** `text`: the sentence, for /api/conversation/process; else null. */
    public static boolean may(String method, String path, String body, String text) {
        String p = path.replaceFirst("\\?.*", "");
        if (method.equals("GET")) return p.equals("/api/states") || p.matches("/api/states/[a-z0-9_%.]+");
        if (!method.equals("POST")) return false;
        if (p.equals("/api/template") || p.equals("/api/services/weather/get_forecasts")) return true;
        if (p.equals("/api/conversation/process")) return text != null && !HouseGate.guarded(text) && !text.toLowerCase(Locale.US).contains("garage");
        Matcher s = Pattern.compile("/api/services/(light|fan)/([a-z_]+)").matcher(p);
        if (!s.matches() || !DOES.contains(s.group(2)) || body == null) return false;
        Matcher ids = ID.matcher(body);
        if (!ids.find()) return false;
        Matcher one = ONE.matcher(ids.group(1));
        int n = 0;
        while (one.find()) {
            n++;
            if (!HouseGate.domain(one.group(1)).equals(s.group(1)) || HouseGate.kind(one.group(1), "", "", false, false) == null) return false;
        }
        return n > 0 && !ids.find();
    }
}
