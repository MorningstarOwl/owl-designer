package house.owl.nyx.personal;

import android.content.Context;
import android.content.SharedPreferences;
import android.graphics.Bitmap;
import android.graphics.Typeface;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.view.Gravity;
import android.view.HapticFeedbackConstants;
import android.view.View;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

import org.json.JSONArray;
import org.json.JSONObject;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

import house.owl.nyx.brain.HouseGate;
import house.owl.nyx.brain.HouseGate.Thing;
import house.owl.nyx.brain.HouseWords;
import house.owl.nyx.brain.RoomPick;
import house.owl.nyx.face.BedsideClock;

/**
 * Music and lights, over the bedside clock: one speaker and one room's lights, by way of your Home Assistant and only among the things
 * you chose for her. Playing is asked of the speaker itself and Music Assistant passes it on to the one that leads its group, so a
 * group stays whole; this never groups, and never turns a speaker on or off. On a locked phone it shows and does nothing.
 */
final class RoomPanel extends ScrollView {
    private static final int INK = BedsideClock.DIGITS[0], SOFT = BedsideClock.QUIET[0], TILE = 0xFF2A2027, LIT = 0xFF5A3348, PLAY = 0xFFB85C8C;
    private static final int PAUSE = 1, VOLUME = 4, PREVIOUS = 16, NEXT = 32, STOP = 4096, START = 16384;
    /** How long what you did is shown before Home Assistant has said so. */
    private static final long WISH_MS = 4000;

    /** What the clock does for it. */
    interface Around {
        void unlock();

        void settings();
    }

    private final Handler main = new Handler(Looper.getMainLooper());
    private final Around around;
    private final LinearLayout page;
    private House.Watch watch;
    private Thing speaker;
    private List<Thing> lights = List.of();
    private String room;
    private boolean picks, flat;
    private String trouble;

    /** As last told, kept while the app runs, so the panel isn't empty while it connects. */
    private static Map<String, JSONObject> known = Map.of();
    private boolean live;

    private TextView title, artist, note;
    private ImageView art, play, previous, next;
    private Slide volume, glow;
    private final Map<String, LinearLayout> tiles = new HashMap<>();
    private static String shown;
    private static Bitmap cover;

    RoomPanel(Context c, Around around) {
        super(c);
        this.around = around;
        setBackground(Skin.box(c, 0xFF17121A, 0xFF33262F, 22));
        setClipToOutline(true);
        setVerticalScrollBarEnabled(false);
        setVerticalFadingEdgeEnabled(true);
        setFadingEdgeLength(dp(36));
        setClickable(true);
        page = new LinearLayout(c);
        page.setOrientation(LinearLayout.VERTICAL);
        addView(page, new LayoutParams(-1, -2));
        setVisibility(GONE);
    }

    private int dp(float v) {
        return Skin.dp(getContext(), v);
    }

    private static SharedPreferences prefs(Context c) {
        return Kiosk.prefs(c);
    }

    /** Is there anything it could be for? */
    static boolean useful(Context c) {
        if (!House.ready(c)) return false;
        for (Thing t : House.things(c)) if (t.kind().equals(HouseGate.LIGHT) || t.kind().equals(HouseGate.MEDIA)) return true;
        return false;
    }

    /** "Bedroom speaker, Bedroom lights", for Settings. */
    static String chosen(Context c) {
        List<Thing> all = House.things(c);
        String r = room(c, all);
        Thing s = RoomPick.speaker(all, prefs(c).getString("speaker", null), r == null ? "" : r);
        return (s == null ? "No speaker yet" : s.name()) + ", " + (r == null ? "no room yet" : place(r));
    }

    private static String place(String r) {
        return r.isEmpty() ? "lights in no room" : "lights in " + r;
    }

    private static String room(Context c, List<Thing> all) {
        List<String> rooms = RoomPick.rooms(all);
        String r = prefs(c).getString("room", null);
        return r != null && rooms.contains(r) ? r : rooms.size() == 1 ? rooms.get(0) : RoomPick.bedroom(rooms);
    }

    /** What it is about now: the speaker, if any, and the room's lights. */
    static List<Thing> about(Context c) {
        List<Thing> all = House.things(c), out = new ArrayList<>();
        String r = room(c, all);
        Thing s = RoomPick.speaker(all, prefs(c).getString("speaker", null), r == null ? "" : r);
        if (s != null) out.add(s);
        if (r != null) out.addAll(RoomPick.lights(all, r));
        return out;
    }

    /** The room it stands in, or null. */
    static String place(Context c) {
        return room(c, House.things(c));
    }

    // ------------------------------------------------------------------ coming and going

    boolean open() {
        return getVisibility() == VISIBLE;
    }

    /** On its side there is less height for it, so it is packed closer. */
    void flat(boolean on) {
        if (on == flat) return;
        flat = on;
        if (open()) build();
    }

    void show() {
        if (!useful(getContext())) return;
        picks = false;
        trouble = null;
        setVisibility(VISIBLE);
        scrollTo(0, 0);
        boolean still = Comfort.still(getContext());
        animate().cancel();
        setAlpha(still ? 1 : 0);
        setTranslationY(still ? 0 : dp(14));
        if (!still) animate().alpha(1).translationY(0).setDuration(250);
        begin();
    }

    void hide() {
        stop();
        setVisibility(GONE);
        page.removeAllViews();
        tiles.clear();
    }

    private void stop() {
        if (watch != null) watch.close();
        watch = null;
        live = false;
        wishes.clear();
        // what was already asked for goes on its way; what is still in line doesn't
        waiting.clear();
        main.removeCallbacksAndMessages(null);
    }

    /** From the start: what you picked, or what it can guess, and then it listens. */
    private void begin() {
        stop();
        Context c = getContext();
        if (!House.may(c)) {
            known = Map.of();
            shown = null;
            cover = null;
            build();
            return;
        }
        List<Thing> all = House.things(c);
        room = room(c, all);
        speaker = RoomPick.speaker(all, prefs(c).getString("speaker", null), room == null ? "" : room);
        lights = room == null ? List.of() : RoomPick.lights(all, room);
        if (speaker == null && lights.isEmpty()) picks = true;
        List<Thing> of = new ArrayList<>(lights);
        if (speaker != null) of.add(speaker);
        build();
        if (of.isEmpty()) return;
        watch = new House.Watch(c, of, now -> {
            known = now;
            live = true;
            trouble = null;
            draw();
        }, bad -> {
            live = false;
            trouble = bad.why.equals("locked") ? null : House.why(bad) + (bad.why.equals("offline") ? " I'll keep trying." : "");
            if (bad.why.equals("locked")) begin();
            else draw();
        });
        main.postDelayed(() -> {
            if (!live && trouble == null) {
                trouble = "One moment, connecting…";
                draw();
            }
        }, 1000);
    }

    // ------------------------------------------------------------------ how it is built

    private TextView text(String s, float size, int colour, boolean bold) {
        TextView t = new TextView(getContext());
        t.setText(s);
        t.setTextSize(size);
        t.setTextColor(colour);
        if (bold) t.setTypeface(Typeface.create("sans-serif-medium", Typeface.BOLD));
        return t;
    }

    private ImageView icon(int res, int colour) {
        ImageView i = new ImageView(getContext());
        i.setImageResource(res);
        i.setColorFilter(colour);
        return i;
    }

    private android.graphics.drawable.Drawable touch(android.graphics.drawable.Drawable d, float corner) {
        return new android.graphics.drawable.RippleDrawable(android.content.res.ColorStateList.valueOf(0x33FFC6DE), d, Skin.box(getContext(), 0xFFFFFFFF, 0, corner));
    }

    private LinearLayout line(int res, String s, String says, boolean more, Runnable r) {
        LinearLayout x = new LinearLayout(getContext());
        x.setGravity(Gravity.CENTER_VERTICAL);
        x.setMinimumHeight(dp(48));
        x.setBackground(touch(null, 12));
        if (res != 0) x.addView(icon(res, SOFT), new LinearLayout.LayoutParams(dp(20), dp(20)));
        TextView t = text(s, 15, more ? SOFT : INK, false);
        t.setPadding(res == 0 ? 0 : dp(9), 0, dp(8), 0);
        x.addView(t, new LinearLayout.LayoutParams(more ? -2 : 0, -2, more ? 0 : 1));
        if (more) x.addView(icon(R.drawable.ui_next, SOFT), new LinearLayout.LayoutParams(dp(15), dp(15)));
        Skin.button(x, says, r);
        page.addView(x, new LinearLayout.LayoutParams(-1, -2));
        return x;
    }

    private ImageView round(LinearLayout to, int res, String says, int size, int fill, Runnable r) {
        ImageView b = icon(res, fill == PLAY ? 0xFFFFFFFF : INK);
        int p = dp(size * .28f);
        b.setPadding(p, p, p, p);
        b.setBackground(touch(Skin.box(getContext(), fill, 0, size / 2f), size / 2f));
        Skin.button(b, says, () -> {
            b.performHapticFeedback(HapticFeedbackConstants.CONTEXT_CLICK);
            r.run();
        });
        LinearLayout.LayoutParams l = new LinearLayout.LayoutParams(dp(size), dp(size));
        l.setMargins(dp(9), 0, dp(9), 0);
        to.addView(b, l);
        return b;
    }

    private void build() {
        page.setPadding(dp(16), dp(flat ? 2 : 8), dp(16), dp(flat ? 2 : 12));
        page.removeAllViews();
        tiles.clear();
        title = artist = note = null;
        volume = glow = null;
        play = previous = next = art = null;
        if (!House.may(getContext())) {
            boolean lock = getContext().getSystemService(android.app.KeyguardManager.class).isDeviceSecure();
            line(R.drawable.ui_lock, lock ? "Unlock for music and lights" : "Music and lights need a screen lock on this phone", lock ? "Unlock for music and lights" : "Music and lights need a screen lock on this phone", false, () -> {
                if (lock) around.unlock();
            });
            return;
        }
        if (picks) pick();
        else controls();
    }

    private void controls() {
        if (speaker == null) line(R.drawable.ui_speaker, "Choose a speaker", "Choose a speaker", true, this::choose);
        else {
            line(R.drawable.ui_speaker, speaker.name(), "Speaker: " + speaker.name() + ". Tap to change the speaker or the room.", true, this::choose);
            LinearLayout x = new LinearLayout(getContext());
            x.setGravity(Gravity.CENTER_VERTICAL);
            art = icon(R.drawable.ui_music, SOFT);
            art.setBackground(Skin.box(getContext(), TILE, 0, 12));
            art.setClipToOutline(true);
            art.setImportantForAccessibility(IMPORTANT_FOR_ACCESSIBILITY_NO);
            x.addView(art, new LinearLayout.LayoutParams(dp(flat ? 54 : 62), dp(flat ? 54 : 62)));
            LinearLayout w = new LinearLayout(getContext());
            w.setOrientation(LinearLayout.VERTICAL);
            w.setPadding(dp(13), 0, 0, 0);
            title = text("", 18, INK, true);
            title.setMaxLines(2);
            title.setEllipsize(android.text.TextUtils.TruncateAt.END);
            artist = text("", 14.5f, SOFT, false);
            artist.setSingleLine();
            artist.setEllipsize(android.text.TextUtils.TruncateAt.END);
            w.addView(title);
            w.addView(artist);
            x.addView(w, new LinearLayout.LayoutParams(0, -2, 1));
            page.addView(x);
            LinearLayout b = new LinearLayout(getContext());
            b.setGravity(Gravity.CENTER);
            b.setPadding(0, dp(flat ? 4 : 12), 0, dp(flat ? 0 : 4));
            previous = round(b, R.drawable.ui_prev, "Previous song", flat ? 48 : 52, TILE, () -> music("previous", null));
            play = round(b, R.drawable.ui_play, "Play", flat ? 54 : 64, PLAY, this::playPause);
            next = round(b, R.drawable.ui_skip, "Next song", flat ? 48 : 52, TILE, () -> music("next", null));
            page.addView(b);
            volume = slide(R.drawable.ui_volume, "Volume", (v, done) -> {
                wish(speaker.id() + " level", v);
                send("volume", new HouseWords.Plan("level", (double) v, null, List.of(speaker), speaker.name(), List.of(), null), true);
            });
        }
        View rule = new View(getContext());
        rule.setBackgroundColor(0xFF33262F);
        LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(-1, dp(1));
        p.setMargins(0, dp(flat ? 0 : 6), 0, dp(flat ? 8 : 12));
        page.addView(rule, p);
        if (lights.isEmpty()) line(R.drawable.ui_light, "Choose a room for the lights", "Choose a room for the lights", true, this::choose);
        else {
            LinearLayout row = null;
            for (int n = 0; n < lights.size(); n++) {
                Thing t = lights.get(n);
                if (n % 2 == 0) {
                    row = new LinearLayout(getContext());
                    LinearLayout.LayoutParams l = new LinearLayout.LayoutParams(-1, -2);
                    l.bottomMargin = dp(flat ? 5 : 8);
                    page.addView(row, l);
                }
                LinearLayout x = new LinearLayout(getContext());
                x.setGravity(Gravity.CENTER_VERTICAL);
                x.setMinimumHeight(dp(flat ? 52 : 58));
                x.setPadding(dp(11), dp(6), dp(8), dp(6));
                x.addView(icon(R.drawable.ui_light, SOFT), new LinearLayout.LayoutParams(dp(22), dp(22)));
                LinearLayout w = new LinearLayout(getContext());
                w.setOrientation(LinearLayout.VERTICAL);
                w.setPadding(dp(8), 0, 0, 0);
                TextView name = text(RoomPick.label(t.name(), room), 14, INK, true);
                name.setMaxLines(2);
                name.setEllipsize(android.text.TextUtils.TruncateAt.END);
                w.addView(name);
                w.addView(text("", 13, SOFT, false));
                x.addView(w, new LinearLayout.LayoutParams(0, -2, 1));
                LinearLayout.LayoutParams l = new LinearLayout.LayoutParams(0, -1, 1);
                if (n % 2 == 1) l.leftMargin = dp(8);
                row.addView(x, l);
                tiles.put(t.id(), x);
            }
            if (lights.size() % 2 == 1 && lights.size() > 1) row.addView(new View(getContext()), new LinearLayout.LayoutParams(0, 1, 1));
            glow = slide(R.drawable.ui_light, "Brightness", this::glow);
        }
        note = text("", 14, INK, false);
        note.setPadding(0, dp(4), 0, dp(4));
        note.setAccessibilityLiveRegion(ACCESSIBILITY_LIVE_REGION_POLITE);
        page.addView(note);
        draw();
    }

    private Slide slide(int res, String says, Slide.Moved to) {
        LinearLayout x = new LinearLayout(getContext());
        x.setGravity(Gravity.CENTER_VERTICAL);
        x.addView(icon(res, SOFT), new LinearLayout.LayoutParams(dp(22), dp(22)));
        Slide s = new Slide(getContext(), says, to);
        x.addView(s, new LinearLayout.LayoutParams(0, dp(48), 1));
        page.addView(x);
        return s;
    }

    // ------------------------------------------------------------------ choosing the speaker and the room

    private void choose() {
        picks = true;
        build();
        scrollTo(0, 0);
    }

    private void pick() {
        List<Thing> all = House.things(getContext()), speakers = RoomPick.speakers(all);
        if (speaker != null || !lights.isEmpty()) line(R.drawable.ui_back, "Done", "Done", false, () -> {
            picks = false;
            begin();
        });
        head("Speaker");
        if (speakers.isEmpty()) page.addView(text("You haven't given her a speaker yet.", 14.5f, SOFT, false));
        for (Thing t : speakers) option(t.name(), t.room(), speaker != null && t.id().equals(speaker.id()), () -> prefs(getContext()).edit().putString("speaker", t.id()).apply());
        head("Lights in");
        for (String r : RoomPick.rooms(all)) option(r.isEmpty() ? "No room" : r, "", r.equals(room), () -> prefs(getContext()).edit().putString("room", r).apply());
        line(R.drawable.ui_plug, "Something missing? Choose it in Home Assistant settings", "Something missing? Choose it in Home Assistant settings", false, around::settings);
    }

    private void head(String s) {
        TextView t = text(s, 14, SOFT, true);
        t.setPadding(0, dp(10), 0, dp(2));
        t.setAccessibilityHeading(true);
        page.addView(t);
    }

    private void option(String s, String under, boolean on, Runnable keep) {
        LinearLayout x = line(0, under.isEmpty() || s.contains(under) ? s : s + " · " + under, s + (under.isEmpty() ? "" : ", " + under) + (on ? ", chosen" : ""), false, () -> {
            keep.run();
            begin();
        });
        if (on) x.addView(icon(R.drawable.ui_check, INK), new LinearLayout.LayoutParams(dp(20), dp(20)));
    }

    // ------------------------------------------------------------------ how it is now

    /** What you just did, until Home Assistant says the same or takes too long. */
    private record Wish(Object value, long until) {
    }

    private final Map<String, Wish> wishes = new HashMap<>();

    private final Runnable again = this::draw;

    private void wish(String key, Object value) {
        wishes.put(key, new Wish(value, SystemClock.elapsedRealtime() + WISH_MS));
        main.removeCallbacks(again);
        main.postDelayed(again, WISH_MS + 50);
        draw();
    }

    private Object as(String key, Object told) {
        Wish w = wishes.get(key);
        if (w == null) return told;
        if (w.value.equals(told) && !waits(key) || SystemClock.elapsedRealtime() > w.until && !waits(key)) {
            wishes.remove(key);
            return told;
        }
        return w.value;
    }

    private boolean waits(String key) {
        return busy.contains(key.endsWith(" level") && speaker != null && key.startsWith(speaker.id()) ? "volume" : key.endsWith(" level") ? "glow" : key.substring(0, key.indexOf(' ')));
    }

    private String state(Thing t) {
        JSONObject o = known.get(t.id());
        return (String) as(t.id() + " state", o == null ? "unknown" : o.optString("state"));
    }

    private static JSONObject more(Thing t) {
        JSONObject o = known.get(t.id()), a = o == null ? null : o.optJSONObject("attributes");
        return a == null ? new JSONObject() : a;
    }

    /** In percent; null when it doesn't say. */
    private Integer level(Thing t) {
        JSONObject a = more(t);
        String k = t.kind().equals(HouseGate.MEDIA) ? "volume_level" : "brightness";
        double v = a.isNull(k) ? Double.NaN : a.optDouble(k);
        Integer told = Double.isNaN(v) ? null : k.equals("brightness") ? (Integer) Math.max(v > 0 ? 1 : 0, (int) Math.round(v / 2.55)) : (Integer) (int) Math.round(v * 100);
        return (Integer) as(t.id() + " level", told);
    }

    private static boolean gone(String s) {
        return s.equals("unavailable") || s.equals("unknown");
    }

    private static boolean dims(Thing t) {
        JSONArray m = more(t).optJSONArray("supported_color_modes");
        return m == null || !(m.length() == 1 && m.optString(0).equals("onoff"));
    }

    private static String word(JSONObject o, String k) {
        return o.isNull(k) ? "" : o.optString(k).strip();
    }

    private static void on(View v, boolean can) {
        v.setEnabled(can);
        v.setAlpha(can ? 1 : .35f);
    }

    private void draw() {
        if (!open() || picks || note == null) return;
        if (speaker != null) {
            String s = state(speaker);
            JSONObject a = more(speaker);
            int f = a.optInt("supported_features");
            boolean away = gone(s), plays = s.equals("playing") || s.equals("buffering"), off = s.equals("off") || s.equals("standby");
            String what = off || away ? "" : word(a, "media_title"), who = off || away ? "" : word(a, "media_artist");
            title.setText(away ? known.containsKey(speaker.id()) ? "Not answering" : live ? "Not there any more" : "…" : what.isEmpty() ? plays ? "Playing" : "Nothing playing" : what);
            artist.setText(who.isEmpty() && !what.isEmpty() ? word(a, "media_album_name") : who);
            artist.setVisibility(artist.length() == 0 ? GONE : VISIBLE);
            play.setImageResource(plays ? R.drawable.ui_pause : R.drawable.ui_play);
            play.setContentDescription(plays ? "Pause" : "Play");
            on(play, !away && (plays ? (f & (PAUSE | STOP)) != 0 : !off && (f & START) != 0));
            on(previous, !away && !what.isEmpty() && (f & PREVIOUS) != 0);
            on(next, !away && !what.isEmpty() && (f & NEXT) != 0);
            Integer v = away ? null : level(speaker);
            set(volume, v, (f & VOLUME) != 0);
            String own = word(a, "entity_picture_local"), at = own.isEmpty() ? word(a, "entity_picture") : own;
            cover(what.isEmpty() || !at.startsWith("/api/") ? null : at);
        }
        int sum = 0, n = 0;
        for (Thing t : lights) {
            LinearLayout x = tiles.get(t.id());
            String s = state(t);
            boolean on = s.equals("on"), away = gone(s);
            Integer v = on ? level(t) : null;
            if (on && dims(t)) {
                sum += v == null ? 100 : v;
                n++;
            }
            x.setBackground(touch(Skin.box(getContext(), on ? LIT : TILE, 0, 14), 14));
            ((ImageView) x.getChildAt(0)).setColorFilter(on ? INK : SOFT);
            TextView under = (TextView) ((LinearLayout) x.getChildAt(1)).getChildAt(1);
            under.setText(away ? known.containsKey(t.id()) ? "Not answering" : "…" : !on ? "Off" : v == null || !dims(t) ? "On" : v + "%");
            under.setTextColor(on ? INK : SOFT);
            Skin.button(x, t.name() + ", " + under.getText(), () -> toggle(t));
            on(x, !away);
        }
        if (glow != null) set(glow, n == 0 ? null : Math.round(sum / (float) n), true);
        // what it knew last, for as long as it can't ask: still there, but you can see that it is old
        for (int k = 0; k < page.getChildCount(); k++) if (page.getChildAt(k) != note) page.getChildAt(k).setAlpha(live || trouble == null ? 1 : .55f);
        note.setText(trouble == null ? "" : trouble);
        note.setVisibility(trouble == null ? GONE : VISIBLE);
    }

    private static void set(Slide s, Integer v, boolean can) {
        on(s, v != null && can);
        if (!s.dragged()) s.setProgress(v == null ? 0 : v);
    }

    /** The picture's address changes with the song, so the last one is enough to keep. */
    private void cover(String at) {
        if (at == null) {
            shown = null;
            cover = null;
        } else if (!at.equals(shown)) {
            shown = at;
            cover = null;
            House.picture(getContext(), at, dp(62), b -> {
                if (!at.equals(shown)) return;
                cover = b;
                if (art != null) paint();
            });
        }
        paint();
    }

    private void paint() {
        int p = cover == null ? dp(18) : 0;
        art.setPadding(p, p, p, p);
        if (cover == null) {
            art.setImageResource(R.drawable.ui_music);
            art.setColorFilter(SOFT);
        } else {
            art.setScaleType(ImageView.ScaleType.CENTER_CROP);
            art.clearColorFilter();
            art.setImageBitmap(cover);
        }
    }

    // ------------------------------------------------------------------ what you do

    private void playPause() {
        String s = state(speaker);
        boolean plays = s.equals("playing") || s.equals("buffering");
        String act = !plays ? "play" : (more(speaker).optInt("supported_features") & PAUSE) != 0 ? "pause" : "stop";
        wish(speaker.id() + " state", plays ? "paused" : "playing");
        music(act, speaker.id());
    }

    /** `key` null: each tap counts; else only the last one does. */
    private void music(String act, String key) {
        send(key == null ? "skip" : key, new HouseWords.Plan(act, null, null, List.of(speaker), speaker.name(), List.of(), null), key != null);
    }

    private void toggle(Thing t) {
        String to = state(t).equals("on") ? "off" : "on";
        tiles.get(t.id()).performHapticFeedback(HapticFeedbackConstants.CONTEXT_CLICK);
        wish(t.id() + " state", to);
        send(t.id(), new HouseWords.Plan(to, null, null, List.of(t), t.name(), List.of(), null), true);
    }

    private List<Thing> glows = List.of();

    /** All that are on together. It stops at 1%: turning one off is a tap on it. */
    private void glow(int v, boolean done) {
        if (glows.isEmpty()) {
            glows = new ArrayList<>();
            for (Thing t : lights) if (state(t).equals("on") && dims(t)) glows.add(t);
        }
        List<Thing> of = glows;
        if (done) glows = List.of();
        if (of.isEmpty()) return;
        int to = Math.max(1, v);
        for (Thing t : of) wish(t.id() + " level", to);
        send("glow", new HouseWords.Plan("level", (double) to, null, List.copyOf(of), "the lights", List.of(), null), true);
    }

    private final Map<String, Deque<HouseWords.Plan>> waiting = new HashMap<>();
    private final Set<String> busy = new HashSet<>();

    /** One at a time for each thing you touch. `last`: a newer one takes the place of what still waits. */
    private void send(String key, HouseWords.Plan p, boolean last) {
        Deque<HouseWords.Plan> q = waiting.computeIfAbsent(key, k -> new ArrayDeque<>());
        if (last) q.clear();
        if (q.size() < 5) q.add(p);
        if (busy.add(key)) go(key);
    }

    private void go(String key) {
        Deque<HouseWords.Plan> q = waiting.get(key);
        HouseWords.Plan p = q == null ? null : q.poll();
        if (p == null) {
            busy.remove(key);
            draw();
            return;
        }
        House.run(getContext(), p, said -> {
            if (!said.equals(HouseWords.done(p, p.value()))) {
                wishes.clear();
                say(said);
            }
            go(key);
        }, bad -> {
            waiting.remove(key);
            wishes.clear();
            if (bad.why.equals("locked") && open()) begin();
            else say(House.why(bad));
            go(key);
        });
    }

    private final Runnable quiet = () -> {
        trouble = null;
        draw();
    };

    private void say(String s) {
        trouble = s;
        main.removeCallbacks(quiet);
        main.postDelayed(quiet, 8000);
        draw();
    }

    /** For the connected computer: no song, only whether there is one. */
    String told() {
        if (!open()) return "panel closed";
        if (!House.may(getContext())) return "panel locked";
        if (picks) return "panel picks";
        StringBuilder b = new StringBuilder("panel " + (live ? "live" : "waiting"));
        if (speaker != null) b.append(", music ").append(state(speaker)).append(' ').append(level(speaker)).append(cover == null ? "" : " with cover");
        for (Thing t : lights) b.append(", ").append(t.id()).append(' ').append(state(t)).append(' ').append(level(t));
        return b.append(trouble == null ? "" : ", says " + trouble).toString();
    }
}
