package house.owl.nyxprobe;

import android.app.Activity;
import android.app.AlarmManager;
import android.content.ComponentName;
import android.content.Intent;
import android.os.Handler;
import android.os.Looper;
import android.provider.AlarmClock;

import java.time.LocalTime;
import java.util.function.Consumer;

/** Question 4: the Samsung clock, asked through Android's alarm requests. Only ever touches an alarm named LABEL. */
final class Clock {
    static final String LABEL = "Nyx test";

    private Clock() {
    }

    static void setAlarm(Activity a, Consumer<String> say) {
        LocalTime t = LocalTime.now().plusMinutes(3);
        run(a, "set alarm", new Intent(AlarmClock.ACTION_SET_ALARM).putExtra(AlarmClock.EXTRA_HOUR, t.getHour())
                .putExtra(AlarmClock.EXTRA_MINUTES, t.getMinute()).putExtra(AlarmClock.EXTRA_MESSAGE, LABEL)
                .putExtra(AlarmClock.EXTRA_SKIP_UI, true), say);
    }

    static void dismissAlarm(Activity a, Consumer<String> say) {
        run(a, "dismiss alarm", new Intent(AlarmClock.ACTION_DISMISS_ALARM)
                .putExtra(AlarmClock.EXTRA_ALARM_SEARCH_MODE, AlarmClock.ALARM_SEARCH_MODE_LABEL)
                .putExtra(AlarmClock.EXTRA_MESSAGE, LABEL), say);
    }

    static void setTimer(Activity a, Consumer<String> say) {
        run(a, "set timer", new Intent(AlarmClock.ACTION_SET_TIMER).putExtra(AlarmClock.EXTRA_LENGTH, 60)
                .putExtra(AlarmClock.EXTRA_MESSAGE, LABEL).putExtra(AlarmClock.EXTRA_SKIP_UI, true), say);
    }

    private static void run(Activity a, String what, Intent i, Consumer<String> say) {
        ComponentName who = i.resolveActivity(a.getPackageManager());
        Long before = next(a);
        String error = null;
        try {
            if (who != null) a.startActivity(i);
        } catch (RuntimeException e) {
            error = e.getClass().getSimpleName();
        }
        String err = error;
        new Handler(Looper.getMainLooper()).postDelayed(() -> {
            // still in front = the clock did it without opening its own screen
            boolean stayed = a.hasWindowFocus();
            Long after = next(a);
            boolean changed = before == null ? after != null : !before.equals(after);
            Log0.put(a, 4, what, "clock", who == null ? null : who.getPackageName(), "error", err,
                    "stayed_in_app", stayed, "next_alarm_changed", changed);
            say.accept(who == null ? "No clock app answers that request."
                    : what + ": " + (err != null ? err : (stayed ? "done without leaving this app" : "the clock opened its own screen")
                    + (what.contains("alarm") ? ", next alarm " + (changed ? "changed" : "did not change") : "")));
        }, 2500);
    }

    private static Long next(Activity a) {
        AlarmManager.AlarmClockInfo n = a.getSystemService(AlarmManager.class).getNextAlarmClock();
        return n == null ? null : n.getTriggerTime();
    }
}
