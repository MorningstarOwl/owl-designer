package house.owl.nyx.brain;

import android.app.Activity;
import android.app.AlarmManager;
import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.Service;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.pm.ServiceInfo;
import android.graphics.Color;
import android.graphics.drawable.GradientDrawable;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.IBinder;
import android.os.Looper;
import android.os.PowerManager;
import android.os.VibrationEffect;
import android.os.Vibrator;
import android.util.Log;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.WindowManager;
import android.widget.LinearLayout;
import android.widget.TextView;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.File;
import java.lang.ref.WeakReference;
import java.time.LocalTime;
import java.time.ZoneId;

/**
 * The spare bell (0.8.57): rings an alarm when Nyx herself can't. It lives in a process of its own (`:bell`), with none of
 * her voice, models or native libraries, so whatever takes her down leaves it alone.
 *
 * <p>Each alarm is set twice with Android: hers at its time, and the bell's GRACE_MS later. While she rings she keeps
 * pushing the bell's back (stillFine), so it only goes off if she never rang, or stopped without being answered: then
 * it plays Chime, shows Snooze and Stop, and tries to bring her back; once she rings again it goes quiet (yield).
 * What's tapped here is kept in bell.json until she reads it (Timers.bellAnswered), so an alarm that was stopped
 * doesn't start over when she returns. It reads her alarms from timers.json and sets them again itself after a restart.
 */
public final class Bell {
    static final String TAG = "NyxBell";
    static final long GRACE_MS = 20_000;             // how long she has to start ringing
    static final long PULSE_MS = 10_000, MISSED_MS = 25_000;    // while she rings: how often she says so, and the bell's patience
    static final long RING_MS = 10 * 60_000;         // then it snoozes by itself, like her
    static final String RING = "house.owl.nyx.BELL", YIELD = "house.owl.nyx.BELL_YIELD",
            PRESS = "house.owl.nyx.BELL_PRESS";

    private Bell() {}

    // ------------------------------------------------------------------ her side

    static void arm(Context c, int id, long at) {
        AlarmManager am = c.getSystemService(AlarmManager.class);
        try {
            am.setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, at, intent(c, id));
        } catch (SecurityException e) {
            am.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, at, intent(c, id));
        }
    }

    static void disarm(Context c, int id) {
        c.getSystemService(AlarmManager.class).cancel(intent(c, id));
    }

    /** She's ringing it herself. */
    static void stillFine(Context c, int id) {
        arm(c, id, System.currentTimeMillis() + MISSED_MS);
    }

    /** Is the bell ringing for her right now? */
    static boolean on(Context c) {
        return new File(c.getFilesDir(), "bell.on").exists();
    }

    /** She's back and has the alarm in hand (rings it, or it was just stopped): the bell needn't. */
    static void yield(Context c) {
        if (on(c)) c.sendBroadcast(new Intent(c, Receiver.class).setAction(YIELD).addFlags(Intent.FLAG_RECEIVER_FOREGROUND));
    }

    /** "Stop" or "snooze" said to her while only the bell rings: as if it were tapped there. */
    static void press(Context c, long until) {
        c.sendBroadcast(new Intent(c, Receiver.class).setAction(PRESS).putExtra("until", until).addFlags(Intent.FLAG_RECEIVER_FOREGROUND));
    }

    private static PendingIntent intent(Context c, int id) {
        return PendingIntent.getBroadcast(c, id, new Intent(c, Receiver.class).setAction(RING).putExtra("id", id),
                PendingIntent.FLAG_IMMUTABLE | PendingIntent.FLAG_UPDATE_CURRENT);
    }

    // ------------------------------------------------------------------ what was tapped here

    static File answers(Context c) {
        return new File(c.getFilesDir(), "bell.json");
    }

    /** {"ID": {"until": when it rings again (0: stopped), "n": times nobody answered, "t": when}}, or empty. */
    static JSONObject readAnswers(Context c) {
        String t = SafeFile.read(answers(c), JSONObject::new);
        try {
            return t == null ? new JSONObject() : new JSONObject(t);
        } catch (Exception e) {
            return new JSONObject();
        }
    }

    static void forgetAnswers(Context c) {
        answers(c).delete();
        SafeFile.bak(answers(c)).delete();
    }

    private static void answer(Context c, java.util.Set<Integer> ids, long until, int n) {
        try {
            JSONObject all = readAnswers(c);
            for (int id : ids) all.put(String.valueOf(id), new JSONObject().put("until", until).put("n", n)
                    .put("t", System.currentTimeMillis()));
            SafeFile.write(answers(c), all.toString());
        } catch (Exception e) {
            Log.w(TAG, "couldn't keep the answer", e);
        }
        armAll(c);
        c.sendBroadcast(new Intent(c, Timers.Receiver.class).putExtra("bell", true));    // starts her if she's down
    }

    // ------------------------------------------------------------------ her alarms, read from her file

    static JSONArray items(Context c) {
        String t = SafeFile.read(new File(c.getFilesDir(), "timers.json"), JSONObject::new);
        if (t == null) return null;
        try {
            return new JSONObject(t).optJSONArray("items");
        } catch (Exception e) {
            return null;
        }
    }

    /** When the bell should ring for this one by itself, or 0. Used after a restart and once something was tapped here. */
    static long due(Timers.Item i, JSONObject answer, long now) {
        if (!i.kind.equals("alarm") || i.off) return 0;
        boolean repeats = !i.snooze && i.days != 0;
        if (answer != null) {
            long until = answer.optLong("until");
            if (until > 0) return until;
            return repeats ? AlarmTimes.next(i.minute, i.days, now, ZoneId.systemDefault(), i.skip) + GRACE_MS : 0;
        }
        if (i.at > now) return i.at + GRACE_MS;
        if (now - i.at < Timers.LATE_OK_MS) return now + 90_000;      // she rings what was just missed; give her time to start
        return repeats ? AlarmTimes.next(i.minute, i.days, now, ZoneId.systemDefault(), i.skip) + GRACE_MS : 0;
    }

    static void armAll(Context c) {
        if (Timers.standingDown(c)) return;
        JSONArray a = items(c);
        if (a == null) return;
        JSONObject answers = readAnswers(c);
        long now = System.currentTimeMillis();
        for (int k = 0; k < a.length(); k++) {
            Timers.Item i = Timers.Item.of(a.optJSONObject(k));
            long at = due(i, answers.optJSONObject(String.valueOf(i.id)), now);
            if (at > 0) arm(c, i.id, at);
            else disarm(c, i.id);
        }
    }

    /** Is this alarm really to ring now? With no readable list the answer is yes: better once too often than never. */
    private static boolean wanted(Context c, int id) {
        if (Timers.standingDown(c)) return false;
        JSONArray a = items(c);
        if (a == null) return true;
        JSONObject answer = readAnswers(c).optJSONObject(String.valueOf(id));
        for (int k = 0; k < a.length(); k++) {
            Timers.Item i = Timers.Item.of(a.optJSONObject(k));
            if (i.id == id) return wanted(i, answer, System.currentTimeMillis());
        }
        return false;
    }

    static boolean wanted(Timers.Item i, JSONObject answer, long now) {
        if (!i.kind.equals("alarm") || i.off) return false;
        if (answer == null) return i.sounding || i.at <= now + 1000;
        long until = answer.optLong("until");
        if (until > 0) return until <= now + 1000;
        // stopped here, and she hasn't been back since: a repeating one is due again on its next day
        return !i.snooze && i.days != 0
                && AlarmTimes.next(i.minute, i.days, answer.optLong("t"), ZoneId.systemDefault(), i.skip) <= now + 1000;
    }

    public static final class Receiver extends BroadcastReceiver {
        @Override
        public void onReceive(Context c, Intent in) {
            String what = String.valueOf(in.getAction());
            if (what.equals(YIELD)) {
                c.stopService(new Intent(c, Ringer.class));
            } else if (what.equals(PRESS)) {
                if (Ringer.now != null) Ringer.now.done(in.getLongExtra("until", 0), 0);
                else new File(c.getFilesDir(), "bell.on").delete();         // its process went down: nothing rings
            } else if (what.equals(RING)) {
                int id = in.getIntExtra("id", -1);
                if (!wanted(c, id)) {
                    Log.i(TAG, "alarm " + id + " isn't due; staying quiet");
                    return;
                }
                Log.w(TAG, "she isn't ringing alarm " + id + "; the bell does");
                c.startForegroundService(new Intent(c, Ringer.class).putExtra("id", id));
            } else {                                     // a restart or an update: Android forgot every alarm
                armAll(c);
            }
        }
    }

    // ------------------------------------------------------------------ ringing

    public static final class Ringer extends Service {
        private static final String CHANNEL = "bell";
        private static WeakReference<Screen> screen = new WeakReference<>(null);
        private static Ringer now;
        private final Handler main = new Handler(Looper.getMainLooper());
        private Chime chime;
        private PowerManager.WakeLock awake;
        private final java.util.Set<Integer> ids = new java.util.LinkedHashSet<>();     // what it rings for

        @Override
        public int onStartCommand(Intent in, int flags, int startId) {
            if (in != null) ids.add(in.getIntExtra("id", -1));
            if (chime != null) {
                Log.i(TAG, "ringing already; now for " + ids);
                return START_REDELIVER_INTENT;
            }
            now = this;
            PendingIntent show = PendingIntent.getActivity(this, 0, screenIntent(this), PendingIntent.FLAG_IMMUTABLE);
            NotificationManager nm = getSystemService(NotificationManager.class);
            NotificationChannel ch = new NotificationChannel(CHANNEL, "Alarm", NotificationManager.IMPORTANCE_HIGH);
            ch.setSound(null, null);
            nm.createNotificationChannel(ch);
            Notification n = new Notification.Builder(this, CHANNEL).setSmallIcon(house.owl.nyx.R.drawable.icon)
                    .setContentTitle("Alarm").setCategory(Notification.CATEGORY_ALARM).setOngoing(true)
                    .setContentIntent(show).setFullScreenIntent(show, true).build();
            startForeground(2, n, Build.VERSION.SDK_INT >= 34 ? ServiceInfo.FOREGROUND_SERVICE_TYPE_SYSTEM_EXEMPTED
                    : ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE);
            awake = getSystemService(PowerManager.class).newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "nyx:bell");
            awake.acquire(RING_MS + 60_000);
            flag().mkdir();
            chime = Chime.start(this, Timers.ALARM_VOLUME);
            Log.i(TAG, "bell on");
            swell(0.3f);
            buzz();
            try {
                startActivity(screenIntent(this));
            } catch (RuntimeException e) {
                Log.w(TAG, "no alarm screen", e);        // it still rings, and the notification opens it
            }
            main.postDelayed(this::unanswered, RING_MS);
            main.postDelayed(this::revive, 1000);
            return START_REDELIVER_INTENT;
        }

        private File flag() {
            return new File(getFilesDir(), "bell.on");
        }

        /** Starts soft and is at its full loudness after 15 s. */
        private void swell(float v) {
            if (chime == null) return;
            chime.volume(v);
            if (v < 1f) main.postDelayed(() -> swell(Math.min(1f, v + 0.05f)), 1000);
        }

        private void buzz() {
            if (chime == null) return;
            Vibrator v = getSystemService(Vibrator.class);
            if (v != null) v.vibrate(VibrationEffect.createWaveform(new long[]{0, 300, 150, 300, 150, 300}, -1));
            main.postDelayed(this::buzz, 12_000);
        }

        /** Again and again: after a few crashes in a row Android itself waits longer and longer to restart her. */
        private void revive() {
            house.owl.nyx.NyxService.revive(this);
            main.postDelayed(this::revive, 10_000);
        }

        private void unanswered() {
            int n = 1;
            for (int id : ids) {
                JSONObject before = readAnswers(this).optJSONObject(String.valueOf(id));
                if (before != null) n = Math.max(n, before.optInt("n") + 1);
            }
            Log.i(TAG, "nobody answered (" + n + ")");
            done(n > AlarmTimes.UNANSWERED_MAX ? 0 : System.currentTimeMillis() + AlarmTimes.SNOOZE_MIN * 60_000L, n);
        }

        void done(long until, int n) {
            Log.i(TAG, "alarm " + ids + (until > 0 ? " snoozed until " + until : " stopped"));
            answer(this, ids, until, n);
            stopSelf();
        }

        @Override
        public void onDestroy() {
            main.removeCallbacksAndMessages(null);
            if (chime != null) chime.stop();
            chime = null;
            if (awake != null && awake.isHeld()) awake.release();
            flag().delete();
            now = null;
            Screen s = screen.get();
            if (s != null) s.finishAndRemoveTask();
            Log.i(TAG, "bell off");
            super.onDestroy();
        }

        @Override
        public IBinder onBind(Intent in) {
            return null;
        }
    }

    private static Intent screenIntent(Context c) {
        return new Intent(c, Screen.class).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_NO_USER_ACTION);
    }

    /** The time, Snooze on the left half and Stop on the right. */
    public static final class Screen extends Activity {
        private final Handler main = new Handler(Looper.getMainLooper());
        private TextView time;

        @Override
        protected void onCreate(Bundle b) {
            super.onCreate(b);
            if (Ringer.now == null) {                    // over already
                finishAndRemoveTask();
                return;
            }
            Ringer.screen = new WeakReference<>(this);
            setShowWhenLocked(true);
            setTurnScreenOn(true);
            getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
            LinearLayout all = new LinearLayout(this);
            all.setOrientation(LinearLayout.VERTICAL);
            all.setBackgroundColor(0xFF050406);
            all.setPadding(dp(16), dp(16), dp(16), dp(16));
            time = text("", 64, 0xFFFF9CCB);
            all.addView(time, new LinearLayout.LayoutParams(-1, 0, 2));
            LinearLayout row = new LinearLayout(this);
            row.addView(button("Snooze", 0xFFF7A9CF, 0xFF2B1B33, () -> tapped(true)), half(0));
            row.addView(button("Stop", 0xFF40335A, Color.WHITE, () -> tapped(false)), half(dp(12)));
            all.addView(row, new LinearLayout.LayoutParams(-1, 0, 3));
            setContentView(all);
            getWindow().getInsetsController().hide(android.view.WindowInsets.Type.systemBars());
            tick();
        }

        private void tick() {
            time.setText(Say.clock(LocalTime.now()));
            main.postDelayed(this::tick, 5000);
        }

        private void tapped(boolean snooze) {
            Ringer r = Ringer.now;
            if (r != null) r.done(snooze ? System.currentTimeMillis() + AlarmTimes.SNOOZE_MIN * 60_000L : 0, 0);
            else finishAndRemoveTask();
        }

        private LinearLayout.LayoutParams half(int left) {
            LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(0, -1, 1);
            p.leftMargin = left;
            return p;
        }

        private TextView button(String label, int back, int ink, Runnable tap) {
            TextView t = text(label, 30, ink);
            GradientDrawable g = new GradientDrawable();
            g.setColor(back);
            g.setCornerRadius(dp(18));
            t.setBackground(g);
            t.setContentDescription(label + " the alarm");
            t.setOnClickListener(v -> tap.run());
            return t;
        }

        private TextView text(String s, int sp, int ink) {
            TextView t = new TextView(this);
            t.setText(s);
            t.setTextColor(ink);
            t.setTextSize(TypedValue.COMPLEX_UNIT_SP, sp);
            t.setGravity(Gravity.CENTER);
            return t;
        }

        private int dp(int v) {
            return Math.round(v * getResources().getDisplayMetrics().density);
        }

        @Override
        public void onBackPressed() {
            // only Snooze and Stop leave
        }

        @Override
        protected void onDestroy() {
            main.removeCallbacksAndMessages(null);
            super.onDestroy();
        }
    }
}
