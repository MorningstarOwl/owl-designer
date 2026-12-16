package house.owl.nyx.brain;

import android.app.AlarmManager;
import android.app.PendingIntent;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.media.AudioAttributes;
import android.media.AudioManager;
import android.media.MediaPlayer;
import android.os.VibrationEffect;
import android.os.Vibrator;
import android.util.Log;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.File;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.time.LocalDateTime;
import java.time.LocalTime;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.TimeUnit;

/**
 * Her timers and alarms (Phase 4 B2). They work offline: Android's AlarmManager wakes the app at the time
 * (USE_EXACT_ALARM), and the list is kept in files/timers.json so a restart re-arms them. When one goes off she
 * says so in her voice (and buzzes), again every RING_EVERY_S until it's stopped ("stop", any new turn, a tap, the
 * alarm button's Stop) or RING_TIMES have passed. With files/alarm.mp3 (pushed with `tools/nyx push`; not in git) an
 * alarm, and since 0.8.28 a timer too, says its line once ("Time's up!" for a timer) and then plays that file on a loop
 * at the alarm volume until it's stopped (a timer for TIMER_MUSIC_S at most); without the file it's voice and buzz.
 * Since 0.8.41 a timer can be paused (it keeps what was left, and isn't armed), resumed, and given more time
 * (pause/resume/addTime: her words, the Timers tab's buttons).
 */
public final class Timers {
    static final String TAG = "NyxTimers";
    static final int TIMER_RING_EVERY_S = 12, TIMER_RING_TIMES = 5, ALARM_RING_EVERY_S = 30, ALARM_RING_TIMES = 20;
    static final String ALARM_SOUND = "alarm.mp3";
    static final float ALARM_VOLUME = 0.8f;          // of the alarm stream's range, set when it rings
    static final int TIMER_MUSIC_S = 300;            // a timer's alarm music stops by itself after this
    static final int SOUND_BACKSTOP_S = 20;          // the music starts by then even if her line never finished
    /** One that should have gone off while she was down rings late if it's no later than this. */
    static final long LATE_OK_MS = 10 * 60_000;

    public static final class Item {
        public int id;
        public String kind;          // "timer" or "alarm"
        public String label = "";
        public long at;              // epoch ms
        public int seconds;          // a timer's length, as it was set
        public boolean paused;       // a paused timer: `left` holds what's left, `at` means nothing
        public long left;            // ms left on a paused timer

        /** Ms left as of now (a paused one stands still). */
        public long leftMs(long now) {
            return paused ? left : Math.max(0, at - now);
        }

        JSONObject json() throws Exception {
            return new JSONObject().put("id", id).put("kind", kind).put("label", label).put("at", at).put("seconds", seconds)
                    .put("paused", paused).put("left", left);
        }

        static Item of(JSONObject j) {
            Item i = new Item();
            i.id = j.optInt("id");
            i.kind = j.optString("kind", "timer");
            i.label = j.optString("label", "");
            i.at = j.optLong("at");
            i.seconds = j.optInt("seconds");
            i.paused = j.optBoolean("paused");
            i.left = j.optLong("left");
            return i;
        }
    }

    private static volatile Timers instance;
    private final Context ctx;
    private final List<Item> items = new ArrayList<>();
    private final ScheduledExecutorService ringer = Executors.newSingleThreadScheduledExecutor();
    private ScheduledFuture<?> ringing;
    private MediaPlayer sound;
    private Item rang;                               // what's ringing now (null: nothing)
    /** Told when the list or the ringing changes (the face's alarm button). */
    public interface Watcher {
        void changed();
    }

    private volatile Watcher watcher;

    public void setWatcher(Watcher w) {
        watcher = w;
    }

    private void changed() {
        Watcher w = watcher;
        if (w != null) w.changed();
    }
    private int nextId = 1;
    /** Announces a line in her voice (the conductor sets it). */
    public interface Voice {
        void announce(String text);

        /** Says it, then runs `after` once the line has played (or was skipped). */
        default void announceThen(String text, Runnable after) {
            announce(text);
            after.run();
        }
    }

    private volatile Voice voice;

    private Timers(Context c) {
        ctx = c.getApplicationContext();
        load();
    }

    public static synchronized Timers get(Context c) {
        if (instance == null) instance = new Timers(c);
        return instance;
    }

    public void setVoice(Voice v) {
        voice = v;
    }

    // ------------------------------------------------------------------ the list

    public synchronized Item add(String kind, long at, int seconds, String label) {
        Item i = new Item();
        i.id = nextId++;
        i.kind = kind;
        i.at = at;
        i.seconds = seconds;
        i.label = label == null ? "" : label;
        items.add(i);
        arm(i);
        save();
        Log.i(TAG, kind + " " + i.id + " at " + at + " (" + i.label + ")");
        changed();
        return i;
    }

    public synchronized List<Item> list(String kind) {
        List<Item> out = new ArrayList<>();
        long now = System.currentTimeMillis();
        for (Item i : items) if (i.kind.equals(kind) && (i.paused || i.at > now - 1000)) out.add(i);
        out.sort((a, b) -> Long.compare(a.leftMs(now), b.leftMs(now)));
        return out;
    }

    private Item find(int id) {
        for (Item i : items) if (i.id == id) return i;
        return null;
    }

    /** Pauses a running timer. False if there's no such timer or it's already paused. */
    public synchronized boolean pause(int id) {
        Item i = find(id);
        if (i == null || !i.kind.equals("timer") || i.paused) return false;
        i.left = Math.max(1000, i.at - System.currentTimeMillis());
        i.paused = true;
        disarm(i);
        save();
        Log.i(TAG, "timer " + id + " paused, " + i.left + " ms left");
        changed();
        return true;
    }

    /** Starts a paused timer again. */
    public synchronized boolean resume(int id) {
        Item i = find(id);
        if (i == null || !i.paused) return false;
        i.at = System.currentTimeMillis() + i.left;
        i.paused = false;
        i.left = 0;
        arm(i);
        save();
        Log.i(TAG, "timer " + id + " resumed");
        changed();
        return true;
    }

    /** More time (or less, when secs < 0; never below 5 s) on a timer, running or paused. */
    public synchronized boolean addTime(int id, int secs) {
        Item i = find(id);
        if (i == null || !i.kind.equals("timer")) return false;
        long now = System.currentTimeMillis();
        long left = Math.max(5000, i.leftMs(now) + secs * 1000L);
        if (i.paused) {
            i.left = left;
        } else {
            i.at = now + left;
            arm(i);                                     // the same PendingIntent: it replaces the old time
        }
        save();
        Log.i(TAG, "timer " + id + (secs >= 0 ? " +" : " ") + secs + " s");
        changed();
        return true;
    }

    public synchronized boolean remove(int id) {
        for (Item i : items) {
            if (i.id == id) {
                items.remove(i);
                disarm(i);
                save();
                changed();
                return true;
            }
        }
        return false;
    }

    // ------------------------------------------------------------------ Android's alarms

    private PendingIntent intent(Item i) {
        Intent in = new Intent(ctx, Receiver.class).putExtra("id", i.id);
        return PendingIntent.getBroadcast(ctx, i.id, in, PendingIntent.FLAG_IMMUTABLE | PendingIntent.FLAG_UPDATE_CURRENT);
    }

    private void arm(Item i) {
        AlarmManager am = ctx.getSystemService(AlarmManager.class);
        try {
            am.setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, i.at, intent(i));
        } catch (SecurityException e) {
            Log.w(TAG, "no exact alarms; inexact instead", e);
            am.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, i.at, intent(i));
        }
        // and a backstop in the process, in case the broadcast comes late
        ringer.schedule(() -> fired(i.id), Math.max(0, i.at - System.currentTimeMillis()) + 1500, TimeUnit.MILLISECONDS);
    }

    private void disarm(Item i) {
        ctx.getSystemService(AlarmManager.class).cancel(intent(i));
    }

    /** At boot / service start: re-arm what's still ahead, ring what was missed by a little, drop the rest. */
    public synchronized void rearm() {
        long now = System.currentTimeMillis();
        List<Item> late = new ArrayList<>();
        for (Item i : new ArrayList<>(items)) {
            if (i.paused) continue;                      // stands still until resumed
            if (i.at > now) arm(i);
            else if (now - i.at < LATE_OK_MS) late.add(i);
            else items.remove(i);
        }
        save();
        for (Item i : late) ringer.schedule(() -> fired(i.id), 5, TimeUnit.SECONDS);
    }

    /** It's time (from the broadcast or the backstop, whichever comes first). */
    void fired(int id) {
        Item it = null;
        synchronized (this) {
            for (Item i : items) if (i.id == id) it = i;
            if (it == null) return;              // already rung, or cancelled
            // paused, or given more time since this was armed (the in-process backstop can't be taken back)
            if (it.paused || it.at > System.currentTimeMillis() + 500) return;
            items.remove(it);
            save();
        }
        Log.i(TAG, it.kind + " " + id + " went off");
        ring(it);
    }

    // ------------------------------------------------------------------ ringing

    private synchronized void ring(Item it) {
        hush();
        rang = it;
        Lines lines = Lines.get(ctx);
        String text;
        if (it.kind.equals("alarm")) {
            text = lines.pick("alarm_ring", "time", Say.clock(LocalTime.now()));
        } else {
            text = it.label.isEmpty() ? lines.pick("timer_done") : lines.pick("timer_done_label", "label", it.label);
        }
        int every = it.kind.equals("alarm") ? ALARM_RING_EVERY_S : TIMER_RING_EVERY_S;
        final boolean music = new File(ctx.getFilesDir(), ALARM_SOUND).isFile();
        int times = it.kind.equals("alarm") ? ALARM_RING_TIMES : music ? TIMER_MUSIC_S / every : TIMER_RING_TIMES;
        int[] n = {0};
        final String said = text;
        ringing = ringer.scheduleWithFixedDelay(() -> {
            if (n[0]++ >= times) {
                hush();
                return;
            }
            buzz();
            Voice v = voice;
            if (music && n[0] == 1) {                       // with the sound: her line once, then the music
                if (v != null) v.announceThen(said, this::startSound);
                else startSound();
            } else if (!music && v != null) {
                v.announce(said);
            }
        }, 0, every, TimeUnit.SECONDS);
        if (music) ringer.schedule(this::startSound, SOUND_BACKSTOP_S, TimeUnit.SECONDS);
        changed();
    }

    private synchronized void startSound() {
        if (ringing == null || sound != null) return;
        try {
            AudioManager am = ctx.getSystemService(AudioManager.class);
            int max = am.getStreamMaxVolume(AudioManager.STREAM_ALARM);
            am.setStreamVolume(AudioManager.STREAM_ALARM, Math.max(1, Math.round(max * ALARM_VOLUME)), 0);
            MediaPlayer p = new MediaPlayer();
            p.setAudioAttributes(new AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_ALARM)
                    .setContentType(AudioAttributes.CONTENT_TYPE_MUSIC).build());
            p.setDataSource(new File(ctx.getFilesDir(), ALARM_SOUND).getPath());
            p.setLooping(true);
            p.prepare();
            p.start();
            sound = p;
            Log.i(TAG, "alarm sound on");
        } catch (Exception e) {
            Log.w(TAG, "no alarm sound", e);
        }
    }

    /** Stops a ringing timer or alarm. True if one was ringing. */
    public synchronized boolean hush() {
        if (sound != null) {
            try {
                sound.stop();
            } catch (RuntimeException ignored) {
            }
            sound.release();
            sound = null;
        }
        if (ringing == null) return false;
        ringing.cancel(false);
        ringing = null;
        rang = null;
        Log.i(TAG, "hushed");
        changed();
        return true;
    }

    public synchronized boolean isRinging() {
        return ringing != null;
    }

    /** What's ringing now, or null. */
    public synchronized Item ringingItem() {
        return ringing == null ? null : rang;
    }

    private void buzz() {
        try {
            Vibrator v = ctx.getSystemService(Vibrator.class);
            if (v != null) v.vibrate(VibrationEffect.createWaveform(new long[]{0, 300, 150, 300, 150, 300}, -1));
        } catch (RuntimeException ignored) {
        }
    }

    // ------------------------------------------------------------------ the file

    private File file() {
        return new File(ctx.getFilesDir(), "timers.json");
    }

    private void load() {
        try {
            File f = file();
            if (!f.isFile()) return;
            JSONObject j = new JSONObject(new String(Files.readAllBytes(f.toPath()), StandardCharsets.UTF_8));
            nextId = j.optInt("next", 1);
            JSONArray a = j.optJSONArray("items");
            if (a != null) for (int i = 0; i < a.length(); i++) items.add(Item.of(a.getJSONObject(i)));
        } catch (Exception e) {
            Log.w(TAG, "couldn't read timers.json", e);
        }
    }

    private void save() {
        try {
            JSONArray a = new JSONArray();
            for (Item i : items) a.put(i.json());
            Files.write(file().toPath(), new JSONObject().put("next", nextId).put("items", a).toString()
                    .getBytes(StandardCharsets.UTF_8));
        } catch (Exception e) {
            Log.w(TAG, "couldn't save timers.json", e);
        }
    }

    public synchronized String json() {
        try {
            JSONArray a = new JSONArray();
            for (Item i : items) a.put(i.json());
            return new JSONObject().put("items", a).put("ringing", ringing != null).toString();
        } catch (Exception e) {
            return "{}";
        }
    }

    /** When the next `HH:MM` comes round (today if still ahead, else tomorrow), as epoch ms. */
    public static long nextAt(String hhmm) {
        LocalTime t = LocalTime.parse(hhmm, DateTimeFormatter.ofPattern("HH:mm"));
        LocalDateTime now = LocalDateTime.now();
        LocalDateTime at = now.toLocalDate().atTime(t);
        if (!at.isAfter(now)) at = at.plusDays(1);
        return at.atZone(ZoneId.systemDefault()).toInstant().toEpochMilli();
    }

    /** AlarmManager's broadcast. */
    public static final class Receiver extends BroadcastReceiver {
        @Override
        public void onReceive(Context c, Intent intent) {
            int id = intent.getIntExtra("id", -1);
            Timers.get(c).fired(id);
        }
    }

    static String fmt(Locale l, String f, Object... a) {
        return String.format(l, f, a);
    }
}
