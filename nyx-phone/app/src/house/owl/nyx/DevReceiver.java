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
 */
public class DevReceiver extends BroadcastReceiver {
    @Override
    public void onReceive(Context c, Intent intent) {
        String cmd = intent.getStringExtra("cmd");
        if ("apply".equals(cmd)) {
            Owner.apply(c);
            return;
        }
        if ("unlock".equals(cmd) || "lock".equals(cmd)) {
            c.startActivity(new Intent(c, HomeActivity.class)
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                    .putExtra(HomeActivity.EXTRA_DEV, cmd));
        }
    }
}
