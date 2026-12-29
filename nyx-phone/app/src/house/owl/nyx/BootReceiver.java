package house.owl.nyx;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;

/** After a boot or an update of the app: owner setup, the service, and the face. */
public class BootReceiver extends BroadcastReceiver {
    @Override
    public void onReceive(Context c, Intent intent) {
        if (!Site.here(c) || house.owl.nyx.brain.Timers.standingDown(c)) return;     // another app has the phone (Owner.handOver)
        Owner.apply(c);
        NyxService.start(c);
        Intent home = new Intent(c, HomeActivity.class).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
        try {
            c.startActivity(home);   // a device owner may start activities from the background
        } catch (RuntimeException ignored) {
            // the system's own HOME launch brings her up anyway
        }
    }
}
