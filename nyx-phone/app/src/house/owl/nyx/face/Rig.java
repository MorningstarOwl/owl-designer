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
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Set;

/**
 * Her art and how to compose it: owl-avatar's Rig in frame mode, head to toe for the tall screen. The pictures are
 * owl-avatar's art/build_full.py's (assets/avatar/full-*, 1080x1920): per outfit her pose pictures, and each
 * expression a face patch laid on its pose picture; the scene pictures whole, loaded when their scene starts.
 * Frames cross-fade; then the set's think bubbles, the layer art's effect overlays (fx-heart, fx-listen...),
 * particles, the gum bubble and the twirl; the night's dimming last.
 *
 * Everything is drawn in a 480-wide space (one picture pixel is 480/1080), H tall; the caller scales the canvas.
 * Effect positions (scenes.py, the director, the waist-up sets' bubbles) are in the waist-up 480x640 frames' space:
 * they're drawn through the set's "map" into this one, so they land on her.
 */
final class Rig {
    static final String TAG = "NyxFace";
    static final float W = 480, PIC_W = 1080, PIC_H = 1920, K = W / PIC_W, H = PIC_H * K;
    private static final double FADE_S = 0.16, STEP_FADE_S = 0.05;
    private static final int SCENE_CACHE = 10;
    private static final Map<String, int[]> FX_NUDGE = Map.of("fx-listen", new int[]{0, -170});
    private static final Map<String, String> FALLBACK = Map.of("fx-think-4", "fx-think-3", "fx-think-5", "fx-think-3",
            "fx-think-6", "fx-think-3");

    /** A frame: a picture, and maybe a face patch laid on it at (ax, ay) picture pixels. */
    static final class Pic {
        final Bitmap base, patch;
        final int ax, ay;

        Pic(Bitmap base, Bitmap patch, int ax, int ay) {
            this.base = base;
            this.patch = patch;
            this.ax = ax;
            this.ay = ay;
        }
    }

    /** One loaded frame set (her conversation frames in one outfit). */
    static final class Set_ {
        final String name;
        final Map<String, Pic> frames = new HashMap<>();
        final Map<String, Bitmap> setFx = new HashMap<>();
        final Map<String, int[]> setFxPos = new HashMap<>();
        Map<String, int[]> fxNudge = FX_NUDGE;
        int[] fxShift = {0, 0};
        float[] map = {1, 0, 0};                     // waist-up space -> this one: scale, tx, ty
        int bg = 0xFF333F4F;

        Set_(String name) {
            this.name = name;
        }
    }

    private final AssetManager am;
    private final Set<String> dirs = new HashSet<>();
    private final Avatar avatar;
    private final Set<String> sceneNames = new HashSet<>();
    private final Map<String, int[]> sceneShift = new HashMap<>();
    private final Map<String, Pic> sceneCache = Collections.synchronizedMap(
            new LinkedHashMap<String, Pic>(16, 0.75f, true) {
                @Override
                protected boolean removeEldestEntry(Map.Entry<String, Pic> e) {
                    return size() > SCENE_CACHE;
                }
            });
    private String lastScene;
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
    private final Paint bgPaint = new Paint();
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

    private static float[] floats(JSONArray a, float[] dflt) throws org.json.JSONException {
        if (a == null) return dflt;
        float[] f = new float[a.length()];
        for (int i = 0; i < f.length; i++) f[i] = (float) a.getDouble(i);
        return f;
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

    /** The scene pictures' names (each is loaded when its scene starts). */
    private void loadScenes() throws IOException {
        if (!dirs.contains("full-scenes")) return;
        try {
            JSONObject m = json("avatar/full-scenes/manifest.json");
            for (Iterator<String> it = m.getJSONObject("frames").keys(); it.hasNext(); ) sceneNames.add(it.next());
            JSONObject sh = m.optJSONObject("shift");
            if (sh != null) {
                for (Iterator<String> it = sh.keys(); it.hasNext(); ) {
                    String k = it.next();
                    JSONArray v = sh.getJSONArray(k);
                    sceneShift.put(k, new int[]{v.getInt(0), v.getInt(1)});
                }
            }
            Log.i(TAG, "art: " + sceneNames.size() + " scene pictures");
        } catch (org.json.JSONException e) {
            throw new IOException(e);
        }
    }

    private Pic scenePic(String fid) {
        Pic p = sceneCache.get(fid);
        if (p != null || !sceneNames.contains(fid)) return p;
        try {
            p = new Pic(bitmap("avatar/full-scenes/" + fid + ".jpg"), null, 0, 0);
            sceneCache.put(fid, p);
        } catch (IOException e) {
            Log.w(TAG, "scene picture " + fid, e);
        }
        return p;
    }

    /** A scene started: decode its pictures (and its variant's) off the drawing thread. */
    private void prefetch(String scene) {
        Avatar.Scene sc = scene == null ? null : avatar.byName.get(scene);
        if (sc == null) return;
        Set<String> want = new HashSet<>(sc.frames());
        Avatar.Scene v = sc.variant == null ? null : avatar.byName.get(sc.variant);
        if (v != null) want.addAll(v.frames());
        new Thread(() -> {
            for (String f : want) scenePic(f);
        }, "nyx-scene").start();
    }

    boolean hasOutfit(String o) {
        return o.equals("everyday") || dirs.contains("full-body-" + o);
    }

    boolean hasFrames(Set<String> names) {
        for (String n : names) if (!set.frames.containsKey(n) && !sceneNames.contains(n)) return false;
        return true;
    }

    private Set_ loadSet(String o) throws IOException {
        String d = "avatar/full-body" + (o.equals("everyday") ? "" : "-" + o);
        long t0 = SystemClock.uptimeMillis();
        Set_ s = new Set_(o);
        try {
            JSONObject m = json(d + "/manifest.json");
            JSONObject fr = m.getJSONObject("frames"), patches = m.getJSONObject("patches");
            Map<String, Bitmap> loaded = new HashMap<>();
            Map<String, Pic> pics = new HashMap<>();
            for (Iterator<String> it = fr.keys(); it.hasNext(); ) {
                String fid = it.next(), pn = fr.getString(fid);
                Pic p = pics.get(pn);
                if (p == null) {
                    JSONObject pj = patches.getJSONObject(pn);
                    String bn = pj.getString("base");
                    Bitmap base = loaded.get(bn);
                    if (base == null) loaded.put(bn, base = bitmap(d + "/" + bn));
                    JSONArray at = pj.getJSONArray("at");
                    pics.put(pn, p = new Pic(base, bitmap(d + "/" + pn), at.getInt(0), at.getInt(1)));
                }
                s.frames.put(fid, p);
            }
            s.map = floats(m.optJSONArray("map"), s.map);
            JSONArray bg = m.optJSONArray("bg");
            if (bg != null) s.bg = Fx.rgb(bg.getInt(0), bg.getInt(1), bg.getInt(2));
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
            JSONArray head = m.optJSONArray("head");
            int hx = head != null ? head.getInt(0) : 240, hy = head != null ? head.getInt(1) : 270;
            s.fxShift = new int[]{hx - 240, hy - 270};
            Log.i(TAG, "art: " + d + " (" + s.frames.size() + " frames, " + pics.size() + " faces on "
                    + loaded.size() + " pictures, " + (SystemClock.uptimeMillis() - t0) + " ms)");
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

    private Pic frame(String fid) {
        Pic p = set.frames.get(fid);
        return p != null ? p : scenePic(fid);
    }

    private boolean has(String fid) {
        return set.frames.containsKey(fid) || sceneNames.contains(fid);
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

    /** Her head's top, in this space (the caption stage ends above it). */
    float headTop() {
        return 150 * K;
    }

    private void pic(Canvas c, Pic p, float x, float y, int alpha) {
        if (p == null) return;
        paint.setAlpha(alpha);
        dst.set(x, y, x + p.base.getWidth() * K, y + p.base.getHeight() * K);
        c.drawBitmap(p.base, null, dst, paint);
        if (p.patch != null) {
            float px = x + p.ax * K, py = y + p.ay * K;
            dst.set(px, py, px + p.patch.getWidth() * K, py + p.patch.getHeight() * K);
            c.drawBitmap(p.patch, null, dst, paint);
        }
    }

    private void bmp(Canvas c, Bitmap b, float x, float y, int alpha) {
        paint.setAlpha(alpha);
        dst.set(x, y, x + b.getWidth(), y + b.getHeight());
        c.drawBitmap(b, null, dst, paint);
    }

    /** Paint her (480 x H space): the frame with its cross-fade, the effects, the bubble, particles, twirl. */
    void draw(Canvas c, Director.Pose pose, double now, RectF screen) {
        if (!java.util.Objects.equals(pose.scene, lastScene)) {
            lastScene = pose.scene;
            prefetch(pose.scene);
        }
        fx.update(now, pose.effects, pose.bursts);
        String fid = resolveFrame(pose.frame);
        double mono = mono();
        String base = fid.split("\\.")[0];
        if (cur != null && !cur[0].split("\\.")[0].equals(base) && has(cur[0])) {
            prev = cur;
            fadeT0 = mono;
            // between two scene pictures (a dance step, a jumping jack) nearly a cut: her whole body moves, and a
            // cross-fade would show two of her
            boolean steps = sceneNames.contains(base) && sceneNames.contains(cur[0].split("\\.")[0]);
            fadeLen = pose.fade != null ? pose.fade : steps ? STEP_FADE_S : FADE_S;
        }
        cur = new String[]{fid, String.valueOf(pose.head[0]), String.valueOf(pose.body[1])};
        bgPaint.setColor(set.bg);
        c.drawRect(screen, bgPaint);
        double k = (mono - fadeT0) / fadeLen;
        int ox = pose.head[0], oy = pose.body[1];
        if (prev != null && k < 1 && has(prev[0])) {
            pic(c, frame(prev[0]), Integer.parseInt(prev[1]), Integer.parseInt(prev[2]), 255);
            pic(c, frame(fid), ox, oy, (int) (255 * k));
        } else {
            pic(c, frame(fid), ox, oy, 255);
        }

        // the effects, in the waist-up frames' space, onto her
        int[] sh = sceneShift.getOrDefault(base, new int[]{0, 0});
        c.save();
        c.translate(set.map[1] + sh[0], set.map[2] + sh[1]);
        c.scale(set.map[0], set.map[0]);
        boolean ownFx = avatar.ownFx.contains(pose.mood) || base.startsWith("wink") || base.startsWith("excited");
        if (!ownFx && pose.fx != null) {
            String lid = pose.fx;
            if (set.setFx.containsKey(lid)) {
                int[] p = set.setFxPos.get(lid);
                bmp(c, set.setFx.get(lid), p[0] + ox, p[1] + oy, pose.fxAlpha);
            } else {
                if (!layerFx.containsKey(lid)) lid = FALLBACK.get(lid);
                if (lid != null && layerFx.containsKey(lid)) {
                    int[] n = set.fxNudge.getOrDefault(pose.fx, new int[]{0, 0});
                    int[] p = layerPos.get(lid);
                    bmp(c, layerFx.get(lid), p[0] + pose.fxAt[0] + set.fxShift[0] + n[0],
                            p[1] + pose.fxAt[1] + set.fxShift[1] + n[1], pose.fxAlpha);
                }
            }
        }
        if (pose.bubble != null) fx.drawBubble(c, pose.bubble[1], pose.bubble[2], pose.bubble[0], pose.head[0], pose.body[1]);
        fx.draw(c, now);
        c.restore();
        if (pose.twirl != null) fx.drawTwirl(c, pose.twirl, W / 2, H * 0.48f, 1.25f, 1.55f, screen);
    }

    /** The night: multiply everything towards a deep blue (at full dim about a quarter of the light). */
    void dim(Canvas c, float k, RectF screen) {
        if (k <= 0.01f) return;
        dimPaint.setColor(Fx.rgb((int) (255 - k * 195), (int) (255 - k * 192), (int) (255 - k * 160)));
        c.drawRect(screen, dimPaint);
    }
}
