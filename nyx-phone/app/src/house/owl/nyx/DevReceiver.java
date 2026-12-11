package house.owl.nyx;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;

/**
 * Developer commands, from adb only (the receiver requires DUMP, which the shell has and apps don't):
 *   adb shell am broadcast -n house.owl.nyx/.DevReceiver -a house.owl.nyx.DEV --es cmd unlock
 * unlock: leave kiosk mode and open Settings (pressing Home locks it again)
 * lock:   back to the face, in kiosk mode
 * apply:  run the owner setup again
 * The same commands come over the LAN as POST /admin/dev (see ApiServer).
 */
public class DevReceiver extends BroadcastReceiver {
    @Override
    public void onReceive(Context c, Intent intent) {
        String cmd = intent.getStringExtra("cmd");
        if ("apply".equals(cmd)) {
            Owner.apply(c);
            return;
        }
        if ("unlock".equals(cmd) || "lock".equals(cmd)) run(c, cmd);
    }

    /** unlock or lock: handled by HomeActivity, which owns lock task. */
    static void run(Context c, String cmd) {
        c.startActivity(new Intent(c, HomeActivity.class)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                .putExtra(HomeActivity.EXTRA_DEV, cmd));
    }
}
