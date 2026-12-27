package house.owl.nyx.personal;

import android.content.Context;
import android.content.SharedPreferences;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.io.IOException;
import java.time.LocalDate;
import java.time.YearMonth;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;

import house.owl.nyx.brain.CloudWords;
import house.owl.nyx.brain.HermesWords;
import house.owl.nyx.brain.ModelList;
import house.owl.nyx.brain.Prices;

/** Which models there are (what your Hermes says it has, and what your own keys open), the one you picked, and what they cost this month. */
final class Models {
    /** `where`: "home" never leaves your house, "cloud" does, "" isn't known. `note` is a warning or null; `first` is on the short list. */
    record Model(String provider, String id, String from, String where, String note, boolean first, String kind) {
        String name() {
            return id.isEmpty() ? "Hermes's own choice" : HermesWords.name(id);
        }

        boolean home() {
            return where.equals("home");
        }

        /** The company it is asked from directly, with your key, or null: then Hermes asks it. */
        String own() {
            return provider.startsWith(OWN) ? provider.substring(OWN.length()) : null;
        }

        /** "at home", "in the cloud", "in the cloud, with your key". */
        String place() {
            return home() ? "at home" : own() != null ? "in the cloud, with your key" : where.isEmpty() ? "through Hermes" : "in the cloud";
        }

        private String purse() {
            return (own() != null ? provider + "/" : "") + id;
        }
    }

    static final String OWN = "own:";
    static final int[] LIMITS = {5, 15, 30, 50, 0};
    private static final int LIMIT = 15;
    private static final long DAY_MS = 24 * 3_600_000L;
    /** Whatever Hermes is set to, when it hasn't said what that is. */
    private static final Model UNKNOWN = new Model("", "", "Hermes", "", null, false, null);
    private static List<Model> all;
    private static boolean asking;

    private Models() {
    }

    private static SharedPreferences prefs(Context c) {
        return c.getSharedPreferences("models", 0);
    }

    // ------------------------------------------------------------------ what there is

    static synchronized List<Model> all(Context c) {
        if (all != null) return all;
        List<ModelList.Shop> shops = new ArrayList<>();
        String slug = null, id = null;
        try {
            JSONObject o = new JSONObject(prefs(c).getString("hermes", "{}"));
            JSONArray p = Hermes.ready(c) ? o.optJSONArray("providers") : null;
            slug = o.optString("provider", null);
            id = o.optString("model", null);
            for (int k = 0; p != null && k < p.length(); k++) {
                JSONObject s = p.getJSONObject(k);
                shops.add(new ModelList.Shop(s.getString("slug"), shop(s), ModelList.near(s.optString("api_url", null)), false, strings(s.optJSONArray("models")), new HashSet<>(strings(s.optJSONArray("big")))));
            }
            for (String who : CloudWords.ALL) {
                if (!Cloud.ready(c, who)) continue;
                List<String> ids = new ArrayList<>();
                JSONArray a = new JSONArray(prefs(c).getString(OWN + who, "[]"));
                for (int k = 0; k < a.length(); k++) ids.add(a.getJSONObject(k).getString("id"));
                shops.add(new ModelList.Shop(OWN + who, CloudWords.name(who) + ", with your key", false, true, ids, Set.of()));
            }
        } catch (JSONException e) {
            Journal.put(c, "no model list", "error", "JSONException");
        }
        List<Model> out = new ArrayList<>();
        for (ModelList.Item i : ModelList.of(shops, slug, id)) out.add(new Model(i.shop().slug(), i.id(), i.shop().name(), i.home() ? "home" : "cloud", i.note(), i.first(), i.kind()));
        return all = List.copyOf(out);
    }

    private static String shop(JSONObject s) throws JSONException {
        return switch (s.getString("slug")) {
            case "anthropic" -> "Anthropic";
            case "gemini", "google" -> "Google";
            case "openai", "openai-api" -> "OpenAI";
            default -> s.optString("name", s.getString("slug"));
        };
    }

    private static List<String> strings(JSONArray a) {
        List<String> out = new ArrayList<>();
        for (int k = 0; a != null && k < a.length(); k++) {
            String s = a.opt(k) instanceof JSONObject o ? o.optString("id") : a.optString(k);
            if (!s.isBlank()) out.add(s);
        }
        return out;
    }

    /** Something changed: a key, a list, the connection. */
    static synchronized void changed() {
        all = null;
    }

    /** Asks Hermes and the companies again, when that is a day ago or you are looking (`now`). `then` runs on the main thread if there was news. */
    static void refresh(Context c, boolean now, Runnable then) {
        Context app = c.getApplicationContext();
        long age = System.currentTimeMillis() - prefs(app).getLong("asked", 0);
        synchronized (Models.class) {
            if (asking || age >= 0 && age < (now ? 60_000 : DAY_MS)) return;
            asking = true;
        }
        Hermes.background(() -> {
            String before = prefs(app).getString("hermes", null);
            boolean news = false, soon = false;
            try {
                if (Hermes.ready(app)) {
                    JSONObject o = Hermes.options(app), keep = new JSONObject().put("model", o.optString("model", null)).put("provider", o.optString("provider", null));
                    JSONArray in = o.getJSONArray("providers"), out = new JSONArray();
                    for (int k = 0; k < in.length(); k++) {
                        JSONObject p = in.getJSONObject(k);
                        out.put(new JSONObject().put("slug", p.getString("slug")).put("name", p.optString("name", null)).put("api_url", p.isNull("api_url") ? null : p.optString("api_url"))
                                .put("models", new JSONArray(strings(p.optJSONArray("models")))).put("big", new JSONArray(strings(p.optJSONArray("big")))));
                    }
                    prefs(app).edit().putString("hermes", keep.put("providers", out).toString()).commit();
                    news = !keep.toString().equals(before);
                }
            } catch (IOException | JSONException | RuntimeException e) {
                soon = e instanceof IOException;                // no connection. One that has no list to give isn't bothered again today: a model has to answer it
                Journal.put(app, "models not asked", "error", e.getClass().getSimpleName());
            }
            for (String who : CloudWords.ALL) {
                if (!Cloud.ready(app, who)) continue;
                Cloud.Listed l = Cloud.list(app, who, null);
                if (l.error() == null) news |= keep(app, who, l.models());
            }
            prefs(app).edit().putLong("asked", System.currentTimeMillis() - (soon ? DAY_MS - 600_000 : 0)).commit();
            synchronized (Models.class) {
                asking = false;
                all = null;
            }
            if (news && then != null) new android.os.Handler(app.getMainLooper()).post(then);
        });
    }

    /** Hermes was just connected: what it said before is no reason to wait. */
    static void anew(Context c, Runnable then) {
        prefs(c).edit().remove("asked").commit();
        refresh(c, true, then);
    }

    /** What a company says your key opens. */
    static boolean keep(Context c, String who, JSONArray models) {
        boolean news = !models.toString().equals(prefs(c).getString(OWN + who, null));
        prefs(c).edit().putString(OWN + who, models.toString()).commit();
        changed();
        return news;
    }

    /** What that model of a company can do: "effort", "search". */
    static boolean can(Context c, Model m, String what) {
        try {
            JSONArray a = new JSONArray(prefs(c).getString(m.provider, "[]"));
            for (int k = 0; k < a.length(); k++) if (a.getJSONObject(k).getString("id").equals(m.id)) return a.getJSONObject(k).optBoolean(what);
        } catch (JSONException e) {
            // then it can't
        }
        return false;
    }

    // ------------------------------------------------------------------ yours

    /** The one you picked, also when it isn't in the list (any more): she never moves to another by herself. Without a pick, what Hermes uses. */
    static Model now(Context c) {
        String id = prefs(c).getString("id", null), p = prefs(c).getString("provider", null);
        if (id != null && p != null) {
            for (Model m : all(c)) if (m.id.equals(id) && m.provider.equals(p)) return m;
            // before 0.17.0 it wasn't written down where it runs
            String where = prefs(c).getString("where", p.startsWith("ollama") && !id.endsWith(":cloud") ? "home" : "cloud");
            return new Model(p, id, p, where, null, false, null);
        }
        try {
            JSONObject o = new JSONObject(prefs(c).getString("hermes", "{}"));
            for (Model m : all(c)) if (m.id.equals(o.optString("model")) && m.provider.equals(o.optString("provider"))) return m;
        } catch (JSONException e) {
            // not known
        }
        return UNKNOWN;
    }

    static void pick(Context c, Model m) {
        prefs(c).edit().putString("id", m.id).putString("provider", m.provider).putString("where", m.where).apply();
        Journal.put(c, "model picked", "model", m.id, "provider", m.provider);
    }

    /** The key it needed is gone: back to Hermes, at home if it can. */
    static void dropped(Context c, String who) {
        prefs(c).edit().remove(OWN + who).commit();
        boolean his = (OWN + who).equals(prefs(c).getString("provider", null));
        if (his) prefs(c).edit().remove("id").remove("provider").remove("where").commit();
        changed();
        Model home = home(c);
        if (his && home != null) pick(c, home);
    }

    /** Is there anybody to ask? */
    static boolean ready(Context c) {
        return Hermes.ready(c) || now(c).own() != null;
    }

    /** One that runs in your own house, through Hermes; null when there is none. */
    static Model home(Context c) {
        if (!Hermes.ready(c)) return null;
        Model now = now(c);
        if (now.home()) return now;
        for (Model m : all(c)) if (m.home() && m.note == null) return m;
        return null;
    }

    /** For what only Hermes can do: your pick when it is one of his, else one at home, else whatever he uses. */
    static Model hermes(Context c) {
        Model now = now(c), home = home(c);
        return now.own() == null ? now : home != null ? home : UNKNOWN;
    }

    /** By what was said: "haiku", "sonnet 5.5", "home", "own claude". The short list first, then the rest in order. */
    static Model called(Context c, String which) {
        String w = which.toLowerCase(Locale.US).replaceAll("[^a-z0-9.]+", " ").replace("deep seek", "deepseek").trim();
        boolean own = w.startsWith("own ");
        if (own) w = w.substring(4);
        for (int round = 0; round < 2; round++) {
            for (Model m : all(c)) {
                if (round == 0 && !m.first || own && m.own() == null) continue;
                if (w.equals("home") ? m.home() : (" " + m.from + " " + m.name() + " ").toLowerCase(Locale.US).contains(" " + w)
                        || (" " + m.name() + " ").toLowerCase(Locale.US).contains(" " + w.replaceFirst("^claude ", "") + " ")) return m;
            }
        }
        return null;
    }

    // ------------------------------------------------------------------ how much, this month

    /** After every answer. `searches`: those the company did and charges for. */
    static synchronized void used(Context c, Model m, long in, long out, int searches) {
        before(c);
        String k = YearMonth.now() + " " + m.purse();
        SharedPreferences p = prefs(c);
        SharedPreferences.Editor e = p.edit().putLong("in " + k, p.getLong("in " + k, 0) + in).putLong("out " + k, p.getLong("out " + k, 0) + out).putInt("n " + k, p.getInt("n " + k, 0) + 1);
        if (m.where.equals("cloud")) e.putLong("cost " + k, p.getLong("cost " + k, 0) + Prices.cost(m.id, LocalDate.now(), in, out, searches));
        e.commit();
    }

    /** An answer that broke off after it began: it was charged, but nobody said how much. As much as one usually takes. */
    static void broke(Context c, Model m, long in, long out) {
        String k = YearMonth.now() + " " + m.purse();
        int n = prefs(c).getInt("n " + k, 0);
        if (n > 0) in = Math.max(in, prefs(c).getLong("in " + k, 0) / n);
        used(c, m, in > 0 ? in : 20_000, Math.max(out, 300), 0);
    }

    /** Before 0.17.0 only the tokens were counted. */
    private static void before(Context c) {
        SharedPreferences p = prefs(c);
        if (p.getBoolean("priced", false)) return;
        SharedPreferences.Editor e = p.edit().putBoolean("priced", true);
        String at = "in " + YearMonth.now() + " ";
        for (String k : p.getAll().keySet()) {
            if (!k.startsWith(at)) continue;
            String id = k.substring(at.length());
            if (id.matches("(?:claude|gemini|gpt).*|.*[/].*|.*:cloud")) e.putLong("cost" + k.substring(2), Prices.cost(id, LocalDate.now(), p.getLong(k, 0), p.getLong("out" + k.substring(2), 0), 0));
        }
        e.commit();
    }

    /** One line of this month's bill. */
    record Spent(String name, String how, long cost, boolean known) {
    }

    static synchronized List<Spent> bill(Context c) {
        before(c);
        String at = "cost " + YearMonth.now() + " ";
        Map<String, Spent> out = new TreeMap<>();
        for (Map.Entry<String, ?> x : prefs(c).getAll().entrySet()) {
            if (!x.getKey().startsWith(at) || !(x.getValue() instanceof Long cost)) continue;
            String purse = x.getKey().substring(at.length()), id = purse.startsWith(OWN) ? purse.substring(purse.indexOf('/') + 1) : purse;
            int n = prefs(c).getInt("n " + YearMonth.now() + " " + purse, 0);
            out.put(String.format(Locale.US, "%020d %s", Long.MAX_VALUE - cost, purse), new Spent(HermesWords.name(id), (n == 1 ? "1 question" : n + " questions") + (purse.startsWith(OWN) ? ", with your key" : ", through Hermes"), cost, Prices.of(id, LocalDate.now()).known()));
        }
        return new ArrayList<>(out.values());
    }

    /** In millionths of a dollar. */
    static long spent(Context c) {
        long all = 0;
        for (Spent s : bill(c)) all += s.cost;
        return all;
    }

    /** In dollars a month; 0 for none. */
    static int limit(Context c) {
        return prefs(c).getInt("limit", LIMIT);
    }

    static void limit(Context c, int dollars) {
        prefs(c).edit().putInt("limit", dollars).remove("told").apply();
    }

    static boolean over(Context c) {
        int l = limit(c);
        return l > 0 && spent(c) >= l * 1_000_000L;
    }

    /** "$0.42 of $15 this month". */
    static String sofar(Context c) {
        int l = limit(c);
        return Prices.dollars(spent(c)) + (l > 0 ? " of $" + l : "") + " this month";
    }

    /** What she says about it after an answer: once at 80%, once at the end. Else null. */
    static synchronized String remark(Context c) {
        int l = limit(c);
        long s = l == 0 ? 0 : spent(c);
        String step = l == 0 || s < l * 800_000L ? null : s < l * 1_000_000L ? "most" : "all", is = YearMonth.now() + " " + step;
        if (step == null || is.equals(prefs(c).getString("told", null))) return null;
        prefs(c).edit().putString("told", is).commit();
        if (step.equals("most")) return "By the way, " + Prices.dollars(s) + " of this month's $" + l + " for cloud models is used up.";
        Model home = home(c);
        return "That was the last of this month's $" + l + " for cloud models. Until next month " + (home != null ? home.name() + " at home answers" : "I'll answer with what the phone has") + ", unless you raise it in my settings.";
    }

    /** "12 questions this month, $0.02" or null. */
    static String use(Context c, Model m) {
        String k = YearMonth.now() + " " + m.purse();
        int n = prefs(c).getInt("n " + k, 0);
        return n == 0 ? null : (n == 1 ? "1 question" : n + " questions") + " this month" + (m.home() ? "" : ", " + Prices.dollars(prefs(c).getLong("cost " + k, 0)));
    }
}
