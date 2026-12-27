package house.owl.nyx.personal;

import android.app.KeyguardManager;
import android.content.Context;
import android.content.SharedPreferences;
import android.database.Cursor;
import android.net.Uri;
import android.os.Build;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.provider.Settings;

/**
 * Is the phone in a car with Android Auto, and is this drive yours? Android Auto itself says when it is connected; a new car needs the
 * unlocked phone once, so a stranger's doesn't count. On top of that the phone has to have been unlocked around the start of the drive:
 * being near the car is not enough for a phone somebody took.
 */
final class Car {
    static final String CHANGED = "androidx.car.app.connection.action.CAR_CONNECTION_UPDATED";
    private static final Uri STATE = Uri.parse("content://androidx.car.app.connection");
    private static final int PROJECTION = 2;
    /** Unlocked at most this long before the car, for at most this long; a wireless adapter that drops out for a moment is the same drive. */
    private static final long BEFORE_MS = 30 * 60_000, DRIVE_MS = 4 * 3_600_000L, GAP_MS = 5 * 60_000;
    private static final Handler main = new Handler(Looper.getMainLooper());

    private static volatile boolean on;
    private static Boolean pretend;
    /** Somebody else is in the car: no texts, for this drive. */
    static boolean quiet;
    private static long rehearsal;

    private Car() {
    }

    static boolean on() {
        return on;
    }

    private static SharedPreferences prefs(Context c) {
        SharedPreferences p = c.getSharedPreferences("car", 0);
        int boot = Settings.Global.getInt(c.getContentResolver(), Settings.Global.BOOT_COUNT, 0);
        if (p.getInt("boot", -1) != boot) p.edit().clear().putInt("boot", boot).apply();         // after a restart nobody has unlocked it yet
        return p;
    }

    /** Whether a drive begins with your texts kept quiet. In a place of its own, for prefs() is emptied at every restart. */
    static boolean privately(Context c) {
        return c.getSharedPreferences("driving", 0).getBoolean("private", false);
    }

    static void privately(Context c, boolean yes) {
        c.getSharedPreferences("driving", 0).edit().putBoolean("private", yes).apply();
    }

    private static boolean open(Context c) {
        KeyguardManager k = c.getSystemService(KeyguardManager.class);
        return !k.isKeyguardLocked() && !k.isDeviceLocked();
    }

    /** You unlocked the phone. */
    static void opened(Context c) {
        if (open(c)) prefs(c).edit().putLong("opened", SystemClock.elapsedRealtime()).apply();
    }

    /** This drive is yours, so the driving list is open while the phone is locked. */
    static boolean yours(Context c) {
        if (!on) return false;
        opened(c);
        SharedPreferences p = prefs(c);
        long opened = p.getLong("opened", -1), since = p.getLong("since", 0), now = SystemClock.elapsedRealtime();
        return opened >= 0 && opened >= since - BEFORE_MS && now - opened < DRIVE_MS;
    }

    /** Asks Android Auto. It is another app's answer, so not on the main thread. */
    static void look(Context c) {
        Context app = c.getApplicationContext();
        new Thread(() -> {
            boolean now = false;
            if (pretend != null) now = pretend;
            else try (Cursor q = app.getContentResolver().query(STATE, new String[]{"CarConnectionState"}, null, null, null)) {
                now = q != null && q.moveToFirst() && q.getInt(0) == PROJECTION;
            } catch (RuntimeException e) {
                Journal.put(app, "car unknown", "error", e.getClass().getSimpleName());
            }
            boolean is = now;
            main.post(() -> set(app, is));
        }, "nyx-car").start();
    }

    private static void set(Context c, boolean is) {
        if (is != on) {
            SharedPreferences p = prefs(c);
            long now = SystemClock.elapsedRealtime();
            on = is;
            if (!is) {
                p.edit().putLong("left", now).apply();
                Driver.leave();
            } else if (p.getLong("left", -1) < 0 || now - p.getLong("left", -1) > GAP_MS) {
                p.edit().putLong("since", now).apply();
                quiet = privately(c);
            }
            Journal.put(c, is ? "car connected" : "car gone", "yours", yours(c));
        }
        WakeService.check(c);
    }

    // ------------------------------------------------------------------ for tests from the connected computer

    static void pretend(Context c, boolean is) {
        if (!Build.HARDWARE.equals("ranchu")) return;
        pretend = is;
        look(c);
    }

    /** For ten minutes nothing is sent and nobody is called; she says so instead. */
    static void rehearse(boolean yes) {
        rehearsal = yes ? SystemClock.elapsedRealtime() + 10 * 60_000 : 0;
    }

    static boolean rehearsing() {
        return SystemClock.elapsedRealtime() < rehearsal;
    }
}
