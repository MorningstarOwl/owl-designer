package house.owl.nyx.personal;

import android.animation.ValueAnimator;
import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.RectF;
import android.os.SystemClock;
import android.util.Log;
import android.view.View;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.HashMap;
import java.util.Map;
import java.util.Random;

import house.owl.nyx.face.Lips;
import house.owl.nyx.face.Moves;
import house.owl.nyx.voice.Tts;

/**
 * Nyx from the shoulders up, in the look you picked (assets/faces, made by art/). She blinks, moves her mouth while she talks, and thinks
 * with her whole self: a new pose every second and a half, a little sway, and small doodles that float up. When the answer comes she
 * has a short "got it!" first. With her moves (Film) she is animated: she tilts her head to listen, thinks with a hand at her chin,
 * and stirs now and then while she waits; without them, or when you want less movement, these are still pictures.
 */
final class Face extends View {
    enum Mood { LISTEN, THINK, TALK, REST, HAPPY }

    static final String NYX = "nyx", GOTH = "goth";
    /** The pictures' own size. */
    private static final float SIDE = 560;
    private static final long POSE = 1600, EASE = 260, IDEA = 650, GOT = 1700, FADE = 160;
    private static final int[] MOUTH = {1, 2, 3, 0, 4, 2, 1, 0};
    private static final String[] POSES = {"chin", "hum", "ooh", "puff", "dream"};

    private static final Map<String, Bitmap> pics = new HashMap<>();
    private static JSONObject at;
    private static String loaded;

    private final Paint paint = new Paint(Paint.FILTER_BITMAP_FLAG | Paint.ANTI_ALIAS_FLAG), ink = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Random random = new Random();
    private final boolean still;
    private Mood mood = Mood.REST;
    private long since, blinkAt, ideaUntil;
    private String pose = "rest", before;
    private long poseAt;
    private int first;
    private boolean got;
    private final Lips lips = new Lips(random);

    Face(Context c) {
        super(c);
        still = !ValueAnimator.areAnimatorsEnabled() || Comfort.still(c);
        blinkAt = SystemClock.uptimeMillis() + 2500;
        setContentDescription("Nyx");
    }

    static String look(Context c) {
        return c.getSharedPreferences("look", 0).getString("set", NYX);
    }

    static void look(Context c, String set) {
        c.getSharedPreferences("look", 0).edit().putString("set", set).apply();
        forget();
        Widget.draw(c);
        Bar.draw(c);
    }

    void set(Mood m) {
        if (m == mood) return;
        long now = SystemClock.uptimeMillis();
        // only after a real think that came to something; a quick answer needs no fanfare
        ideaUntil = got && mood == Mood.THINK && m == Mood.TALK && now - since > 1200 ? now + IDEA : 0;
        got = false;
        if (film != null) ideaUntil = 0;                             // (she had it before she spoke: see got())
        if (m == Mood.TALK) lips.now(now / 1000.0);
        if (m == Mood.THINK) first = random.nextInt(POSES.length);
        mood = m;
        since = now;
        invalidate();
    }

    /** Her thinking came to an answer, not to an apology. */
    void got() {
        got = true;
        // animated, she shows it at once, while her voice is still working out how to say it
        if (film != null && mood == Mood.THINK && ideaUntil == 0) {
            long now = SystemClock.uptimeMillis();
            if (now - since > 1200) ideaUntil = now + GOT;
            invalidate();
        }
    }

    /** All of her thinking, to look at. */
    void show() {
        if (mood == Mood.THINK) return;
        Mood was = mood;
        set(Mood.THINK);
        postDelayed(() -> {
            got();
            if (film != null) {                                      // nothing is heard, so no talking
                postDelayed(() -> set(was), GOT);
                return;
            }
            set(Mood.TALK);
            postDelayed(() -> set(was == Mood.TALK ? Mood.REST : was), IDEA + 900);
        }, POSE * (POSES.length + 1));
    }

    @Override
    protected void onDraw(Canvas c) {
        long now = SystemClock.uptimeMillis(), in = now - since;
        if (animated(c, now, in)) return;
        boolean idea = now < ideaUntil;
        String want = idea ? "idea" : switch (mood) {
            // chin first, for most thoughts are short
            case THINK -> in < POSE ? "chin" : POSES[(int) (first + in / POSE) % POSES.length];
            case HAPPY -> "happy";
            case LISTEN -> "listen";
            case REST, TALK -> "rest";
        };
        if (!want.equals(pose)) {
            before = pose;
            pose = want;
            poseAt = now;
            swing += random.nextBoolean() ? 2.6f : -2.6f;            // she moved: so does her earring
        }
        float t = still ? 1 : Math.min(1, (now - poseAt) / (float) EASE);
        boolean posing = mood == Mood.THINK || idea;
        float k = getWidth() / SIDE;
        c.save();
        c.scale(k, k);
        try {
            c.save();
            float turn = 0;
            if (posing && !still) {
                // a squash and a stretch into each pose, and a slow sway in it, from the shoulders
                double s = in / 1000.0;
                float hop = (float) (Math.sin(t * Math.PI) * -.025 + (t < 1 ? 0 : Math.sin(s * 3.4) * .006));
                c.scale(1.03f - hop * .5f, 1.03f + hop, SIDE / 2, SIDE);
                turn = (float) (Math.sin(s * 1.7) * (pose.equals("hum") ? 2.2 : 1.2));
                c.rotate(turn, SIDE / 2, SIDE * 1.1f);
            }
            if (before != null && t < .42f) pic(c, before, 0, 0, 255);
            pic(c, pose, 0, 0, before == null ? 255 : Math.round(255 * Math.min(1, t * 2.4f)));       // quicker than the hop, or her hands look like ghosts
            if (mood == Mood.TALK && !idea) {
                int m = MOUTH[(int) (in / 105) % MOUTH.length];
                if (m > 0) part(c, "mouth", "talk" + m, 0, 0);
            }
            if (pose.equals("rest") || pose.equals("listen")) blink(c, now);
            earring(c, turn, now);
            c.restore();
            if (posing) doodles(c, now - poseAt, in);
        } catch (Exception e) {
            Log.w(Journal.TAG, "no picture for " + pose, e);
        }
        c.restore();
        postInvalidateDelayed(posing && !still || t < 1 || swinging() ? 16 : mood == Mood.TALK || now >= blinkAt ? 45 : Math.min(300, Math.max(16, blinkAt - now)));
    }

    // ------------------------------------------------------------------ her moves

    private Film film;
    private String tried, on, off;                                    // the frame that shows, and the one it takes over from (null: her still picture)
    private Bitmap onPic, offPic;
    private long fadeAt;
    /** How much of her still picture shows, 0 to 1. */
    private float veil = 1;

    /** False if there are no moves to show. */
    private boolean animated(Canvas c, long now, long in) {
        if (still || getWidth() == 0) return false;
        String look = look(getContext());
        if (!look.equals(tried)) {
            if (film != null) film.close();
            film = Film.of(getContext(), tried = look, getWidth() < 340, this::postInvalidate);
            on = off = null;
            onPic = offPic = null;
            fadeAt = 0;
        }
        if (film == null) return false;
        double s = now / 1000.0;
        boolean idea = mood == Mood.THINK && ideaUntil > 0;
        String id = film.moves.frame(s, switch (mood) {
            case LISTEN -> Moves.LISTEN;
            case THINK -> !idea ? Moves.THINK : now < ideaUntil ? Moves.IDEA : Moves.REST;
            case TALK -> Moves.TALK;
            case HAPPY -> Moves.HAPPY;
            case REST -> Moves.REST;
        }, look);
        film.soon(s);
        Bitmap b = id == null ? null : film.get(id);
        if (id == null || b != null) {                                // else the last one stays until this one has been read
            if (!Film.part(id).equals(Film.part(on))) {
                off = on;
                offPic = onPic;
                fadeAt = now;
            }
            on = id;
            onPic = b;
        }
        float f = Math.min(1, (now - fadeAt) / (float) FADE);
        c.save();
        c.scale(getWidth() / SIDE, getWidth() / SIDE);
        try {
            // the new one comes over the old one, and only then does what sticks out of the old one go
            if (f < 1) drawn(c, off, offPic, Math.min(1, 2 - 2 * f), now);
            else offPic = null;
            drawn(c, on, onPic, Math.min(1, 2 * f), now);
            if (mood == Mood.TALK && on != null && film.moves.talking() && f >= .5f) {
                String m = lips.at(s, Tts.loudness());
                int[] head = film.moves.head(s);
                if (m != null) {
                    pic(c, m, 0, 0, 0);                              // so that it is loaded
                    JSONArray a = at.getJSONArray("mouth");
                    Bitmap lips = pics.get(m);
                    c.save();
                    c.rotate(film.moves.tilt(s), a.getInt(0) + head[0] + lips.getWidth() / 2f, a.getInt(1) + head[1] + lips.getHeight() / 2f);
                    part(c, "mouth", m, head[0], head[1]);
                    c.restore();
                }
            }
            // the gothic Nyx needs none of these: her look says it
            if (mood == Mood.THINK && !GOTH.equals(look)) {
                pose = idea ? "idea" : "chin";
                if (!idea || now < ideaUntil) doodles(c, idea ? now - (ideaUntil - GOT) : in, in);
            }
        } catch (Exception e) {
            Log.w(Journal.TAG, "no picture for " + on, e);
        }
        c.restore();
        if (on != null || f < 1 || id != null || mood == Mood.THINK) postInvalidateOnAnimation();
        else postInvalidateDelayed(swinging() ? 16 : now >= blinkAt ? 45 : Math.min(200, Math.max(16, blinkAt - now)));
        return true;
    }

    private void drawn(Canvas c, String id, Bitmap b, float much, long now) throws Exception {
        if (id != null) {
            if (b == null) return;
            paint.setAlpha(Math.round(255 * much));
            c.drawBitmap(b, null, new RectF(0, 0, SIDE, SIDE), paint);
            return;
        }
        pose = "rest";
        before = null;
        veil = much;
        try {
            pic(c, "rest", 0, 0, 255);
            blink(c, now);
            earring(c, 0, now);
        } finally {
            veil = 1;
        }
    }

    private void blink(Canvas c, long now) throws Exception {
        if (now < blinkAt) return;
        long b = now - blinkAt;
        if (b > 190) blinkAt = now + 2200 + random.nextInt(3500);
        else part(c, "eyes", b < 50 || b > 140 ? "half" : "closed", 0, 0);
    }

    @Override
    protected void onDetachedFromWindow() {
        super.onDetachedFromWindow();
        if (film != null) film.close();
        film = null;
        tried = null;
        onPic = offPic = null;
    }

    // ------------------------------------------------------------------ her earring

    /** A pendulum from her earlobe, as the bedroom Nyx's (Physics): the angle from straight down, and its speed. */
    private float angle, swing, earX;
    private long swungAt;

    private boolean swinging() {
        return !still && at != null && at.has("ear") && (Math.abs(angle) > .01f || Math.abs(swing) > .05f);
    }

    private void earring(Canvas c, float turn, long now) throws Exception {
        if (!look(getContext()).equals(loaded) || !at.has("ear")) return;
        JSONArray ear = at.getJSONArray("ear"), hook = at.getJSONArray("hook");
        float x = (float) ear.getDouble(0), y = (float) ear.getDouble(1);
        if (still) angle = swing = 0;
        else {
            // how far her sway has carried the earlobe since the last picture
            float lobe = (float) (Math.toRadians(-turn) * (y - SIDE * 1.1f)), dt = Math.min(.05f, (now - swungAt) / 1000f);
            swing -= (lobe - earX) * .35f;
            earX = lobe;
            swungAt = now;
            for (int i = 0; i < 4; i++) {
                swing += (-PULL * PULL * (float) Math.sin(angle) - 2 * .14f * PULL * swing) * dt / 4;
                angle = Math.max(-.45f, Math.min(.45f, angle + swing * dt / 4));
            }
        }
        float left = x - (float) hook.getDouble(0), top = y - (float) hook.getDouble(1);
        if (at.has("chain")) chain(c, left, top, angle * .55f - (float) Math.toRadians(turn));
        else {
            c.save();
            c.rotate((float) Math.toDegrees(angle) - turn, x, y);     // it hangs down however she tilts
            pic(c, "earring", left, top, 255);
            c.restore();
        }
        // her hand is in front of it in one pose, and comes and goes with that picture
        String hand = at.getString("hand");
        float in = still || before == null ? 1 : Math.min(1, (now - poseAt) / (float) EASE * 2.4f), f = pose.equals(hand) ? in : hand.equals(before) ? 1 - in : 0;
        if (f > 0) pic(c, "hand", at.getJSONArray("front").getInt(0), at.getJSONArray("front").getInt(1), Math.round(255 * f));
    }

    private static final int GRID = 12;
    private final float[] mesh = new float[(GRID + 1) * (GRID + 1) * 2];

    /** A chain hung at both ends, from stud to cuff: the ends stay, and the lower a link hangs under them the further it sways. */
    private void chain(Canvas c, float left, float top, float a) throws Exception {
        pic(c, "earring", 0, 0, 0);                               // so that it's loaded
        Bitmap b = pics.get("earring");
        JSONArray e = at.getJSONArray("chain");
        float x0 = (float) e.getDouble(0), y0 = (float) e.getDouble(1), x1 = (float) e.getDouble(2), y1 = (float) e.getDouble(3);
        for (int i = 0, n = 0; i <= GRID; i++) {
            for (int j = 0; j <= GRID; j++) {
                float x = left + b.getWidth() * j / (float) GRID, y = top + b.getHeight() * i / (float) GRID;
                float along = Math.max(0, Math.min(1, (x - x0) / (x1 - x0))), under = Math.max(0, y - (y0 + (y1 - y0) * along));
                mesh[n++] = x - (float) Math.sin(a) * under;
                mesh[n++] = y - (1 - (float) Math.cos(a)) * under;
            }
        }
        paint.setAlpha(Math.round(255 * veil));
        c.drawBitmapMesh(b, GRID, GRID, mesh, 0, null, 0, paint);
    }

    private static final float PULL = (float) (2 * Math.PI * 1.9);

    // ------------------------------------------------------------------ what floats up while she thinks

    private void doodles(Canvas c, long ms, long in) {
        boolean goth = GOTH.equals(loaded);
        int main = goth ? 0xFFD98BFF : 0xFFFF9FCB, other = goth ? 0xFFE0567E : 0xFF9FD8FF;
        switch (pose) {
            case "chin", "ooh" -> {
                // three dots that take turns to hop
                for (int i = 0; i < 3; i++) {
                    float hop = still ? 0 : (float) Math.max(0, Math.sin(in / 170.0 - i * .9)) * 16;
                    ink.setStyle(Paint.Style.FILL);
                    ink.setColor(i == 1 ? other : main);
                    ink.setAlpha(235);
                    c.drawCircle(52 + 34 * i, 84 - hop, 11 + hop * .12f, ink);
                }
            }
            case "puff" -> {
                for (int i = 0; i < 2; i++) {
                    float f = part(ms, 900, i / 2f);
                    ink.setStyle(Paint.Style.FILL);
                    ink.setColor(0xFFFFFFFF);
                    ink.setAlpha(Math.round(210 * fade(f)));
                    float x = 84 - 36 * f + i * 14, y = 112 - 34 * f - i * 18, r = 9 + 12 * f;
                    c.drawCircle(x, y, r, ink);
                    c.drawCircle(x + r, y + r * .4f, r * .8f, ink);
                    c.drawCircle(x - r, y + r * .4f, r * .7f, ink);
                }
            }
            default -> {
                for (int i = 0; i < 3; i++) {
                    float f = part(ms, 1500, i / 3f), x = 86 + (i - 1) * 36 + (float) Math.sin(f * 6 + i * 2) * 9, y = 160 - 112 * f, size = 13 + 5 * (i % 2) + 4 * f;
                    ink.setColor(i % 2 == 0 ? main : other);
                    ink.setAlpha(Math.round(255 * fade(f)));
                    if (pose.equals("hum")) note(c, x, y, size);
                    else if (pose.equals("dream")) heart(c, x, y, size);
                    else sparkle(c, x, y, size * 1.2f);
                }
            }
        }
    }

    /** How far along, 0 to 1, each of several that follow one another. */
    private float part(long ms, int length, float later) {
        return still ? .5f : (ms / (float) length + later) % 1;
    }

    private static float fade(float f) {
        return Math.min(1, Math.min(f * 5, (1 - f) * 3));
    }

    private final Path path = new Path();

    private void heart(Canvas c, float x, float y, float r) {
        ink.setStyle(Paint.Style.FILL);
        path.rewind();
        path.moveTo(x, y + r);
        path.cubicTo(x - r * 1.7f, y - r * .1f, x - r * .9f, y - r * 1.3f, x, y - r * .4f);
        path.cubicTo(x + r * .9f, y - r * 1.3f, x + r * 1.7f, y - r * .1f, x, y + r);
        c.drawPath(path, ink);
    }

    private void sparkle(Canvas c, float x, float y, float r) {
        ink.setStyle(Paint.Style.FILL);
        path.rewind();
        path.moveTo(x, y - r);
        path.quadTo(x, y, x + r, y);
        path.quadTo(x, y, x, y + r);
        path.quadTo(x, y, x - r, y);
        path.quadTo(x, y, x, y - r);
        c.drawPath(path, ink);
    }

    private void note(Canvas c, float x, float y, float r) {
        ink.setStyle(Paint.Style.FILL);
        c.drawOval(x - r * .7f, y + r * .3f, x + r * .3f, y + r, ink);
        ink.setStyle(Paint.Style.STROKE);
        ink.setStrokeWidth(r * .24f);
        ink.setStrokeCap(Paint.Cap.ROUND);
        c.drawLine(x + r * .2f, y + r * .6f, x + r * .2f, y - r, ink);
        c.drawLine(x + r * .2f, y - r, x + r * .8f, y - r * .4f, ink);
    }

    // ------------------------------------------------------------------ the pictures

    private void part(Canvas c, String where, String name, int dx, int dy) throws Exception {
        pic(c, "rest", 0, 0, 0);                                  // so that at.json is this look's
        JSONArray a = at.getJSONArray(where);
        pic(c, name, a.getInt(0) + dx, a.getInt(1) + dy, 255);
    }

    private void pic(Canvas c, String name, float x, float y, int alpha) throws Exception {
        String set = look(getContext());
        if (!set.equals(loaded)) {
            pics.clear();
            try (InputStream in = getContext().getAssets().open("faces/" + set + "/at.json")) {
                at = new JSONObject(new String(in.readAllBytes(), StandardCharsets.UTF_8));
            }
            loaded = set;
        }
        Bitmap b = pics.get(name);
        if (b == null) {
            try (InputStream in = getContext().getAssets().open("faces/" + set + "/" + name + ".webp")) {
                b = BitmapFactory.decodeStream(in);
            }
            if (b == null) throw new IOException("can't read " + name);
            pics.put(name, b);
        }
        if (alpha == 0) return;
        paint.setAlpha(Math.round(alpha * veil));
        c.drawBitmap(b, null, new RectF(x, y, x + b.getWidth(), y + b.getHeight()), paint);
    }

    /** One picture for a card or the widget. */
    static Bitmap portrait(Context c, String set) {
        try (InputStream in = c.getAssets().open("faces/" + set + "/portrait.webp")) {
            return BitmapFactory.decodeStream(in);
        } catch (IOException e) {
            return null;
        }
    }

    /** Her pictures' memory back when she has been put away. */
    static void forget() {
        pics.clear();
        loaded = null;
    }
}
