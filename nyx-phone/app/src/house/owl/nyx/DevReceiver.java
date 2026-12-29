package house.owl.nyx;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.util.Log;

/**
 * Developer commands, from adb only (the receiver requires DUMP, which the shell has and apps don't):
 *   adb shell am broadcast -n house.owl.nyx/.DevReceiver -a house.owl.nyx.DEV --es cmd unlock
 * unlock: leave kiosk mode and open Settings (pressing Home locks it again)
 * lock:   back to the face, in kiosk mode
 * apply:  run the owner setup again
 * handover (with --es to PACKAGE/.RECEIVER): gives the phone to another app, with her alarms (Owner.handOver); adb only
 * ready: before she gets the phone back (Owner.adminOn), then `dpm set-active-admin`; adb only
 * show (with --es pkg PACKAGE): the app she hid after a handover is there again, to give the phone back to; adb only
 * The other commands come over the LAN as POST /admin/dev (see ApiServer).
 */
public class DevReceiver extends BroadcastReceiver {
    @Override
    public void onReceive(Context c, Intent intent) {
        String cmd = intent.getStringExtra("cmd");
        if ("apply".equals(cmd)) {
            Owner.apply(c);
            return;
        }
        if ("handover".equals(cmd)) {
            android.content.ComponentName to = android.content.ComponentName.unflattenFromString(String.valueOf(intent.getStringExtra("to")));
            String how = to == null ? "to = PACKAGE/.RECEIVER" : Owner.handOver(c, to);
            Log.i(Owner.TAG, "handover: " + how);
            if (isOrderedBroadcast()) setResultData(how);
            return;
        }
        if ("show".equals(cmd)) {
            boolean ok = Owner.isOwner(c) && c.getSystemService(android.app.admin.DevicePolicyManager.class).setApplicationHidden(Owner.admin(c), intent.getStringExtra("pkg"), false);
            if (isOrderedBroadcast()) setResultData(ok ? "ok" : "no");
            return;
        }
        if ("ready".equals(cmd)) {
            Owner.adminOn(c, true);
            if (isOrderedBroadcast()) setResultData("ok");
            return;
        }
        if (("unlock".equals(cmd) || "lock".equals(cmd)) && Site.here(c)) run(c, cmd);
    }

    /** unlock or lock: handled by HomeActivity, which owns lock task. */
    static void run(Context c, String cmd) {
        c.startActivity(new Intent(c, HomeActivity.class)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                .putExtra(HomeActivity.EXTRA_DEV, cmd));
    }
}
