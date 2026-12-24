package house.owl.nyx.personal;

import android.content.Context;
import android.content.SharedPreferences;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.time.YearMonth;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

import house.owl.nyx.brain.HermesWords;

/** The models Hermes offers (brain/models.json, a copy made by tools/models.py) and the one you picked. */
final class Models {
    /** `where`: "home" runs on WiseOwl, "cloud" doesn't. `note` is a warning or null; `first` is on the short list. */
    record Model(String provider, String id, String from, String where, String note, boolean first) {
        String name() {
            return HermesWords.name(id);
        }

        boolean home() {
            return where.equals("home");
        }
    }

    private static List<Model> all;

    private Models() {
    }

    static synchronized List<Model> all(Context c) {
        if (all != null) return all;
        List<Model> out = new ArrayList<>();
        try (InputStream in = c.getAssets().open("brain/models.json")) {
            JSONArray a = new JSONArray(new String(in.readAllBytes(), StandardCharsets.UTF_8));
            for (int k = 0; k < a.length(); k++) {
                JSONObject o = a.getJSONObject(k);
                out.add(new Model(o.getString("provider"), o.getString("id"), o.getString("from"), o.getString("where"), o.isNull("note") ? null : o.getString("note"), o.optBoolean("first")));
            }
        } catch (IOException | JSONException e) {
            Journal.put(c, "no model list", "error", e.getClass().getSimpleName());
        }
        return all = out;
    }

    private static SharedPreferences prefs(Context c) {
        return c.getSharedPreferences("models", 0);
    }

    static Model now(Context c) {
        String id = prefs(c).getString("id", null), p = prefs(c).getString("provider", null);
        for (Model m : all(c)) if (m.id.equals(id) && m.provider.equals(p)) return m;
        return all(c).get(0);
    }

    static void pick(Context c, Model m) {
        prefs(c).edit().putString("id", m.id).putString("provider", m.provider).apply();
        Journal.put(c, "model picked", "model", m.id);
    }

    /** By what was said: "haiku", "sonnet 5.5", "home". The short list first, then the newest of the rest. */
    static Model called(Context c, String which) {
        String w = which.toLowerCase(Locale.US).replaceAll("[^a-z0-9.]+", " ").replace("deep seek", "deepseek").trim();
        for (int round = 0; round < 2; round++) {
            for (Model m : all(c)) {
                if (round == 0 && !m.first) continue;
                if (w.equals("home") ? m.home() : (" " + m.from + " " + m.name() + " ").toLowerCase(Locale.US).contains(" " + w)
                        || (" " + m.name() + " ").toLowerCase(Locale.US).contains(" " + w.replaceFirst("^claude ", "") + " ")) return m;
            }
        }
        return null;
    }

    // ------------------------------------------------------------------ how much, this month

    static void used(Context c, Model m, long in, long out) {
        String k = YearMonth.now() + " " + m.id;
        prefs(c).edit().putLong("in " + k, prefs(c).getLong("in " + k, 0) + in).putLong("out " + k, prefs(c).getLong("out " + k, 0) + out)
                .putInt("n " + k, prefs(c).getInt("n " + k, 0) + 1).apply();
    }

    /** "12 questions, 70k words' worth in, 1k out" or null. */
    static String use(Context c, Model m) {
        String k = YearMonth.now() + " " + m.id;
        int n = prefs(c).getInt("n " + k, 0);
        return n == 0 ? null : String.format(Locale.US, "%d question%s this month, %,d tokens in, %,d out", n, n == 1 ? "" : "s", prefs(c).getLong("in " + k, 0), prefs(c).getLong("out " + k, 0));
    }
}
