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
        if ("cancel".equals(action)) {
            if (t.hush() && all.isEmpty()) return new Done(lines.pick("timer_cancel"));
            if (all.isEmpty()) return new Done(lines.pick("timer_none"));
            List<Timers.Item> which = new ArrayList<>();
            if (label != null) for (Timers.Item i : all) if (i.label.equalsIgnoreCase(label)) which.add(i);
            if (which.isEmpty()) which = all;
            for (Timers.Item i : which) t.remove(i.id);
            if (which.size() > 1) return new Done(lines.pick("timer_cancel_many", "n", String.valueOf(which.size())));
            Timers.Item i = which.get(0);
            return new Done(i.label.isEmpty() ? lines.pick("timer_cancel") : lines.pick("timer_cancel_label", "label", i.label));
        }
        // list
        if (all.isEmpty()) return new Done(lines.pick("timer_none"));
        long now = System.currentTimeMillis();
        if (all.size() == 1) {
            Timers.Item i = all.get(0);
            String left = Say.left(i.at - now);
            return new Done(i.label.isEmpty() ? lines.pick("timer_left", "left", left)
                    : lines.pick("timer_left_label", "left", left, "label", i.label));
        }
        StringBuilder b = new StringBuilder();
        for (int k = 0; k < all.size(); k++) {
            Timers.Item i = all.get(k);
            if (k > 0) b.append(k == all.size() - 1 ? ", and " : ", ");
            b.append(i.label.isEmpty() ? "one" : i.label).append(" with ").append(Say.left(i.at - now)).append(" left");
        }
        return new Done(lines.pick("timer_many", "n", String.valueOf(all.size()), "list", b.toString()));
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

    static LocalDate today() {
        return LocalDate.now();
    }
}
