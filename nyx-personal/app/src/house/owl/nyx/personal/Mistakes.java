package house.owl.nyx.personal;

import android.content.Context;
import android.content.SharedPreferences;
import android.os.SystemClock;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.time.LocalDateTime;
import java.time.temporal.ChronoUnit;

/** "That was wrong": only then does she keep that one request, on this phone, for you to read or delete. */
final class Mistakes {
    private static String heard, tool;
    private static long heardAt;

    private Mistakes() {
    }

    private static SharedPreferences prefs(Context c) {
        return c.getSharedPreferences("mistakes", 0);
    }

    /** In memory only, for ten minutes, in case the next thing you say is that she got it wrong. */
    static void last(String words, String did) {
        heard = History.hidden() ? null : house.owl.nyx.brain.Keep.hide(words);
        tool = did;
        heardAt = SystemClock.elapsedRealtime();
    }

    static boolean keep(Context c) {
        if (heard == null || SystemClock.elapsedRealtime() - heardAt > 600_000) return false;
        JSONArray all = all(c);
        try {
            all.put(new JSONObject().put("at", LocalDateTime.now().truncatedTo(ChronoUnit.MINUTES).toString()).put("heard", heard).put("did", tool));
        } catch (JSONException e) {
            return false;
        }
        while (all.length() > 200) all.remove(0);
        prefs(c).edit().putString("all", all.toString()).apply();
        heard = null;
        return true;
    }

    static JSONArray all(Context c) {
        try {
            return new JSONArray(prefs(c).getString("all", "[]"));
        } catch (JSONException e) {
            return new JSONArray();
        }
    }

    /** Those from before that day go. */
    static void old(Context c, java.time.LocalDate first) {
        JSONArray all = all(c), keep = new JSONArray();
        for (int n = 0; n < all.length(); n++) if (all.optJSONObject(n) != null && all.optJSONObject(n).optString("at").compareTo(first.toString()) >= 0) keep.put(all.optJSONObject(n));
        if (keep.length() < all.length()) prefs(c).edit().putString("all", keep.toString()).apply();
    }

    static void forget(Context c) {
        prefs(c).edit().remove("all").apply();
    }

    /** Up to 0.11.0 there was a two-week test with daily counts: those go, the mistakes stay. */
    static void tidy(Context c) {
        String old = c.getSharedPreferences("trial", 0).getString("mistakes", null);
        if (old != null) prefs(c).edit().putString("all", old).commit();
        c.deleteSharedPreferences("trial");
    }
}
