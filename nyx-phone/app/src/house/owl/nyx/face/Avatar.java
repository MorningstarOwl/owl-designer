package house.owl.nyx.face;

import android.content.res.AssetManager;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Iterator;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * owl-avatar's behaviour tables (scenes.py and director.py), exported to assets/avatar/avatar.json by
 * tools/export-avatar.py at build time, so the phone and parliament play the same scenes the same way.
 */
final class Avatar {
    static final class Step {
        final String frame;
        final double secs;

        Step(String frame, double secs) {
            this.frame = frame;
            this.secs = secs;
        }
    }

    static final class Effect {
        final String name;
        final float x, y;

        Effect(String name, float x, float y) {
            this.name = name;
            this.x = x;
            this.y = y;
        }
    }

    static final class Scene {
        String name, outfit, weather, variant;
        Set<String> parts = new HashSet<>();
        int[][] hours = new int[0][];
        double weight, tilt;
        double[] every;
        Step[] loop, action, wake;
        Effect[] fx, actionFx, wakeFx;
        boolean bubble;

        Set<String> frames() {
            Set<String> s = new HashSet<>();
            for (Step[] ss : new Step[][]{loop, action, wake}) for (Step st : ss) s.add(st.frame);
            return s;
        }
    }

    double[] sceneAfterTalk, sceneLen, sceneGap, variantLen;
    double sceneFade, wakeMax, twirlS, variantAfter, variantChance;
    double clipWakeMax = 4.0;                              // a clip's wake reaction plays whole, up to this
    final Set<String> clipDraws = new HashSet<>();         // wake bursts the clips draw themselves (the gum's pop)
    final List<String[]> emotes = new ArrayList<>();       // {scene, label}: the emote button's menu (scenes.EMOTES)
    double emoteS = 15;
    final Set<String> bursts = new HashSet<>();
    final Map<String, Step[]> sequences = new HashMap<>();
    final Map<String, Boolean> sequenceLoops = new HashMap<>();
    final Map<String, Step[]> flourishes = new HashMap<>();
    Step[] blink;
    final Set<String> ownFx = new HashSet<>();
    final List<Object[]> parts = new ArrayList<>();        // {name, from minute, to minute}
    float[] mouth, chest, head;
    final List<Scene> scenes = new ArrayList<>();
    final Map<String, Scene> byName = new HashMap<>();
    Scene sleep;
    final Map<String, String> placeholders = new HashMap<>();
    final Moves moves = new Moves();                       // her moves in a conversation, if the phone has them

    static Avatar load(AssetManager am) throws IOException, JSONException {
        String text;
        try (InputStream in = am.open("avatar/avatar.json")) {
            text = new String(in.readAllBytes(), StandardCharsets.UTF_8);
        }
        JSONObject j = new JSONObject(text);
        Avatar a = new Avatar();
        JSONObject t = j.getJSONObject("timing");
        a.sceneAfterTalk = pair(t.getJSONArray("scene_after_talk"));
        a.sceneLen = pair(t.getJSONArray("scene_len"));
        a.sceneGap = pair(t.getJSONArray("scene_gap"));
        a.variantLen = pair(t.getJSONArray("variant_len"));
        a.sceneFade = t.getDouble("scene_fade");
        a.wakeMax = t.getDouble("wake_max");
        a.clipWakeMax = t.optDouble("clip_wake_max", 4.0);
        JSONArray cd = j.optJSONArray("clip_draws");
        if (cd != null) for (int i = 0; i < cd.length(); i++) a.clipDraws.add(cd.getString(i));
        a.twirlS = t.getDouble("twirl_s");
        a.variantAfter = t.getDouble("variant_after");
        a.variantChance = t.getDouble("variant_chance");
        JSONArray b = j.getJSONArray("bursts");
        for (int i = 0; i < b.length(); i++) a.bursts.add(b.getString(i));
        JSONObject seq = j.getJSONObject("sequences");
        for (Iterator<String> it = seq.keys(); it.hasNext(); ) {
            String k = it.next();
            JSONObject s = seq.getJSONObject(k);
            a.sequences.put(k, steps(s.getJSONArray("steps")));
            a.sequenceLoops.put(k, s.getBoolean("loop"));
        }
        JSONObject fl = j.getJSONObject("flourishes");
        for (Iterator<String> it = fl.keys(); it.hasNext(); ) {
            String k = it.next();
            a.flourishes.put(k, steps(fl.getJSONArray(k)));
        }
        a.blink = steps(j.getJSONArray("blink"));
        JSONArray of = j.getJSONArray("own_fx");
        for (int i = 0; i < of.length(); i++) a.ownFx.add(of.getString(i));
        JSONArray pa = j.getJSONArray("parts");
        for (int i = 0; i < pa.length(); i++) {
            JSONArray p = pa.getJSONArray(i);
            a.parts.add(new Object[]{p.getString(0), p.getInt(1), p.getInt(2)});
        }
        JSONObject pts = j.getJSONObject("points");
        a.mouth = point(pts.getJSONArray("mouth"));
        a.chest = point(pts.getJSONArray("chest"));
        a.head = point(pts.getJSONArray("head"));
        JSONArray sc = j.getJSONArray("scenes");
        for (int i = 0; i < sc.length(); i++) {
            Scene s = scene(sc.getJSONObject(i));
            a.scenes.add(s);
            a.byName.put(s.name, s);
        }
        a.sleep = scene(j.getJSONObject("sleep"));
        JSONArray em = j.optJSONArray("emotes");
        if (em != null) {
            for (int i = 0; i < em.length(); i++) {
                JSONArray e = em.getJSONArray(i);
                if (a.byName.containsKey(e.getString(0))) a.emotes.add(new String[]{e.getString(0), e.getString(1)});
            }
        }
        a.emoteS = j.optDouble("emote_s", 15);
        JSONObject ph = j.getJSONObject("placeholders");
        for (Iterator<String> it = ph.keys(); it.hasNext(); ) {
            String k = it.next();
            a.placeholders.put(k, ph.getString(k));
        }
        return a;
    }

    /** A frame of an animated scene's clip: clip:<scene>:<kind>:<n>. */
    static boolean isClip(String f) {
        return f != null && f.startsWith("clip:");
    }

    /**
     * The animated scenes (scenes.py's with_clips): each scene clips has (scene -> kind -> {"frames", "fps",
     * "pingpong"}) played from them: its loop clip loops, its action clip is its action, its wake clip its wake.
     */
    void useClips(JSONObject clips) throws JSONException {
        for (int i = 0; i < scenes.size(); i++) {
            Scene c = withClips(scenes.get(i), clips.optJSONObject(scenes.get(i).name));
            scenes.set(i, c);
            byName.put(c.name, c);
        }
        sleep = withClips(sleep, clips.optJSONObject(sleep.name));
    }

    private Scene withClips(Scene sc, JSONObject k) throws JSONException {
        if (k == null || !k.has("loop")) return sc;
        Scene s = new Scene();
        s.name = sc.name;
        s.outfit = sc.outfit;
        s.weather = sc.weather;
        s.variant = sc.variant;
        s.parts = sc.parts;
        s.hours = sc.hours;
        s.weight = sc.weight;
        s.tilt = 0;                                        // the stills' sway: a clip moves by itself
        s.loop = clipSteps(sc.name, "loop", k.getJSONObject("loop"));
        s.action = k.has("action") ? clipSteps(sc.name, "action", k.getJSONObject("action")) : new Step[0];
        s.every = s.action.length > 0 ? sc.every : null;
        s.wake = k.has("wake") ? clipSteps(sc.name, "wake", k.getJSONObject("wake")) : sc.wake;
        s.fx = sc.fx;
        s.actionFx = sc.actionFx;
        if (k.has("wake")) {
            List<Effect> wf = new ArrayList<>();
            for (Effect e : sc.wakeFx) if (!clipDraws.contains(e.name)) wf.add(e);
            s.wakeFx = wf.toArray(new Effect[0]);
        } else {
            s.wakeFx = sc.wakeFx;
        }
        s.bubble = false;
        return s;
    }

    private static Step[] clipSteps(String scene, String kind, JSONObject c) throws JSONException {
        int n = c.getInt("frames");
        double hold = 1.0 / c.getInt("fps");
        List<Step> out = new ArrayList<>();
        for (int i = 1; i <= n; i++) out.add(new Step("clip:" + scene + ":" + kind + ":" + i, hold));
        if (c.optBoolean("pingpong") && n > 2) {
            for (int i = n - 1; i > 1; i--) out.add(new Step("clip:" + scene + ":" + kind + ":" + i, hold));
        }
        return out.toArray(new Step[0]);
    }

    /** The day part a minute after midnight falls in, or null (the night). */
    String dayPart(int minute) {
        for (Object[] p : parts) {
            if ((int) p[1] <= minute && minute < (int) p[2]) return (String) p[0];
        }
        return null;
    }

    private static double[] pair(JSONArray a) throws JSONException {
        return new double[]{a.getDouble(0), a.getDouble(1)};
    }

    private static float[] point(JSONArray a) throws JSONException {
        return new float[]{(float) a.getDouble(0), (float) a.getDouble(1)};
    }

    private static Step[] steps(JSONArray a) throws JSONException {
        Step[] s = new Step[a.length()];
        for (int i = 0; i < a.length(); i++) {
            JSONArray st = a.getJSONArray(i);
            s[i] = new Step(st.getString(0), st.getDouble(1));
        }
        return s;
    }

    private static Effect[] effects(JSONArray a) throws JSONException {
        Effect[] e = new Effect[a.length()];
        for (int i = 0; i < a.length(); i++) {
            JSONArray x = a.getJSONArray(i);
            JSONArray o = x.getJSONArray(1);
            e[i] = new Effect(x.getString(0), (float) o.getDouble(0), (float) o.getDouble(1));
        }
        return e;
    }

    private static Scene scene(JSONObject o) throws JSONException {
        Scene s = new Scene();
        s.name = o.getString("name");
        s.outfit = o.getString("outfit");
        s.weather = o.isNull("weather") ? null : o.getString("weather");
        s.variant = o.isNull("variant") ? null : o.getString("variant");
        JSONArray p = o.getJSONArray("parts");
        for (int i = 0; i < p.length(); i++) s.parts.add(p.getString(i));
        JSONArray h = o.getJSONArray("hours");
        s.hours = new int[h.length()][];
        for (int i = 0; i < h.length(); i++) {
            s.hours[i] = new int[]{h.getJSONArray(i).getInt(0), h.getJSONArray(i).getInt(1)};
        }
        s.weight = o.getDouble("weight");
        s.tilt = o.getDouble("tilt");
        s.every = o.isNull("every") ? null : pair(o.getJSONArray("every"));
        s.loop = steps(o.getJSONArray("loop"));
        s.action = steps(o.getJSONArray("action"));
        s.wake = steps(o.getJSONArray("wake"));
        s.fx = effects(o.getJSONArray("fx"));
        s.actionFx = effects(o.getJSONArray("action_fx"));
        s.wakeFx = effects(o.getJSONArray("wake_fx"));
        s.bubble = o.getBoolean("bubble");
        return s;
    }
}
