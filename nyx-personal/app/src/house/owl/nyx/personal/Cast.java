package house.owl.nyx.personal;

import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.media.AudioManager;
import android.net.nsd.NsdManager;
import android.net.nsd.NsdServiceInfo;
import android.os.Handler;
import android.os.Looper;

import java.io.File;
import java.io.IOException;
import java.net.Inet4Address;
import java.net.InetAddress;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.HexFormat;
import java.util.Map;
import java.util.TreeMap;

/** Casting to the owl nodes in the house, the sound or the screen with it: which rooms there are, and what is going where now. CastService does the sending. */
final class Cast {
    private static final String KEY = "cast", SOUND = "_owl-cast._tcp", SCREEN = "_owl-screen._tcp";
    private static final Handler main = new Handler(Looper.getMainLooper());

    /** A room that answered on this network; `screen` is the port of the same machine's TV, or 0. */
    record Room(String id, String name, InetAddress host, int port, int screen) {
    }

    /** The room the sound goes to, or null; and whether it is getting there at the moment. */
    static volatile Room room;
    static volatile boolean playing;
    /** Whether the screen goes there too; whether the TV has it now; and whether it fills the TV, though that cuts the sides of a very wide film. */
    static volatile boolean picture, showing, fill = true;
    /** Why the last cast ended by itself, until you have seen it. */
    static volatile String ended;
    /** How loud the room gets it, 0 to 100 as on a slider, remembered for each room; and what the sound is multiplied by for that. */
    static volatile int level = 100;
    static volatile float gain = 1;
    /** Told on the main thread when that changes. */
    static final java.util.Set<Runnable> heard = new java.util.concurrent.CopyOnWriteArraySet<>();
    /** An open Cast screen, told of every change. */
    static Runnable shown;

    private Cast() {
    }

    static void changed() {
        main.post(() -> {
            if (shown != null) shown.run();
        });
    }

    // ------------------------------------------------------------------ how loud

    static void loud(Context c, int to) {
        Room r = room;
        if (r == null) return;
        set(to);
        prefs(c).edit().putInt("level " + r.id(), level).apply();
        main.post(() -> heard.forEach(Runnable::run));
    }

    /** As loud as it last was there; never so quiet that a new cast seems broken. */
    static void recall(Context c, Room r) {
        set(Math.max(10, prefs(c).getInt("level " + r.id(), 100)));
    }

    private static void set(int to) {
        level = Math.max(0, Math.min(100, to));
        gain = level * level / 10_000f;                                          // even steps to the ear
    }

    // ------------------------------------------------------------------ the key

    /** The computer on the cable leaves the house's cast key in files/cast.key, where only this app and the cable can reach; it is encrypted and the file deleted. */
    static void take(Context c) {
        File f = new File(c.getExternalFilesDir(null), "cast.key");
        if (!f.canRead()) return;
        try {
            String k = new String(Files.readAllBytes(f.toPath()), StandardCharsets.US_ASCII).strip();
            boolean kept = k.matches("[0-9a-f]{64}") && Keys.put(c, KEY, k);
            Journal.put(c, "cast key", "kept", kept);
        } catch (IOException e) {
            Journal.put(c, "cast key", "kept", false);
        }
        //noinspection ResultOfMethodCallIgnored
        f.delete();
    }

    static byte[] key(Context c) {
        take(c);
        String k = Keys.get(c, KEY);
        return k == null ? null : HexFormat.of().parseHex(k);
    }

    // ------------------------------------------------------------------ the rooms

    interface Found {
        /** Every room there is now, by name; on the main thread. */
        void rooms(Map<String, Room> all);
    }

    /** Looks for rooms until closed. */
    static final class Search {
        private final Look sound, screen;
        private final Found found;

        Search(Context c, Found f) {
            found = f;
            sound = new Look(c, SOUND, this::tell);
            screen = new Look(c, SCREEN, this::tell);
            if (made != null) {
                sound.all.put(made.id(), made);
                main.post(this::tell);
            }
        }

        private void tell() {
            if (sound.over) return;
            Map<String, Room> rooms = new TreeMap<>();
            for (Room r : sound.all.values()) {
                int port = r.screen();
                for (Room s : screen.all.values()) if (s.host().equals(r.host())) port = s.port();
                rooms.put(r.id(), new Room(r.id(), r.name(), r.host(), r.port(), port));
            }
            found.rooms(rooms);
        }

        void close() {
            sound.close();
            screen.close();
        }
    }

    /** Everything on this network that says it is of one kind. */
    private static final class Look implements NsdManager.DiscoveryListener {
        private final NsdManager nsd;
        private final Runnable changed;
        private final Map<String, NsdManager.ServiceInfoCallback> asked = new TreeMap<>();
        private final Map<String, Room> all = new TreeMap<>();
        private boolean started, over;

        Look(Context c, String type, Runnable changed) {
            nsd = c.getSystemService(NsdManager.class);
            this.changed = changed;
            nsd.discoverServices(type, NsdManager.PROTOCOL_DNS_SD, (android.net.Network) null, main::post, this);
        }

        void close() {
            over = true;
            if (started) nsd.stopServiceDiscovery(this);
            started = false;
            for (NsdManager.ServiceInfoCallback k : asked.values()) nsd.unregisterServiceInfoCallback(k);
            asked.clear();
        }

        @Override
        public void onServiceFound(NsdServiceInfo i) {
            String id = i.getServiceName();
            if (over || asked.containsKey(id)) return;
            NsdManager.ServiceInfoCallback k = new NsdManager.ServiceInfoCallback() {
                @Override
                public void onServiceUpdated(NsdServiceInfo s) {
                    byte[] name = s.getAttributes().get("room");
                    for (InetAddress a : s.getHostAddresses()) if (a instanceof Inet4Address && a.isSiteLocalAddress()) {
                        all.put(id, new Room(id, name == null || name.length == 0 ? id : new String(name, StandardCharsets.UTF_8), a, s.getPort(), 0));
                        if (!over) changed.run();
                        return;
                    }
                }

                @Override
                public void onServiceLost() {
                    if (all.remove(id) != null && !over) changed.run();
                }

                @Override
                public void onServiceInfoCallbackRegistrationFailed(int error) {
                    asked.remove(id);
                }

                @Override
                public void onServiceInfoCallbackUnregistered() {
                }
            };
            asked.put(id, k);
            nsd.registerServiceInfoCallback(i, main::post, k);
        }

        @Override
        public void onServiceLost(NsdServiceInfo i) {
            NsdManager.ServiceInfoCallback k = asked.remove(i.getServiceName());
            if (k != null && !over) nsd.unregisterServiceInfoCallback(k);
            if (all.remove(i.getServiceName()) != null && !over) changed.run();
        }

        @Override
        public void onDiscoveryStarted(String type) {
            started = true;
            if (over) close();
        }

        @Override public void onDiscoveryStopped(String type) {}
        @Override public void onStartDiscoveryFailed(String type, int error) {}
        @Override public void onStopDiscoveryFailed(String type, int error) {}
    }

    private static Room made;

    /** A receiver on the computer, for the emulator, which can't see the house's network: "name,port" or "name,port,screen's port". Does nothing on a real phone. */
    static void pretend(String s) {
        if (!android.os.Build.HARDWARE.equals("ranchu")) return;
        String[] p = s.split(",");
        try {
            made = new Room("made", p[0], InetAddress.getByName("10.0.2.2"), Integer.parseInt(p[1]), p.length > 2 ? Integer.parseInt(p[2]) : 0);
        } catch (IOException e) {
            made = null;
        }
    }

    /** What the connected computer may know in a test. */
    static String state() {
        return room == null ? "not casting" + (ended == null ? "" : ": " + ended) : (playing ? "casting to " : "connecting to ") + room.name() + (!picture ? "" : showing ? ", screen too" : ", no picture yet") + ", volume " + level;
    }

    static void stop(Context c) {
        c.stopService(new Intent(c, CastService.class));
    }

    // ------------------------------------------------------------------ the phone's own speaker

    // The sound is captured before the media volume, so the phone goes quiet and the room does not. It is muted a little above zero,
    // so that a press of either volume button that lands here shows (CastKeys). What the volume was is written down, in case the app
    // is stopped before it can put it back.

    private static final int HOLD = 3;
    private static boolean held;
    /** Where that number was when we last knew. */
    private static int at;

    private static SharedPreferences prefs(Context c) {
        return c.getSharedPreferences("cast", 0);
    }

    static synchronized void hush(Context c) {
        if (held) return;
        AudioManager am = c.getSystemService(AudioManager.class);
        prefs(c).edit().putInt("volume", am.getStreamVolume(AudioManager.STREAM_MUSIC)).commit();
        hold(am);
    }

    private static void hold(AudioManager am) {
        held = true;
        at = HOLD;
        am.adjustStreamVolume(AudioManager.STREAM_MUSIC, AudioManager.ADJUST_MUTE, 0);          // before the number, or it is heard for a moment
        am.setStreamVolume(AudioManager.STREAM_MUSIC, HOLD, 0);
        am.adjustStreamVolume(AudioManager.STREAM_MUSIC, AudioManager.ADJUST_MUTE, 0);          // a number above zero unmutes
    }

    /** The phone's media volume became `now`: how many presses of a volume button that was (less than 0 for down), which only the room gets. */
    static synchronized int pressed(Context c, int now) {
        int by = now - at;
        if (!held || now < 0 || by == 0) return 0;
        AudioManager am = c.getSystemService(AudioManager.class);
        if (by > 2 * HOLD) {                                                     // more than a button held down does between two messages
            if (!am.isStreamMute(AudioManager.STREAM_MUSIC)) held = false;       // you turned the phone up yourself, on purpose; or headphones came, which have a volume of their own
            at = now;
            return 0;
        }
        at = now;
        if (now <= 1 || now >= 2 * HOLD - 1) hold(am);                           // not each time: Android tells only the last of what comes fast
        else am.adjustStreamVolume(AudioManager.STREAM_MUSIC, AudioManager.ADJUST_MUTE, 0);
        return by;
    }

    /** As it was, unless you have turned it up yourself meanwhile. */
    static synchronized void unhush(Context c) {
        held = false;
        int was = prefs(c).getInt("volume", -1);
        if (was < 0) return;
        AudioManager am = c.getSystemService(AudioManager.class);
        am.adjustStreamVolume(AudioManager.STREAM_MUSIC, AudioManager.ADJUST_UNMUTE, 0);
        if (am.getStreamVolume(AudioManager.STREAM_MUSIC) < 2 * HOLD) am.setStreamVolume(AudioManager.STREAM_MUSIC, was, 0);
        prefs(c).edit().remove("volume").commit();
    }

    /** Nyx speaks at the media volume: she gets it back while she is open, when what was playing waits for her, and until she has finished talking. */
    static void aside(Context c, boolean hers) {
        main.removeCallbacksAndMessages(HERS);
        if (room == null) return;
        if (hers) unhush(c);
        else main.postDelayed(() -> {
            if (Voice.talking()) aside(c, false);
            else if (room != null) hush(c);
        }, HERS, 1500);
    }

    private static final Object HERS = new Object();
}
