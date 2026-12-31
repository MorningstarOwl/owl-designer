package house.owl.nyx.brain;

import house.owl.nyx.Site;

import android.app.admin.DevicePolicyManager;
import android.content.ComponentName;
import android.content.Context;
import android.hardware.camera2.CameraCharacteristics;
import android.hardware.camera2.CameraManager;
import android.media.AudioManager;
import android.provider.Settings;
import android.util.Log;

import house.owl.nyx.face.FaceView;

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
            case "clock_mode":
            case "wear":
            case "style":
            case "callme":
            case "voice":
            case "leave_kiosk":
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
                case "leave_kiosk":
                    return Site.leave(ctx) ? new Done("It's on the screen. Tap how you want to leave.") : null;
                case "clock_mode":
                    return clockModeDone(Boolean.TRUE.equals(m.args.get("on")));
                case "wear":
                    return wear(m.str("look"));
                case "style":
                case "callme":
                case "voice":
                    return new Done(Site.restyle(ctx, m));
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
        String action = m.str("action"), at = m.str("time");
        Integer secs = num(m, "seconds"), said = num(m, "days");
        int days = said == null ? 0 : said;
        boolean repeat = Boolean.TRUE.equals(m.args.get("repeat"));
        switch (action == null ? "" : action) {
            case "cant":
                return new Done(lines.pick("alarm_cant"));
            case "need_time":
                return new Done(lines.pick("alarm_need_time"));
            case "snooze":                                   // one that rang is answered before this (Mind.toAlarm)
                return new Done(lines.pick("alarm_snooze_none"));
            case "set":
                if (at != null || secs != null) return setAlarm(t, at, secs, days, repeat);
                return new Done(lines.pick("alarm_need_time"));
            case "change":
                return changeAlarm(t, m, at, days, repeat);
            case "on":
                return alarmOn(t, at, days, repeat);
            case "cancel":
                return cancelAlarm(t, at, days, repeat, Boolean.TRUE.equals(m.args.get("once")));
            default:
        }
        List<Timers.Item> all = t.list("alarm");
        if (days != 0) {                                     // "do I have an alarm tomorrow?"
            LocalDate d = date(days);
            List<Timers.Item> then = new ArrayList<>();
            for (Timers.Item i : all) if (rings(i, d)) then.add(i);
            if (then.isEmpty()) return new Done(lines.pick("alarm_day_none", "day", Say.day(d)));
            StringBuilder b = new StringBuilder();
            for (Timers.Item i : then) b.append(b.length() > 0 ? " and " : "").append(Say.clock(local(i.at).toLocalTime()));
            return new Done(lines.pick("alarm_day", "day", Say.day(d), "list", b.toString()));
        }
        if (all.isEmpty()) return new Done(lines.pick(t.alarms().isEmpty() ? "alarm_none" : "alarm_all_off"));
        if (all.size() == 1) return new Done(lines.pick("alarm_list", "when", when(all.get(0))));
        return many(all);
    }

    private Done setAlarm(Timers t, String at, Integer secs, int days, boolean repeat) {
        List<String> set = new ArrayList<>();
        if (repeat && at != null) {
            int minute = minute(at);
            Timers.Item same = null;
            for (Timers.Item i : t.alarms()) if (i.days == days && i.minute == minute) same = i;      // said twice: still one
            Timers.Item i = t.setAlarm(same == null ? 0 : same.id, minute, days);
            Done d = new Done(lines.pick("alarm_set_repeat", "when", when(i), "day", Say.day(local(i.at).toLocalDate())));
            d.fact = "alarm set for " + when(i) + ", first " + local(i.at);
            return d;
        }
        for (int bit = 1; bit <= 64; bit <<= 1) {            // once on each date said ("this weekend" is two)
            if (days != 0 && (days & bit) == 0) continue;
            long when = secs != null ? System.currentTimeMillis() + secs * 1000L
                    : days == 0 ? Timers.nextAt(at) : AlarmTimes.next(minute(at), bit, System.currentTimeMillis(), ZoneId.systemDefault());
            boolean there = false;
            for (Timers.Item i : t.list("alarm")) there |= i.days == 0 && !i.snooze && i.at == when;
            if (!there) t.add("alarm", when, 0, "");
            set.add(Say.when(local(when)));
            if (days == 0) break;
        }
        Done d = new Done(lines.pick("alarm_set", "when", String.join(" and ", set)));
        d.fact = "alarm set for " + String.join(" and ", set);
        return d;
    }

    /** What to ask before doing `m` (Site.careful), or null: that is only for what reaches far. */
    String ask(Move m, String heard) {
        if (m.tool.equals("ha_call") && "turn_off".equals(m.str("action"))) {
            String reach = Confirm.reach(clause(m, heard));
            return reach == null ? null : lines.pick("confirm_house", "what", reach);
        }
        if (!m.tool.equals("alarm") || !"cancel".equals(m.str("action"))) return null;
        String at = m.str("time");
        Integer said = num(m, "days");
        int days = said == null ? 0 : said;
        Timers t = Timers.get(ctx);
        if (at == null && days == 0 && t.snoozing() != null) return null;           // the one that rang just now
        List<Timers.Item> all = t.list("alarm"), which = new ArrayList<>();
        for (Timers.Item i : all) if (at == null || !i.snooze && i.minute == minute(at)) which.add(i);
        if (days != 0) {                             // only one that repeats on just those days goes; else a day is skipped (cancelAlarm)
            boolean once = Boolean.TRUE.equals(m.args.get("once"));
            which.removeIf(i -> once || i.days != days);
        }
        if (which.isEmpty() && all.size() == 1 && days == 0) which = all;
        if (which.size() > 1) return lines.pick("confirm_alarms", "n", String.valueOf(which.size()), "list", list(which));
        return which.size() == 1 && which.get(0).days != 0 && !which.get(0).snooze ? lines.pick("confirm_repeat", "when", when(which.get(0))) : null;
    }

    private Done cancelAlarm(Timers t, String at, int days, boolean repeat, boolean once) {
        List<Timers.Item> all = t.list("alarm");
        // one that's ringing or snoozing is the one that's meant, not the ones set for other days
        if (at == null && days == 0 && (t.hush() | t.endSnooze())) return new Done(lines.pick("alarm_stop"));
        if (all.isEmpty()) return new Done(lines.pick(t.alarms().isEmpty() ? "alarm_cancel_none" : "alarm_all_off"));
        List<Timers.Item> which = new ArrayList<>();
        for (Timers.Item i : all) if (at == null || !i.snooze && i.minute == minute(at)) which.add(i);
        if (days != 0) {
            List<Timers.Item> same = new ArrayList<>();
            if (!once) for (Timers.Item i : which) if (i.days == days) same.add(i);
            if (same.isEmpty() && !repeat) return skipAlarm(t, all, which, days);
            if (same.isEmpty()) return new Done(lines.pick("alarm_miss", "list", list(all)));
            which = same;
        }
        if (which.isEmpty() && all.size() > 1) return many(all);
        if (which.isEmpty()) which = all;
        String first = when(which.get(0));
        for (Timers.Item i : which) t.cancel(i);
        if (which.size() > 1) return new Done(lines.pick("alarm_cancel_many", "n", String.valueOf(which.size())));
        return new Done(lines.pick(which.get(0).days != 0 && !which.get(0).snooze ? "alarm_cancel_repeat" : "alarm_cancel", "when", first));
    }

    /** "Cancel tomorrow's alarm": one set for that date goes, one that repeats only skips it. */
    private Done skipAlarm(Timers t, List<Timers.Item> all, List<Timers.Item> which, int days) {
        List<String> off = new ArrayList<>();
        Timers.Item kept = null;
        LocalDate d = null;
        for (int bit = 1; bit <= 64; bit <<= 1) {
            if ((days & bit) == 0) continue;
            d = date(bit);
            for (Timers.Item i : which) {
                if (i.snooze || !rings(i, d)) continue;
                off.add(Say.clock(LocalTime.of(i.minute / 60, i.minute % 60)) + " " + Say.day(d));
                if (i.days == 0) t.remove(i.id);
                else {
                    t.skip(i.id, d.toString());
                    kept = i;
                }
            }
        }
        if (off.isEmpty()) {
            return new Done(Integer.bitCount(days) == 1 ? lines.pick("alarm_day_none", "day", Say.day(d))
                    : lines.pick("alarm_miss", "list", list(all)));
        }
        String what = String.join(" and ", off);
        Done done = new Done(kept == null ? lines.pick("alarm_cancel_date", "when", what)
                : lines.pick("alarm_skip", "when", what, "next", Say.when(local(kept.at))));
        done.fact = "no alarm " + what;
        return done;
    }

    private Done alarmOn(Timers t, String at, int days, boolean repeat) {
        List<Timers.Item> off = new ArrayList<>(), match = new ArrayList<>();
        for (Timers.Item i : t.alarms()) {
            if (!i.off && i.skip.isEmpty()) continue;
            off.add(i);
            if ((at == null || i.minute == minute(at)) && (days == 0 || i.days == days || !repeat && (i.days & days) == days)) match.add(i);
        }
        if (match.isEmpty() && at != null) return setAlarm(t, at, null, days, repeat);      // "turn on an alarm for 7"
        if (off.isEmpty()) return new Done(lines.pick("alarm_on_none"));
        if (match.size() != 1) return new Done(lines.pick("alarm_on_which", "list", list(match.isEmpty() ? off : match)));
        Timers.Item i = match.get(0);
        t.setOn(i.id, true);
        return new Done(lines.pick("alarm_on", "when", when(i), "day", Say.day(local(i.at).toLocalDate())));
    }

    private Done changeAlarm(Timers t, Move m, String at, int days, boolean repeat) {
        String from = m.str("from");
        Integer fromDays = num(m, "from_days");
        List<Timers.Item> all = t.alarms(), match = new ArrayList<>();
        for (Timers.Item i : all) {
            if (from != null && i.minute % 720 != minute(from) % 720) continue;
            if (fromDays != null && i.days != fromDays && !(i.days == 0 && rings(i, date(fromDays)))) continue;
            match.add(i);
        }
        if (all.isEmpty()) return new Done(lines.pick("alarm_none"));
        if (match.size() != 1) return new Done(lines.pick("alarm_which", "list", list(match.isEmpty() ? all : match)));
        Timers.Item i = match.get(0);
        int minute = at == null ? i.minute : minute(at);
        // "to eleven" stays in the same half of the day
        if (at != null && Boolean.TRUE.equals(m.args.get("either"))) minute = minute % 720 + (i.minute >= 720 ? 720 : 0);
        String hhmm = String.format(Locale.US, "%02d:%02d", minute / 60, minute % 60);
        if (days != 0 || i.days == 0) {
            LocalDateTime then = local(i.at).toLocalDate().atTime(LocalTime.parse(hhmm));
            int bit = days != 0 ? days : i.off || !then.isAfter(LocalDateTime.now()) ? 0 : AlarmWords.bit(then.toLocalDate());
            if (days == 0 || !repeat) {                      // once: on the date it had, or the one said
                t.remove(i.id);
                return setAlarm(t, hhmm, null, bit, false);
            }
        }
        i = t.setAlarm(i.id, minute, days != 0 ? days : i.days);
        return new Done(lines.pick("alarm_set_repeat", "when", when(i), "day", Say.day(local(i.at).toLocalDate())));
    }

    private static Integer num(Move m, String k) {
        Object o = m.args.get(k);
        return o instanceof Number ? (Integer) ((Number) o).intValue() : null;
    }

    private static int minute(String hhmm) {
        LocalTime t = LocalTime.parse(hhmm);
        return t.getHour() * 60 + t.getMinute();
    }

    /** The first date from today on one of `days`. */
    private static LocalDate date(int days) {
        LocalDate d = LocalDate.now();
        while ((AlarmWords.bit(d) & days) == 0) d = d.plusDays(1);
        return d;
    }

    /** Whether an alarm that's on goes off that day (and hasn't already). */
    private static boolean rings(Timers.Item i, LocalDate d) {
        if (i.snooze || i.days == 0) return local(i.at).toLocalDate().equals(d);
        return (i.days & AlarmWords.bit(d)) != 0 && !i.skip.contains(d.toString())
                && d.atTime(i.minute / 60, i.minute % 60).isAfter(LocalDateTime.now());
    }

    /** "6:30 AM tomorrow", "6:30 AM every weekday". */
    private static String when(Timers.Item i) {
        if (i.snooze || i.days == 0) return Say.when(local(i.at));
        return Say.clock(LocalTime.of(i.minute / 60, i.minute % 60)) + " " + AlarmTimes.spoken(i.days);
    }

    private static String list(List<Timers.Item> all) {
        StringBuilder b = new StringBuilder();
        for (int k = 0; k < all.size(); k++) {
            if (k > 0) b.append(k == all.size() - 1 ? " and " : ", ");
            b.append(when(all.get(k)));
        }
        return b.toString();
    }

    private Done many(List<Timers.Item> all) {
        return new Done(lines.pick("alarm_many", "n", String.valueOf(all.size()), "list", list(all)));
    }

    // ------------------------------------------------------------------ the alarm clock on her screen

    static final class ClockMode {
        boolean on, shown, allowed;
    }

    /** Clock mode on or off (null: only asks), on the screen's own thread. Null if her screen isn't up. */
    static ClockMode clockMode(Boolean on) {
        java.util.function.Function<String, String> hook = FaceView.clockHook;
        if (hook == null) return null;
        java.util.concurrent.FutureTask<String> f = new java.util.concurrent.FutureTask<>(() -> hook.apply(on == null ? "status" : on ? "on" : "off"));
        new android.os.Handler(android.os.Looper.getMainLooper()).post(f);
        try {
            org.json.JSONObject j = new org.json.JSONObject(f.get(3, java.util.concurrent.TimeUnit.SECONDS));
            ClockMode c = new ClockMode();
            c.on = j.getBoolean("on");
            c.shown = !j.getString("show").equals("OFF");
            c.allowed = j.getBoolean("allowed");
            return c;
        } catch (Exception e) {
            Log.w(Mind.TAG, "clock mode", e);
            return null;
        }
    }

    Done clockModeDone(boolean on) {
        ClockMode was = clockMode(null);
        ClockMode c = was == null || on && !was.allowed ? null : clockMode(on);
        if (c == null || c.on != on) return new Done(lines.pick("clock_fail")).fail("clock mode isn't available");
        if (on && !c.shown) return new Done(lines.pick("clock_turn"));          // upright: the clock is a landscape thing
        return new Done(lines.pick(was.on == on ? (on ? "clock_already" : "clock_off_already") : on ? "clock_on" : "clock_off"));
    }

    /** Her gothic look or her usual one (Looks), if the phone has pictures of it. */
    Done wear(String look) {
        try {
            org.json.JSONObject j = new org.json.JSONObject(FaceView.command("look", look));
            if (!j.optBoolean("there")) return new Done(lines.pick("look_fail")).fail("there are no pictures of that look on this phone");
            if (!j.optBoolean("changed")) return new Done(lines.pick("look_already"));
            return new Done(lines.pick(j.getString("look").equals(Looks.GOTH) ? "look_goth" : "look_usual"));
        } catch (Exception e) {
            Log.w(Mind.TAG, "look", e);
            return new Done(lines.pick("look_fail")).fail("her screen didn't answer");
        }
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
        if (house == null || house.stale()) house = new House(ctx);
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
