package house.owl.nyx.face;

import android.content.res.AssetManager;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.BlendMode;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.RectF;
import android.os.SystemClock;
import android.util.Log;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Iterator;
import java.util.Map;
import java.util.Set;

/**
 * Her art and how to compose it, a port of owl-avatar's Rig in frame mode: whole pictures (assets/avatar/frames-*,
 * built by owl-avatar's art scripts), one per pose, cross-faded between expressions; the think bubbles the set draws
 * itself; the layer art's effect overlays (fx-heart, fx-listen...); then particles, the gum bubble, the twirl and the
 * night's dimming. Everything is drawn in the avatar's own 480x640 space; the caller scales the canvas.
 */
final class Rig {
    static final String TAG = "NyxFace";
    static final float W = 480, H = 640;
    private static final double FADE_S = 0.16;
    private static final Map<String, int[]> FX_NUDGE = Map.of("fx-listen", new int[]{0, -170});
    private static final Map<String, String> FALLBACK = Map.of("fx-think-4", "fx-think-3", "fx-think-5", "fx-think-3",
            "fx-think-6", "fx-think-3");

    /** One loaded frame set (her conversation frames in one outfit). */
    static final class Set_ {
        final String name;
        final Map<String, Bitmap> frames = new HashMap<>();
        final Map<String, int[]> fpos = new HashMap<>();
        final Map<String, Bitmap> setFx = new HashMap<>();
        final Map<String, int[]> setFxPos = new HashMap<>();
        Map<String, int[]> fxNudge = FX_NUDGE;
        int[] fxShift = {0, 0};
        Bitmap bg;
        float k = 1;                                 // logical px per picture px

        Set_(String name) {
            this.name = name;
        }
    }

    private final AssetManager am;
    private final Set<String> dirs = new HashSet<>();
    private final Avatar avatar;
    private final Map<String, Bitmap> sceneFrames = new HashMap<>();
    private float sceneK = 1;
    private final Map<String, Bitmap> layerFx = new HashMap<>();
    private final Map<String, int[]> layerPos = new HashMap<>();
    private Set_ set;
    private volatile Set_ pending;
    private volatile String loading;
    String outfit = "everyday";
    final Fx fx = new Fx();

    private String[] prev, cur;                       // {frame, offx, offy}
    private double fadeT0 = -1e9, fadeLen = FADE_S;
    private final Paint paint = new Paint(Paint.FILTER_BITMAP_FLAG | Paint.ANTI_ALIAS_FLAG);
    private final Paint dimPaint = new Paint();
    private final RectF dst = new RectF();

    Rig(AssetManager am, Avatar avatar) throws IOException {
        this.am = am;
        this.avatar = avatar;
        dirs.addAll(Arrays.asList(am.list("avatar")));
        dimPaint.setBlendMode(BlendMode.MULTIPLY);
        loadLayerFx();
        loadScenes();
        set = loadSet("everyday");
    }

    private static double mono() {
        return SystemClock.uptimeMillis() / 1000.0;
    }

    private JSONObject json(String path) throws IOException {
        try (InputStream in = am.open(path)) {
            return new JSONObject(new String(in.readAllBytes(), StandardCharsets.UTF_8));
        } catch (org.json.JSONException e) {
            throw new IOException(path + ": " + e.getMessage());
        }
    }

    private Bitmap bitmap(String path) throws IOException {
        try (InputStream in = am.open(path)) {
            BitmapFactory.Options o = new BitmapFactory.Options();
            o.inPreferredConfig = Bitmap.Config.ARGB_8888;
            Bitmap b = BitmapFactory.decodeStream(in, null, o);
            if (b == null) throw new IOException("can't decode " + path);
            b.prepareToDraw();
            return b;
        }
    }

    private void loadLayerFx() throws IOException {
        try {
            JSONObject layers = json("avatar/manifest.json").getJSONObject("layers");
            for (Iterator<String> it = layers.keys(); it.hasNext(); ) {
                String lid = it.next();
                if (!lid.startsWith("fx-")) continue;
                JSONArray p = layers.getJSONArray(lid);
                layerPos.put(lid, new int[]{p.getInt(0), p.getInt(1)});
                layerFx.put(lid, bitmap("avatar/" + lid + ".png"));
            }
        } catch (org.json.JSONException e) {
            throw new IOException(e);
        }
    }

    private void loadScenes() throws IOException {
        if (!dirs.contains("frames-scenes")) return;
        try {
            JSONObject m = json("avatar/frames-scenes/manifest.json");
            JSONObject fr = m.getJSONObject("frames");
            JSONObject files = m.optJSONObject("files");
            String fmt = m.optString("format", "png");
            Map<String, Bitmap> loaded = new HashMap<>();
            for (Iterator<String> it = fr.keys(); it.hasNext(); ) {
                String fid = it.next();
                String fn = files != null && files.has(fid) ? files.getString(fid) : fid + "." + fmt;
                Bitmap b = loaded.get(fn);
                if (b == null) loaded.put(fn, b = bitmap("avatar/frames-scenes/" + fn));
                sceneFrames.put(fid, b);
            }
            if (!loaded.isEmpty()) sceneK = W / loaded.values().iterator().next().getWidth();
            Log.i(TAG, "art: " + sceneFrames.size() + " scene frames");
        } catch (org.json.JSONException e) {
            throw new IOException(e);
        }
    }

    boolean hasOutfit(String o) {
        return o.equals("everyday") || dirs.contains("frames-body-" + o);
    }

    boolean hasFrames(Set<String> names) {
        for (String n : names) if (!set.frames.containsKey(n) && !sceneFrames.containsKey(n)) return false;
        return true;
    }

    private Set_ loadSet(String o) throws IOException {
        String d = "avatar/frames-body" + (o.equals("everyday") ? "" : "-" + o);
        long t0 = SystemClock.uptimeMillis();
        Set_ s = new Set_(o);
        try {
            JSONObject m = json(d + "/manifest.json");
            JSONObject fr = m.getJSONObject("frames");
            JSONObject files = m.optJSONObject("files");
            String fmt = m.optString("format", "png");
            JSONArray size = m.optJSONArray("size");
            Map<String, Bitmap> loaded = new HashMap<>();
            for (Iterator<String> it = fr.keys(); it.hasNext(); ) {
                String fid = it.next();
                String fn = files != null && files.has(fid) ? files.getString(fid) : fid + "." + fmt;
                Bitmap b = loaded.get(fn);
                if (b == null) loaded.put(fn, b = bitmap(d + "/" + fn));
                JSONArray p = fr.getJSONArray(fid);
                s.frames.put(fid, b);
                s.fpos.put(fid, new int[]{p.getInt(0), p.getInt(1)});
            }
            if (size != null && !loaded.isEmpty()) s.k = W / loaded.values().iterator().next().getWidth();
            JSONObject nudge = m.optJSONObject("fx_nudge");
            if (nudge != null) {
                s.fxNudge = new HashMap<>();
                for (Iterator<String> it = nudge.keys(); it.hasNext(); ) {
                    String k = it.next();
                    JSONArray v = nudge.getJSONArray(k);
                    s.fxNudge.put(k, new int[]{v.getInt(0), v.getInt(1)});
                }
            }
            JSONObject sfx = m.optJSONObject("fx");
            if (sfx != null) {
                for (Iterator<String> it = sfx.keys(); it.hasNext(); ) {
                    String k = it.next();
                    JSONObject v = sfx.getJSONObject(k);
                    s.setFx.put(k, bitmap(d + "/" + v.getString("file")));
                    JSONArray p = v.getJSONArray("pos");
                    s.setFxPos.put(k, new int[]{p.getInt(0), p.getInt(1)});
                }
            }
            s.bg = bitmap(d + "/bg.png");
            JSONArray head = m.optJSONArray("head");
            int hx = head != null ? head.getInt(0) : 240, hy = head != null ? head.getInt(1) : 270;
            s.fxShift = new int[]{hx - 240, hy - 270};
            Log.i(TAG, "art: " + d + " (" + s.frames.size() + " frames, " + loaded.size() + " pictures, "
                    + (SystemClock.uptimeMillis() - t0) + " ms)");
        } catch (org.json.JSONException e) {
            throw new IOException(e);
        }
        return s;
    }

    /** Start loading an outfit's frames in the background (the twirl hides the swap). */
    void prepare(String o) {
        if (o == null || o.equals(set.name) || o.equals(loading) || (pending != null && pending.name.equals(o))) return;
        if (!hasOutfit(o)) return;
        loading = o;
        new Thread(() -> {
            try {
                pending = loadSet(o);
            } catch (IOException e) {
                Log.w(TAG, "outfit " + o, e);
            } finally {
                loading = null;
            }
        }, "nyx-outfit").start();
    }

    /** Her conversation frames in this outfit (loaded now if prepare() hasn't finished). */
    void useOutfit(String o) {
        if (o == null || o.equals(set.name) || !hasOutfit(o)) return;
        Set_ p = pending;
        if (p != null && p.name.equals(o)) {
            set = p;
            pending = null;
        } else {
            try {
                set = loadSet(o);
            } catch (IOException e) {
                Log.w(TAG, "outfit " + o, e);
                return;
            }
        }
        outfit = o;
        prev = cur = null;
    }

    private Bitmap frame(String fid) {
        Bitmap b = set.frames.get(fid);
        return b != null ? b : sceneFrames.get(fid);
    }

    private boolean has(String fid) {
        return set.frames.containsKey(fid) || sceneFrames.containsKey(fid);
    }

    /** The nearest frame the set has: talking-3.closed -> talking-3 -> talking-1 -> neutral-1. */
    String resolveFrame(String fid) {
        if (fid == null) fid = "neutral-1";
        int dot = fid.indexOf('.');
        String base = dot < 0 ? fid : fid.substring(0, dot), mod = dot < 0 ? "" : fid.substring(dot);
        if (!has(fid) && !has(base) && avatar.placeholders.containsKey(base)) fid = avatar.placeholders.get(base) + mod;
        while (!fid.isEmpty() && !has(fid)) {
            if (fid.contains(".")) {
                fid = fid.substring(0, fid.lastIndexOf('.'));
            } else if (fid.contains("-") && !fid.substring(fid.lastIndexOf('-') + 1).equals("1")) {
                fid = fid.substring(0, fid.lastIndexOf('-')) + "-1";
            } else {
                fid = "neutral-1";
                break;
            }
        }
        return has(fid) ? fid : set.frames.keySet().iterator().next();
    }

    boolean fading() {
        return mono() - fadeT0 < fadeLen;
    }

    boolean busy(Director.Pose p) {
        return fading() || fx.live() || !p.effects.isEmpty() || p.bubble != null || p.twirl != null;
    }

    private float frameK(String fid) {
        return set.frames.containsKey(fid) ? set.k : sceneK;
    }

    private void pic(Canvas c, Bitmap b, float x, float y, int alpha, float k) {
        dst.set(x, y, x + b.getWidth() * k, y + b.getHeight() * k);
        paint.setAlpha(alpha);
        c.drawBitmap(b, null, dst, paint);
    }

    /** Paint her (480x640 space): the frame with its cross-fade, the effects, the bubble, particles, twirl, dim. */
    void draw(Canvas c, Director.Pose pose, double now, RectF screen) {
        fx.update(now, pose.effects, pose.bursts);
        String fid = resolveFrame(pose.frame);
        double mono = mono();
        String base = fid.split("\\.")[0];
        if (cur != null && !cur[0].split("\\.")[0].equals(base) && has(cur[0])) {
            prev = cur;
            fadeT0 = mono;
            fadeLen = pose.fade != null ? pose.fade : FADE_S;
        }
        cur = new String[]{fid, String.valueOf(pose.head[0]), String.valueOf(pose.body[1])};
        pic(c, set.bg, 0, 0, 255, set.k);
        double k = (mono - fadeT0) / fadeLen;
        int ox = pose.head[0], oy = pose.body[1];
        int[] fp = set.fpos.getOrDefault(fid, new int[]{0, 0});
        if (prev != null && k < 1 && has(prev[0])) {
            int[] pp = set.fpos.getOrDefault(prev[0], new int[]{0, 0});
            pic(c, frame(prev[0]), pp[0] + Integer.parseInt(prev[1]), pp[1] + Integer.parseInt(prev[2]), 255,
                    frameK(prev[0]));
            pic(c, frame(fid), fp[0] + ox, fp[1] + oy, (int) (255 * k), frameK(fid));
        } else {
            pic(c, frame(fid), fp[0] + ox, fp[1] + oy, 255, frameK(fid));
        }
        boolean ownFx = avatar.ownFx.contains(pose.mood) || base.startsWith("wink") || base.startsWith("excited");
        if (!ownFx && pose.fx != null) {
            String lid = pose.fx;
            if (set.setFx.containsKey(lid)) {
                int[] p = set.setFxPos.get(lid);
                pic(c, set.setFx.get(lid), p[0] + ox, p[1] + oy, pose.fxAlpha, set.k);
            } else {
                if (!layerFx.containsKey(lid)) lid = FALLBACK.get(lid);
                if (lid != null && layerFx.containsKey(lid)) {
                    int[] n = set.fxNudge.getOrDefault(pose.fx, new int[]{0, 0});
                    int[] p = layerPos.get(lid);
                    pic(c, layerFx.get(lid), p[0] + pose.fxAt[0] + set.fxShift[0] + n[0],
                            p[1] + pose.fxAt[1] + set.fxShift[1] + n[1], pose.fxAlpha, 1f);
                }
            }
        }
        if (pose.bubble != null) fx.drawBubble(c, pose.bubble[1], pose.bubble[2], pose.bubble[0], pose.head[0], pose.body[1]);
        fx.draw(c, now);
        if (pose.twirl != null) fx.drawTwirl(c, pose.twirl, 240, 400, screen);
    }

    /** The night: multiply everything towards a deep blue (at full dim about a quarter of the light). */
    void dim(Canvas c, float k, RectF screen) {
        if (k <= 0.01f) return;
        dimPaint.setColor(Fx.rgb((int) (255 - k * 195), (int) (255 - k * 192), (int) (255 - k * 160)));
        c.drawRect(screen, dimPaint);
    }
}
