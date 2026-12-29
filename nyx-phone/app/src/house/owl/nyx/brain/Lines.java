package house.owl.nyx.brain;

import android.content.Context;
import android.util.Log;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.File;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.HashMap;
import java.util.Map;
import java.util.Random;

/**
 * Her reflex lines: pools in assets/brain/lines.json (a pushed files/brain/lines.json wins), with {name} filled in.
 * She never says the same line of a pool twice in a row (plan.md §3, tier 1).
 */
public final class Lines {
    private static volatile Lines instance;
    private final Map<String, String[]> pools = new HashMap<>();
    private final Map<String, Integer> last = new HashMap<>();
    private final Random random = new Random();
    private final Context ctx;

    private Lines(Context c) {
        ctx = c.getApplicationContext();
        try {
            File custom = new File(c.getFilesDir(), "brain/lines.json");
            String s;
            if (custom.isFile()) s = new String(Files.readAllBytes(custom.toPath()), StandardCharsets.UTF_8);
            else try (InputStream in = c.getAssets().open(house.owl.nyx.Site.BRAIN + "/lines.json")) {
                s = new String(in.readAllBytes(), StandardCharsets.UTF_8);
            }
            JSONObject j = new JSONObject(s);
            for (java.util.Iterator<String> it = j.keys(); it.hasNext(); ) {
                String k = it.next();
                JSONArray a = j.optJSONArray(k);
                if (a == null) continue;
                String[] p = new String[a.length()];
                for (int i = 0; i < p.length; i++) p[i] = a.getString(i);
                pools.put(k, p);
            }
        } catch (Exception e) {
            Log.e(Mind.TAG, "no lines", e);
        }
    }

    public static synchronized Lines get(Context c) {
        if (instance == null) instance = new Lines(c);
        return instance;
    }

    /** Reloads after a push of files/brain/lines.json. */
    public static synchronized void reload() {
        instance = null;
    }

    /** Her pools, for the test. */
    Map<String, String[]> pools() {
        return pools;
    }

    /** A line from `pool` (or the one of today's style, "time.executive", if there is one) with {k} replaced by the following values: pick("timer_set", "len", "ten minutes"). */
    public synchronized String pick(String pool, String... kv) {
        String style = pool + "." + house.owl.nyx.Site.manner(ctx);
        if (pools.containsKey(style)) pool = style;
        String[] p = pools.get(pool);
        if (p == null || p.length == 0) return "";
        int i = random.nextInt(p.length);
        Integer prev = last.get(pool);
        if (p.length > 1 && prev != null && i == prev) i = (i + 1 + random.nextInt(p.length - 1)) % p.length;
        last.put(pool, i);
        String s = p[i];
        for (int k = 0; k + 1 < kv.length; k += 2) s = s.replace("{" + kv[k] + "}", kv[k + 1]);
        return s;
    }

    public boolean has(String pool) {
        return pools.containsKey(pool);
    }
}
