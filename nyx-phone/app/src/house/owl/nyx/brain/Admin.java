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
                java.util.List<Move> ms = Mind.get(ctx).route(arg, false);
                return "{\"moves\":" + Rules.json(ms) + ",\"ms\":" + (android.os.SystemClock.elapsedRealtime() - t0) + "}";
            }
            case "test": {
                // the exit test's route: test memory, kept between lines; "test reset" empties it
                if (arg.equals("reset")) {
                    Memory.test(ctx).forgetAll();
                    return "{\"ok\":true}";
                }
                long t0 = android.os.SystemClock.elapsedRealtime();
                java.util.List<Move> ms = Mind.get(ctx).route(arg, true);
                return "{\"moves\":" + Rules.json(ms) + ",\"ms\":" + (android.os.SystemClock.elapsedRealtime() - t0) + "}";
            }
            case "memory": {
                Memory mem = Memory.get(ctx);
                if (arg.startsWith("recall ")) return "{\"found\":" + new org.json.JSONArray(mem.recall(arg.substring(7), 5)) + "}";
                return "{\"facts\":" + mem.count() + "}";
            }
            case "timers":
                if (arg.equals("hush")) Timers.get(ctx).hush();
                return "{\"timers\":" + Timers.get(ctx).json() + "}";
            case "lines":
                Lines.reload();
                return "{\"ok\":true}";
            default:
                return "{\"error\":" + Json.str("cmd = status, ask, route, test (reset), memory [recall Q], timers [hush] or lines (reload)") + "}";
        }
    }
}
