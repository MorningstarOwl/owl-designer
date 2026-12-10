package house.owl.nyx;

import android.app.PendingIntent;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.pm.PackageInstaller;
import android.util.Log;

import java.io.File;
import java.io.FileInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;

/**
 * Silent APK installs through PackageInstaller. As the device owner Nyx needs no confirmation, so the house
 * can update her (or install a helper app) over the LAN. The result is kept in preferences, because a
 * self-update kills this process before the answer comes back.
 */
final class Installer {
    private static final String PREFS = "installer";

    private Installer() {}

    static int install(Context c, File apk) throws IOException {
        PackageInstaller pi = c.getPackageManager().getPackageInstaller();
        PackageInstaller.SessionParams p = new PackageInstaller.SessionParams(
                PackageInstaller.SessionParams.MODE_FULL_INSTALL);
        p.setRequireUserAction(PackageInstaller.SessionParams.USER_ACTION_NOT_REQUIRED);
        p.setSize(apk.length());
        int id = pi.createSession(p);
        try (PackageInstaller.Session s = pi.openSession(id)) {
            try (InputStream in = new FileInputStream(apk); OutputStream out = s.openWrite("base.apk", 0, apk.length())) {
                byte[] buf = new byte[1 << 20];
                int n;
                while ((n = in.read(buf)) > 0) out.write(buf, 0, n);
                s.fsync(out);
            }
            record(c, id, "committing", null);
            Intent done = new Intent(c, InstallReceiver.class).putExtra("session", id);
            PendingIntent pend = PendingIntent.getBroadcast(c, id, done,
                    PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_MUTABLE);
            s.commit(pend.getIntentSender());
        } catch (IOException | RuntimeException e) {
            pi.abandonSession(id);
            record(c, id, "failed", String.valueOf(e));
            throw e;
        }
        Log.i(Owner.TAG, "install session " + id + " committed");
        return id;
    }

    static void record(Context c, int session, String state, String message) {
        c.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
                .putInt("session", session)
                .putString("state", state)
                .putString("message", message)
                .putLong("at", System.currentTimeMillis())
                .commit();
    }

    static String lastResult(Context c) {
        SharedPreferences sp = c.getSharedPreferences(PREFS, Context.MODE_PRIVATE);
        return "{\"session\":" + sp.getInt("session", -1)
                + ",\"state\":" + Json.str(sp.getString("state", "none"))
                + ",\"message\":" + Json.str(sp.getString("message", null))
                + ",\"at_ms\":" + sp.getLong("at", 0)
                + ",\"version\":" + Json.str(Health.version(c)) + "}";
    }
}
