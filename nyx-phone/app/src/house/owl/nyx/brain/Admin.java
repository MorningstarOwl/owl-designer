package house.owl.nyx.brain;

import android.content.Context;

import house.owl.nyx.Json;
import house.owl.nyx.voice.Conductor;

/** POST /admin/brain?cmd=…&arg=… (`tools/nyx brain`): her mind's test and inspection commands. */
public final class Admin {
    private Admin() {
    }

    static final String[] OFFLINE_ASK = {
            "Who won the Broncos game last night?",
            "Write me a short poem about owls.",
            "What time is it?",
            "Tell me a joke.",
    };

    @SuppressWarnings("deprecation")
    private static void offline(Context ctx, Conductor c, java.io.File out) {
        android.net.wifi.WifiManager wm = ctx.getSystemService(android.net.wifi.WifiManager.class);
        BigBrain bb = BigBrain.get(ctx);
        StringBuilder turns = new StringBuilder();
        String error = null;
        boolean wentDark = false;
        try {
            if (!wm.setWifiEnabled(false)) error = "wifi off refused";
            long until = android.os.SystemClock.elapsedRealtime() + 20000;
            while (bb.online() && android.os.SystemClock.elapsedRealtime() < until) android.os.SystemClock.sleep(250);
            wentDark = !bb.online();
            android.os.SystemClock.sleep(1500);
            for (String q : OFFLINE_ASK) {
                if (turns.length() > 0) turns.append(',');
                turns.append("{\"say\":").append(Json.str(q)).append(",\"turn\":").append(c.ask(q)).append('}');
                android.os.SystemClock.sleep(1000);
            }
        } catch (Exception e) {
            error = String.valueOf(e);
        } finally {
            wm.setWifiEnabled(true);
        }
        String json = "{\"went_dark\":" + wentDark + ",\"error\":" + (error == null ? "null" : Json.str(error))
                + ",\"turns\":[" + turns + "]}";
        try (java.io.FileOutputStream f = new java.io.FileOutputStream(out)) {
            f.write(json.getBytes("UTF-8"));
        } catch (java.io.IOException ignored) {
        }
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
            case "escalations":
                return "{\"escalations\":" + BigBrain.get(ctx).recent(arg.isEmpty() ? 10 : Integer.parseInt(arg.trim())) + "}";
            case "big": {
                // for tests: which routes the big brain tries ("lan", "none")
                BigBrain bb = BigBrain.get(ctx);
                if (!arg.isEmpty()) bb.setRoutes(arg);
                return "{\"routes\":" + new org.json.JSONArray(bb.routes()) + ",\"online\":" + bb.online()
                        + ",\"configured\":" + bb.configured() + "}";
            }
            case "offline": {
                // Wi-Fi off, a few questions asked out loud, Wi-Fi back on: the admin API is dark meanwhile,
                // so it runs on the phone and leaves its results in files/offline-test.json ("offline result")
                java.io.File out = new java.io.File(ctx.getFilesDir(), "offline-test.json");
                if (arg.equals("result")) return out.isFile() ? new String(java.nio.file.Files.readAllBytes(out.toPath()), "UTF-8") : "{\"error\":\"no run yet\"}";
                Conductor c = Conductor.get();
                if (c == null) return "{\"error\":\"the conductor isn't running\"}";
                out.delete();
                Thread t = new Thread(() -> offline(ctx, c, out), "nyx-offline-test");
                t.start();
                return "{\"started\":true,\"back_in_s\":90}";
            }
            case "primary": {
                // "on": the big brain answers by default (the local model only picks phone tools, and answers offline);
                // "off": the Phase 4 order, the local model answers and escalates
                BigBrain bb = BigBrain.get(ctx);
                if (arg.equals("on") || arg.equals("off")) bb.primary = arg.equals("on");
                return "{\"big_primary\":" + bb.primary + "}";
            }
            case "timers":
                // tests: pace SNOOZE_S RING_S VOLUME (0 0 -1 = as usual), in SECONDS, alarm HH:MM DAYS (AlarmTimes' bits), remove ID
                if (arg.equals("hush")) Timers.get(ctx).hush();
                else if (arg.equals("snooze")) Timers.get(ctx).snooze();
                else if (arg.equals("quiet")) Timers.get(ctx).quiet();
                else if (arg.startsWith("pace ")) {
                    String[] p = arg.split("\\s+");
                    Timers.get(ctx).pace(Integer.parseInt(p[1]), Integer.parseInt(p[2]), Float.parseFloat(p[3]));
                } else if (arg.startsWith("alarm ")) {
                    String[] p = arg.split("\\s+");
                    java.time.LocalTime at = java.time.LocalTime.parse(p[1]);
                    Timers.get(ctx).setAlarm(0, at.getHour() * 60 + at.getMinute(), Integer.parseInt(p[2]));
                } else if (arg.startsWith("in ")) {          // an alarm that many seconds from now
                    Timers.get(ctx).add("alarm", System.currentTimeMillis() + Integer.parseInt(arg.substring(3).trim()) * 1000L, 0, "");
                } else if (arg.startsWith("remove ")) Timers.get(ctx).remove(Integer.parseInt(arg.substring(7).trim()));
                return "{\"timers\":" + Timers.get(ctx).json() + "}";
            case "lines":
                Lines.reload();
                return "{\"ok\":true}";
            default:
                return "{\"error\":" + Json.str("cmd = status, ask, route, test (reset), memory [recall Q], escalations [N], big [ROUTES], primary [on|off], offline [result], timers [hush|snooze|quiet|pace SNOOZE_S RING_S VOLUME|alarm HH:MM DAYS|remove ID] or lines (reload)") + "}";
        }
    }
}
