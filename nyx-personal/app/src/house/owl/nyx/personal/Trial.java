package house.owl.nyx.personal;

import android.app.role.RoleManager;
import android.content.Context;
import android.content.SharedPreferences;
import android.os.SystemClock;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.temporal.ChronoUnit;

/**
 * Your two weeks with her as the only assistant: how often you asked, how often she missed it, and whether another assistant took over. The
 * numbers hold no words. Only when you say "that was wrong" does she keep that one request, on this phone, for you to read or delete.
 */
final class Trial {
    static final int DAYS = 14;
    private static String heard, tool;
    private static long heardAt;

    private Trial() {
    }

    private static SharedPreferences prefs(Context c) {
        return c.getSharedPreferences("trial", 0);
    }

    static LocalDate start(Context c) {
        String s = prefs(c).getString("start", null);
        return s == null ? null : LocalDate.parse(s);
    }

    static void begin(Context c) {
        prefs(c).edit().putString("start", LocalDate.now().toString()).remove("away").remove("d" + LocalDate.now()).putBoolean("gone", false).apply();
        Journal.put(c, "two weeks begun");
    }

    static void end(Context c) {
        prefs(c).edit().remove("start").apply();
    }

    // ------------------------------------------------------------------ counting

    /** asked, missed (she caught no words), wrong (you said so), called ("Hey Nyx") and idle (called, but nobody said anything). */
    static synchronized void count(Context c, String what) {
        SharedPreferences p = prefs(c);
        String day = "d" + LocalDate.now();
        try {
            JSONObject o = new JSONObject(p.getString(day, "{}"));
            p.edit().putString(day, o.put(what, o.optInt(what) + 1).toString()).apply();
        } catch (JSONException e) {
            p.edit().remove(day).apply();
        }
    }

    static int sum(Context c, String what, LocalDate from) {
        int n = 0;
        for (LocalDate d = from; !d.isAfter(LocalDate.now()); d = d.plusDays(1)) {
            try {
                n += new JSONObject(prefs(c).getString("d" + d, "{}")).optInt(what);
            } catch (JSONException e) {
                // that day's numbers are lost
            }
        }
        return n;
    }

    /** Whether she is this phone's assistant, looked at whenever her service starts or stops. An update or a restart doesn't count as away. */
    static void role(Context c) {
        boolean gone = !c.getSystemService(RoleManager.class).isRoleHeld(RoleManager.ROLE_ASSISTANT);
        SharedPreferences p = prefs(c);
        if (start(c) == null || gone == p.getBoolean("gone", false)) return;
        SharedPreferences.Editor e = p.edit().putBoolean("gone", gone);
        if (gone) e.putString("away", LocalDate.now().toString());
        e.apply();
        Journal.put(c, gone ? "another assistant took over" : "back as the assistant");
    }

    static String line(Context c) {
        LocalDate s = start(c);
        if (s == null) return null;
        long day = ChronoUnit.DAYS.between(s, LocalDate.now()) + 1;
        int asked = sum(c, "asked", s), missed = sum(c, "missed", s), wrong = sum(c, "wrong", s), called = sum(c, "called", s), idle = sum(c, "idle", s);
        String away = prefs(c).getString("away", null);
        return (day > DAYS ? "The two weeks are done." : "Day " + day + " of " + DAYS + ".") + "\n\n" + asked + (asked == 1 ? " request" : " requests") + "\n" + wrong + " you marked wrong\n" + missed + " she didn't catch"
                + (called == 0 ? "" : "\n" + called + " times called with “Hey Nyx”, " + idle + " of them with nothing after it")
                + "\n\n" + (prefs(c).getBoolean("gone", false) ? "Another assistant has been this phone's since " + away + "." : away != null ? "Another assistant took over once, last on " + away + "." : "She has been your only assistant the whole time.");
    }

    // ------------------------------------------------------------------ "that was wrong"

    /** In memory only, for ten minutes, in case the next thing you say is that she got it wrong. */
    static void last(String words, String did) {
        heard = words;
        tool = did;
        heardAt = SystemClock.elapsedRealtime();
    }

    static boolean wrong(Context c) {
        if (heard == null || SystemClock.elapsedRealtime() - heardAt > 600_000) return false;
        JSONArray all = mistakes(c);
        try {
            all.put(new JSONObject().put("at", LocalDateTime.now().truncatedTo(ChronoUnit.MINUTES).toString()).put("heard", heard).put("did", tool));
        } catch (JSONException e) {
            return false;
        }
        while (all.length() > 200) all.remove(0);
        prefs(c).edit().putString("mistakes", all.toString()).apply();
        heard = null;
        count(c, "wrong");
        return true;
    }

    static JSONArray mistakes(Context c) {
        try {
            return new JSONArray(prefs(c).getString("mistakes", "[]"));
        } catch (JSONException e) {
            return new JSONArray();
        }
    }

    static void forget(Context c) {
        prefs(c).edit().remove("mistakes").apply();
    }
}
