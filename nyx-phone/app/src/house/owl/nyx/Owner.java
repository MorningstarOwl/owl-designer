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
final class Owner {
    static final String TAG = "Nyx";

    private Owner() {}

    static ComponentName admin(Context c) {
        return new ComponentName(c, NyxAdminReceiver.class);
    }

    static boolean isOwner(Context c) {
        DevicePolicyManager dpm = c.getSystemService(DevicePolicyManager.class);
        return dpm != null && dpm.isDeviceOwnerApp(c.getPackageName());
    }

    static void apply(Context c) {
        if (!isOwner(c)) {
            Log.i(TAG, "not the device owner; skipping owner setup");
            return;
        }
        DevicePolicyManager dpm = c.getSystemService(DevicePolicyManager.class);
        ComponentName a = admin(c);
        try {
            // Only Nyx may run in lock task. The power menu stays, so the phone can still be restarted.
            dpm.setLockTaskPackages(a, new String[] {c.getPackageName()});
            dpm.setLockTaskFeatures(a, DevicePolicyManager.LOCK_TASK_FEATURE_GLOBAL_ACTIONS
                    | DevicePolicyManager.LOCK_TASK_FEATURE_SYSTEM_INFO);

            // Nyx is the home screen, whatever else gets installed.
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

    /**
     * Give up device ownership: the phone becomes an ordinary phone with Nyx as an ordinary app, and can then
     * be factory-reset from Settings. Since v0.2 is not testOnly, this is the only way short of a reset.
     */
    static boolean release(Context c) {
        if (!isOwner(c)) return false;
        DevicePolicyManager dpm = c.getSystemService(DevicePolicyManager.class);
        ComponentName a = admin(c);
        try {
            dpm.setKeyguardDisabled(a, false);
            dpm.clearPackagePersistentPreferredActivities(a, c.getPackageName());
            dpm.setLockTaskPackages(a, new String[0]);
            dpm.setSystemUpdatePolicy(a, null);
        } catch (RuntimeException e) {
            Log.w(TAG, "release: undoing policies failed", e);
        }
        dpm.clearDeviceOwnerApp(c.getPackageName());
        Log.i(TAG, "device ownership released");
        return !isOwner(c);
    }
}
