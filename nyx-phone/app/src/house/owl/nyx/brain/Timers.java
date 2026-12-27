package house.owl.nyx.brain;

import android.app.AlarmManager;
import android.app.PendingIntent;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.media.AudioAttributes;
import android.media.AudioManager;
import android.media.MediaPlayer;
import android.os.PowerManager;
import android.os.VibrationEffect;
import android.os.Vibrator;
import android.util.Log;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.File;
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
 *
 * <p>Since 0.8.52 an alarm can repeat (days), be switched off and kept, and snooze. When one goes off the set alarm moves
 * on to its next day (one that rings once is done with) and a second item, `snooze`, does the ringing: it stays in the
 * file until the alarm is really stopped, so a restart in the middle rings again. The wake word, a stray touch and
 * RING_TIMES with no answer only snooze it (quiet, snooze); Stop, "stop" and "I'm up" end it (hush, endSnooze).
 *
 * <p>Since 0.8.57 an alarm is set as Android's own alarm-clock kind (never put off, and shown as the phone's next alarm),
 * the list is saved so a crash can't tear it (SafeFile), an alarm always has a sound (Chime when alarm.mp3 is missing or
 * won't play), and a spare bell in another process rings it if she can't (Bell).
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
        public int minute = -1;      // an alarm's time of day, minutes after midnight
        public int days;             // the days it repeats on (AlarmTimes; 0: once)
        public boolean off;          // a set alarm that's switched off
        public boolean snooze;       // not a set alarm: one that went off, and rings (again) at `at`
        public int of;               // ... the set alarm it came from
        public int unanswered;       // ... times in a row it rang out with nobody there
        public boolean sounding;     // ... it's ringing now: after a restart it goes on at once
        public final List<String> skip = new ArrayList<>();   // dates (2026-12-24) a repeating alarm stays quiet on

        /** Ms left as of now (a paused one stands still). */
        public long leftMs(long now) {
            return paused ? left : Math.max(0, at - now);
        }

        JSONObject json() throws Exception {
            return new JSONObject().put("id", id).put("kind", kind).put("label", label).put("at", at).put("seconds", seconds)
                    .put("paused", paused).put("left", left).put("minute", minute).put("days", days).put("off", off)
                    .put("snooze", snooze).put("of", of).put("unanswered", unanswered).put("sounding", sounding)
                    .put("skip", new JSONArray(skip));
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
            i.minute = j.optInt("minute", -1);
            i.days = j.optInt("days");
            i.off = j.optBoolean("off");
            i.snooze = j.optBoolean("snooze");
            i.of = j.optInt("of");
            i.unanswered = j.optInt("unanswered");
            i.sounding = j.optBoolean("sounding");
            JSONArray sk = j.optJSONArray("skip");
            if (sk != null) for (int k = 0; k < sk.length(); k++) i.skip.add(sk.optString(k));
            if (i.kind.equals("alarm") && i.minute < 0) i.minute = AlarmTimes.minute(i.at, ZoneId.systemDefault());  // before 0.8.52
            return i;
        }
    }

    private static volatile Timers instance;
    private final Context ctx;
    private final List<Item> items = new ArrayList<>();
    private final ScheduledExecutorService ringer = Executors.newSingleThreadScheduledExecutor();
    private ScheduledFuture<?> ringing;
    private MediaPlayer sound;
    private Chime chime;                             // the built-in sound, when alarm.mp3 can't play
    private ScheduledFuture<?> pulse;                // tells the spare bell she's ringing
    private PowerManager.WakeLock awake;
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
        if (kind.equals("alarm")) i.minute = AlarmTimes.minute(at, ZoneId.systemDefault());
        items.add(i);
        arm(i);
        save();
        Log.i(TAG, kind + " " + i.id + " at " + at + " (" + i.label + ")");
        changed();
        return i;
    }

    /** What's going to ring, soonest first: timers, or alarms that are on (one that's snoozing too). */
    public synchronized List<Item> list(String kind) {
        List<Item> out = new ArrayList<>();
        long now = System.currentTimeMillis();
        for (Item i : items) if (i.kind.equals(kind) && !i.off && !i.sounding && (i.paused || i.at > now - 1000)) out.add(i);
        out.sort((a, b) -> Long.compare(a.leftMs(now), b.leftMs(now)));
        return out;
    }

    /** The set alarms, on or off, by time of day. */
    public synchronized List<Item> alarms() {
        List<Item> out = new ArrayList<>();
        for (Item i : items) if (i.kind.equals("alarm") && !i.snooze) out.add(i);
        out.sort((a, b) -> a.minute != b.minute ? a.minute - b.minute : a.id - b.id);
        return out;
    }

    /** The alarm that's snoozing (the soonest), or null. */
    public synchronized Item snoozing() {
        for (Item i : list("alarm")) if (i.snooze) return i;
        return null;
    }

    /** A new alarm (id 0), or a set one changed; it's switched on. */
    public synchronized Item setAlarm(int id, int minute, int days) {
        long at = AlarmTimes.next(minute, days, System.currentTimeMillis(), ZoneId.systemDefault());
        Item i = find(id);
        if (i == null || !i.kind.equals("alarm") || i.snooze) {
            i = new Item();
            i.id = nextId++;
            i.kind = "alarm";
            items.add(i);
        }
        i.minute = minute;
        i.days = days;
        i.skip.clear();
        i.off = false;
        i.at = at;
        dropSnoozes(i.id);
        arm(i);
        save();
        Log.i(TAG, "alarm " + i.id + " " + AlarmTimes.name(days) + ", next at " + at);
        changed();
        return i;
    }

    /** A repeating alarm's next time, past the days it's to skip (dates gone by are forgotten). */
    private static long upNext(Item i, long now) {
        String today = Hands.local(now).toLocalDate().toString();
        i.skip.removeIf(d -> d.compareTo(today) < 0);
        return AlarmTimes.next(i.minute, i.days, now, ZoneId.systemDefault(), i.skip);
    }

    /** "Cancel tomorrow's alarm": a repeating one stays quiet on that date (2026-12-24) and carries on after it. */
    public synchronized boolean skip(int id, String date) {
        Item i = find(id);
        if (i == null || !i.kind.equals("alarm") || i.snooze || i.days == 0) return false;
        if (!i.skip.contains(date)) i.skip.add(date);
        i.at = upNext(i, System.currentTimeMillis());
        if (!i.off) arm(i);
        save();
        Log.i(TAG, "alarm " + id + " skips " + date + ", next at " + i.at);
        changed();
        return true;
    }

    /** "Snooze for twenty minutes": the alarm that's snoozing rings again that long from now. */
    public synchronized void snoozeFor(int seconds) {
        Item i = snoozing();
        if (i == null) return;
        i.at = System.currentTimeMillis() + seconds * 1000L;
        arm(i);
        save();
        Log.i(TAG, "alarm " + i.id + " snoozed for " + seconds + " s, until " + i.at);
        changed();
    }

    /** Switches a set alarm on or off; off, it's kept but doesn't ring. */
    public synchronized boolean setOn(int id, boolean on) {
        Item i = find(id);
        if (i == null || !i.kind.equals("alarm") || i.snooze) return false;
        if (on) {
            setAlarm(id, i.minute, i.days);
            return true;
        }
        i.off = true;
        disarm(i);
        dropSnoozes(id);
        save();
        Log.i(TAG, "alarm " + id + " off");
        changed();
        return true;
    }

    /** "Cancel my alarm": one that repeats is switched off and kept, one that rings once goes. */
    public synchronized void cancel(Item i) {
        if (!i.snooze && i.days != 0) setOn(i.id, false);
        else remove(i.id);
    }

    private void dropSnoozes(int of) {
        for (Item i : new ArrayList<>(items)) {
            if (i.snooze && i.of == of && i != rang) {
                items.remove(i);
                disarm(i);
            }
        }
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
                if (i.kind.equals("alarm") && !i.snooze) dropSnoozes(id);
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
        boolean alarm = i.kind.equals("alarm");
        try {
            if (alarm && !i.sounding) am.setAlarmClock(new AlarmManager.AlarmClockInfo(i.at, showing()), intent(i));
            else am.setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, i.at, intent(i));
        } catch (SecurityException e) {
            Log.w(TAG, "no exact alarms; inexact instead", e);
            am.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, i.at, intent(i));
        }
        if (alarm && !i.sounding) Bell.arm(ctx, i.id, i.at + Bell.GRACE_MS);
        // and a backstop in the process, in case the broadcast comes late
        ringer.schedule(() -> fired(i.id), Math.max(0, i.at - System.currentTimeMillis()) + 1500, TimeUnit.MILLISECONDS);
    }

    private void disarm(Item i) {
        ctx.getSystemService(AlarmManager.class).cancel(intent(i));
        Bell.disarm(ctx, i.id);
    }

    /** What a tap on the phone's own "next alarm" opens. */
    private PendingIntent showing() {
        return PendingIntent.getActivity(ctx, 0, new Intent(ctx, house.owl.nyx.HomeActivity.class),
                PendingIntent.FLAG_IMMUTABLE);
    }

    // ------------------------------------------------------------------ the spare bell, and another app taking over

    /** What was tapped while the bell rang for her: stopped alarms are done with, snoozed ones ring again at their time. */
    public synchronized void bellAnswered() {
        JSONObject all = Bell.readAnswers(ctx);
        if (all.length() == 0) return;
        for (Item i : new ArrayList<>(items)) {
            if (!i.kind.equals("alarm")) continue;
            JSONObject a = all.optJSONObject(String.valueOf(i.id));
            // she'd just begun to ring it herself, under a number of its own
            if (a == null && i.snooze && i.sounding) a = all.optJSONObject(String.valueOf(i.of));
            if (a == null) continue;
            long now = System.currentTimeMillis(), until = a.optLong("until");
            Log.i(TAG, "alarm " + i.id + (until > 0 ? " was snoozed" : " was stopped") + " at the spare bell");
            if (rang == i) silence();
            Item r = i;
            if (!i.snooze) {                             // the set alarm itself: on to its next day, or done with
                if (until > 0 && !soundingFor(i.id)) {
                    r = ringing(i);
                    items.add(r);
                }
                if (i.days == 0) {
                    items.remove(i);
                    disarm(i);
                } else {
                    i.at = upNext(i, now);
                    arm(i);
                }
            } else if (until == 0) {
                items.remove(i);
                disarm(i);
            }
            if (until > 0 && r.snooze) {
                r.sounding = false;
                r.unanswered = a.optInt("n");
                r.at = Math.max(until, now);             // rearm() or its own alarm rings it
                arm(r);
            }
        }
        save();
        Bell.forgetAnswers(ctx);
        changed();
    }

    private boolean soundingFor(int of) {
        for (Item i : items) if (i.snooze && i.sounding && i.of == of) return true;
        return false;
    }

    /** The item that does the ringing for a set alarm that went off. */
    private Item ringing(Item of) {
        Item r = new Item();
        r.id = nextId++;
        r.kind = "alarm";
        r.label = of.label;
        r.minute = of.minute;
        r.days = of.days;
        r.snooze = true;
        r.of = of.id;
        return r;
    }

    private static File downFile(Context c) {
        return new File(c.getFilesDir(), "standing-down");
    }

    /** Another app looks after the phone now (Owner.handOver): nothing of hers may ring until she has it back. */
    public static boolean standingDown(Context c) {
        return downFile(c).exists();
    }

    /** Takes every alarm back from Android; the list stays in the file. */
    public synchronized void standDown() {
        hush();
        try {
            Files.write(downFile(ctx).toPath(), new byte[0]);
        } catch (java.io.IOException e) {
            Log.w(TAG, "couldn't note the standing down", e);
        }
        for (Item i : items) disarm(i);
    }

    /** Hers again: her own list, or the one the other app hands back. */
    public synchronized void takeUp(String list) {
        downFile(ctx).delete();
        if (list != null) {
            try {
                JSONObject j = new JSONObject(list);
                for (Item i : items) disarm(i);
                items.clear();
                read(j);
                save();
            } catch (Exception e) {
                Log.w(TAG, "the list that came back can't be read; keeping hers", e);
            }
        }
        rearm();
        changed();
    }
    /** At boot / service start: re-arm what's still ahead, ring what was missed by a little, drop the rest. */
    public synchronized void rearm() {
        if (standingDown(ctx)) return;
        bellAnswered();
        long now = System.currentTimeMillis();
        List<Item> late = new ArrayList<>();
        for (Item i : new ArrayList<>(items)) {
            if (i.paused || i.off || i == rang) continue;   // stands still until resumed; switched off; ringing already
            boolean repeats = i.kind.equals("alarm") && !i.snooze && i.days != 0;
            if (i.sounding) {                            // she went down while it rang: go on, unless that's long ago
                if (now - i.at < LATE_OK_MS) {
                    i.at = now;
                    i.sounding = false;
                    late.add(i);
                } else {
                    items.remove(i);
                    disarm(i);
                }
            } else if (i.at > now) {
                // the clock may have been changed (another time zone) since it was worked out
                if (repeats) i.at = upNext(i, now);
                arm(i);
            } else if (now - i.at < LATE_OK_MS) {
                late.add(i);
            } else if (repeats) {                        // missed: on to its next day
                i.at = upNext(i, now);
                arm(i);
            } else {
                items.remove(i);
                disarm(i);
            }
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
            long now = System.currentTimeMillis();
            if (it.paused || it.off || it.at > now + 500 || it == rang) return;
            Log.i(TAG, it.kind + " " + id + " went off");
            if (it.kind.equals("alarm")) {
                if (!it.snooze) {
                    Item r = ringing(it);
                    if (it.days == 0) {
                        items.remove(it);
                        disarm(it);
                    } else {
                        it.at = upNext(it, now);
                        arm(it);
                    }
                    items.add(r);
                    it = r;
                }
                // it's off the lists while it rings; if she goes down now, this brings her (and it) back
                it.sounding = true;
                stillRinging(it);
            } else {
                items.remove(it);
            }
            save();
        }
        ring(it);
    }

    // ------------------------------------------------------------------ ringing

    // for tests (`nyx brain timers pace`): seconds of snooze and of an alarm's ringing, and its volume; 0 = as usual
    private int testSnoozeS, testRingS;
    private float volume = ALARM_VOLUME;

    /** Shorter and quieter alarms until the app restarts, so a test needn't take 40 minutes or wake the house. */
    synchronized void pace(int snoozeS, int ringS, float vol) {
        testSnoozeS = snoozeS;
        testRingS = ringS;
        volume = vol < 0 ? ALARM_VOLUME : vol;
    }

    /** Pushed on while it rings: if she goes down, Android's alarm brings her and it back within this. */
    private static final long STILL_RINGING_MS = 75_000;

    private synchronized void stillRinging(Item it) {
        if (!it.sounding) return;
        it.at = System.currentTimeMillis() + STILL_RINGING_MS;
        arm(it);
        if (rang != it || sounds()) Bell.stillFine(ctx, it.id);
    }

    private boolean sounds() {
        return sound != null || chime != null;
    }

    private long snoozeMs() {
        return testSnoozeS > 0 ? testSnoozeS * 1000L : AlarmTimes.SNOOZE_MIN * 60_000L;
    }

    private synchronized void ring(Item it) {
        if (rang != null && rang.snooze) snooze();       // a timer or another alarm comes on top: this one waits
        else if (rang != null) hush();
        else silence(false);                             // never hush() here: with nothing of hers ringing, that stops the spare bell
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
        final boolean alarm = it.kind.equals("alarm");
        final boolean plays = music || alarm;               // an alarm always has a sound, a timer only with the file
        if (alarm && testRingS > 0) every = Math.max(1, testRingS / 2);
        int times = alarm ? (testRingS > 0 ? 2 : ALARM_RING_TIMES) : music ? TIMER_MUSIC_S / every : TIMER_RING_TIMES;
        int[] n = {0};
        final String said = text;
        ringing = ringer.scheduleWithFixedDelay(() -> {
            if (n[0]++ >= times) {
                if (alarm) unanswered(it);
                else hush();
                return;
            }
            buzz();
            if (alarm) stillRinging(it);
            Voice v = voice;
            if (plays && n[0] == 1) {                       // with the sound: her line once, then the music
                if (v != null && voiceReady()) v.announceThen(said, this::startSound);
                else startSound();
            } else if (!plays && v != null) {
                v.announce(said);
            }
        }, 0, every, TimeUnit.SECONDS);
        ringingNow = true;
        if (plays) ringer.schedule(this::startSound, SOUND_BACKSTOP_S, TimeUnit.SECONDS);
        if (alarm) {
            awake = ctx.getSystemService(PowerManager.class).newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "nyx:alarm");
            awake.acquire((long) every * times * 1000 + 60_000);
            pulse = ringer.scheduleWithFixedDelay(() -> pulse(it), Bell.PULSE_MS, Bell.PULSE_MS, TimeUnit.MILLISECONDS);
        }
        changed();
        if (alarm) house.owl.nyx.NyxService.showHome(ctx);
    }

    /** She's ringing: the spare bell waits, and stops if it had begun. */
    private synchronized void pulse(Item it) {
        if (rang != it || !it.sounding || !sounds()) return;     // no sound of her own by then: the bell's turn
        Bell.stillFine(ctx, it.id);
        Bell.yield(ctx);
    }

    /** With her voice still loading there's no line first: the sound starts at once. */
    private static boolean voiceReady() {
        house.owl.nyx.voice.Tts t = house.owl.nyx.voice.Tts.get();
        return t != null && t.ready();
    }

    private synchronized void startSound() {
        if (ringing == null || sound != null || chime != null) return;
        if (!new File(ctx.getFilesDir(), ALARM_SOUND).isFile()) {
            startChime();
            return;
        }
        try {
            AudioManager am = ctx.getSystemService(AudioManager.class);
            int max = am.getStreamMaxVolume(AudioManager.STREAM_ALARM);
            am.setStreamVolume(AudioManager.STREAM_ALARM, Math.max(1, Math.round(max * volume)), 0);
            MediaPlayer p = new MediaPlayer();
            p.setOnErrorListener((mp, what, extra) -> {      // it broke off while it played
                Log.w(TAG, "the alarm sound stopped: " + what + "/" + extra);
                ringer.execute(this::startChimeInstead);
                return true;
            });
            p.setAudioAttributes(new AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_ALARM)
                    .setContentType(AudioAttributes.CONTENT_TYPE_MUSIC).build());
            p.setDataSource(new File(ctx.getFilesDir(), ALARM_SOUND).getPath());
            p.setLooping(true);
            p.prepare();
            p.start();
            sound = p;
            Log.i(TAG, "alarm sound on");
        } catch (Exception e) {
            Log.w(TAG, "alarm.mp3 won't play; the built-in sound instead", e);
            startChime();
        }
    }

    private synchronized void startChimeInstead() {
        if (ringing == null) return;
        if (sound != null) sound.release();
        sound = null;
        startChime();
    }

    private void startChime() {
        if (chime != null) return;
        try {
            chime = Chime.start(ctx, volume);
            Log.i(TAG, "built-in sound on");
        } catch (RuntimeException e) {
            Log.e(TAG, "no sound at all", e);
        }
    }

    /** Rang out with nobody there: it snoozes by itself, and after the third time in a row it's over. */
    private synchronized void unanswered(Item it) {
        if (rang != it) return;
        int n = it.unanswered + 1;
        Log.i(TAG, "nobody answered (" + n + ")");
        if (n > AlarmTimes.UNANSWERED_MAX) {
            hush();
            return;
        }
        snooze();
        it.unanswered = n;
        save();
    }

    /** Quiet for now: an alarm rings again in 9 minutes. False if no alarm was ringing. */
    public synchronized boolean snooze() {
        Item it = rang;
        if (ringing == null && Bell.on(ctx)) {
            Bell.press(ctx, System.currentTimeMillis() + snoozeMs());
            return true;
        }
        if (ringing == null || it == null || !it.snooze) return false;
        silence();
        it.sounding = false;
        it.unanswered = 0;
        it.at = System.currentTimeMillis() + snoozeMs();
        arm(it);
        save();
        Log.i(TAG, "alarm " + it.id + " snoozed until " + it.at);
        changed();
        return true;
    }

    private long quietedAt;                          // when her wake word last snoozed an alarm (elapsed time)

    /** Something was said to her: a timer is stopped, an alarm only snoozes until it's clear what was meant. */
    public synchronized void quiet() {
        if (snooze()) quietedAt = android.os.SystemClock.elapsedRealtime();
        else if (hush()) timerQuietedAt = android.os.SystemClock.elapsedRealtime();
    }

    private long timerQuietedAt;                     // when something said to her last stopped a ringing timer

    /** A ringing timer was stopped by voice just now: "stop" or "turn it off" is about that, and it's done. */
    public synchronized boolean timerAnswered() {
        return timerQuietedAt > 0 && android.os.SystemClock.elapsedRealtime() - timerQuietedAt < 30_000;
    }

    /** An alarm was quieted by voice in the last half minute: "stop" now is about that. */
    public synchronized boolean answering() {
        return quietedAt > 0 && android.os.SystemClock.elapsedRealtime() - quietedAt < 30_000 && snoozing() != null;
    }

    /** "I'm up": what's snoozing won't ring again (a repeating alarm still does on its next day). */
    public synchronized boolean endSnooze() {
        boolean any = false;
        for (Item i : list("alarm")) if (i.snooze) any |= remove(i.id);
        quietedAt = 0;
        if (any) Log.i(TAG, "snooze ended");
        return any;
    }

    /** Stops a ringing timer or alarm for good. True if one was ringing. */
    public synchronized boolean hush() {
        if (ringing == null) {
            silence(false);
            if (!Bell.on(ctx)) return false;
            Bell.press(ctx, 0);
            return true;
        }
        Item it = rang;
        silence();
        if (it != null && it.snooze) {
            items.remove(it);
            disarm(it);
            save();
        }
        Log.i(TAG, "hushed");
        changed();
        return true;
    }

    private void silence() {
        silence(true);
    }

    /** `bell`: the spare bell too, if it's still going from before she came back. */
    private void silence(boolean bell) {
        if (bell) Bell.yield(ctx);
        if (sound != null) {
            try {
                sound.stop();
            } catch (RuntimeException ignored) {
            }
            sound.release();
            sound = null;
        }
        if (chime != null) chime.stop();
        chime = null;
        if (pulse != null) pulse.cancel(false);
        pulse = null;
        if (awake != null && awake.isHeld()) awake.release();
        awake = null;
        if (ringing != null) ringing.cancel(false);
        ringing = null;
        ringingNow = false;
        rang = null;
    }

    /** Something rings or announces itself now. For the capture thread, which must not wait for this class's lock. */
    public static volatile boolean ringingNow;

    private static final float DIP = 0.1f;           // 20 dB down: her microphone sits next to the speaker
    private long dipUntil;

    /** She may just have been called: the music goes down for `ms` so she can hear what's said. Returns at once. */
    public void dip(long ms) {
        ringer.execute(() -> {
            synchronized (this) {
                if (sound == null && chime == null) return;
                dipUntil = android.os.SystemClock.elapsedRealtime() + ms;
                if (sound != null) sound.setVolume(DIP, DIP);
                if (chime != null) chime.volume(DIP);
            }
            ringer.schedule(this::undip, ms + 20, TimeUnit.MILLISECONDS);
        });
    }

    private synchronized void undip() {
        if (android.os.SystemClock.elapsedRealtime() < dipUntil) return;
        if (sound != null) sound.setVolume(1f, 1f);
        if (chime != null) chime.volume(1f);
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
            String t = SafeFile.read(file(), JSONObject::new);
            if (t != null) read(new JSONObject(t));
            else if (file().isFile()) Log.e(TAG, "timers.json and the one before it can't be read");
        } catch (Exception e) {
            Log.w(TAG, "couldn't read timers.json", e);
        }
    }

    private void read(JSONObject j) throws Exception {
        nextId = Math.max(nextId, j.optInt("next", 1));
        JSONArray a = j.optJSONArray("items");
        if (a != null) for (int i = 0; i < a.length(); i++) items.add(Item.of(a.getJSONObject(i)));
    }

    /** The list as it's kept: what Owner hands over with the phone. */
    public synchronized String kept() throws Exception {
        JSONArray a = new JSONArray();
        for (Item i : items) a.put(i.json());
        return new JSONObject().put("next", nextId).put("items", a).toString();
    }

    private void save() {
        try {
            SafeFile.write(file(), kept());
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
            if (standingDown(c)) return;
            if (intent.getBooleanExtra("bell", false)) Timers.get(c).bellAnswered();
            else Timers.get(c).fired(intent.getIntExtra("id", -1));
        }
    }

    static String fmt(Locale l, String f, Object... a) {
        return String.format(l, f, a);
    }
}
