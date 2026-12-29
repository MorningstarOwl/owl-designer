package house.owl.nyx.personal;

import android.app.AlarmManager;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;

import java.time.Instant;
import java.time.LocalDateTime;
import java.time.LocalTime;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.Locale;

/**
 * Kiosk mode, on a phone you carry: a clock for the bedside that comes when you ask for it, and nothing else about the phone changes.
 * The other half, a phone that stays in one place and is hers altogether, is still the bedroom app's (nyx-phone).
 */
final class Kiosk {
    static final String CARRY = "carry";
    /** The night hours until you choose others, in minutes after midnight. */
    static final int FROM = 22 * 60, TO = 7 * 60;

    private Kiosk() {
    }

    static SharedPreferences prefs(Context c) {
        return c.getSharedPreferences("kiosk", 0);
    }

    /** You answered whether you carry this phone. */
    static boolean chosen(Context c) {
        return CARRY.equals(prefs(c).getString("place", null));
    }

    static void carry(Context c) {
        prefs(c).edit().putString("place", CARRY).apply();
    }

    static int from(Context c) {
        return prefs(c).getInt("from", FROM);
    }

    static int to(Context c) {
        return prefs(c).getInt("to", TO);
    }

    /** The clock, or the one question that comes before it. */
    static Intent intent(Context c) {
        return chosen(c) ? new Intent(c, KioskActivity.class).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK) : OptionsActivity.page(c, OptionsActivity.KIOSK);
    }

    /** When the phone's next alarm rings, whichever clock app has it; 0 for none. */
    static long alarm(Context c) {
        AlarmManager.AlarmClockInfo a = c.getSystemService(AlarmManager.class).getNextAlarmClock();
        return a == null ? 0 : a.getTriggerTime();
    }

    /** "Alarm 6:30 AM", with the day once it is more than a day away. */
    static String alarm(long at, LocalDateTime now, boolean h24) {
        if (at == 0) return "No alarm set";
        LocalDateTime t = LocalDateTime.ofInstant(Instant.ofEpochMilli(at), ZoneId.systemDefault());
        String day = t.isBefore(now.plusDays(1)) ? "" : t.format(DateTimeFormatter.ofPattern(t.isBefore(now.plusDays(6)) ? "EEE " : "MMM d, ", Locale.US));
        return "Alarm " + day + clock(t.toLocalTime(), h24);
    }

    static String clock(LocalTime t, boolean h24) {
        return t.format(DateTimeFormatter.ofPattern(h24 ? "HH:mm" : "h:mm a", Locale.US));
    }
}
