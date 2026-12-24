package house.owl.nyx.personal;

import android.content.Context;
import android.util.Log;

import org.json.JSONObject;

import java.io.File;
import java.io.FileWriter;
import java.time.LocalDateTime;
import java.time.temporal.ChronoUnit;

/**
 * What she did and how long it took, one JSON line each in files/journal.jsonl. Never what was said, a message, a name,
 * a number or a place.
 */
final class Journal {
    static final String TAG = "NyxPersonal";
    private static final long KEEP = 1_000_000;

    private Journal() {
    }

    static synchronized void put(Context c, String what, Object... kv) {
        try {
            JSONObject o = new JSONObject();
            o.put("at", LocalDateTime.now().truncatedTo(ChronoUnit.MILLIS).toString());
            o.put("what", what);
            for (int i = 0; i + 1 < kv.length; i += 2) o.put((String) kv[i], kv[i + 1] == null ? JSONObject.NULL : kv[i + 1]);
            Log.i(TAG, o.toString());
            File f = new File(c.getApplicationContext().getFilesDir(), "journal.jsonl");
            if (f.length() > KEEP) {
                //noinspection ResultOfMethodCallIgnored
                f.renameTo(new File(f.getPath() + ".old"));
            }
            try (FileWriter w = new FileWriter(f, true)) {
                w.write(o + "\n");
            }
        } catch (Exception e) {
            Log.e(TAG, "couldn't log " + what, e);
        }
    }
}
