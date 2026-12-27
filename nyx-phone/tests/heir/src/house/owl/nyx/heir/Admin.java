package house.owl.nyx.heir;

import android.app.admin.DeviceAdminReceiver;
import android.app.admin.DevicePolicyManager;
import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.content.pm.PackageManager;
import android.os.Handler;
import android.os.Looper;
import android.os.PersistableBundle;
import android.util.Log;

/** Takes the phone over the way the merged app will: Home, the lock, and the old app hidden with its data kept. */
public class Admin extends DeviceAdminReceiver {
    static final String TAG = "NyxHeir";

    static ComponentName me(Context c) {
        return new ComponentName(c, Admin.class);
    }

    static boolean owner(Context c) {
        return c.getSystemService(DevicePolicyManager.class).isDeviceOwnerApp(c.getPackageName());
    }

    /** Off once the phone is given away, or Android won't hide this app (Owner.adminOn in the kiosk says why). */
    static void on(Context c, boolean on) {
        c.getPackageManager().setComponentEnabledSetting(me(c), on ? PackageManager.COMPONENT_ENABLED_STATE_DEFAULT
                : PackageManager.COMPONENT_ENABLED_STATE_DISABLED, PackageManager.DONT_KILL_APP);
    }

    /** Again until it works, as the kiosk does it (Owner.hide says why). */
    private static void hide(Context c, String pkg, int tries) {
        new Handler(Looper.getMainLooper()).postDelayed(() -> {
            if (!owner(c)) return;
            DevicePolicyManager dpm = c.getSystemService(DevicePolicyManager.class);
            dpm.setApplicationHidden(me(c), pkg, false);
            dpm.setApplicationHidden(me(c), pkg, true);
            boolean hidden = dpm.isApplicationHidden(me(c), pkg);
            Log.i(TAG, pkg + " hidden: " + hidden);
            if (!hidden && tries < 20) hide(c, pkg, tries + 1);
        }, 4000);
    }

    @Override
    public void onTransferOwnershipComplete(Context c, PersistableBundle along) {
        DevicePolicyManager dpm = c.getSystemService(DevicePolicyManager.class);
        ComponentName from = ComponentName.unflattenFromString(along.getString("from"));
        c.getSharedPreferences("heir", 0).edit().putString("from", along.getString("from"))
                .putString("timers", along.getString("timers")).commit();
        dpm.setLockTaskPackages(me(c), new String[]{c.getPackageName()});
        dpm.clearPackagePersistentPreferredActivities(me(c), from.getPackageName());
        IntentFilter home = new IntentFilter(Intent.ACTION_MAIN);
        home.addCategory(Intent.CATEGORY_HOME);
        home.addCategory(Intent.CATEGORY_DEFAULT);
        dpm.addPersistentPreferredActivity(me(c), home, new ComponentName(c, Home.class));
        c.startActivity(new Intent(c, Home.class).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
        hide(c, from.getPackageName(), 0);
        Log.i(TAG, "the heir has the phone; timers " + along.getString("timers"));
    }
}
