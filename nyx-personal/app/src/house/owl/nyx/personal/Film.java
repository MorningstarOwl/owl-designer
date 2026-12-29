package house.owl.nyx.personal;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.util.Log;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.HashSet;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

import house.owl.nyx.face.Moves;

/**
 * Her moves in one look, frame by frame (assets/faces/LOOK/moves, made by art/moves.py; app/build.sh takes them along if they
 * are on the computer). Moves says which frame is due, as for the tall Nyx; this reads them ahead of time, off the main thread.
 */
final class Film {
    private static final int AHEAD = 8, KEEP = 14;
    private static final ExecutorService reader = Executors.newSingleThreadExecutor(r -> {
        Thread t = new Thread(r, "nyx-film");
        t.setDaemon(true);
        return t;
    });

    final String look;
    final Moves moves = new Moves();
    private final Context app;
    private final int half;
    private final Runnable ready;
    private final Set<String> asked = new HashSet<>();
    private final LinkedHashMap<String, Bitmap> kept = new LinkedHashMap<>(32, .75f, true) {
        @Override
        protected boolean removeEldestEntry(Map.Entry<String, Bitmap> e) {
            return size() > KEEP;
        }
    };
    private volatile boolean closed;

    /** `small`: she is shown so small that half the pixels do. `ready` runs on the reader's thread whenever a frame has come. */
    private Film(Context c, String look, boolean small, Runnable ready) {
        app = c.getApplicationContext();
        this.look = look;
        this.ready = ready;
        half = small ? 2 : 1;
    }

    /** Null when there are no moves for this look: then she is her still pictures. */
    static Film of(Context c, String look, boolean small, Runnable ready) {
        Film f = new Film(c, look, small, ready);
        try (InputStream in = c.getAssets().open("faces/" + look + "/moves/moves.json")) {
            JSONObject all = new JSONObject(new String(in.readAllBytes(), StandardCharsets.UTF_8));
            for (Iterator<String> it = all.keys(); it.hasNext(); ) {
                String name = it.next();
                JSONObject m = all.getJSONObject(name);
                JSONArray head = m.optJSONArray("head");
                int n = m.getInt("frames");
                Moves.Move v = new Moves.Move(n, 1, n, head == null ? null : ints(head.getJSONArray(0)), head == null ? null : ints(head.getJSONArray(1)));
                if (head != null) {
                    JSONArray t = head.getJSONArray(2);
                    v.tilt = new float[t.length()];
                    for (int i = 0; i < v.tilt.length; i++) v.tilt[i] = (float) t.getDouble(i);
                }
                f.moves.put(look + "/" + name, v);
            }
        } catch (IOException e) {
            return null;                                              // built without them
        } catch (Exception e) {
            Log.w(Journal.TAG, "her moves can't be read", e);
            return null;
        }
        return f.moves.dressed(look) ? f : null;
    }

    private static int[] ints(JSONArray a) throws org.json.JSONException {
        int[] v = new int[a.length()];
        for (int i = 0; i < v.length; i++) v[i] = (int) Math.round(a.getDouble(i));
        return v;
    }

    /** What a frame belongs to: clip:moves/goth:think. */
    static String part(String id) {
        return id == null ? "still" : id.substring(0, id.lastIndexOf(':'));
    }

    /** The frame, or null while it is still being read. */
    Bitmap get(String id) {
        synchronized (kept) {
            Bitmap b = kept.get(id);
            if (b != null) return b;
        }
        read(id);
        return null;
    }

    void soon(double now) {
        List<String> next = moves.ahead(now, AHEAD);
        for (String id : next) read(id);
    }

    private void read(String id) {
        synchronized (kept) {
            if (closed || kept.containsKey(id) || !asked.add(id)) return;
        }
        reader.execute(() -> {
            Bitmap b = null;
            if (!closed) {
                String[] p = id.substring(id.indexOf('/') + 1).split(":");                                       // goth, think, 12
                BitmapFactory.Options o = new BitmapFactory.Options();
                o.inSampleSize = half;
                try (InputStream in = app.getAssets().open(String.format(java.util.Locale.ROOT, "faces/%s/moves/%s/%04d.webp", p[0], p[1], Integer.parseInt(p[2])))) {
                    b = BitmapFactory.decodeStream(in, null, o);
                } catch (Exception e) {
                    Log.w(Journal.TAG, "no frame " + id, e);
                }
            }
            synchronized (kept) {
                asked.remove(id);
                if (b != null && !closed) kept.put(id, b);
            }
            if (b != null && !closed) ready.run();
        });
    }

    void close() {
        closed = true;
        synchronized (kept) {
            kept.clear();
        }
    }
}
