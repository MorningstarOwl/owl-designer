package house.owl.nyx.personal;

import house.owl.nyx.brain.Move;
import house.owl.nyx.brain.Style;
import android.app.Activity;
import android.app.AlarmManager;
import android.app.PendingIntent;
import android.app.admin.DevicePolicyManager;
import android.content.BroadcastReceiver;
import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.pm.PackageManager;
import android.content.pm.ResolveInfo;
import android.os.Handler;
import android.os.Looper;
import android.util.Base64;

import org.json.JSONException;
import org.json.JSONObject;

import java.io.ByteArrayInputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileNotFoundException;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.security.GeneralSecurityException;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import house.owl.nyx.Owner;
import house.owl.nyx.Site;
import house.owl.nyx.brain.HouseWire;
import house.owl.nyx.brain.Rules;
import house.owl.nyx.brain.Signed;
import house.owl.nyx.brain.StayGate;
import house.owl.nyx.brain.Timers;

/**
 * Kiosk mode on a phone that stays in one place: the whole phone is hers, with alarms of her own (the classes of nyx-phone, by way of
 * Site). It needs the app to be the phone's device owner, which a computer does once over the cable. While it is on, everything that is
 * about you (assistant, texts, email, calls, history, the front door) is switched off, and while it is off, nothing of it runs.
 */
public final class Stay {
    static final String HERMES = "stay.hermes", HERMES_KEY = "stay.hermes.key", TOOLS = "stay.tools", ANNOUNCE = "stay.announce";
    static final int BREAK_MIN = 60;

    /** hers when the phone stays here; off otherwise (the manifest has them off) */
    private static final String[] KIOSK = {"house.owl.nyx.HomeActivity", "house.owl.nyx.NyxService", "house.owl.nyx.BootReceiver", "house.owl.nyx.DevReceiver", "house.owl.nyx.InstallReceiver",
            "house.owl.nyx.brain.Timers$Receiver", "house.owl.nyx.brain.Bell$Receiver", "house.owl.nyx.brain.Bell$Ringer", "house.owl.nyx.brain.Bell$Screen"};
    /** about whoever carries the phone; off when it stays here */
    private static final Class<?>[] CARRIED = {HomeActivity.class, StartActivity.class, SettingsActivity.class, HistoryActivity.class, ConnectActivity.class, HelpActivity.class, ModelsActivity.class,
            LockActivity.class, KioskActivity.class, AllowActivity.class, UnlockActivity.class, TalkActivity.class, DoorActivity.class, DraftActivity.class, CastActivity.class, CastService.class, CastTile.class,
            Rundown.class, Widget.class, Bar.class, Assistant.class, WakeService.class, SessionService.class, NoRecognition.class};
    private static final String DOOR = "house.owl.nyx.personal.SetupActivity";          // the icon among your apps, which is an alias
    private static final String[] NEVER = {"READ_CONTACTS", "CALL_PHONE", "READ_PHONE_STATE", "READ_SMS", "SEND_SMS", "READ_CALENDAR", "WRITE_CALENDAR", "ACCESS_FINE_LOCATION", "ACCESS_COARSE_LOCATION"};

    private Stay() {
    }

    // ------------------------------------------------------------------ on or off

    private static File marker(Context c) {
        return new File(c.getNoBackupFilesDir(), "stay");
    }

    /** A file, because the spare bell is a process of its own and asks too. */
    public static boolean on(Context c) {
        return marker(c).exists();
    }

    static boolean owner(Context c) {
        return Owner.isOwner(c);
    }

    static SharedPreferences prefs(Context c) {
        return c.getSharedPreferences("stay", 0);
    }

    /** Starts the kiosk; false when this app doesn't have the phone. */
    static boolean begin(Context c) {
        if (!owner(c)) return false;
        given(c);
        Timers.get(c).takeUp(null);
        Owner.apply(c);
        c.startActivity(home(c));
        return true;
    }

    /** She has the phone: what belongs to that is switched on, and what is about you off. */
    public static void given(Context c) {
        try {
            Files.write(marker(c).toPath(), new byte[0]);
        } catch (IOException e) {
            throw new IllegalStateException("can't note that the phone stays here", e);
        }
        prefs(c).edit().remove("break").apply();
        c.stopService(new Intent(c, WakeService.class));
        c.stopService(new Intent(c, CastService.class));
        may(c, false);
        parts(c, true);
        Journal.put(c, "kiosk on");
    }

    /** Another app has it now, or nobody: the parts go back as they were. */
    public static void gone(Context c) {
        marker(c).delete();
        prefs(c).edit().remove("break").apply();
        back(c, 0);
        may(c, true);
        parts(c, false);
        Journal.put(c, "kiosk off");
    }

    /** Ends it. The phone's own home screen, lock screen and updates are back, and she still has the phone, so that it can start again. */
    static void end(Context c) {
        end(c, () -> launcher(c));
    }

    /** `then` opens what is on the screen afterwards. */
    static void end(Context c, Runnable then) {
        Timers.get(c).standDown();
        Owner.undo(c);
        c.stopService(new Intent(c, house.owl.nyx.NyxService.class));
        gone(c);
        // her screen too: left behind, Android clears it away later, and whatever of this app is open then with it
        for (android.app.ActivityManager.AppTask t : c.getSystemService(android.app.ActivityManager.class).getAppTasks()) t.finishAndRemoveTask();
        // her ears, voice and mind end with the process; the system doesn't start a part again that is switched off
        new Handler(Looper.getMainLooper()).postDelayed(() -> {
            then.run();
            new Handler(Looper.getMainLooper()).postDelayed(() -> android.os.Process.killProcess(android.os.Process.myPid()), 700);
        }, 300);
    }

    private static void parts(Context c, boolean kiosk) {
        List<PackageManager.ComponentEnabledSetting> all = new ArrayList<>();
        for (String s : KIOSK) all.add(part(c, s, kiosk));
        for (Class<?> s : CARRIED) all.add(part(c, s.getName(), !kiosk));
        all.add(part(c, DOOR, !kiosk));
        all.add(part(c, Back.class.getName(), kiosk));
        c.getPackageManager().setComponentEnabledSettings(all);
    }

    private static PackageManager.ComponentEnabledSetting part(Context c, String name, boolean on) {
        return new PackageManager.ComponentEnabledSetting(new ComponentName(c.getPackageName(), name), on ? PackageManager.COMPONENT_ENABLED_STATE_ENABLED : PackageManager.COMPONENT_ENABLED_STATE_DISABLED,
                PackageManager.DONT_KILL_APP);
    }

    /** What she may never have here is refused by the phone itself, not only left unused. */
    private static void may(Context c, boolean ask) {
        if (!owner(c)) return;
        DevicePolicyManager m = c.getSystemService(DevicePolicyManager.class);
        for (String p : NEVER) {
            try {
                m.setPermissionGrantState(Owner.admin(c), c.getPackageName(), "android.permission." + p, ask ? DevicePolicyManager.PERMISSION_GRANT_STATE_DEFAULT : DevicePolicyManager.PERMISSION_GRANT_STATE_DENIED);
            } catch (RuntimeException e) {
                Journal.put(c, "failed", "tool", "kiosk permission", "error", e.getClass().getSimpleName());
            }
        }
    }

    private static Intent home(Context c) {
        return new Intent(c, house.owl.nyx.HomeActivity.class).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
    }

    /** The phone's own home screen, by name: "home" may still be hers. */
    static void launcher(Context c) {
        for (ResolveInfo r : c.getPackageManager().queryIntentActivities(new Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME), 0)) {
            if (r.activityInfo.packageName.equals(c.getPackageName()) || r.activityInfo.packageName.equals("com.android.settings")) continue;
            try {
                c.startActivity(new Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME).setClassName(r.activityInfo.packageName, r.activityInfo.name).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
                return;
            } catch (RuntimeException e) {
                // the next one
            }
        }
        c.startActivity(new Intent(android.provider.Settings.ACTION_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
    }

    // ------------------------------------------------------------------ what is there of yours from carrying it

    /** Keys to email, Hermes, the front door and so on, and what you said: a phone anyone in the room can use shouldn't have them. */
    static boolean yours(Context c) {
        if (Door.there() || Gmail.ready(c) || History.any(c)) return true;
        for (String k : Keys.names(c)) if (!k.startsWith("ha.") && !k.startsWith("stay.")) return true;
        return false;
    }

    static void forgetYours(Context c, Runnable then) {
        for (String k : Keys.names(c)) if (!k.startsWith("ha.") && !k.startsWith("stay.")) Keys.forget(c, k);
        Door.forget();
        Gmail.forget(c);
        Hermes.clearSent(c);
        History.everything(c, then);
    }

    // ------------------------------------------------------------------ a break

    public static long breakUntil(Context c) {
        return on(c) ? prefs(c).getLong("break", 0) : 0;
    }

    /** An hour as an ordinary phone. Her alarms still ring. */
    static void rest(Context c) {
        unlock(c, BREAK_MIN);
        launcher(c);
        Journal.put(c, "kiosk break");
    }

    /** Nothing is locked for so long; then she is back by herself, whatever happened meanwhile. */
    static void unlock(Context c, int minutes) {
        long until = System.currentTimeMillis() + minutes * 60_000L;
        prefs(c).edit().putLong("break", until).commit();
        DevicePolicyManager m = c.getSystemService(DevicePolicyManager.class);
        if (owner(c)) {
            m.clearPackagePersistentPreferredActivities(Owner.admin(c), c.getPackageName());
            m.setLockTaskPackages(Owner.admin(c), new String[0]);
        }
        back(c, until);
    }

    static void resume(Context c) {
        prefs(c).edit().remove("break").commit();
        back(c, 0);
        if (!on(c)) return;
        Owner.apply(c);
        c.startActivity(home(c));
    }

    private static void back(Context c, long at) {
        AlarmManager m = c.getSystemService(AlarmManager.class);
        PendingIntent p = PendingIntent.getBroadcast(c, 0, new Intent(c, Back.class), PendingIntent.FLAG_IMMUTABLE | PendingIntent.FLAG_UPDATE_CURRENT);
        if (at == 0) m.cancel(p);
        else m.setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, at, p);
    }

    /** The hour is over, or the phone started again. */
    public static final class Back extends BroadcastReceiver {
        @Override
        public void onReceive(Context c, Intent i) {
            if (on(c) && prefs(c).contains("break")) resume(c);
        }
    }

    // ------------------------------------------------------------------ what Site asks

    public static Site.Front front(Activity a, Site.Home home) {
        Rules.leaves = true;
        return new KioskFront(a, home);
    }

    /** Opens the page with the ways out; a tap there decides. */
    public static boolean leave(Context c) {
        c.startActivity(StayActivity.leaving(c).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
        return true;
    }

    public static boolean house(Context c) {
        return House.ready(c);
    }

    public static String house(Context c, String method, String path, String body) throws IOException {
        String text = null;
        try {
            if (path.startsWith("/api/conversation/")) text = new JSONObject(body).optString("text");
        } catch (JSONException e) {
            throw new IOException("odd question");
        }
        if (!StayGate.may(method, path, body, text)) {
            Journal.put(c, "kiosk refused", "path", path);
            if (text != null) return "{\"response\":{\"response_type\":\"error\",\"data\":{\"code\":\"not_here\"},\"speech\":{\"plain\":{\"speech\":\"\"}}}}";
            throw new IOException("not from here");
        }
        HouseWire.Reply r = House.plain(c, path, method.equals("GET") ? null : body == null ? "{}" : body);
        if (r.code() == 404) throw new FileNotFoundException(path);
        if (r.code() >= 400) throw new IOException("HA answered " + r.code());
        return r.body();
    }

    // ------------------------------------------------------------------ Hermes, as the room's own agent

    /** "192.168.1.5:8642/p/bedroom" -> {base, "/p/bedroom"}; null when it isn't an address. */
    static String[] agentAt(String typed) {
        String s = typed.strip().replaceFirst("/+$", "").replaceFirst("(?:/v1(?:/chat/completions)?)$", "");
        int at = s.indexOf('/', s.contains("://") ? s.indexOf("://") + 3 : 0);
        String base = HouseWire.address(at < 0 ? s : s.substring(0, at)), path = at < 0 ? "" : s.substring(at);
        return base == null || !path.matches("(?:/[\\w.-]+)*") || path.contains("..") ? null : new String[]{base, path};
    }

    public static boolean hermes(Context c) {
        return Keys.has(c, HERMES) && Keys.has(c, HERMES_KEY);
    }

    public static String agent(Context c) {
        String a = Keys.get(c, HERMES);
        String[] p = a == null ? null : agentAt(a);
        return p == null || p[1].isEmpty() ? "hermes-agent" : p[1].substring(p[1].lastIndexOf('/') + 1);
    }

    public static Site.Talk hermes(Context c, String body, String session, int readMs, Site.Hold hold) throws IOException {
        String a = Keys.get(c, HERMES), key = Keys.get(c, HERMES_KEY);
        String[] p = a == null ? null : agentAt(a);
        if (p == null || key == null) throw new IOException("no agent set up");
        HouseWire.Stream s = HouseWire.post(p[0], HouseWire.open(p[0]) ? House.here(c) : null, p[1] + "/v1/chat/completions", key,
                session == null ? Map.of("Accept", "text/event-stream") : Map.of("Accept", "text/event-stream", "X-Hermes-Session-Id", session), body, readMs, x -> hold.on(talk(x)));
        return talk(s);
    }

    private static Site.Talk talk(HouseWire.Stream s) {
        return new Site.Talk() {
            @Override
            public int code() {
                return s.code();
            }

            @Override
            public String header(String name) {
                return s.header(name);
            }

            @Override
            public InputStream in() {
                return s.in();
            }

            @Override
            public void close() {
                s.close();
            }
        };
    }

    // ------------------------------------------------------------------ the tools over Wi-Fi

    public static boolean tools(Context c) {
        return on(c) && prefs(c).getBoolean("tools", true);
    }

    /** A key of this phone's own, made the first time somebody on the cable asks for it. */
    static synchronized String key(Context c, String name) {
        String k = Keys.get(c, name);
        if (k != null) return k;
        byte[] b = new byte[32];
        new SecureRandom().nextBytes(b);
        k = Base64.encodeToString(b, Base64.URL_SAFE | Base64.NO_WRAP | Base64.NO_PADDING);
        return Keys.put(c, name, k) ? k : null;
    }

    private static final Signed signed = new Signed(System.currentTimeMillis() / 1000);

    /** The body, once it is all here and is what was signed; else null. A request that isn't signed is refused before its body is read. */
    public static InputStream signed(Context c, String method, String target, String header, InputStream body, long length) {
        String k = Keys.get(c, TOOLS);
        if (k == null) return null;
        Signed.Good g = signed.check(Base64.decode(k, Base64.URL_SAFE), method, target, header, System.currentTimeMillis() / 1000);
        if (g == null) return null;
        File f = null;
        try {
            MessageDigest d = MessageDigest.getInstance("SHA-256");
            InputStream out;
            byte[] some = new byte[1 << 16];
            if (length <= 1 << 20) {
                byte[] all = body.readAllBytes();
                d.update(all);
                out = new ByteArrayInputStream(all);
            } else {
                if (length > c.getCacheDir().getUsableSpace() - (512L << 20)) return null;
                f = File.createTempFile("sent", null, c.getCacheDir());
                try (FileOutputStream o = new FileOutputStream(f)) {
                    for (int n; (n = body.read(some)) > 0; ) {
                        d.update(some, 0, n);
                        o.write(some, 0, n);
                    }
                }
                out = new FileInputStream(f);
            }
            if (Signed.hex(d.digest()).equals(g.body())) return out;
            out.close();
        } catch (IOException | GeneralSecurityException e) {
            Journal.put(c, "failed", "tool", "kiosk body", "error", e.getClass().getSimpleName());
        } finally {
            if (f != null) f.delete();                  // what is open can still be read
        }
        return null;
    }

    public static boolean announcer(Context c, String header) {
        String k = Keys.get(c, ANNOUNCE);
        return k != null && header != null && MessageDigest.isEqual(("Bearer " + k).getBytes(StandardCharsets.UTF_8), header.getBytes(StandardCharsets.UTF_8));
    }

    // ------------------------------------------------------------------ from the computer on the cable (ShellReceiver)

    static String shell(Context c, String what) {
        switch (what) {
            case "state":
                return (on(c) ? "on" : "off") + (owner(c) ? ", has the phone" : "") + (breakUntil(c) > System.currentTimeMillis() ? ", on a break" : "") + (tools(c) ? ", tools" : "")
                        + (House.ready(c) ? ", house" : "") + (hermes(c) ? ", hermes" : "") + (yours(c) ? ", has things of yours" : "");
            case "admin":                               // before `dpm set-device-owner`, or before the bedroom kiosk hands the phone over
                c.getPackageManager().setComponentEnabledSetting(Owner.admin(c), PackageManager.COMPONENT_ENABLED_STATE_ENABLED, PackageManager.DONT_KILL_APP);
                return "ok";
            case "begin":
                return yours(c) ? "there are things of yours on it: start it on the phone" : begin(c) ? "ok" : "she doesn't have the phone";
            case "end":
                if (!on(c)) return "it is off";
                int set = Timers.get(c).list("alarm").size();
                end(c);
                return set == 0 ? "ok" : "ok, but " + set + (set == 1 ? " alarm" : " alarms") + " of hers won't ring until it is on again";
            case "tools":
                return String.valueOf(key(c, TOOLS));
            case "announce":
                return String.valueOf(key(c, ANNOUNCE));
            case "take":
                return take(c);
            default:
                return "state, admin, begin, end, tools, announce or take";
        }
    }

    /** Addresses and keys from files/stay.json, so that nobody types them on the phone; the file goes at once. */
    private static String take(Context c) {
        File f = new File(c.getExternalFilesDir(null), "stay.json");
        try {
            JSONObject j = new JSONObject(new String(Files.readAllBytes(f.toPath()), StandardCharsets.UTF_8));
            f.delete();
            JSONObject h = j.optJSONObject("hermes"), a = j.optJSONObject("house");
            String say = j.optString("announce");              // the key the house already uses to make her speak, so that nothing there has to change
            boolean ok = say.isEmpty() || say.matches("[\\w.~+/=-]{20,200}") && Keys.put(c, ANNOUNCE, say);
            if (h != null) ok &= agentAt(h.getString("address")) != null && Keys.put(c, HERMES, h.getString("address")) && Keys.put(c, HERMES_KEY, h.getString("key"));
            if (a != null) {
                String base = HouseWire.address(a.getString("address"));
                ok &= base != null && House.keep(c, base, null, House.TOKEN, a.getString("token"), null);
            }
            return ok ? "ok" : "something in it isn't right";
        } catch (IOException | JSONException e) {
            f.delete();
            return "no good files/stay.json";
        }
    }

    // ------------------------------------------------------------------ the room

    /** The room you chose is "in here" to her as well. */
    static void room(Context c, String name) {
        try {
            JSONObject al = new JSONObject();
            String low = name.toLowerCase(java.util.Locale.US);
            if (low.startsWith("master ")) al.put(low.substring(7), low);
            Files.write(new File(c.getFilesDir(), "brain.json").toPath(), new JSONObject().put("room", name).put("aliases", al).toString().getBytes(StandardCharsets.UTF_8));
        } catch (IOException | JSONException e) {
            Journal.put(c, "failed", "tool", "kiosk room", "error", e.getClass().getSimpleName());
        }
    }

    // ------------------------------------------------------------------ how she talks (Manner), for the kiosk's classes

    public static String tone(Context c, boolean calm) {
        return Style.forHermes(Manner.now(c), calm);
    }

    public static String persona(Context c) {
        return Style.forPhone(Manner.now(c), false);
    }

    public static String manner(Context c) {
        String set = Manner.now(c).set();
        return set.equals(Style.SWEET) || set.equals(Style.EXECUTIVE) ? set : "";
    }

    public static house.owl.nyx.voice.Tts.Far far(Context c) {
        return Voices.far(c);
    }

    public static String tidy(Context c, String said) {
        return Style.tidy(Manner.now(c), said);
    }

    public static int length(Context c) {
        return Manner.length(c);
    }

    public static String restyle(Context c, Move m) {
        return Manner.done(c, m);
    }
}
