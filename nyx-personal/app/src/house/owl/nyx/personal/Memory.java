package house.owl.nyx.personal;

import android.content.Context;

import org.json.JSONArray;
import org.json.JSONException;

import java.io.File;
import java.io.IOException;
import java.security.GeneralSecurityException;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;

import house.owl.nyx.brain.MemoryWords;

/** What you asked her to remember: encrypted on this phone. Only what you said to keep, never something she picked up. */
final class Memory {
    private static final int MOST = 200;
    private static List<String> notes;

    private Memory() {
    }

    private static File file(Context c) {
        return new File(c.getFilesDir(), "notes");
    }

    static synchronized List<String> notes(Context c) {
        if (notes == null) {
            List<String> all = new ArrayList<>();
            try {
                String s = Vault.read(file(c));
                JSONArray a = new JSONArray(s == null ? "[]" : s);
                for (int n = 0; n < a.length(); n++) all.add(a.getString(n));
            } catch (GeneralSecurityException | IOException | JSONException | RuntimeException e) {
                Journal.put(c, "notes not read", "error", e.getClass().getSimpleName());
                return all;
            }
            notes = all;
        }
        return new ArrayList<>(notes);
    }

    private static synchronized boolean write(Context c, List<String> all) {
        try {
            Vault.write(file(c), new JSONArray(all).toString());
            notes = all;
            return true;
        } catch (GeneralSecurityException | IOException | RuntimeException e) {
            Journal.put(c, "notes not kept", "error", e.getClass().getSimpleName());
            return false;
        }
    }

    /** False when it couldn't be kept, or there are too many. */
    static synchronized boolean add(Context c, String note) {
        List<String> all = notes(c);
        all.removeIf(note::equalsIgnoreCase);
        if (all.size() >= MOST) return false;
        all.add(note);
        return write(c, all);
    }

    static synchronized void change(Context c, String was, String now) {
        List<String> all = notes(c);
        int n = all.indexOf(was);
        if (n < 0) return;
        if (now == null || now.isBlank()) all.remove(n);
        else all.set(n, MemoryWords.note(now));
        write(c, all);
    }

    /** May she write down new ones? */
    static boolean learns(Context c) {
        return c.getSharedPreferences("memory", 0).getBoolean("learns", true);
    }

    static void learns(Context c, boolean on) {
        c.getSharedPreferences("memory", 0).edit().putBoolean("learns", on).apply();
    }

    /** "sister" -> the name in your contacts. */
    static Map<String, String> people(Context c) {
        Map<String, String> out = new TreeMap<>();
        for (Map.Entry<String, ?> e : c.getSharedPreferences("people", 0).getAll().entrySet()) if (e.getValue() instanceof String s) out.put(e.getKey(), s);
        return out;
    }

    /** What goes along with a question to Hermes: only the notes, and the people, it is about. */
    static List<String> fit(Context c, String heard) {
        List<String> all = notes(c);
        people(c).forEach((who, name) -> all.add(name + " is my " + who));
        return MemoryWords.fit(heard, all);
    }
}
