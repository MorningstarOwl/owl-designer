package house.owl.nyx;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageInstaller;
import android.util.Log;

/** Where PackageInstaller reports how an install went. */
public class InstallReceiver extends BroadcastReceiver {
    @Override
    public void onReceive(Context c, Intent i) {
        int session = i.getIntExtra(PackageInstaller.EXTRA_SESSION_ID, i.getIntExtra("session", -1));
        int status = i.getIntExtra(PackageInstaller.EXTRA_STATUS, PackageInstaller.STATUS_FAILURE);
        String msg = i.getStringExtra(PackageInstaller.EXTRA_STATUS_MESSAGE);
        String state;
        if (status == PackageInstaller.STATUS_SUCCESS) {
            state = "installed";
        } else if (status == PackageInstaller.STATUS_PENDING_USER_ACTION) {
            state = "needs_user";   // shouldn't happen for the device owner; nobody is there to tap it
        } else {
            state = "failed";
        }
        Log.i(Owner.TAG, "install session " + session + ": " + state + " " + msg);
        Installer.record(c, session, state, msg);
    }
}
