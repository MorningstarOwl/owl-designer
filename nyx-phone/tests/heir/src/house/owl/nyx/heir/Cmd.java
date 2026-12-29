package house.owl.nyx.heir;

import android.app.admin.DevicePolicyManager;
import android.content.BroadcastReceiver;
import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.os.PersistableBundle;

/** ready: may be made an administrator again. unhide: shows the old app again (then its own "ready" and `dpm set-active-admin` makes it an administrator). back: gives it the phone. */
public class Cmd extends BroadcastReceiver {
    @Override
    public void onReceive(Context c, Intent in) {
        DevicePolicyManager dpm = c.getSystemService(DevicePolicyManager.class);
        ComponentName old = ComponentName.unflattenFromString(c.getSharedPreferences("heir", 0).getString("from", "x/y"));
        String how;
        try {
            if ("unhide".equals(in.getStringExtra("cmd"))) {
                how = "shown: " + dpm.setApplicationHidden(Admin.me(c), old.getPackageName(), false);
            } else if ("ready".equals(in.getStringExtra("cmd"))) {
                Admin.on(c, true);
                how = "ok";
            } else {
                PersistableBundle along = new PersistableBundle();
                along.putString("from", Admin.me(c).flattenToString());
                along.putString("timers", c.getSharedPreferences("heir", 0).getString("timers", null));
                dpm.transferOwnership(Admin.me(c), old, along);
                how = Admin.owner(c) ? "still mine" : "ok";
                if (how.equals("ok")) Admin.on(c, false);
            }
        } catch (RuntimeException e) {
            how = "failed: " + e.getMessage();
        }
        if (isOrderedBroadcast()) setResultData(how);
    }
}
