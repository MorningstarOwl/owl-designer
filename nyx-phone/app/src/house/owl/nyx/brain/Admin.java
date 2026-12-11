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
            case "route": {
                // the first moves for a sentence, decided but not done (the exit test)
                if (arg.isEmpty()) return "{\"error\":\"arg = what she hears\"}";
                long t0 = android.os.SystemClock.elapsedRealtime();
                java.util.List<Move> ms = Mind.get(ctx).route(arg);
                return "{\"moves\":" + Rules.json(ms) + ",\"ms\":" + (android.os.SystemClock.elapsedRealtime() - t0) + "}";
            }
            case "timers":
                if (arg.equals("hush")) Timers.get(ctx).hush();
                return "{\"timers\":" + Timers.get(ctx).json() + "}";
            case "lines":
                Lines.reload();
                return "{\"ok\":true}";
            default:
                return "{\"error\":" + Json.str("cmd = status, ask, route, timers [hush] or lines (reload)") + "}";
        }
    }
}
