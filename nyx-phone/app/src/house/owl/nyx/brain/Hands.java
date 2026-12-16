package house.owl.nyx.brain;

import android.app.admin.DevicePolicyManager;
import android.content.ComponentName;
import android.content.Context;
import android.hardware.camera2.CameraCharacteristics;
import android.hardware.camera2.CameraManager;
import android.media.AudioManager;
import android.provider.Settings;
import android.util.Log;

import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.LocalTime;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * Her hands: what a move does, and the line she says about it. Reflex tools run here without a model (plan.md §3,
 * tier 1). Every result says what really happened: she never claims an action that didn't run.
 */
public final class Hands {
    private final Context ctx;
    private final Lines lines;

    public Hands(Context c) {
        ctx = c.getApplicationContext();
        lines = Lines.get(ctx);
    }

    /** What a move did. */
    public static final class Done {
        public String say = "";
        public boolean ok = true;
        public String fact = "";            // for the log (and the model, when it called the tool)

        Done(String say) {
            this.say = say;
        }

        Done fail(String fact) {
            ok = false;
            this.fact = fact;
            return this;
        }
    }

    /** True for the tools this tier runs itself (the rest go to the model or the big brain). */
    public static boolean reflex(String tool) {
        switch (tool) {
            case "get_time":
            case "timer":
            case "alarm":
            case "flashlight":
            case "set_volume":
            case "set_brightness":
            case "look":
            case "read_text":
            case "ha_call":
            case "ha_state":
            case "weather":
            case "remember":
            case "recall":
                return true;
            default:
                return false;
        }
    }

    public Done run(Move m, String heard) {
        try {
            switch (m.tool) {
                case "get_time":
                    return time(heard);
                case "timer":
                    return timer(m);
                case "alarm":
                    return alarm(m);
                case "flashlight":
                    return flashlight(Boolean.TRUE.equals(m.args.get("on")) || "true".equals(m.str("on")));
                case "set_volume":
                    return volume(m);
                case "set_brightness":
                    return brightness(m);
                case "ha_call":
                    return haCall(m, clause(m, heard));
                case "ha_state":
                    return haState(clause(m, heard));
                case "weather":
                    return weather(m, heard);
                case "remember":
                    return remember(m, heard);
                case "recall":
                    return recall(m, heard);
                case "look":
                case "read_text":
                    return new Done(lines.pick("eyes_not_yet")).fail("the camera tools come in Phase 5");
                default:
                    return new Done(lines.pick("not_yet")).fail("no tool " + m.tool + " yet");
            }
        } catch (RuntimeException e) {
            Log.w(Mind.TAG, "tool " + m.tool + " failed", e);
            return new Done(lines.pick("not_yet")).fail(m.tool + " failed: " + e.getMessage());
        }
    }

    // ------------------------------------------------------------------ the clock

    Done time(String heard) {
        String h = heard.toLowerCase(Locale.US);
        LocalDateTime now = LocalDateTime.now();
        boolean date = h.matches(".*\\b(?:date|day|today|month|year|weekend|weekday)\\b.*") && !h.contains("time");
        Done d = date ? new Done(lines.pick("date", "date", Say.date(now.toLocalDate())))
                : new Done(lines.pick("time", "time", Say.clock(now.toLocalTime())));
        d.fact = now.toString();
        return d;
    }

    // ------------------------------------------------------------------ timers and alarms

    Done timer(Move m) {
        Timers t = Timers.get(ctx);
        String action = m.str("action");
        String label = m.str("label");
        if ("set".equals(action)) {
            Object s = m.args.get("seconds");
            int secs = s instanceof Number ? ((Number) s).intValue() : Integer.parseInt(String.valueOf(s));
            if (secs <= 0 || secs > 24 * 3600) return new Done(lines.pick("not_yet")).fail("bad length " + secs);
            t.add("timer", System.currentTimeMillis() + secs * 1000L, secs, label);
            Done d = label == null || label.isEmpty() ? new Done(lines.pick("timer_set", "len", Say.length(secs)))
                    : new Done(lines.pick("timer_set_label", "len", Say.length(secs), "label", label));
            d.fact = "timer set: " + secs + " s";
            return d;
        }
        List<Timers.Item> all = t.list("timer");
        long now = System.currentTimeMillis();
        Integer length = m.args.get("length") == null ? null : num(m.args.get("length"));
        if ("cancel".equals(action)) {
            if (t.hush() && all.isEmpty()) return new Done(lines.pick("timer_cancel"));
            if (all.isEmpty()) return new Done(lines.pick("timer_none"));
            List<Timers.Item> which = (label == null && length == null) ? all : choose(all, label, length);
            if (which.isEmpty()) return which(all, now);
            for (Timers.Item i : which) t.remove(i.id);
            if (which.size() > 1) return new Done(lines.pick("timer_cancel_many", "n", String.valueOf(which.size())));
            Timers.Item i = which.get(0);
            return new Done(i.label.isEmpty() ? lines.pick("timer_cancel") : lines.pick("timer_cancel_label", "label", i.label));
        }
        if ("pause".equals(action) || "resume".equals(action) || "add".equals(action)) {
            if (all.isEmpty()) return new Done(lines.pick("timer_none"));
            boolean pause = "pause".equals(action), resume = "resume".equals(action);
            List<Timers.Item> pool = new ArrayList<>();
            for (Timers.Item i : all) if (!(pause && i.paused) && !(resume && !i.paused)) pool.add(i);
            if (pool.isEmpty()) return new Done(lines.pick(pause ? "timer_none_running" : "timer_none_paused"));
            List<Timers.Item> which = (label == null && length == null) ? pool : choose(pool, label, length);
            if (which.size() != 1) return which(pool, now);
            Timers.Item i = which.get(0);
            String lab = i.label.isEmpty() ? "" : "_label";
            if (pause) {
                t.pause(i.id);
                return new Done(lines.pick("timer_pause" + lab, "left", Say.left(i.leftMs(now)), "label", i.label));
            }
            if (resume) {
                t.resume(i.id);
                return new Done(lines.pick("timer_resume" + lab, "left", Say.left(i.leftMs(System.currentTimeMillis())),
                        "label", i.label));
            }
            Integer secs = num(m.args.get("seconds"));
            if (secs == null || secs == 0) return new Done(lines.pick("not_yet")).fail("add needs seconds");
            t.addTime(i.id, secs);
            Done d = new Done(lines.pick(secs > 0 ? "timer_add" : "timer_take", "len", Say.length(Math.abs(secs)),
                    "left", Say.left(i.leftMs(System.currentTimeMillis()))));
            d.fact = "timer " + i.id + (secs > 0 ? " +" : " ") + secs + " s";
            return d;
        }
        // list
        if (all.isEmpty()) return new Done(lines.pick("timer_none"));
        if (all.size() == 1) {
            Timers.Item i = all.get(0);
            String left = Say.left(i.leftMs(now)) + (i.paused ? ", paused" : "");
            return new Done(i.label.isEmpty() ? lines.pick("timer_left", "left", left)
                    : lines.pick("timer_left_label", "left", left, "label", i.label));
        }
        return new Done(lines.pick("timer_many", "n", String.valueOf(all.size()), "list", roll(all, now)));
    }

    /** The timers that fit a label and/or a length (as it was set: "the ten minute timer"). */
    private static List<Timers.Item> choose(List<Timers.Item> all, String label, Integer length) {
        List<Timers.Item> out = new ArrayList<>();
        for (Timers.Item i : all) {
            if (label != null && !i.label.equalsIgnoreCase(label)) continue;
            if (length != null && i.seconds != length) continue;
            out.add(i);
        }
        if (out.isEmpty() && all.size() == 1) out.add(all.get(0));   // the only one: what else could they mean
        return out;
    }

    private Done which(List<Timers.Item> all, long now) {
        Done d = new Done(lines.pick("timer_which", "n", String.valueOf(all.size()), "list", roll(all, now)));
        d.fact = "asked which timer: " + all.size() + " fit";
        return d;
    }

    private static String roll(List<Timers.Item> all, long now) {
        StringBuilder b = new StringBuilder();
        for (int k = 0; k < all.size(); k++) {
            Timers.Item i = all.get(k);
            if (k > 0) b.append(k == all.size() - 1 ? ", and " : ", ");
            b.append(i.label.isEmpty() ? "a " + Say.length(i.seconds) + " one" : i.label).append(" with ")
                    .append(Say.left(i.leftMs(now))).append(" left").append(i.paused ? ", paused" : "");
        }
        return b.toString();
    }

    private static Integer num(Object o) {
        if (o == null) return null;
        if (o instanceof Number) return ((Number) o).intValue();
        try {
            return (int) Math.round(Double.parseDouble(String.valueOf(o)));
        } catch (NumberFormatException e) {
            return null;
        }
    }

    Done alarm(Move m) {
        Timers t = Timers.get(ctx);
        String action = m.str("action");
        String at = m.str("time");
        if ("set".equals(action) && at != null) {
            long when = Timers.nextAt(at);
            t.add("alarm", when, 0, "");
            Done d = new Done(lines.pick("alarm_set", "when", Say.when(local(when))));
            d.fact = "alarm set for " + local(when);
            return d;
        }
        List<Timers.Item> all = t.list("alarm");
        if ("cancel".equals(action)) {
            if (t.hush() && all.isEmpty()) return new Done(lines.pick("alarm_cancel_many", "n", "1"));
            if (all.isEmpty()) return new Done(lines.pick("alarm_cancel_none"));
            List<Timers.Item> which = new ArrayList<>();
            if (at != null) for (Timers.Item i : all) if (local(i.at).toLocalTime().equals(LocalTime.parse(at))) which.add(i);
            if (which.isEmpty()) which = all;
            for (Timers.Item i : which) t.remove(i.id);
            if (which.size() > 1) return new Done(lines.pick("alarm_cancel_many", "n", String.valueOf(which.size())));
            return new Done(lines.pick("alarm_cancel", "when", Say.when(local(which.get(0).at))));
        }
        if (all.isEmpty()) return new Done(lines.pick("alarm_none"));
        if (all.size() == 1) return new Done(lines.pick("alarm_list", "when", Say.when(local(all.get(0).at))));
        StringBuilder b = new StringBuilder();
        for (int k = 0; k < all.size(); k++) {
            if (k > 0) b.append(k == all.size() - 1 ? " and " : ", ");
            b.append(Say.when(local(all.get(k).at)));
        }
        return new Done(lines.pick("alarm_many", "n", String.valueOf(all.size()), "list", b.toString()));
    }

    static LocalDateTime local(long epochMs) {
        return LocalDateTime.ofInstant(Instant.ofEpochMilli(epochMs), ZoneId.systemDefault());
    }

    // ------------------------------------------------------------------ the phone's own controls

    Done flashlight(boolean on) {
        CameraManager cm = ctx.getSystemService(CameraManager.class);
        try {
            for (String id : cm.getCameraIdList()) {
                Boolean f = cm.getCameraCharacteristics(id).get(CameraCharacteristics.FLASH_INFO_AVAILABLE);
                Integer facing = cm.getCameraCharacteristics(id).get(CameraCharacteristics.LENS_FACING);
                if (Boolean.TRUE.equals(f) && facing != null && facing == CameraCharacteristics.LENS_FACING_BACK) {
                    cm.setTorchMode(id, on);
                    return new Done(lines.pick(on ? "flash_on" : "flash_off"));
                }
            }
        } catch (Exception e) {
            return new Done(lines.pick("flash_fail")).fail(e.toString());
        }
        return new Done(lines.pick("flash_fail")).fail("no flash");
    }

    /** Her voice plays as voice-communication audio, so its stream is the call stream; music follows along. */
    Done volume(Move m) {
        AudioManager am = ctx.getSystemService(AudioManager.class);
        int level = ((Number) m.args.get("level")).intValue();
        boolean rel = Boolean.TRUE.equals(m.args.get("relative"));
        int[] streams = {AudioManager.STREAM_VOICE_CALL, AudioManager.STREAM_MUSIC};
        int pct = 0;
        for (int s : streams) {
            int max = am.getStreamMaxVolume(s), min = am.getStreamMinVolume(s), cur = am.getStreamVolume(s);
            int now = rel ? (int) Math.round(100.0 * cur / max) + level : level;
            now = Math.max(0, Math.min(100, now));
            int idx = Math.max(min, Math.min(max, (int) Math.round(now * max / 100.0)));
            am.setStreamVolume(s, idx, 0);
            if (s == AudioManager.STREAM_VOICE_CALL) pct = (int) Math.round(100.0 * idx / max);
        }
        Done d = pct >= 100 ? new Done(lines.pick("volume_max")) : new Done(lines.pick("volume", "level", String.valueOf(pct)));
        d.fact = "volume " + pct + "%";
        return d;
    }

    /** The system brightness, through device-owner policy (the face only overrides it at night). */
    Done brightness(Move m) {
        int level = ((Number) m.args.get("level")).intValue();
        boolean rel = Boolean.TRUE.equals(m.args.get("relative"));
        DevicePolicyManager dpm = ctx.getSystemService(DevicePolicyManager.class);
        ComponentName admin = new ComponentName(ctx, house.owl.nyx.NyxAdminReceiver.class);
        int cur = Settings.System.getInt(ctx.getContentResolver(), Settings.System.SCREEN_BRIGHTNESS, 128);
        int pct = rel ? (int) Math.round(cur * 100 / 255.0) + level : level;
        pct = Math.max(5, Math.min(100, pct));
        dpm.setSystemSetting(admin, Settings.System.SCREEN_BRIGHTNESS_MODE, String.valueOf(Settings.System.SCREEN_BRIGHTNESS_MODE_MANUAL));
        dpm.setSystemSetting(admin, Settings.System.SCREEN_BRIGHTNESS, String.valueOf(Math.round(pct * 255 / 100.0)));
        Done d = new Done(lines.pick("brightness", "level", String.valueOf(pct)));
        d.fact = "brightness " + pct + "%";
        return d;
    }

    // ------------------------------------------------------------------ her memory

    Done remember(Move m, String heard) {
        String fact = m.str("fact");
        if (fact == null || fact.isBlank()) fact = Rules.clean(heard);
        fact = fact.replaceAll("[.!?]+$", "").trim();
        Memory.get(ctx).remember(fact);
        Done d = new Done(lines.pick("remember_ok", "fact", Memory.toYou(fact)));
        d.fact = "remembered: " + fact;
        return d;
    }

    Done recall(Move m, String heard) {
        String q = m.str("query");
        List<String> found = Memory.get(ctx).recall(q == null || q.isBlank() ? heard : q + " " + heard, 1);
        if (found.isEmpty()) return new Done(lines.pick("recall_none")).fail("recall: nothing for " + q);
        Done d = new Done(lines.pick("recall_found", "fact", Memory.toYou(found.get(0))));
        d.fact = "recalled: " + found.get(0);
        return d;
    }

    // ------------------------------------------------------------------ the house

    private House house;

    private synchronized House house() {
        if (house == null) house = new House(ctx);
        return house;
    }

    /**
     * What HA's own intent handler hears: a rule's move carries its own clause in `entity`, so "turn off the
     * kitchen lights and set an alarm for 6" sends HA only the lights; the model's moves name a device, so HA hears
     * the whole sentence.
     */
    private static String clause(Move m, String heard) {
        String e = m.str("entity");
        return "rule".equals(m.by) && e != null && !e.isBlank() ? e : heard;
    }

    /** Done.ok = false with fact "house: not found" when HA can't resolve it (Mind gives it to the big brain). */
    Done haCall(Move m, String heard) {
        Object pct = m.args.get("brightness_pct");
        House.Result r = house().control(heard, m.str("action"), pct instanceof Number ? ((Number) pct).intValue() : null);
        if (r.unreachable) return new Done(lines.pick("house_unreachable")).fail("house: unreachable (" + r.code + ")");
        if (!r.ok) return new Done(lines.pick("house_unknown")).fail("house: not found (" + r.code + ": " + r.speech + ")");
        // several at once in one area: "the kitchen lights", not "4 of them"
        String what = r.names.size() > 2 && r.areas.size() == 1
                ? "the " + r.areas.get(0).toLowerCase(java.util.Locale.US) + " lights are" : what(r.names);
        String action = m.str("action");
        Done d;
        if (what.isEmpty()) d = new Done(lines.pick("house_done"));
        else if ("set_brightness".equals(action) && m.args.get("brightness_pct") != null)
            d = new Done(lines.pick("house_set", "what", what, "pct", String.valueOf(m.args.get("brightness_pct"))));
        else d = new Done(lines.pick("turn_off".equals(action) ? "house_off" : "house_on", "what", what));
        d.fact = "house: " + r.speech + " " + r.names;
        return d;
    }

    Done haState(String heard) {
        House h = house();
        House.Result r = new House.Result();
        if (heard.toLowerCase(java.util.Locale.US).matches(".*\\b(?:temperature|how (?:hot|cold|warm|chilly|humid)|humid|humidity)\\b.*")) {
            String v = h.reading(heard, r);
            if (v != null) {
                Done d = new Done(lines.pick("reading", "value", v, "room", r.names.get(0).toLowerCase(java.util.Locale.US)));
                d.fact = "house: " + r.names.get(0) + " " + v;
                return d;
            }
            if (r.unreachable) return new Done(lines.pick("house_unreachable")).fail("house: unreachable (" + r.code + ")");
        }
        r = h.conversation(heard);
        if (r.unreachable) return new Done(lines.pick("house_unreachable")).fail("house: unreachable (" + r.code + ")");
        if (!r.ok) return new Done(lines.pick("house_unknown")).fail("house: not found (" + r.code + ": " + r.speech + ")");
        String sp = r.speech.trim();
        Done d;
        if (sp.matches("(?i)^yes\\b.*")) {
            // HA names the ones that are on after "Yes, "
            String on = sp.replaceFirst("(?i)^yes[,.]?\\s*", "").replaceAll("[.!]+$", "");
            List<String> names = on.isEmpty() ? r.names : java.util.Arrays.asList(on.split("\\s*(?:,|\\band\\b)\\s*"));
            d = new Done(lines.pick("state_yes", "what", what(names)));
        }
        else if (sp.matches("(?i)^no\\b.*")) d = new Done(lines.pick("state_no"));
        else d = new Done(lines.pick("house_says", "speech", sp.replaceAll("[.!]+$", "")));
        d.fact = "house: " + sp;
        return d;
    }

    /** "the kitchen main lights are" / "the living room accent light is": names as she says them. */
    static String what(List<String> names) {
        if (names.isEmpty()) return "";
        List<String> ns = new ArrayList<>();
        for (String n : names) ns.add(n.toLowerCase(java.util.Locale.US));
        String list = ns.size() == 1 ? ns.get(0) : ns.size() == 2 ? ns.get(0) + " and " + ns.get(1)
                : ns.size() + " of them";
        boolean plural = ns.size() > 1 || ns.get(0).endsWith("s");
        return (ns.size() > 2 ? "" : "the ") + list + (plural ? " are" : " is");
    }

    Done weather(Move m, String heard) {
        String when = m.str("when") == null ? "now" : m.str("when");
        String h = heard.toLowerCase(java.util.Locale.US);
        boolean wet = h.matches(".*\\b(?:rain|raining|rainy|umbrella|snow|snowing|snowy|storm|stormy|wet)\\b.*");
        House.Weather w;
        try {
            w = house().weather(!when.equals("now") || wet);
        } catch (Exception e) {
            return new Done(lines.pick("weather_unreachable")).fail("weather: " + e);
        }
        String say;
        if (when.equals("week") && !w.days.isEmpty()) {
            double mn = 999, mx = -999;
            List<String> wetDays = new ArrayList<>(), snowDays = new ArrayList<>();
            for (int i = 0; i < Math.min(7, w.days.size()); i++) {
                double[] d = w.days.get(i);
                mn = Math.min(mn, d[0]);
                mx = Math.max(mx, d[0]);
                String c = w.dayConditions.get(i);
                if (c.contains("snow")) snowDays.add(i == 0 ? "today" : w.dayNames.get(i));
                else if ((d[2] >= 40) || c.contains("rain") || c.contains("pouring") || c.contains("lightning"))
                    wetDays.add(i == 0 ? "today" : w.dayNames.get(i));
            }
            String wetS = wetDays.isEmpty() && snowDays.isEmpty() ? "and dry all week"
                    : (snowDays.isEmpty() ? "" : "snow " + on(snowDays)) + (!snowDays.isEmpty() && !wetDays.isEmpty() ? ", " : "")
                    + (wetDays.isEmpty() ? "" : "rain " + on(wetDays));
            say = lines.pick("weather_week", "min", r(mn), "max", r(mx), "wet", wetS);
        } else if (!when.equals("now") || (wet && !w.days.isEmpty())) {
            int i = when.equals("tomorrow") ? 1 : 0;
            if (i >= w.days.size()) return new Done(lines.pick("weather_unreachable")).fail("weather: no forecast");
            double[] d = w.days.get(i);
            String cond = House.condition(w.dayConditions.get(i));
            boolean snow = cond.contains("snow");
            String rain = !Double.isNaN(d[2]) && d[2] >= 20 ? ", and a " + r(d[2]) + " percent chance of " + (snow ? "snow" : "rain") : "";
            say = lines.pick("weather_day", "day", i == 0 ? "Today" : "Tomorrow", "cond", cond, "hi", r(d[0]), "lo", r(d[1]), "rain", rain);
            if (wet) say = lines.pick(snow ? "snow_yes" : !Double.isNaN(d[2]) && d[2] >= 40 || cond.contains("rain")
                    || cond.contains("pouring") ? "umbrella_yes" : "umbrella_no") + " " + say;
        } else {
            say = lines.pick("weather_now", "temp", r(w.temp), "cond", House.condition(w.condition));
        }
        Done dn = new Done(say);
        dn.fact = "weather " + when + ": " + w.condition + " " + w.temp;
        return dn;
    }

    private static String r(double v) {
        return Double.isNaN(v) ? "unknown" : String.valueOf(Math.round(v));
    }

    private static String on(List<String> days) {
        return (days.get(0).equals("today") ? "" : "on ") + join(days);
    }

    private static String join(List<String> xs) {
        if (xs.size() == 1) return xs.get(0);
        return String.join(", ", xs.subList(0, xs.size() - 1)) + " and " + xs.get(xs.size() - 1);
    }

    static LocalDate today() {
        return LocalDate.now();
    }
}
