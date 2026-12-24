package house.owl.nyxprobe;

import android.content.Context;
import android.util.Log;

import org.json.JSONObject;

import java.io.File;
import java.io.FileWriter;
import java.nio.file.Files;
import java.time.LocalDateTime;
import java.time.temporal.ChronoUnit;
import java.util.List;

/**
 * The answers: one JSON line per fact in files/results.jsonl, fetched with ../tools or `adb shell run-as`.
 * Never a message's words, a phone number, a transcript or a location.
 */
final class Log0 {
    static final String TAG = "NyxProbe";

    private Log0() {
    }

    static synchronized void put(Context c, int question, String what, Object... kv) {
        try {
            JSONObject o = new JSONObject();
            o.put("at", LocalDateTime.now().truncatedTo(ChronoUnit.MILLIS).toString());
            o.put("q", question);
            o.put("what", what);
            for (int i = 0; i + 1 < kv.length; i += 2) o.put((String) kv[i], kv[i + 1] == null ? JSONObject.NULL : kv[i + 1]);
            Log.i(TAG, o.toString());
            try (FileWriter w = new FileWriter(file(c), true)) {
                w.write(o + "\n");
            }
        } catch (Exception e) {
            Log.e(TAG, "couldn't log " + what, e);
        }
    }

    static File file(Context c) {
        return new File(c.getApplicationContext().getFilesDir(), "results.jsonl");
    }

    static synchronized String tail(Context c, int lines) {
        try {
            List<String> all = Files.readAllLines(file(c).toPath());
            return String.join("\n\n", all.subList(Math.max(0, all.size() - lines), all.size()));
        } catch (Exception e) {
            return "No results yet.";
        }
    }
}
