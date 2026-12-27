package house.owl.nyx.personal;

import android.content.Context;
import android.content.SharedPreferences;

import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;

import house.owl.nyx.brain.Style;

/** How you want her to talk: kept here, on the phone, and nowhere else. `Style` makes the words of it. */
final class Manner {
    private Manner() {
    }

    static SharedPreferences prefs(Context c) {
        return c.getSharedPreferences("manner", 0);
    }

    /** The setting, whatever today is like. */
    static String always(Context c) {
        return Style.SWEET.equals(prefs(c).getString("set", null)) ? Style.SWEET : Style.FLIRTY;
    }

    /** Only until midnight, or null. */
    static String today(Context c) {
        SharedPreferences p = prefs(c);
        return LocalDate.now().toString().equals(p.getString("today_on", null)) ? p.getString("today", null) : null;
    }

    static void always(Context c, String set) {
        prefs(c).edit().putString("set", set).remove("today").remove("today_on").apply();
    }

    static void today(Context c, String set) {
        if (set == null) prefs(c).edit().remove("today").remove("today_on").apply();
        else prefs(c).edit().putString("today", set).putString("today_on", LocalDate.now().toString()).apply();
    }

    /** For the silent test ("judge" in ShellReceiver), which must not touch your setting. */
    static volatile String test;

    static Style.Choice now(Context c) {
        String t = test != null ? test : today(c);
        return new Style.Choice(t == null ? always(c) : t, prefs(c).getString("name", null), pets(c), prefs(c).getString("never", null), prefs(c).getString("own", null), length(c));
    }

    static List<String> pets(Context c) {
        List<String> out = new ArrayList<>();
        for (String s : prefs(c).getString("pets", "gorgeous,trouble").split(",")) if (Style.PETS.contains(s)) out.add(s);
        return out;
    }

    static void pet(Context c, String pet, boolean on) {
        List<String> is = pets(c), out = new ArrayList<>();
        for (String s : Style.PETS) if (s.equals(pet) ? on : is.contains(s)) out.add(s);
        prefs(c).edit().putString("pets", String.join(",", out)).apply();
    }

    static int length(Context c) {
        return Math.max(-1, Math.min(1, prefs(c).getInt("length", 0)));
    }

    static void length(Context c, int n) {
        prefs(c).edit().putInt("length", n).apply();
    }

    /** "name", "never" or "own"; empty takes it away. */
    static void write(Context c, String key, String s, int most) {
        String t = Style.clean(s, most);
        if (t == null) prefs(c).edit().remove(key).apply();
        else prefs(c).edit().putString(key, t).apply();
    }

    static void no(Context c, String word) {
        String was = prefs(c).getString("never", null);
        if (was == null || !List.of(was.split(", ")).contains(word)) write(c, "never", was == null ? word : was + ", " + word, Style.NEVER);
    }
}
