package house.owl.nyx.personal;

import android.Manifest;
import android.app.role.RoleManager;
import android.content.Context;
import android.content.pm.PackageManager;

import java.io.File;

/** What she needs, and whether she has it: for her setup page, and for the one card on Today that says something is wrong. */
final class Health {
    static final String[] NEEDS = {Manifest.permission.RECORD_AUDIO, Manifest.permission.READ_CONTACTS, Manifest.permission.CALL_PHONE,
            Manifest.permission.READ_PHONE_STATE, Manifest.permission.READ_SMS, Manifest.permission.SEND_SMS, Manifest.permission.READ_CALENDAR, Manifest.permission.WRITE_CALENDAR,
            Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.ACCESS_COARSE_LOCATION};
    static final String HERMES = "hermes", GMAIL = "gmail", HOUSE = "house";

    private Health() {
    }

    static int missing(Context c) {
        int n = 0;
        for (String s : NEEDS) if (c.checkSelfPermission(s) != PackageManager.PERMISSION_GRANTED) n++;
        return n;
    }

    static boolean hears(Context c) {
        return c.checkSelfPermission(Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED;
    }

    static boolean assistant(Context c) {
        return c.getSystemService(RoleManager.class).isRoleHeld(RoleManager.ROLE_ASSISTANT);
    }

    static boolean voice(Context c) {
        return new File(Voice.folder(c), "model.fp32.onnx").canRead();
    }

    /** A connection was refused, or works again: remembered, for you may not have been looking. Never why, beyond that. */
    static void refused(Context c, String what, boolean refused) {
        if (refused(c, what) != refused) c.getSharedPreferences("health", 0).edit().putBoolean(what, refused).apply();
    }

    static boolean refused(Context c, String what) {
        return c.getSharedPreferences("health", 0).getBoolean(what, false);
    }

    /** How many things on her setup page need you. */
    static int problems(Context c) {
        return (missing(c) > 0 && !StartActivity.without(c, "all") ? 1 : 0) + (assistant(c) || StartActivity.without(c, "role") ? 0 : 1) + (voice(c) || StartActivity.without(c, "voice") || Fetch.state(c, Fetch.VOICE).going() ? 0 : 1) + (Hermes.lost(c) || Hermes.ready(c) && refused(c, HERMES) ? 1 : 0) + (Gmail.ready(c) && refused(c, GMAIL) ? 1 : 0) + (House.ready(c) && refused(c, HOUSE) ? 1 : 0) + (own(c) != null ? 1 : 0);
    }

    /** A company that didn't take your key, or null. */
    static String own(Context c) {
        for (String who : house.owl.nyx.brain.CloudWords.ALL) if (Cloud.ready(c, who) && refused(c, who)) return who;
        return null;
    }
}
