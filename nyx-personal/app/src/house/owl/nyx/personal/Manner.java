package house.owl.nyx.personal;

import android.content.Context;
import android.content.SharedPreferences;

import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;

import house.owl.nyx.brain.BigBrain;
import house.owl.nyx.brain.Move;
import house.owl.nyx.brain.Style;
import house.owl.nyx.voice.Brain;

/** How you want her to talk: kept here, on the phone, and nowhere else. `Style` makes the words of it. */
final class Manner {
    private Manner() {
    }

    static SharedPreferences prefs(Context c) {
        return c.getSharedPreferences("manner", 0);
    }

    /** The setting, whatever today is like. Her own prompt is for a phone you carry: anyone in the room talks to a kiosk. */
    static String always(Context c) {
        String set = prefs(c).getString("set", null);
        boolean kiosk = Stay.on(c);
        if (set == null || set.equals(Style.MINE)) return kiosk ? Style.FLIRTY : Style.MINE;
        return styles(c).contains(set) ? set : Style.FLIRTY;
    }

    /** What there is to choose from on this phone. */
    static List<String> styles(Context c) {
        return Stay.on(c) ? Style.SIX : java.util.stream.Stream.concat(java.util.stream.Stream.of(Style.MINE), Style.SIX.stream()).toList();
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
        return as(c, t == null ? always(c) : t);
    }

    /** How she would be in that style, with your name and the rest: to try one before choosing it. */
    static Style.Choice as(Context c, String set) {
        return new Style.Choice(set, prefs(c).getString("name", null), pets(c), prefs(c).getString("never", null), prefs(c).getString("own", null), length(c), prefs(c).getString("prompt", null));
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

    /** Her own prompt, in your words; empty: the one she came with. */
    static void prompt(Context c, String s) {
        String t = Style.lines(s, Style.PROMPT);
        if (t == null || t.equals(Style.lines(Style.MINE_FIRST, Style.PROMPT))) prefs(c).edit().remove("prompt").apply();
        else prefs(c).edit().putString("prompt", t).apply();
    }

    /** What was said before would pull her back into the old tone: every conversation starts afresh. */
    static void forget(Context c) {
        Hermes.forget();
        if (!Stay.on(c)) return;
        BigBrain.get(c).newSession();
        Brain b = Brain.get();
        if (b != null) b.restyle();
    }

    /** "Be sweet today" goes until midnight, "always be sweet" is the setting. "Call me Sam". Returns what she says to it. */
    static String done(Context c, Move m) {
        String say;
        if (m.tool.equals("voice")) return Voices.done(c, m.str("set"));        // what was said before may stay: only the sound is another
        if (m.tool.equals("callme")) {
            String name = m.str("name"), drop = m.str("drop");
            if (name != null) {
                write(c, "name", name, Style.NAME);
                say = now(c).executive() ? "Understood, " + now(c).name() + "." : "Okay, " + now(c).name() + " it is.";
            } else if (drop.equals("*")) {
                for (String s : Style.PETS) pet(c, s, false);
                say = "Okay, no more pet names.";
            } else {
                if (drop.equalsIgnoreCase(now(c).name())) write(c, "name", null, Style.NAME);
                pet(c, drop, false);
                no(c, drop);
                say = "Okay, I won't call you that again.";
            }
        } else {
            String set = m.str("set"), always = always(c);
            // "be flirty" where she flirts already, in your own words: that is what she goes back to
            if (Style.FLIRTY.equals(set) && always.equals(Style.MINE)) set = Style.MINE;
            if (set == null) today(c, null);
            else if (Boolean.TRUE.equals(m.args.get("always"))) always(c, set);
            else today(c, set.equals(always) ? null : set);
            say = Style.changed(now(c), set == null, today(c) != null);
        }
        forget(c);
        return say;
    }
}
