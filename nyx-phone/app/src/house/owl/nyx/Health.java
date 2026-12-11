package house.owl.nyx;

import android.app.ActivityManager;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.content.pm.PackageInfo;
import android.os.BatteryManager;
import android.os.PowerManager;
import android.os.SystemClock;

import java.util.Locale;

/** The facts GET /health answers: read-only, no secrets, so no token. Used by the owlhouse checks. */
final class Health {
    private Health() {}

    static String json(Context ctx, long started) {
        Intent bat = ctx.registerReceiver(null, new IntentFilter(Intent.ACTION_BATTERY_CHANGED));
        int level = bat == null ? -1 : bat.getIntExtra(BatteryManager.EXTRA_LEVEL, -1);
        int scale = bat == null ? 100 : bat.getIntExtra(BatteryManager.EXTRA_SCALE, 100);
        int plugged = bat == null ? 0 : bat.getIntExtra(BatteryManager.EXTRA_PLUGGED, 0);
        int temp = bat == null ? 0 : bat.getIntExtra(BatteryManager.EXTRA_TEMPERATURE, 0);
        int st = bat == null ? 0 : bat.getIntExtra(BatteryManager.EXTRA_STATUS, 0);
        String charging = st == BatteryManager.BATTERY_STATUS_CHARGING ? "charging"
                : st == BatteryManager.BATTERY_STATUS_FULL ? "full"
                : st == BatteryManager.BATTERY_STATUS_NOT_CHARGING ? "not_charging"
                : st == BatteryManager.BATTERY_STATUS_DISCHARGING ? "discharging" : "unknown";

        ActivityManager am = ctx.getSystemService(ActivityManager.class);
        ActivityManager.MemoryInfo mi = new ActivityManager.MemoryInfo();
        am.getMemoryInfo(mi);
        int lockTask = am.getLockTaskModeState();
        PowerManager pm = ctx.getSystemService(PowerManager.class);

        String version = version(ctx);

        return String.format(Locale.US,
                "{\"app\":\"nyx\",\"version\":\"%s\",\"uptime_s\":%d,\"device_owner\":%b,\"lock_task\":\"%s\","
                        + "\"battery\":{\"level\":%d,\"status\":\"%s\",\"plugged\":%b,\"temp_c\":%.1f},"
                        + "\"thermal_status\":%d,\"mem_avail_mb\":%d,\"mem_low\":%b,\"screen_on\":%b,\"brain\":%s,\"ears\":%s,\"wake\":%s,\"stt\":%s,\"tts\":%s}",
                version,
                (SystemClock.elapsedRealtime() - started) / 1000,
                Owner.isOwner(ctx),
                lockTask == ActivityManager.LOCK_TASK_MODE_LOCKED ? "locked"
                        : lockTask == ActivityManager.LOCK_TASK_MODE_PINNED ? "pinned" : "none",
                scale > 0 ? level * 100 / scale : level,
                charging,
                plugged != 0,
                temp / 10.0,
                pm.getCurrentThermalStatus(),
                mi.availMem / (1024 * 1024),
                mi.lowMemory,
                pm.isInteractive(),
                house.owl.nyx.voice.Brain.get() == null ? "null" : house.owl.nyx.voice.Brain.get().brief(),
                house.owl.nyx.voice.Ears.get() == null ? "null" : house.owl.nyx.voice.Ears.get().brief(),
                house.owl.nyx.voice.WakeWord.get() == null ? "null" : house.owl.nyx.voice.WakeWord.get().brief(),
                house.owl.nyx.voice.Stt.get() == null ? "null" : house.owl.nyx.voice.Stt.get().brief(),
                house.owl.nyx.voice.Tts.get() == null ? "null" : house.owl.nyx.voice.Tts.get().brief());
    }

    static String version(Context ctx) {
        try {
            PackageInfo pi = ctx.getPackageManager().getPackageInfo(ctx.getPackageName(), 0);
            return pi.versionName + " (" + pi.getLongVersionCode() + ")";
        } catch (Exception e) {
            return "?";
        }
    }
}
