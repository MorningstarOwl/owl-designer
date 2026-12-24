package house.owl.nyx.personal;

import android.content.Context;
import android.content.SharedPreferences;
import android.os.BatteryManager;
import android.os.PowerManager;

/**
 * What "Hey Nyx" costs, measured as you go: the battery over stretches of half an hour or more with the screen off and the charger out,
 * with her listening and without. Only hours and charge are kept.
 */
final class Drain {
    private static final long LONG_ENOUGH = 30 * 60_000;
    private static long at, uah;
    private static boolean listening;

    private Drain() {
    }

    /** The screen, the charger or her listening changed: one stretch ends and perhaps another begins. */
    static void changed(Context c) {
        BatteryManager b = c.getSystemService(BatteryManager.class);
        long now = System.currentTimeMillis(), charge = b.getLongProperty(BatteryManager.BATTERY_PROPERTY_CHARGE_COUNTER);
        int pct = b.getIntProperty(BatteryManager.BATTERY_PROPERTY_CAPACITY);
        if (at != 0 && now - at >= LONG_ENOUGH && uah > charge && charge > 0 && pct > 0) {
            double hours = (now - at) / 3_600_000.0, used = (uah - charge) * (double) pct / charge;              // in percent of a full battery
            SharedPreferences p = c.getSharedPreferences("drain", 0);
            String k = listening ? "with" : "without";
            p.edit().putFloat(k + "_h", p.getFloat(k + "_h", 0) + (float) hours).putFloat(k + "_pct", p.getFloat(k + "_pct", 0) + (float) used).apply();
            Journal.put(c, "drain", "listening", listening, "hours", Math.round(hours * 100) / 100.0, "pct_per_hour", Math.round(used / hours * 100) / 100.0);
        }
        boolean count = !c.getSystemService(PowerManager.class).isInteractive() && !WakeService.plugged(c);
        at = count ? now : 0;
        uah = charge;
        listening = WakeService.listening();
    }

    /** One line for the settings, or null while there isn't enough to go by (three hours). */
    static String line(Context c, boolean with) {
        SharedPreferences p = c.getSharedPreferences("drain", 0);
        String k = with ? "with" : "without";
        float h = p.getFloat(k + "_h", 0);
        return h < 3 ? null : String.format(java.util.Locale.US, "%.1f%% an hour (over %.0f hours)", p.getFloat(k + "_pct", 0) / h, h);
    }
}
