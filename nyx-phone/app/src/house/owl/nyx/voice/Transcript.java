package house.owl.nyx.voice;

import org.json.JSONArray;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.List;

/**
 * The UI's conversation transcript, read from Conductor's completed turns (files/turns.jsonl).
 *
 * It deliberately does not read Brain.history: that is five-minute model context, not a record of what was
 * said. A turn may have no speech, no reply, or a reply whose text lives beside the TTS timing.
 */
public final class Transcript {
    public interface Listener {
        void onTurn(Entry entry);
    }

    public static final class Entry {
        public final long at;
        public final String user;
        public final String nyx;
        public final String route;
        public final String why;

        Entry(long at, String user, String nyx, String route, String why) {
            this.at = at;
            this.user = user;
            this.nyx = nyx;
            this.route = route;
            this.why = why;
        }

        /** Stable enough to avoid a duplicate when a just-finished turn is also in the file read. */
        public String id() {
            return at + ":" + user.hashCode() + ":" + nyx.hashCode();
        }

        public boolean empty() {
            return user.isEmpty() && nyx.isEmpty();
        }
    }

    private Transcript() {
    }

    public static List<Entry> parseTurns(String json) {
        List<Entry> out = new ArrayList<>();
        if (json == null || json.trim().isEmpty()) return out;
        try {
            JSONArray a = new JSONArray(json);
            for (int i = 0; i < a.length(); i++) {
                Entry e = fromJson(a.optJSONObject(i));
                if (e != null && !e.empty()) out.add(e);
            }
        } catch (Exception ignored) {
            // A partially written last line is not a reason to hide the turns that did parse.
        }
        return out;
    }

    public static Entry parseTurn(String json) {
        if (json == null || json.trim().isEmpty()) return null;
        try {
            return fromJson(new JSONObject(json));
        } catch (Exception e) {
            return null;
        }
    }

    private static Entry fromJson(JSONObject t) {
        if (t == null) return null;
        String user = t.optString("text", "").trim();
        String said = "";
        String route = "";
        JSONObject reply = t.optJSONObject("reply");
        if (reply != null) {
            said = reply.optString("text", "").trim();
            route = reply.optString("route", "").trim();
            if (said.isEmpty()) {
                JSONObject tts = reply.optJSONObject("tts");
                if (tts != null) said = tts.optString("spoken", "").trim();
            }
        }
        return new Entry(t.optLong("at", 0), user, said, route, t.optString("why", ""));
    }

    /** On-device checks for the parser, runnable through `nyx face transcript selftest`. */
    public static String selfTest() {
        int checks = 0;
        StringBuilder bad = new StringBuilder();
        try {
            JSONArray a = new JSONArray();
            a.put(new JSONObject().put("at", 1).put("heard", true).put("text", "héllo\nthere")
                    .put("why", "wake").put("reply", new JSONObject().put("text", "Hi.").put("route", "reflex")));
            a.put(new JSONObject().put("at", 2).put("heard", false).put("text", "")
                    .put("reply", new JSONObject().put("text", "")));
            a.put(new JSONObject().put("at", 3).put("heard", true).put("text", "fallback")
                    .put("reply", new JSONObject().put("tts", new JSONObject().put("spoken", "spoken text"))));
            List<Entry> es = parseTurns(a.toString());
            checks++;
            if (es.size() != 2) bad.append(" count=").append(es.size());
            checks++;
            if (!es.get(0).user.equals("héllo\nthere") || !es.get(0).nyx.equals("Hi.")
                    || !es.get(0).route.equals("reflex") || !es.get(0).why.equals("wake"))
                bad.append(" fields");
            checks++;
            if (!es.get(0).id().equals(es.get(0).id()) || es.get(0).id().equals(es.get(1).id()))
                bad.append(" ids");
            checks++;
            if (!es.get(1).nyx.equals("spoken text")) bad.append(" tts fallback");
            checks++;
            if (!parseTurns("[{\"at\":4}, broken]").isEmpty()) bad.append(" malformed");
            checks++;
            if (parseTurn("not json") != null) bad.append(" bad object");
            Entry one = parseTurn(a.getJSONObject(0).toString());
            checks++;
            if (one == null || !one.user.equals("héllo\nthere")) bad.append(" one");
            checks++;
            if (parseTurns("").size() != 0) bad.append(" empty");
        } catch (Exception e) {
            bad.append(" exception ").append(e);
        }
        return bad.length() == 0 ? "Transcript: " + checks + " checks passed" : "FAIL:" + bad;
    }
}