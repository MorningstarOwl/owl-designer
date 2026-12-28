package house.owl.nyx;

import android.Manifest;
import android.app.admin.DevicePolicyManager;
import android.app.admin.SystemUpdatePolicy;
import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.util.Log;

/** What Nyx sets up as the device owner. Safe to run again: every call is idempotent. */
public final class Owner {
    static final String TAG = "Nyx";

    private Owner() {}

    public static ComponentName admin(Context c) {
        return new ComponentName(c, NyxAdminReceiver.class);
    }

    public static boolean isOwner(Context c) {
        DevicePolicyManager dpm = c.getSystemService(DevicePolicyManager.class);
        return dpm != null && dpm.isDeviceOwnerApp(c.getPackageName());
    }

    public static void apply(Context c) {
        if (!isOwner(c)) {
            Log.i(TAG, "not the device owner; skipping owner setup");
            return;
        }
        // The phone is on its way back to her: takeOver goes first (Android says "you're an administrator" before that).
        if (house.owl.nyx.brain.Timers.standingDown(c)) return;
        if (System.currentTimeMillis() < Site.breakUntil(c)) return;
        DevicePolicyManager dpm = c.getSystemService(DevicePolicyManager.class);
        ComponentName a = admin(c);
        try {
            // Only Nyx may run in lock task. The power menu stays, so the phone can still be restarted.
            dpm.setLockTaskPackages(a, new String[] {c.getPackageName()});
            dpm.setLockTaskFeatures(a, DevicePolicyManager.LOCK_TASK_FEATURE_GLOBAL_ACTIONS
                    | DevicePolicyManager.LOCK_TASK_FEATURE_SYSTEM_INFO);

            // Nyx is the home screen, whatever else gets installed. Cleared first: setting it again adds another claim
            // each time, and before Android 15 or so clearing takes only one away, so they'd pile up for a handover.
            dpm.clearPackagePersistentPreferredActivities(a, c.getPackageName());
            IntentFilter home = new IntentFilter(Intent.ACTION_MAIN);
            home.addCategory(Intent.CATEGORY_HOME);
            home.addCategory(Intent.CATEGORY_DEFAULT);
            dpm.addPersistentPreferredActivity(a, home, new ComponentName(c, HomeActivity.class));

            // No lock screen: the kiosk is the lock. (Only works while no PIN is set.)
            dpm.setKeyguardDisabled(a, true);

            // System updates install at night, 02:00-05:00.
            dpm.setSystemUpdatePolicy(a, SystemUpdatePolicy.createWindowedInstallPolicy(120, 300));

            dpm.setPermissionGrantState(a, c.getPackageName(), Manifest.permission.POST_NOTIFICATIONS,
                    DevicePolicyManager.PERMISSION_GRANT_STATE_GRANTED);
            // Her ears. Granted by policy, so nobody has to tap a prompt (and it can't be revoked in Settings).
            dpm.setPermissionGrantState(a, c.getPackageName(), Manifest.permission.RECORD_AUDIO,
                    DevicePolicyManager.PERMISSION_GRANT_STATE_GRANTED);
            Log.i(TAG, "owner setup applied");
        } catch (RuntimeException e) {
            Log.e(TAG, "owner setup failed", e);
        }
    }

    /** Restart the phone, a second from now so the API's answer gets out first. */
    static void reboot(Context c) {
        Context app = c.getApplicationContext();
        new Thread(() -> {
            android.os.SystemClock.sleep(1000);
            try {
                app.getSystemService(DevicePolicyManager.class).reboot(admin(app));
            } catch (RuntimeException e) {
                Log.e(TAG, "reboot failed", e);
            }
        }, "nyx-reboot").start();
    }

    static final String FROM = "from", TIMERS = "timers";       // what goes along with a handover

    /**
     * Hands the phone to another app that can take it (a device administrator with support-transfer-ownership in its
     * own package), with her alarms. Android does it in one step, and if it fails she still has the phone. Everything
     * she set up as the owner moves along; the other app points Home at itself and hides her. Her data stays, and it
     * hands the phone back the same way (NyxAdminReceiver.onTransferOwnershipComplete). From adb only (DevReceiver).
     */
    static String handOver(Context c, ComponentName to) {
        if (!isOwner(c)) return "she isn't the device owner";
        DevicePolicyManager dpm = c.getSystemService(DevicePolicyManager.class);
        if (!dpm.isAdminActive(to)) return to.flattenToShortString() + " isn't a device administrator yet";
        try {
            android.os.PersistableBundle along = new android.os.PersistableBundle();
            along.putString(FROM, admin(c).flattenToString());
            along.putString(TIMERS, house.owl.nyx.brain.Timers.get(c).kept());
            dpm.transferOwnership(admin(c), to, along);
        } catch (Exception e) {
            Log.e(TAG, "handover failed", e);
            return "failed, she still " + (isOwner(c) ? "has" : "doesn't have") + " the phone: " + e.getMessage();
        }
        if (isOwner(c)) return "Android kept her as the owner";
        house.owl.nyx.brain.Timers.get(c).standDown();
        adminOn(c, false);
        Site.gone(c);
        Log.i(TAG, "the phone is " + to.flattenToShortString() + "'s now");
        return "ok";
    }

    /**
     * Switches her administrator receiver on or off. A handover leaves entries in Android's list of administrators, and
     * it won't hide an app that has one; it drops them when the receiver is off. So whoever gives the phone away
     * switches its own off, and on again (DevReceiver "ready") before `dpm set-active-admin` and taking it back.
     */
    public static void adminOn(Context c, boolean on) {
        if (!on && isOwner(c)) return;
        c.getPackageManager().setComponentEnabledSetting(admin(c), on ? android.content.pm.PackageManager.COMPONENT_ENABLED_STATE_ENABLED
                : android.content.pm.PackageManager.COMPONENT_ENABLED_STATE_DISABLED, android.content.pm.PackageManager.DONT_KILL_APP);
    }

    /**
     * Hides the app that gave the phone away: a moment later, so it gets to finish, and again until it works. Android
     * only drops its administrator entry (adminOn) once word of the change is round: 1 s, or 10 s soon after a restart.
     */
    private static void hide(Context c, String pkg, int tries) {
        new android.os.Handler(android.os.Looper.getMainLooper()).postDelayed(() -> {
            if (!isOwner(c)) return;
            DevicePolicyManager dpm = c.getSystemService(DevicePolicyManager.class);
            boolean hidden = false;
            try {
                // shown first: Android skips a setting it has on record, even if it didn't work or the app is a new one
                dpm.setApplicationHidden(admin(c), pkg, false);
                dpm.setApplicationHidden(admin(c), pkg, true);
                hidden = dpm.isApplicationHidden(admin(c), pkg);
            } catch (RuntimeException e) {
                Log.w(TAG, "couldn't hide " + pkg, e);
            }
            if (!hidden && tries < 20) hide(c, pkg, tries + 1);
            else {
                Log.i(TAG, pkg + (hidden ? " is hidden" : " can't be hidden"));
                if (hidden) house.owl.nyx.voice.Brain.alone();
            }
        }, 4000);
    }

    /** The phone is hers again: her setup, her alarms (as the other app hands them back), her face. */
    static void takeOver(Context c, android.os.PersistableBundle along) {
        Site.given(c);
        String from = along == null ? null : along.getString(FROM);
        ComponentName was = from == null ? null : ComponentName.unflattenFromString(from);
        DevicePolicyManager dpm = c.getSystemService(DevicePolicyManager.class);
        if (was != null) {
            try {                                       // while Android still has the other app's claim on record
                dpm.clearPackagePersistentPreferredActivities(admin(c), was.getPackageName());
            } catch (RuntimeException e) {
                Log.w(TAG, "couldn't take Home back", e);
            }
        }
        house.owl.nyx.brain.Timers.get(c).takeUp(along == null ? null : along.getString(TIMERS));
        apply(c);
        if (was != null) {
            hide(c, was.getPackageName(), 0);
        }
        NyxService.start(c);
        NyxService.showHome(c);
        Log.i(TAG, "she has the phone");
    }

    /** Takes back what apply() set: the phone has its own home screen, lock screen and updates again. */
    public static void undo(Context c) {
        if (!isOwner(c)) return;
        DevicePolicyManager dpm = c.getSystemService(DevicePolicyManager.class);
        ComponentName a = admin(c);
        try {
            dpm.setKeyguardDisabled(a, false);
            dpm.clearPackagePersistentPreferredActivities(a, c.getPackageName());
            dpm.setLockTaskPackages(a, new String[0]);
            dpm.setSystemUpdatePolicy(a, null);
        } catch (RuntimeException e) {
            Log.w(TAG, "undoing policies failed", e);
        }
    }

    /**
     * Give up device ownership: the phone becomes an ordinary phone with Nyx as an ordinary app, and can then
     * be factory-reset from Settings. Since v0.2 is not testOnly, this is the only way short of a reset.
     */
    public static boolean release(Context c) {
        if (!isOwner(c)) return false;
        DevicePolicyManager dpm = c.getSystemService(DevicePolicyManager.class);
        undo(c);
        dpm.clearDeviceOwnerApp(c.getPackageName());
        Log.i(TAG, "device ownership released");
        return !isOwner(c);
    }
}
