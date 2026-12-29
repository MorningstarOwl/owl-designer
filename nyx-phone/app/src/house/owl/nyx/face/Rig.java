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
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.regex.Pattern;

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
    private static final int SCENE_CACHE = 14;
    private static final int AHEAD = 5;              // a long action's next pictures decoded ahead (the dance's)
    private static final Map<String, int[]> FX_NUDGE = Map.of("fx-listen", new int[]{0, -170});
    private static final Map<String, String> FALLBACK = Map.of("fx-think-4", "fx-think-3", "fx-think-5", "fx-think-3",
            "fx-think-6", "fx-think-3");

    /** A frame: a picture, and maybe a face patch laid on it at (ax, ay) picture pixels. */
    static final class Pic {
        final Bitmap base, patch;
        final int ax, ay;
        float ox, oy;                                // where the picture sits in the frame (a clip's box), pixels
        float hx = 540, hy = 330;                    // her face's centre (picture pixels): the soft parts hang off it
        float[] feet;                                // where her feet touch the floor: x0, x1, y (picture pixels)
        float top;                                   // pixels the picture reaches above the frame (a hand raised high)
        boolean soft, chest = true, hoop;            // her hair and chest move; her chest too; the set's hoop on her
        boolean hair = true, pinAlways;              // her hair swings; always kept off her arms (see Pins)
        Pins pins;                                   // where her arms and hands are in front of her hair (lazily)

        Pic(Bitmap base, Bitmap patch, int ax, int ay) {
            this.base = base;
            this.patch = patch;
            this.ax = ax;
            this.ay = ay;
        }
    }

    /** Pictures with her hands on her chest: it doesn't bounce under them. */
    private static final Set<String> NO_CHEST = Set.of("pose-3", "pose-wake", "dance-caught");
    // pictures of a drawn dance (one per pose of a video's dancer, scenes.py's BESTIE): her hair and chest move,
    // pushed by her head's jump from one pose to the next (Physics.jolt) rather than by MOVES
    private static final String DRAWN = "bestie-";
    // RIFE's in-betweens of the dance (<pose>-i<k>, scenes.py's INBETWEEN): drawn like its poses, but her hair is
    // pushed only on arriving at a pose, by the whole move from the last one (as without them)
    private static final Pattern INBETWEEN = Pattern.compile("-i\\d+$");
    /** Dumbbells held up in her hair: it doesn't swing (it's tied up anyway). */
    private static final Set<String> NO_HAIR = Set.of("workout-up", "workout-wake");
    /** Her arms out through her hair at her shoulders: kept off them though no hand is up by her head. */
    private static final Set<String> PIN_ALWAYS = Set.of("dance-caught");

    /** One loaded frame set (her conversation frames in one outfit). */
    static final class Set_ {
        final String name;
        final Map<String, Pic> frames = new HashMap<>();
        final Map<String, Bitmap> setFx = new HashMap<>(), lips = new HashMap<>();
        final Map<String, int[]> setFxPos = new HashMap<>();
        Map<String, int[]> fxNudge = FX_NUDGE;
        int[] fxShift = {0, 0};
        float[] map = {1, 0, 0};                     // waist-up space -> this one: scale, tx, ty
        int bg = 0xFF333F4F;
        Bitmap hoop;                                 // her gold hoop, hung at hoopAt + pivot (picture pixels)
        float[] hoopAt, hoopPivot;
        int[] mouth = {10, 120, 122, 174};           // where her mouth is on a face patch (patch pixels)

        Set_(String name) {
            this.name = name;
        }
    }

    private final AssetManager am;
    private final Set<String> dirs = new HashSet<>();
    private final Avatar avatar;
    private final Set<String> sceneNames = new HashSet<>();
    private final Map<String, int[]> sceneShift = new HashMap<>();
    private final Map<String, float[]> sceneHeads = new HashMap<>(), sceneFeet = new HashMap<>();
    private final Map<String, Integer> sceneTop = new HashMap<>();
    // a RIFE in-between (art/inbetween.py) -> the picture it moves from: like it for her soft parts and her move
    private final Map<String, String> sceneFrom = new HashMap<>();
    private String sceneFormat = "jpg";
    final Physics physics = new Physics();
    private boolean twirling;
    private final Map<String, Pic> sceneCache = Collections.synchronizedMap(
            new LinkedHashMap<String, Pic>(16, 0.75f, true) {
                @Override
                protected boolean removeEldestEntry(Map.Entry<String, Pic> e) {
                    return size() > SCENE_CACHE;
                }
            });
    private String lastScene;

    // ------------------------------------------------------------------ the animated scenes (art/clip_frames.py)
    // A scene's clips, as frames in files/clips/<scene>/<kind>/NNNN.webp (`nyx clips push`): in the scenes'
    // picture space, cut to the box she moves in. Decoded ahead on their own thread, a few kept.
    private static final int CLIP_CACHE = 16, CLIP_AHEAD = 8;
    private static final double CLIP_FADE_S = 0.15;          // from one clip to another
    private java.io.File clipRoot;
    private final Map<String, int[]> clips = new HashMap<>();       // scene:kind -> {frames, box x, y, w, h}
    private final Map<String, String> clipStill = new HashMap<>();  // scene -> its loop's first picture (her feet)
    private final Set<String> clipPending = Collections.synchronizedSet(new HashSet<>());
    private final Map<String, Pic> clipCache = Collections.synchronizedMap(
            new LinkedHashMap<String, Pic>(32, 0.75f, true) {
                @Override
                protected boolean removeEldestEntry(Map.Entry<String, Pic> e) {
                    return size() > CLIP_CACHE;
                }
            });
    private final java.util.concurrent.ExecutorService clipDecoder =
            java.util.concurrent.Executors.newSingleThreadExecutor(r -> new Thread(r, "nyx-clip"));

    /**
     * The clips in root (its manifest.json, as clip_frames.py writes it) whose frames are all there: scene -> kind
     * -> clip, for Avatar.useClips. A short copy isn't played (she'd stop on a missing frame).
     */
    JSONObject loadClips(java.io.File root) {
        JSONObject ok = new JSONObject();
        java.io.File mf = new java.io.File(root, "manifest.json");
        if (!mf.isFile()) return ok;
        try {
            JSONObject m = new JSONObject(new String(java.nio.file.Files.readAllBytes(mf.toPath()),
                    StandardCharsets.UTF_8)).getJSONObject("scenes");
            for (Iterator<String> it = m.keys(); it.hasNext(); ) {
                String scene = it.next();
                JSONObject kinds = m.getJSONObject(scene), good = new JSONObject();
                for (Iterator<String> kt = kinds.keys(); kt.hasNext(); ) {
                    String kind = kt.next();
                    JSONObject c = kinds.getJSONObject(kind);
                    String[] have = new java.io.File(root, scene + "/" + kind).list((d, n) -> n.endsWith(".webp"));
                    int n = c.getInt("frames");
                    if (have == null || have.length != n) {
                        Log.w(TAG, "clips: " + scene + "/" + kind + " has " + (have == null ? 0 : have.length)
                                + " of " + n + " frames, not played");
                        continue;
                    }
                    JSONArray b = c.getJSONArray("box");
                    clips.put(scene + ":" + kind, new int[]{n, b.getInt(0), b.getInt(1), b.getInt(2), b.getInt(3)});
                    good.put(kind, c);
                }
                if (good.has("loop")) {
                    ok.put(scene, good);
                    Avatar.Scene sc = "sleep".equals(scene) ? avatar.sleep : avatar.byName.get(scene);
                    if (sc != null && sc.loop.length > 0) clipStill.put(scene, sc.loop[0].frame);
                }
            }
            clipRoot = root;
            Log.i(TAG, "clips: " + ok.length() + " scenes animated");
        } catch (Exception e) {
            Log.w(TAG, "clips: " + e);
        }
        return ok;
    }

    /** Her conversation moves in root/moves (motion_frames.py's manifest and frames) that are whole, into avatar.moves. */
    void loadMoves(java.io.File root) {
        java.io.File dir = new java.io.File(root, "moves"), mf = new java.io.File(dir, "manifest.json");
        if (!mf.isFile()) return;
        int good = 0;
        try {
            JSONObject m = new JSONObject(new String(java.nio.file.Files.readAllBytes(mf.toPath()), StandardCharsets.UTF_8));
            for (Iterator<String> it = m.keys(); it.hasNext(); ) {
                String key = it.next();
                JSONObject c = m.getJSONObject(key);
                int n = c.getInt("frames");
                String[] have = new java.io.File(dir, key).list((d, f) -> f.endsWith(".webp"));
                if (have == null || have.length != n) {
                    Log.w(TAG, "moves: " + key + " has " + (have == null ? 0 : have.length) + " of " + n + " frames, not played");
                    continue;
                }
                JSONArray b = c.getJSONArray("box"), use = c.optJSONArray("use"), head = c.optJSONArray("head");
                int from = use == null ? 1 : use.getInt(0), to = use == null ? n : use.getInt(1);
                int[] hx = head == null ? null : ints(head.getJSONArray(0)), hy = head == null ? null : ints(head.getJSONArray(1));
                clips.put(Moves.ROOT + key.replace('/', ':'), new int[]{n, b.getInt(0), b.getInt(1), b.getInt(2), b.getInt(3)});
                Moves.Move v = new Moves.Move(n, Math.max(1, from), Math.min(n, to), hx, hy);
                v.oneWay = c.optBoolean("one_way");
                avatar.moves.put(key, v);
                good++;
            }
            clipRoot = root;
        } catch (Exception e) {
            Log.w(TAG, "moves: " + e);
        }
        Log.i(TAG, "moves: " + good);
    }

    private static int[] ints(JSONArray a) throws org.json.JSONException {
        int[] v = new int[a.length()];
        for (int i = 0; i < v.length; i++) v[i] = a.getInt(i);
        return v;
    }

    private int[] clipOf(String fid) {
        if (!Avatar.isClip(fid)) return null;
        String[] p = fid.split(":");
        if (p.length != 4) return null;
        int[] c = clips.get(p[1] + ":" + p[2]);
        if (c == null) return null;
        try {
            int n = Integer.parseInt(p[3]);
            return n >= 1 && n <= c[0] ? c : null;
        } catch (NumberFormatException e) {
            return null;
        }
    }

    /** A clip's frame, decoded now if it isn't yet. */
    private Pic clipPic(String fid) {
        Pic p = clipCache.get(fid);
        return p != null ? p : decodeClip(fid);
    }

    private Pic decodeClip(String fid) {
        int[] c = clipOf(fid);
        if (c == null || clipRoot == null) return null;
        String[] q = fid.split(":");
        java.io.File f = new java.io.File(clipRoot, String.format(java.util.Locale.US, "%s/%s/%04d.webp", q[1], q[2],
                Integer.parseInt(q[3])));
        BitmapFactory.Options o = new BitmapFactory.Options();
        o.inPreferredConfig = Bitmap.Config.ARGB_8888;
        Bitmap b = BitmapFactory.decodeFile(f.getPath(), o);
        if (b == null) {
            Log.w(TAG, "clip frame " + f + " can't be decoded");
            return null;
        }
        b.prepareToDraw();
        Pic p = new Pic(b, null, 0, 0);
        p.ox = c[1];
        p.oy = c[2];
        String still = clipStill.get(q[1]);
        if (still != null) p.feet = sceneFeet.get(still);          // her shadow: where she stands in the still
        if (q[1].startsWith(Moves.ROOT) || p.feet == null) {       // (her gothic look's scenes have no still: laid on her standing picture)
            Pic stand = set.frames.get("neutral-1");
            if (stand != null) p.feet = stand.feet;
        }
        clipCache.put(fid, p);
        return p;
    }

    private void clipAhead(String fid) {
        int[] c = clipOf(fid);
        if (c == null) return;
        String[] q = fid.split(":");
        int n = Integer.parseInt(q[3]);
        for (int i = 1; i <= CLIP_AHEAD; i++) {
            int k = (n - 1 + i) % c[0] + 1;                        // round to the start (a loop)
            decodeSoon("clip:" + q[1] + ":" + q[2] + ":" + k);
        }
    }

    private void decodeSoon(String next) {
        if (clipCache.containsKey(next) || !clipPending.add(next)) return;
        clipDecoder.execute(() -> {
            try {
                if (!clipCache.containsKey(next)) decodeClip(next);
            } finally {
                clipPending.remove(next);
            }
        });
    }
    private final java.util.concurrent.ExecutorService decoder =
            java.util.concurrent.Executors.newSingleThreadExecutor(r -> new Thread(r, "nyx-scene"));
    private final Map<String, Bitmap> layerFx = new HashMap<>();
    private final Map<String, int[]> layerPos = new HashMap<>();
    private Set_ set;
    private volatile Set_ pending;
    private volatile String loading;
    String outfit = "everyday";
    final Fx fx = new Fx();

    // ------------------------------------------------------------------ where she is: the painted settings
    /** A setting: its picture (the whole screen, loaded when first needed), how far down its ground starts (picture
     * pixels) and what that ground is ("floor", "wet", "snow", "sand": the weather lands on it). */
    static final class Setting {
        final String file, ground;
        final float far;
        Bitmap bmp;

        Setting(String file, String ground, float far) {
            this.file = file;
            this.ground = ground;
            this.far = far;
        }
    }

    /** The scenes that play somewhere of their own; then her outfit says; else her room. */
    private static final Map<String, String> SCENE_SETTING = Map.ofEntries(Map.entry("rain", "rain"),
            Map.entry("snow", "snow"), Map.entry("sunny", "beach"), Map.entry("sleep", "bedroom"),
            Map.entry("coffee", "kitchen"), Map.entry("snack", "kitchen"), Map.entry("celery", "kitchen"),
            Map.entry("reading", "living"), Map.entry("sketching", "living"), Map.entry("dozing", "living"),
            Map.entry("workout", "gym"), Map.entry("jumping", "gym"),
            Map.entry("goth-sleep", "bedroom"), Map.entry("goth-coffee", "kitchen"), Map.entry("goth-reading", "living"),
            Map.entry("goth-wine", "living"), Map.entry("goth-tarot", "living"), Map.entry("goth-journal", "living"),
            Map.entry("goth-cat", "living"), Map.entry("goth-rain", "rain"), Map.entry("goth-snow", "snow"));
    /** In the evening and at night these are their NAME-night if there is one, else the night room. */
    private static final java.util.Set<String> INDOOR = java.util.Set.of("room", "kitchen", "living", "gym");
    private static final Map<String, String> OUTFIT_SETTING = Map.of("nightgown", "bedroom", "bikini", "beach",
            "snowcoat", "snow");
    private static final double SETTING_FADE_S = 1.0;
    private static final float SETTING_H = 2340;            // a setting's picture is 1080 x 2340: the whole screen
    private final Map<String, Setting> settings = new HashMap<>();
    private String settingNow, settingPrev;
    private double settingT0 = -1e9;
    private final Paint shadowPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint layerA = new Paint(), layerB = new Paint();
    /** The setting's visible source span in its 1080x2340 coordinates (portrait: the whole picture). */
    private float settingCropTop, settingCropHeight = SETTING_H;

    private String[] prev, cur;                       // {frame, offx, offy}
    private String lastPose;                          // the dance's last pose (not an in-between)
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
        loadSettings();
        layerB.setBlendMode(BlendMode.PLUS);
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

    private void loadSettings() throws IOException {
        if (!dirs.contains("settings")) return;
        try {
            JSONObject m = json("avatar/settings/manifest.json");
            for (Iterator<String> it = m.keys(); it.hasNext(); ) {
                String k = it.next();
                JSONObject v = m.getJSONObject(k);
                settings.put(k, new Setting(v.getString("file"), v.optString("ground", "floor"),
                        (float) v.getDouble("far")));
            }
            Log.i(TAG, "art: " + settings.size() + " settings");
        } catch (org.json.JSONException e) {
            throw new IOException(e);
        }
    }

    private Setting setting(String name) {
        Setting st = name == null ? null : settings.get(name);
        if (st != null && st.bmp == null) {
            try {
                st.bmp = bitmap("avatar/settings/" + st.file);
            } catch (IOException e) {
                Log.w(TAG, "setting " + name, e);
                return null;
            }
        }
        return st != null && st.bmp != null ? st : null;
    }

    /** Where she is now: the scene's place, or her outfit's, or her room (its night version in the evening). */
    private String settingFor(Director.Pose pose) {
        String s = pose.place != null ? SCENE_SETTING.get(pose.place) : null;
        if (s == null) s = OUTFIT_SETTING.get(set.name);
        if (s == null) s = "room";
        if (!INDOOR.contains(s) || !pose.dark) return s;
        return settings.containsKey(s + "-night") ? s + "-night" : "bedroom";   // the evening and the night: lamps on
    }

    /** The setting (cross-fading from the last one) over the whole screen; the one now, or null if there are none. */
    private Setting drawSetting(Canvas c, RectF screen, Director.Pose pose, double mono) {
        String want = settingFor(pose);
        if (!want.equals(settingNow)) {
            settingPrev = settingNow;
            settingNow = want;
            settingT0 = settingPrev == null ? -1e9 : mono;
        }
        Setting now = setting(settingNow);
        if (now == null) {
            bgPaint.setColor(set.bg);
            c.drawRect(screen, bgPaint);
            return null;
        }
        double k = (mono - settingT0) / SETTING_FADE_S;
        Setting was = k < 1 ? setting(settingPrev) : null;
        if (was != null) settingBmp(c, was.bmp, screen, 255, false);
        settingBmp(c, now.bmp, screen, was != null ? (int) (255 * Math.max(0, k)) : 255, true);
        paint.setAlpha(255);
        return now;
    }

    /** Draw a setting aspect-filled into the visible logical screen, never stretched. Landscape uses the top of
     *  the picture, where the camera's waist-up crop is; portrait uses the whole picture, as before. */
    private void settingBmp(Canvas c, Bitmap b, RectF dst, int alpha, boolean record) {
        float srcAspect = (float) b.getWidth() / b.getHeight();
        float dstAspect = dst.width() / dst.height();
        int sx = 0, sy = 0, sw = b.getWidth(), sh = b.getHeight();
        if (dstAspect > srcAspect) {
            sh = Math.round(b.getWidth() / dstAspect);
            sy = 0;                                             // top: the waist-up camera's part of the room
        } else if (dstAspect < srcAspect) {
            sw = Math.round(b.getHeight() * dstAspect);
            sx = (b.getWidth() - sw) / 2;
        }
        if (record) {
            settingCropTop = (float) sy * SETTING_H / b.getHeight();
            settingCropHeight = (float) sh * SETTING_H / b.getHeight();
        }
        android.graphics.Rect src = new android.graphics.Rect(sx, sy, sx + sw, sy + sh);
        c.drawBitmap(b, src, dst, paintAt(alpha));
    }

    private Paint paintAt(int alpha) {
        paint.setAlpha(alpha);
        return paint;
    }

    /** Her shadows on the floor: for each foot on it a small dark one tucked behind its sole (she stands on it, not
     * above it), and a faint wide one under both. As she hops the feet's shadows go (they're not touching) and the
     * wide one shrinks and fades. (x, y): her place now, without the hop. feet: x0, x1, y per foot, picture pixels. */
    private void shadow(Canvas c, Pic p, float x, float y, float hop, boolean beach) {
        if (p == null || p.feet == null || p.feet.length < 3) return;
        float up = Math.min(1, Math.max(0, hop) / 40f);
        float l = Float.MAX_VALUE, r = -Float.MAX_VALUE, b = -Float.MAX_VALUE;
        for (int i = 0; i + 2 < p.feet.length; i += 3) {
            l = Math.min(l, p.feet[i]);
            r = Math.max(r, p.feet[i + 1]);
            b = Math.max(b, p.feet[i + 2]);
        }
        // the wide one, behind both feet
        float rx = ((r - l) * K * 0.55f + 14) * (1 - 0.3f * up), ry = rx * 0.16f;
        oval(c, x + (l + r) / 2 * K, y + b * K - ry * 0.9f, rx, ry, (int) ((beach ? 90 : 70) * (1 - 0.6f * up)));
        if (up >= 1) return;
        for (int i = 0; i + 2 < p.feet.length; i += 3) {             // each foot's own, where it meets the floor
            float fw = (p.feet[i + 1] - p.feet[i]) * K;
            float frx = fw * 0.6f + 3, fry = Math.max(3, frx * 0.3f);
            oval(c, x + (p.feet[i] + p.feet[i + 1]) / 2 * K, y + p.feet[i + 2] * K - fry * 0.8f, frx, fry,
                    (int) ((beach ? 200 : 175) * (1 - up)));
        }
    }

    private void oval(Canvas c, float cx, float cy, float rx, float ry, int a) {
        if (a <= 0 || rx <= 0) return;
        shadowPaint.setShader(new android.graphics.RadialGradient(cx, cy, rx,
                new int[]{(a << 24), ((a / 2) << 24), 0}, new float[]{0, 0.5f, 1},
                android.graphics.Shader.TileMode.CLAMP));
        c.save();
        c.scale(1, ry / rx, cx, cy);
        c.drawCircle(cx, cy, rx, shadowPaint);
        c.restore();
    }

    /** The scene pictures' names (each is loaded when its scene starts). */
    private void loadScenes() throws IOException {
        if (!dirs.contains("full-scenes")) return;
        try {
            JSONObject m = json("avatar/full-scenes/manifest.json");
            for (Iterator<String> it = m.getJSONObject("frames").keys(); it.hasNext(); ) sceneNames.add(it.next());
            JSONObject hd = m.optJSONObject("heads");
            if (hd != null) {
                for (Iterator<String> it = hd.keys(); it.hasNext(); ) {
                    String k = it.next();
                    sceneHeads.put(k, floats(hd.getJSONArray(k), null));
                }
            }
            JSONObject ft = m.optJSONObject("feet");
            if (ft != null) {
                for (Iterator<String> it = ft.keys(); it.hasNext(); ) {
                    String k = it.next();
                    JSONArray v = ft.optJSONArray(k);
                    if (v != null) sceneFeet.put(k, floats(v, null));
                }
            }
            sceneFormat = m.optString("format", "jpg");
            // pictures taller than the frame, reaching this many pixels above it (the dance's raised hands): their
            // heads and feet are in their own pixels
            JSONObject tp = m.optJSONObject("top");
            if (tp != null) {
                for (Iterator<String> it = tp.keys(); it.hasNext(); ) {
                    String k = it.next();
                    sceneTop.put(k, tp.getInt(k));
                }
            }
            JSONObject ib = m.optJSONObject("inbetween");
            if (ib != null) {
                for (Iterator<String> it = ib.keys(); it.hasNext(); ) {
                    String k = it.next();
                    sceneFrom.put(k, ib.getJSONArray(k).getString(0));
                }
            }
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
            p = new Pic(bitmap("avatar/full-scenes/" + fid + "." + sceneFormat), null, 0, 0);
            p.top = sceneTop.getOrDefault(fid, 0);
            p.feet = sceneFeet.get(fid);
            if (p.feet != null && p.top > 0) {               // the shadow's feet: in the frame's pixels
                p.feet = p.feet.clone();
                for (int i = 2; i < p.feet.length; i += 3) p.feet[i] -= p.top;
            }
            float[] h = sceneHeads.get(fid);
            if (h != null) {
                p.hx = h[0];
                p.hy = h[1];
            }
            String like = sceneFrom.getOrDefault(fid, fid);
            p.soft = Physics.MOVES.containsKey(like) || fid.startsWith(DRAWN);
            p.chest = !NO_CHEST.contains(like);
            p.hair = !NO_HAIR.contains(like);
            p.pinAlways = PIN_ALWAYS.contains(like);
            sceneCache.put(fid, p);
        } catch (IOException e) {
            Log.w(TAG, "scene picture " + fid, e);
        }
        return p;
    }

    /** A scene started: decode its pictures (and its variant's) off the drawing thread; of a long action (the
     *  dance: more pictures than the cache holds) only the first few, the rest as it gets to them (readAhead). */
    private void prefetch(String scene) {
        Avatar.Scene sc = scene == null ? null : avatar.byName.get(scene);
        if (sc == null) return;
        if (Avatar.isClip(sc.loop[0].frame)) {                     // a clip: its first frames, the rest as it plays
            clipAhead(sc.loop[sc.loop.length - 1].frame);
            return;
        }
        List<String> want = new ArrayList<>();
        Avatar.Scene v = sc.variant == null ? null : avatar.byName.get(sc.variant);
        for (Avatar.Scene s : v == null ? List.of(sc) : List.of(sc, v)) {
            for (Avatar.Step st : s.loop) want.add(st.frame);
            for (Avatar.Step st : s.wake) want.add(st.frame);
            for (int i = 0; i < s.action.length && i < AHEAD; i++) want.add(s.action[i].frame);
        }
        if (sc.action.length <= SCENE_CACHE - AHEAD) want.addAll(sc.frames());
        decoder.execute(() -> {
            for (String f : want) scenePic(f);
        });
    }

    /** The scene's picture is base now: decode the action's next few, if it's in a long one. */
    private void readAhead(String base) {
        Avatar.Scene sc = lastScene == null ? null : avatar.byName.get(lastScene);
        if (sc == null || sc.action.length <= SCENE_CACHE - AHEAD) return;
        for (int i = 0; i < sc.action.length; i++) {
            if (!sc.action[i].frame.equals(base)) continue;
            List<String> next = new ArrayList<>();
            for (int j = i + 1; j <= i + AHEAD && j < sc.action.length; j++) next.add(sc.action[j].frame);
            decoder.execute(() -> {
                for (String f : next) scenePic(f);
            });
            return;
        }
    }

    boolean hasOutfit(String o) {
        return o.equals("everyday") || dirs.contains("full-body-" + o);
    }

    boolean hasFrames(Set<String> names) {
        for (String n : names) if (!set.frames.containsKey(n) && !sceneNames.contains(n) && clipOf(n) == null) return false;
        return true;
    }

    private Set_ loadSet(String o) throws IOException {
        String d = "avatar/full-body" + (o.equals("everyday") ? "" : "-" + o);
        long t0 = SystemClock.uptimeMillis();
        Set_ s = new Set_(o);
        try {
            JSONObject m = json(d + "/manifest.json");
            JSONObject fr = m.getJSONObject("frames"), patches = m.getJSONObject("patches");
            JSONObject heads = m.optJSONObject("heads");
            JSONObject feet = m.optJSONObject("feet");
            JSONObject hoop = m.optJSONObject("hoop");
            if (hoop != null) {
                s.hoop = bitmap(d + "/" + hoop.getString("file"));
                s.hoopAt = floats(hoop.getJSONArray("at"), null);
                s.hoopPivot = floats(hoop.getJSONArray("pivot"), null);
            }
            JSONArray lips = m.optJSONArray("mouth");
            if (lips != null) for (int i = 0; i < 4; i++) s.mouth[i] = lips.getInt(i);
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
                    JSONArray h = heads == null ? null : heads.optJSONArray(bn);
                    if (h != null) {
                        p.hx = (float) h.getDouble(0);
                        p.hy = (float) h.getDouble(1);
                    }
                    JSONArray fa = feet == null ? null : feet.optJSONArray(bn);
                    if (fa != null) p.feet = floats(fa, null);
                    p.soft = true;
                    p.hoop = s.hoop != null;
                    p.chest = m.optBoolean("chest", true);        // (a corset doesn't give)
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
        if (Avatar.isClip(fid)) return clipPic(fid);
        Pic p = set.frames.get(fid);
        return p != null ? p : scenePic(fid);
    }

    private boolean has(String fid) {
        return set.frames.containsKey(fid) || sceneNames.contains(fid) || clipOf(fid) != null;
    }

    /** The nearest frame the set has: talking-3.closed -> talking-3 -> talking-1 -> neutral-1. */
    String resolveFrame(String fid) {
        if (fid == null) fid = "neutral-1";
        int dot = fid.indexOf('.');
        String base = dot < 0 ? fid : fid.substring(0, dot), mod = dot < 0 ? "" : fid.substring(dot);
        if (clipOf(base) != null) return base;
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
        return fading() || fx.live() || !p.effects.isEmpty() || p.bubble != null || p.twirl != null || moving()
                || mono() - settingT0 < SETTING_FADE_S;
    }

    /** Whether her hair, chest or earring is still moving (or she is, in a scene's move). */
    boolean moving() {
        return physics.moving(mono());
    }

    /** Her head's top, in this space (the caption stage ends above it). */
    float headTop() {
        return 150 * K;
    }

    /** How round the place of her mouth is (Set_.mouth), and how soft its edge (patch pixels). */
    private static final int LROUND = 24, LSOFT = 6;

    /** Her mouth alone, from a talking face of her outfit, with a soft edge. */
    private static Bitmap mouthOf(Bitmap face, int[] at) {
        int l = at[0], t = at[1], r = at[2], b = at[3];
        int x0 = Math.max(0, l - LSOFT), y0 = t - LSOFT;
        int w = Math.min(face.getWidth(), r + LSOFT) - x0, h = Math.min(face.getHeight(), b + LSOFT) - y0;
        if (w <= 0 || h <= 0) return null;
        int[] px = new int[w * h];
        face.getPixels(px, 0, w, x0, y0, w, h);
        float cx = (l + r) / 2f, cy = (t + b) / 2f, rx = (r - l) / 2f - LROUND, ry = (b - t) / 2f - LROUND;
        for (int i = 0; i < px.length; i++) {
            float dx = Math.max(0, Math.abs(x0 + i % w + 0.5f - cx) - rx), dy = Math.max(0, Math.abs(y0 + i / w + 0.5f - cy) - ry);
            float out = (float) Math.sqrt(dx * dx + dy * dy) - LROUND;                  // below 0: inside
            float k = Math.max(0, Math.min(1, (LSOFT - out) / (2 * LSOFT)));
            k = k * k * (3 - 2 * k);
            px[i] = (px[i] & 0xFFFFFF) | (int) ((px[i] >>> 24) * k) << 24;
        }
        return Bitmap.createBitmap(px, w, h, Bitmap.Config.ARGB_8888);
    }

    /** In a talking move: her mouth, riding on her head. */
    private void lips(Canvas c, Director.Pose pose, float x, float y) {
        if (pose.lips == null) return;
        String fid = "neutral-1." + pose.lips;
        Pic face = set.frames.get(fid);
        if (face == null || face.patch == null) return;
        Bitmap b = set.lips.get(fid);
        if (b == null) {
            b = mouthOf(face.patch, set.mouth);
            if (b == null) return;
            set.lips.put(fid, b);
        }
        float px = x + (face.ax + Math.max(0, set.mouth[0] - LSOFT) + pose.lipsAt[0]) * K, py = y + (face.ay + set.mouth[1] - LSOFT + pose.lipsAt[1]) * K;
        paint.setAlpha(255);
        dst.set(px, py, px + b.getWidth() * K, py + b.getHeight() * K);
        c.drawBitmap(b, null, dst, paint);
    }

    private void pic(Canvas c, Pic p, float x, float y, int alpha) {
        if (p == null) return;
        y -= p.top * K;                                  // a picture taller than the frame starts above it
        paint.setAlpha(alpha);
        boolean bent = p.soft && warp.set(p, physics);
        if (bent) {
            mesh(c, p.base, 0, 0, x, y, warp.pinned() ? PINNED_MESH : BASE_MESH);
            if (p.patch != null) mesh(c, p.patch, p.ax, p.ay, x, y, PATCH_MESH);
        } else {
            x += p.ox * K;
            y += p.oy * K;
            dst.set(x, y, x + p.base.getWidth() * K, y + p.base.getHeight() * K);
            c.drawBitmap(p.base, null, dst, paint);
            if (p.patch != null) {
                float px = x + p.ax * K, py = y + p.ay * K;
                dst.set(px, py, px + p.patch.getWidth() * K, py + p.patch.getHeight() * K);
                c.drawBitmap(p.patch, null, dst, paint);
            }
        }
        if (p.hoop && set.hoop != null) {                // her hoop, swinging from her earlobe
            c.save();
            c.translate(x + (set.hoopAt[0] + set.hoopPivot[0]) * K, y + (set.hoopAt[1] + set.hoopPivot[1]) * K);
            c.rotate((float) Math.toDegrees(-physics.theta));
            dst.set(-set.hoopPivot[0] * K, -set.hoopPivot[1] * K, (set.hoop.getWidth() - set.hoopPivot[0]) * K,
                    (set.hoop.getHeight() - set.hoopPivot[1]) * K);
            c.drawBitmap(set.hoop, null, dst, paint);
            c.restore();
        }
    }

    // ------------------------------------------------------------------ the soft parts, bent
    private static final int BASE_MESH = 27, PATCH_MESH = 8;     // cells across (and as square as fits down)
    private static final int PINNED_MESH = 54;                     // finer, so her arm's edge stays put too
    private final Warp warp = new Warp();
    private float[] verts = new float[0];
    private final float[] dxy = new float[2];

    /** b drawn through a mesh whose points the soft parts move; (ox, oy) its place on the picture (pixels). */
    private void mesh(Canvas c, Bitmap b, int ox, int oy, float x, float y, int across) {
        int mw = across, mh = Math.max(1, Math.round(across * (float) b.getHeight() / b.getWidth()));
        int n = (mw + 1) * (mh + 1) * 2;
        if (verts.length < n) verts = new float[n];
        int i = 0;
        for (int r = 0; r <= mh; r++) {
            float py = oy + b.getHeight() * (float) r / mh;
            for (int q = 0; q <= mw; q++) {
                float px = ox + b.getWidth() * (float) q / mw;
                warp.at(px, py, dxy);
                verts[i++] = px + dxy[0];
                verts[i++] = py + dxy[1];
            }
        }
        c.save();
        c.translate(x, y);
        c.scale(K, K);
        c.drawBitmapMesh(b, mw, mh, verts, 0, null, 0, paint);
        c.restore();
    }

    /**
     * Where the soft parts are on one picture (picture pixels), hung off her face: her chest, her hair on each side
     * (springs), and where the picture has her earring drawn in (no hoop of the set's), the earring swinging with
     * the hoop's pendulum. Her face itself never bends (the soft parts fade out towards it).
     */
    static final class Warp {
        private final float[] r = new float[3 * 6];  // cx, cy, rx, ry, dx, dy
        private int n, hair0 = -1;                   // the hair's entries are hair0 and hair0 + 1
        private Pins pins;
        private float fx, fy, ex = Float.NaN, ey, ecx, ecy, eth;

        /** Set up for p now; false if nothing on it is out of place enough to bend it. */
        boolean set(Pic p, Physics ph) {
            float cdx = ph.chest.x / K, cdy = ph.chest.y / K;
            float hdx = p.hair ? ph.hair.x / K : 0, hdy = p.hair ? ph.hair.y / K : 0;
            n = 0;
            if (p.chest) add(p.hx - 20, p.hy + 370, 150, 95, cdx, cdy);
            hair0 = n;
            add(p.hx - 150, p.hy + 190, 80, 130, hdx, hdy);
            add(p.hx + 140, p.hy + 170, 90, 130, hdx, hdy);
            fx = p.hx;
            fy = p.hy + 10;
            ex = p.hoop ? Float.NaN : p.hx + 99;
            ey = p.hy + 80;
            ecx = p.hx + 100;
            ecy = p.hy + 130;
            eth = ph.theta;
            if (p.pins == null) p.pins = Pins.of(p);
            pins = p.hair && p.pins.on ? p.pins : null;
            float most = Math.max(Math.max(Math.abs(cdx), Math.abs(cdy)), Math.max(Math.abs(hdx), Math.abs(hdy)));
            return most > 0.3f || (!p.hoop && Math.abs(eth) * 100 > 0.3f);
        }

        private void add(float cx, float cy, float rx, float ry, float dx, float dy) {
            int o = n++ * 6;
            r[o] = cx;
            r[o + 1] = cy;
            r[o + 2] = rx;
            r[o + 3] = ry;
            r[o + 4] = dx;
            r[o + 5] = dy;
        }

        /** Her arms are kept still on this picture (draw it through a finer mesh). */
        boolean pinned() {
            return pins != null;
        }

        void at(float x, float y, float[] out) {
            float dx = 0, dy = 0, keep = -1;
            for (int i = 0; i < n; i++) {
                int o = i * 6;
                float u = (x - r[o]) / r[o + 2], v = (y - r[o + 1]) / r[o + 3], q = u * u + v * v;
                if (q < 1) {
                    float w = (1 - q) * (1 - q);
                    if (pins != null && (i == hair0 || i == hair0 + 1)) {      // not on her arms and hands
                        if (keep < 0) keep = pins.at(x, y);
                        w *= keep;
                    }
                    dx += w * r[o + 4];
                    dy += w * r[o + 5];
                }
            }
            float u = (x - fx) / 115, v = (y - fy) / 135, q = (float) Math.sqrt(u * u + v * v);
            float k = q <= 1 ? 0 : q >= 1.4f ? 1 : (q - 1) / 0.4f;
            k = k * k * (3 - 2 * k);
            dx *= k;
            dy *= k;
            if (!Float.isNaN(ex) && y > ey) {            // the earring drawn in: swung about its top
                float a = (x - ecx) / 45, b = (y - ecy) / 70, e = a * a + b * b;
                if (e < 1) dx += (1 - e) * (1 - e) * eth * (y - ey);
            }
            out[0] = dx;
            out[1] = dy;
        }
    }

    /**
     * Her arms and hands on a picture, in front of her hair (owl-avatar's soft.py does the same on parliament): her
     * skin (warmer than her pink, blue and lilac hair and her white shirt), its gaps closed (bracelets, a watch),
     * and how much of the hair's swing each place takes: none on them and RAMP_START px round them, all of it RAMP
     * px further out (wider than the hair's swing, so no arm is pulled into the hair beside it). Only when a hand is
     * up by her head (or pinAlways): her hair lies over her bare shoulders and chest, and swings over them.
     */
    static final class Pins {
        static final float F = 1.625f;               // these pictures' pixels per parliament pixel
        static final int S = 4;                      // px per cell of the grid it's worked out on
        static final float RAMP_START = 6 * F, RAMP = 20 * F, CLOSE = 8 * F, RAISED = 500 * F * F;
        boolean on;
        private float[] keep;
        private int x0, y0, gw, gh;

        static Pins of(Pic p) {
            Pins k = new Pins();
            Bitmap b = p.base;
            int x0 = Math.max(0, (int) (p.hx - 280)), x1 = Math.min(b.getWidth(), (int) (p.hx + 280));
            int y0 = Math.max(0, (int) (p.hy - 150)), y1 = Math.min(b.getHeight(), (int) (p.hy + 360));
            int gw = (x1 - x0) / S, gh = (y1 - y0) / S;
            if (gw < 4 || gh < 4) return k;
            Bitmap crop = Bitmap.createBitmap(b, x0, y0, gw * S, gh * S);
            Bitmap small = Bitmap.createScaledBitmap(crop, gw, gh, true);
            int[] px = new int[gw * gh];
            small.getPixels(px, 0, gw, 0, 0, gw, gh);
            if (small != crop) small.recycle();
            if (crop != b) crop.recycle();
            boolean[] skin = new boolean[gw * gh];
            for (int i = 0; i < px.length; i++) {
                int c = px[i], a = c >>> 24, r = (c >> 16) & 255, g = (c >> 8) & 255, bl = c & 255;
                skin[i] = a > 128 && r > g + 10 && g > bl + 6 && r > 120;
            }
            boolean[] m = new boolean[gw * gh];       // without specks: most of its 3x3 is skin too
            int raised = 0;
            for (int y = 0; y < gh; y++) {
                for (int x = 0; x < gw; x++) {
                    if (!skin[y * gw + x]) continue;
                    int nb = 0;
                    for (int j = -1; j <= 1; j++) for (int i = -1; i <= 1; i++) {
                        int xx = x + i, yy = y + j;
                        if (xx >= 0 && yy >= 0 && xx < gw && yy < gh && skin[yy * gw + xx]) nb++;
                    }
                    m[y * gw + x] = nb >= 6;
                    float fx = x0 + (x + 0.5f) * S, fy = y0 + (y + 0.5f) * S;
                    if (m[y * gw + x] && fy > p.hy - 90 * F && fy < p.hy + 100 * F && Math.abs(fx - p.hx) > 88 * F)
                        raised++;
                }
            }
            if (!p.pinAlways && raised * S * S < RAISED) return k;
            int close = Math.round(CLOSE / S);
            float[] d = away(m, gw, gh, close + 1);
            for (int i = 0; i < m.length; i++) m[i] = d[i] <= close;
            boolean[] out = new boolean[m.length];
            for (int i = 0; i < m.length; i++) out[i] = !m[i];
            d = away(out, gw, gh, close + 1);
            for (int i = 0; i < m.length; i++) m[i] = d[i] > close;
            d = away(m, gw, gh, (int) Math.ceil((RAMP_START + RAMP) / S) + 2);
            k.keep = new float[gw * gh];
            for (int i = 0; i < d.length; i++) {
                float u = Math.max(0, Math.min(1, (d[i] * S - RAMP_START) / RAMP));
                k.keep[i] = u * u * (3 - 2 * u);
            }
            k.x0 = x0;
            k.y0 = y0;
            k.gw = gw;
            k.gh = gh;
            k.on = true;
            return k;
        }

        /** Steps from m on the grid (an octagonal distance), up to most. */
        private static float[] away(boolean[] m, int w, int h, int most) {
            float[] d = new float[m.length];
            boolean[] cur = m.clone(), nxt = new boolean[m.length];
            for (int i = 0; i < m.length; i++) d[i] = m[i] ? 0 : most;
            for (int s = 1; s < most; s++) {
                boolean diag = s % 2 == 0;
                for (int y = 0; y < h; y++) {
                    for (int x = 0; x < w; x++) {
                        int i = y * w + x;
                        boolean v = cur[i] || (x > 0 && cur[i - 1]) || (x < w - 1 && cur[i + 1])
                                || (y > 0 && cur[i - w]) || (y < h - 1 && cur[i + w]);
                        if (!v && diag) v = (x > 0 && y > 0 && cur[i - w - 1]) || (x < w - 1 && y > 0 && cur[i - w + 1])
                                || (x > 0 && y < h - 1 && cur[i + w - 1]) || (x < w - 1 && y < h - 1 && cur[i + w + 1]);
                        nxt[i] = v;
                        if (v && !cur[i]) d[i] = s;
                    }
                }
                boolean[] t = cur;
                cur = nxt;
                nxt = t;
            }
            return d;
        }

        /** How much of the hair's swing the place (x, y) on the picture takes (bilinear on the grid). */
        float at(float x, float y) {
            float gx = (x - x0) / S - 0.5f, gy = (y - y0) / S - 0.5f;
            if (gx < 0 || gy < 0 || gx >= gw - 1 || gy >= gh - 1) return 1;
            int i = (int) gx, j = (int) gy;
            float fx = gx - i, fy = gy - j;
            int o = j * gw + i;
            float top = keep[o] + (keep[o + 1] - keep[o]) * fx, bot = keep[o + gw] + (keep[o + gw + 1] - keep[o + gw]) * fx;
            return top + (bot - top) * fy;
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
        float m = set.map[0], sl = screen != null ? screen.left : 0, st = screen != null ? screen.top : 0,
                sr = screen != null ? screen.right : W, sb = screen != null ? screen.bottom : H;
        fx.field((sl - set.map[1]) / m, (st - set.map[2]) / m, (sr - set.map[1]) / m, (sb - set.map[2]) / m);
        String fid = resolveFrame(pose.frame);
        double mono = mono();
        String base = fid.split("\\.")[0];
        String was0 = null;                              // the picture it just changed from
        // a video goes from frame to frame by cuts; from one video to another she is dissolved
        boolean clips2 = Avatar.isClip(base) && cur != null && Avatar.isClip(cur[0]);
        boolean clipStep = clips2 && base.substring(0, base.lastIndexOf(':')).equals(cur[0].substring(0, cur[0].lastIndexOf(':')));
        if (cur != null && !cur[0].split("\\.")[0].equals(base) && has(cur[0]) && !clipStep) {
            was0 = cur[0].split("\\.")[0];
            prev = cur;
            fadeT0 = mono;
            // between two scene pictures (a dance step, a jumping jack) nearly a cut: her whole body moves, and a
            // cross-fade would show two of her
            boolean steps = sceneNames.contains(base) && sceneNames.contains(cur[0].split("\\.")[0]);
            fadeLen = pose.fade != null ? pose.fade : steps ? STEP_FADE_S : clips2 ? CLIP_FADE_S : FADE_S;
        }
        if (was0 != null && sceneNames.contains(base)) readAhead(base);
        boolean dancePose = base.startsWith(DRAWN) && !INBETWEEN.matcher(base).find();
        if (was0 != null && dancePose) {   // a new pose of the dance: pushed by her head's jump
            String from = was0.startsWith(DRAWN) && lastPose != null ? lastPose : was0;
            float[] h0 = sceneHeads.get(from), h1 = sceneHeads.get(base);
            if (h0 != null && h1 != null) physics.jolt((h1[0] - h0[0]) * K, (h1[1] - h0[1]) * K);
        }
        if (dancePose) lastPose = base;
        if (!sceneFrom.containsKey(base)) physics.frame(base, mono);   // an in-between: her move stays its from's
        if (pose.twirl == null && twirling) physics.spun();
        twirling = pose.twirl != null;
        physics.update(mono, pose.at[0], pose.at[1]);
        float[] mv = physics.offset(mono);
        float atx = pose.at[0] + mv[0], aty = pose.at[1] + mv[1];
        cur = new String[]{fid, String.valueOf(atx), String.valueOf(aty)};
        double k = (mono - fadeT0) / fadeLen;
        boolean fading = prev != null && k < 1 && has(prev[0]);
        Pic now_ = frame(fid), was = fading ? frame(prev[0]) : null;
        if (!pose.next.isEmpty()) for (String f : pose.next) decodeSoon(f);
        else if (Avatar.isClip(base)) clipAhead(base);

        // where she is, her shadow on its floor, and what's behind her
        RectF scr = screen != null ? screen : new RectF(0, 0, W, H);
        Setting place = drawSetting(c, scr, pose, mono);
        float hop = physics.hop(mono);
        Pic shadowed = now_ != null && now_.feet != null ? now_ : was;
        float feetY = Float.NaN;
        if (shadowed != null && shadowed.feet != null) {
            float sx = shadowed == now_ ? atx : Float.parseFloat(prev[1]);
            float sy = (shadowed == now_ ? aty : Float.parseFloat(prev[2])) + hop;
            shadow(c, shadowed, sx, sy, hop, place != null && place.ground.equals("sand"));
            float lowest = 0;
            for (int i = 2; i < shadowed.feet.length; i += 3) lowest = Math.max(lowest, shadowed.feet[i]);
            feetY = sy + lowest * K;
        }
        float far = place == null ? Float.NaN : scr.top + (place.far - settingCropTop) / settingCropHeight * scr.height();
        fx.ground(place == null ? null : place.ground, (far - set.map[2]) / m, (feetY - set.map[2]) / m);
        fx.update(now, pose.effects, pose.bursts);
        int[] sh = sceneShift.getOrDefault(base, new int[]{0, 0});
        c.save();
        c.translate(set.map[1] + sh[0], set.map[2] + sh[1]);
        c.scale(set.map[0], set.map[0]);
        fx.draw(c, now, true);
        c.restore();

        // her: a cross-fade is a true dissolve (prev * (1 - k) + cur * k, in a layer of its own), so where only the
        // old picture has her she fades out rather than staying until the end
        int ox = pose.head[0], oy = pose.body[1];
        if (fading) {
            c.saveLayer(scr, null);
            layerA.setAlpha((int) (255 * (1 - k)));
            c.saveLayer(scr, layerA);
            pic(c, was, Float.parseFloat(prev[1]), Float.parseFloat(prev[2]), 255);
            c.restore();
            layerB.setAlpha((int) (255 * Math.max(0, k)));
            c.saveLayer(scr, layerB);
            pic(c, now_, atx, aty, 255);
            lips(c, pose, atx, aty);
            c.restore();
            c.restore();
        } else {
            pic(c, now_, atx, aty, 255);
            lips(c, pose, atx, aty);
        }

        // the effects, in the waist-up frames' space, onto her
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
        fx.draw(c, now, false);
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
