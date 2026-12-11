package house.owl.nyx.brain;

import android.content.Context;

import house.owl.nyx.Json;
import house.owl.nyx.voice.Conductor;

/** POST /admin/brain?cmd=…&arg=… (`tools/nyx brain`): her mind's test and inspection commands. */
public final class Admin {
    private Admin() {
    }

    public static String handle(Context ctx, String cmd, String arg) throws Exception {
        switch (cmd) {
            case "status":
                return "{\"mind\":{\"ok\":true}}";
            case "ask": {
                if (arg.isEmpty()) return "{\"error\":\"arg = what she hears\"}";
                Conductor c = Conductor.get();
                if (c == null) return "{\"error\":\"the conductor isn't running\"}";
                return "{\"turn\":" + c.ask(arg) + "}";
            }
            default:
                return "{\"error\":" + Json.str("cmd = status or ask") + "}";
        }
    }
}
