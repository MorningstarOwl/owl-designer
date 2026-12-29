package house.owl.nyx;

import android.app.admin.DeviceAdminReceiver;
import android.content.Context;
import android.content.Intent;

/** The device-admin component that `dpm set-device-owner` names. */
public class NyxAdminReceiver extends DeviceAdminReceiver {
    @Override
    public void onEnabled(Context c, Intent intent) {
        if (Site.ready(c)) Owner.apply(c);
    }

    /** Another app handed the phone (back) to her. */
    @Override
    public void onTransferOwnershipComplete(Context c, android.os.PersistableBundle along) {
        Owner.takeOver(c, along);
    }
}
