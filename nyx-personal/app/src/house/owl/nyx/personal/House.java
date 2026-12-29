package house.owl.nyx.personal;

import android.app.KeyguardManager;
import android.content.Context;
import android.net.ConnectivityManager;
import android.net.Network;
import android.net.NetworkCapabilities;
import android.net.NetworkRequest;
import android.net.nsd.NsdManager;
import android.net.nsd.NsdServiceInfo;
import android.net.wifi.WifiInfo;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.io.File;
import java.io.IOException;
import java.net.Inet4Address;
import java.net.InetAddress;
import java.net.Socket;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.time.LocalTime;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.function.Consumer;

import house.owl.nyx.brain.HouseGate;
import house.owl.nyx.brain.HouseGate.Thing;
import house.owl.nyx.brain.HouseWire;
import house.owl.nyx.brain.HouseWords;
import house.owl.nyx.brain.HouseWords.Now;
import house.owl.nyx.brain.HouseWords.Plan;

/**
 * Your Home Assistant, straight from this phone: only the things you chose, only what HouseGate lets through, only while the phone
 * is unlocked. No model is involved. An address without encryption is used on the Wi-Fi where you set it up and nowhere else, for
 * another house may have a computer at the same address, and would be handed the pass.
 */
final class House {
    static final String HOME = "ha.home", AWAY = "ha.away", TOKEN = "ha.token", REFRESH = "ha.refresh", CLIENT = "ha.client", WIFI = "ha.wifi";
    private static final String FORM = "application/x-www-form-urlencoded", JSON = "application/json", FILE = "house.json";
    private static final Handler main = new Handler(Looper.getMainLooper());

    /** Why it didn't work: "key" (sign in again), "away" (no way in from here), "wifi" (can't tell which Wi-Fi this is), "offline", "odd". `sent`: it may have happened all the same. */
    static final class Trouble extends Exception {
        final String why;
        final boolean sent;

        Trouble(String why, boolean sent) {
            super(why);
            this.why = why;
            this.sent = sent;
        }
    }

    private House() {
    }

    // ------------------------------------------------------------------ what is set up

    static boolean ready(Context c) {
        return (Keys.has(c, REFRESH) || Keys.has(c, TOKEN)) && (Keys.has(c, HOME) || Keys.has(c, AWAY));
    }

    /** Connected, and you chose something. */
    static boolean usable(Context c) {
        return ready(c) && !things(c).isEmpty();
    }

    /** As for Hermes: a phone without a PIN is never "unlocked". */
    static boolean may(Context c) {
        if (Stay.on(c)) return true;                  // a kiosk has no lock screen: whoever stands in the room may use the room
        KeyguardManager k = c.getSystemService(KeyguardManager.class);
        return k.isDeviceSecure() && !k.isKeyguardLocked() && !k.isDeviceLocked();
    }

    private static List<Thing> chosen;

    static synchronized List<Thing> things(Context c) {
        if (chosen != null) return chosen;
        List<Thing> out = new ArrayList<>();
        try {
            JSONArray a = new JSONArray(new String(Files.readAllBytes(new File(c.getFilesDir(), FILE).toPath()), StandardCharsets.UTF_8));
            for (int n = 0; n < a.length(); n++) {
                JSONObject o = a.getJSONObject(n);
                Thing t = new Thing(o.getString("id"), o.getString("name"), o.getString("room"), o.getString("kind"), o.getString("sort"));
                if (t.kind().equals(HouseGate.kind(t.id(), t.name(), t.sort(), false, false))) out.add(t);
            }
        } catch (IOException | JSONException e) {
            // none chosen yet
        }
        return chosen = out;
    }

    static synchronized void choose(Context c, List<Thing> list) {
        JSONArray a = new JSONArray();
        try {
            for (Thing t : list) a.put(new JSONObject().put("id", t.id()).put("name", t.name()).put("room", t.room()).put("kind", t.kind()).put("sort", t.sort()));
            Files.write(new File(c.getFilesDir(), FILE).toPath(), a.toString().getBytes(StandardCharsets.UTF_8));
        } catch (IOException | JSONException e) {
            Journal.put(c, "failed", "tool", "house choose", "error", e.getClass().getSimpleName());
        }
        chosen = new ArrayList<>(list);
        left = null;
    }

    /** Takes back her sign-in at Home Assistant, when it can be reached, and forgets everything about it here. */
    static void disconnect(Context c) {
        String refresh = Keys.get(c, REFRESH), home = Keys.get(c, HOME), away = Keys.get(c, AWAY), wifi = Keys.get(c, WIFI);
        for (String s : new String[]{HOME, AWAY, TOKEN, REFRESH, CLIENT, WIFI}) Keys.forget(c, s);
        new File(c.getFilesDir(), FILE).delete();
        synchronized (House.class) {
            chosen = null;
        }
        pass = null;
        left = null;
        all = null;
        Health.refused(c, Health.HOUSE, false);
        if (refresh != null) Hermes.background(() -> {
            for (String base : new String[]{home, away}) {
                if (base == null) continue;
                try {
                    HouseWire.ask(base, HouseWire.open(base) ? wifi(c, wifi) : null, "/auth/revoke", null, FORM, "token=" + form(refresh));
                    return;
                } catch (IOException e) {
                    // the other address, or it runs out by itself in 90 days
                }
            }
        });
    }

    // ------------------------------------------------------------------ which network this is

    /** The Wi-Fi the phone is on: its name, or null when Android won't say (no location permission, or location is off). */
    record Wifi(Network net, String name) {
    }

    static Wifi wifi(Context c) {
        ConnectivityManager m = c.getSystemService(ConnectivityManager.class);
        Wifi[] got = {null};
        CountDownLatch done = new CountDownLatch(1);
        ConnectivityManager.NetworkCallback k = new ConnectivityManager.NetworkCallback(ConnectivityManager.NetworkCallback.FLAG_INCLUDE_LOCATION_INFO) {
            @Override
            public void onCapabilitiesChanged(Network n, NetworkCapabilities caps) {
                String s = caps.getTransportInfo() instanceof WifiInfo i ? i.getSSID() : null;
                got[0] = new Wifi(n, s == null || s.isBlank() || s.contains("unknown ssid") ? null : s);
                done.countDown();
            }
        };
        try {
            m.registerNetworkCallback(new NetworkRequest.Builder().addTransportType(NetworkCapabilities.TRANSPORT_WIFI).build(), k);
            done.await(700, TimeUnit.MILLISECONDS);
            m.unregisterNetworkCallback(k);
        } catch (InterruptedException | RuntimeException e) {
            Journal.put(c, "failed", "tool", "house wifi", "error", e.getClass().getSimpleName());
        }
        return got[0];
    }

    /** The house's network, if the phone is on one you set her up on; else null. `names`: one on a line. */
    private static HouseWire.Home wifi(Context c, String names) {
        if (names == null) return null;
        Wifi w = wifi(c);
        return w == null || w.name == null || !List.of(names.split("\n")).contains(w.name) ? null : on(w.net);
    }

    /** A phone that stays in one place: whatever Wi-Fi it is on is the house's. Addresses outside the house are refused all the same. */
    static HouseWire.Home here(Context c) {
        Wifi w = wifi(c);
        return w == null ? null : on(w.net);
    }

    /** For the kiosk's own mind and weather (Stay.house has looked at it first). */
    static HouseWire.Reply plain(Context c, String path, String body) throws IOException {
        try {
            return ask(c, path, body);
        } catch (Trouble t) {
            throw new IOException("Home Assistant: " + t.why);
        }
    }

    private static HouseWire.Home on(Network n) {
        return new HouseWire.Home() {
            @Override
            public InetAddress[] find(String host) throws IOException {
                return n.getAllByName(host);
            }

            @Override
            public Socket socket() throws IOException {
                return n.getSocketFactory().createSocket();
            }
        };
    }

    /** The addresses that can be used right now, the one at home first. */
    private static Map<String, HouseWire.Home> ways(Context c) throws Trouble {
        Map<String, HouseWire.Home> out = new java.util.LinkedHashMap<>();
        String home = Keys.get(c, HOME), away = Keys.get(c, AWAY);
        boolean blind = false;
        if (home != null && !HouseWire.open(home)) out.put(home, null);
        else if (home != null) {
            HouseWire.Home h = Stay.on(c) ? here(c) : wifi(c, Keys.get(c, WIFI));
            if (h != null) out.put(home, h);
            else {
                Wifi w = wifi(c);
                blind = w != null && w.name == null;
            }
        }
        if (away != null && !HouseWire.open(away)) out.put(away, null);
        if (out.isEmpty()) throw new Trouble(blind ? "wifi" : "away", false);
        return out;
    }

    // ------------------------------------------------------------------ asking it something

    /** A pass that is good for half an hour, and until when. */
    private static volatile String pass;
    private static volatile long until;
    private static final Object ONE = new Object();

    private static String form(String s) {
        return URLEncoder.encode(s, StandardCharsets.UTF_8);
    }

    private static String pass(Context c, String base, HouseWire.Home h, boolean fresh) throws IOException, Trouble {
        synchronized (ONE) {                         // not House.class: this waits for the network
            return renewed(c, base, h, fresh);
        }
    }

    private static String renewed(Context c, String base, HouseWire.Home h, boolean fresh) throws IOException, Trouble {
        String own = Keys.get(c, TOKEN);
        if (own != null) {
            if (fresh) throw new Trouble("key", false);
            return own;
        }
        if (!fresh && pass != null && SystemClock.elapsedRealtime() < until) return pass;
        String refresh = Keys.get(c, REFRESH), client = Keys.get(c, CLIENT);
        if (refresh == null || client == null) throw new Trouble("key", false);
        HouseWire.Reply r = HouseWire.ask(base, h, "/auth/token", null, FORM, "grant_type=refresh_token&refresh_token=" + form(refresh) + "&client_id=" + form(client));
        if (r.code() == 400 || r.code() == 401 || r.code() == 403) throw new Trouble("key", false);
        if (r.code() != 200) throw new Trouble("offline", false);
        try {
            JSONObject o = new JSONObject(r.body());
            until = SystemClock.elapsedRealtime() + Math.max(60, o.optLong("expires_in", 1800) - 60) * 1000;
            return pass = o.getString("access_token");
        } catch (JSONException e) {
            throw new Trouble("odd", false);
        }
    }

    /** With a pass, at the first address that answers. A command that got as far as being sent isn't sent again. */
    private static HouseWire.Reply ask(Context c, String path, String body) throws Trouble {
        Trouble last = null;
        for (Map.Entry<String, HouseWire.Home> w : ways(c).entrySet()) {
            boolean asked = false;
            try {
                String p = pass(c, w.getKey(), w.getValue(), false);
                asked = true;
                HouseWire.Reply r = HouseWire.ask(w.getKey(), w.getValue(), path, p, body == null ? null : JSON, body);
                if (r.code() == 401) r = HouseWire.ask(w.getKey(), w.getValue(), path, pass(c, w.getKey(), w.getValue(), true), body == null ? null : JSON, body);
                if (r.code() == 401) throw new Trouble("key", false);
                Health.refused(c, Health.HOUSE, false);
                return r;
            } catch (HouseWire.NotSent e) {
                last = new Trouble("offline", false);
            } catch (IOException e) {
                if (asked && body != null) throw new Trouble("offline", true);
                last = new Trouble("offline", false);
            } catch (Trouble t) {
                if (t.why.equals("key")) {
                    Health.refused(c, Health.HOUSE, true);
                    throw t;
                }
                last = t;
            }
        }
        throw last;
    }

    /** How these things are now: the raw word on each, by its id. One that is gone is missing. */
    private static Map<String, JSONObject> states(Context c, List<Thing> of) throws Trouble {
        Map<String, JSONObject> out = new HashMap<>();
        try {
            if (of.size() <= 3) {
                for (Thing t : of) {
                    HouseWire.Reply r = ask(c, "/api/states/" + t.id(), null);
                    if (r.code() == 200) out.put(t.id(), new JSONObject(r.body()));
                    else if (r.code() != 404) throw new Trouble("odd", false);
                }
                return out;
            }
            HouseWire.Reply r = ask(c, "/api/states", null);
            if (r.code() != 200) throw new Trouble("odd", false);
            Set<String> want = new HashSet<>();
            for (Thing t : of) want.add(t.id());
            JSONArray a = new JSONArray(r.body());
            for (int n = 0; n < a.length(); n++) if (want.contains(a.getJSONObject(n).optString("entity_id"))) out.put(a.getJSONObject(n).getString("entity_id"), a.getJSONObject(n));
            return out;
        } catch (JSONException e) {
            throw new Trouble("odd", false);
        }
    }

    private static Double number(JSONObject o, String k) {
        return o == null || o.isNull(k) || Double.isNaN(o.optDouble(k)) ? null : o.optDouble(k);
    }

    private static Now now(Thing t, JSONObject o) {
        if (o == null) return new Now(null, null, null, null);
        String s = o.optString("state");
        JSONObject a = o.optJSONObject("attributes");
        Double at = null;
        if (t.kind().equals(HouseGate.WARMTH) || t.kind().equals(HouseGate.DAMP)) at = s.matches("-?\\d+(?:\\.\\d+)?") ? Double.valueOf(s) : null;
        else if (t.kind().equals(HouseGate.CLIMATE)) at = number(a, "current_temperature");
        else if (t.kind().equals(HouseGate.LIGHT) && number(a, "brightness") != null) at = (double) Math.max(1, Math.round(number(a, "brightness") / 2.55));
        return new Now(s, at, number(a, "temperature"), a == null ? null : a.optString("unit_of_measurement", null));
    }

    // ------------------------------------------------------------------ doing it

    /** Does it, or finds out, and hands back what to say; or why it couldn't. Both on the main thread. */
    static void run(Context c, Plan p, Consumer<String> said, Consumer<Trouble> failed) {
        Context app = c.getApplicationContext();
        Hermes.background(() -> {
            long t0 = SystemClock.elapsedRealtime();
            String line = null;
            Trouble bad = null;
            try {
                // again here: a moment may have passed since it was asked
                if (!may(app)) throw new Trouble("locked", false);
                line = run(app, p);
            } catch (Trouble t) {
                bad = t;
            } catch (RuntimeException e) {
                Journal.put(app, "failed", "tool", "house", "error", e.getClass().getSimpleName());
                bad = new Trouble("odd", true);
            }
            Journal.put(app, "house", "act", p.act(), "things", p.things().size(), "error", bad == null ? null : bad.why, "sent", bad != null && bad.sent, "ms", SystemClock.elapsedRealtime() - t0);
            String s = line;
            Trouble b = bad;
            main.post(() -> {
                left = null;
                if (b == null) said.accept(s);
                else failed.accept(b);
            });
        });
    }

    private static String run(Context c, Plan p) throws Trouble {
        Map<String, JSONObject> raw = states(c, p.things());
        Map<String, Now> now = new HashMap<>();
        for (Thing t : p.things()) now.put(t.id(), now(t, raw.get(t.id())));
        if (p.looks()) return HouseWords.answer(p, now);
        // by what they are called and what they are today, not when you chose them
        List<Thing> there = new ArrayList<>();
        for (Thing t : p.things()) {
            if (now.get(t.id()).gone()) continue;
            JSONObject a = raw.get(t.id()).optJSONObject("attributes");
            there.add(a == null ? t : new Thing(t.id(), a.optString("friendly_name", t.name()), t.room(), t.kind(), a.optString("device_class")));
        }
        if (there.isEmpty()) return HouseWords.answer(p, now);
        // a plug's name doesn't say that it works a lock, only the device it belongs to does, and that may have changed since you chose it
        if (there.stream().anyMatch(t -> !t.id().matches("(light|climate|media_player)\\..*"))) {
            Set<String> fine = new HashSet<>();
            for (Thing t : look(c).things()) fine.add(t.id());
            for (Thing t : there) if (!fine.contains(t.id())) return "That one I leave alone.";
        }
        String act = p.act();
        Double value = p.value();
        if (there.get(0).kind().equals(HouseGate.CLIMATE) && act.matches("step|degrees")) {
            JSONObject a = raw.get(there.get(0).id()).optJSONObject("attributes");
            Double set = number(a, "temperature"), low = number(a, "min_temp"), high = number(a, "max_temp");
            if (set == null) return now.get(there.get(0).id()).state().equals("off") ? "It's off right now. Say turn on the heat first." : "It's keeping between two temperatures, so I can't set just one. That's for the Home Assistant app.";
            if (act.equals("step")) value = set + Math.signum(value) * (high != null && high > 50 ? 2 : 1);
            if (low != null && value < low || high != null && value > high) return "It only goes from " + (low == null ? "?" : Math.round(low)) + " to " + (high == null ? "?" : Math.round(high)) + ".";
            act = "degrees";
        }
        List<HouseGate.Call> calls = new ArrayList<>();
        for (List<Thing> kind : HouseWords.byKind(there)) {
            HouseGate.Call k = HouseGate.call(act, value, p.color(), kind);
            if (k == null) return "That one I leave alone.";
            calls.add(k);
        }
        for (HouseGate.Call k : calls) {
            HouseWire.Reply r = ask(c, k.path(), k.body());
            if (r.code() != 200) return r.code() == 400 || r.code() == 500 ? "Home Assistant wouldn't do that. It may not be able to." : r.code() == 403 ? "Home Assistant says I'm not allowed to do that." : "Home Assistant had trouble with that.";
        }
        String line = act.equals("degrees") && p.act().equals("step") ? (p.value() > 0 ? "Warmer it is: set to " : "Cooler it is: set to ") + HouseWords.number(value) + "." : HouseWords.done(p, value);
        int gone = p.things().size() - there.size();
        return line + (gone == 0 ? "" : gone == 1 ? " One didn't answer, though." : " " + gone + " didn't answer, though.");
    }

    // ------------------------------------------------------------------ what there is to choose from

    /** What Home Assistant told about itself last time; for the setup pages. `outside`: its own secure address, or null. */
    record All(List<Thing> things, boolean admin, String outside, int refused) {
    }

    static volatile All all;

    /** Says who she is, on a line that was just opened. */
    private static void greet(Context c, Map.Entry<String, HouseWire.Home> w, HouseWire.Line l) throws IOException, JSONException, Trouble {
        l.next();                                                                                       // "auth_required"
        l.send(new JSONObject().put("type", "auth").put("access_token", pass(c, w.getKey(), w.getValue(), false)).toString());
        if (!new JSONObject(l.next()).optString("type").equals("auth_ok")) {
            pass = null;
            Health.refused(c, Health.HOUSE, true);
            throw new Trouble("key", false);
        }
        Health.refused(c, Health.HOUSE, false);
    }

    /** Everything she could be given, by room. Not on the main thread. */
    static All look(Context c) throws Trouble {
        Trouble last = null;
        for (Map.Entry<String, HouseWire.Home> w : ways(c).entrySet()) {
            try (HouseWire.Line l = new HouseWire.Line(w.getKey(), w.getValue())) {
                greet(c, w, l);
                String[] ask = {"config/area_registry/list", "config/device_registry/list", "config/entity_registry/list_for_display", "get_states", "auth/current_user", "get_config"};
                Object[] got = new Object[ask.length];
                for (int n = 0; n < ask.length; n++) l.send(new JSONObject().put("id", n + 1).put("type", ask[n]).toString());
                for (int n = 0; n < ask.length; ) {
                    JSONObject o = new JSONObject(l.next());
                    int id = o.optInt("id") - 1;
                    if (!o.optString("type").equals("result") || id < 0 || id >= ask.length) continue;
                    // without the lists she couldn't tell which switches belong to a lock
                    if (!o.optBoolean("success") && id < 4) throw new Trouble("odd", false);
                    got[id] = o.opt("result");
                    n++;
                }
                return all = sorted(got);
            } catch (HouseWire.NotSent e) {
                last = new Trouble("offline", false);
            } catch (IOException | JSONException | ClassCastException e) {
                last = new Trouble(e instanceof IOException ? "offline" : "odd", false);
            }
        }
        throw last;
    }

    private static final List<String> ORDER = List.of(HouseGate.LIGHT, HouseGate.SWITCH, HouseGate.FAN, HouseGate.CLIMATE, HouseGate.COVER, HouseGate.MEDIA, HouseGate.OPENING, HouseGate.WARMTH, HouseGate.DAMP);

    private static All sorted(Object[] got) throws JSONException {
        Map<String, String> rooms = new HashMap<>(), where = new HashMap<>();
        JSONArray a = (JSONArray) got[0];
        for (int n = 0; n < a.length(); n++) rooms.put(a.getJSONObject(n).getString("area_id"), a.getJSONObject(n).optString("name"));
        a = (JSONArray) got[1];
        for (int n = 0; n < a.length(); n++) if (!a.getJSONObject(n).isNull("area_id")) where.put(a.getJSONObject(n).getString("id"), a.getJSONObject(n).getString("area_id"));
        Map<String, JSONObject> known = new HashMap<>();
        a = ((JSONObject) got[2]).getJSONArray("entities");
        for (int n = 0; n < a.length(); n++) known.put(a.getJSONObject(n).getString("ei"), a.getJSONObject(n));
        JSONArray states = (JSONArray) got[3];
        Map<String, String> sorts = new HashMap<>();
        for (int n = 0; n < states.length(); n++) {
            JSONObject t = states.getJSONObject(n).optJSONObject("attributes");
            sorts.put(states.getJSONObject(n).getString("entity_id"), t == null ? "" : t.optString("device_class"));
        }
        Set<String> guarded = new HashSet<>();
        // also those that have no state now: a lock that is off the network is still a lock
        for (Map.Entry<String, JSONObject> e : known.entrySet()) if (e.getValue().has("di") && HouseGate.guards(e.getKey(), sorts.getOrDefault(e.getKey(), ""))) guarded.add(e.getValue().getString("di"));
        List<Thing> out = new ArrayList<>();
        int refused = 0;
        for (int n = 0; n < states.length(); n++) {
            String id = states.getJSONObject(n).getString("entity_id");
            JSONObject t = states.getJSONObject(n).optJSONObject("attributes"), k = known.get(id);
            String name = t == null ? "" : t.optString("friendly_name"), device = k == null ? "" : k.optString("di"), room = k == null ? "" : k.optString("ai", where.getOrDefault(device, ""));
            if (name.isBlank()) name = id.substring(id.indexOf('.') + 1).replace('_', ' ');
            String kind = HouseGate.kind(id, name, sorts.get(id), k != null && (k.optBoolean("hb") || k.has("ec")), guarded.contains(device));
            if (kind != null) out.add(new Thing(id, name.strip(), rooms.getOrDefault(room, ""), kind, sorts.get(id)));
            else if (HouseGate.guards(id, sorts.get(id))) refused++;
        }
        out.sort(java.util.Comparator.comparing((Thing t) -> ORDER.indexOf(t.kind())).thenComparing(t -> t.name().toLowerCase(Locale.US)));
        JSONObject me = got[4] instanceof JSONObject o ? o : new JSONObject(), set = got[5] instanceof JSONObject o ? o : new JSONObject();
        String outside = set.isNull("external_url") ? null : HouseWire.address(set.optString("external_url"));
        return new All(out, me.optBoolean("is_admin"), outside == null || HouseWire.open(outside) ? null : outside, refused);
    }

    // ------------------------------------------------------------------ watching a few things

    /**
     * How these things are, the moment it changes, for as long as somebody looks: Home Assistant tells it, nothing is asked over and
     * over. Tries again by itself until closed. Both are called on the main thread, and never after `close`.
     */
    static final class Watch {
        private final Context c;
        private final List<Thing> of;
        private final Consumer<Map<String, JSONObject>> now;
        private final Consumer<Trouble> bad;
        private volatile boolean over;
        private volatile HouseWire.Line line;

        Watch(Context c, List<Thing> of, Consumer<Map<String, JSONObject>> now, Consumer<Trouble> bad) {
            this.c = c.getApplicationContext();
            this.of = List.copyOf(of);
            this.now = now;
            this.bad = bad;
            Thread t = new Thread(this::run, "house watch");
            t.setDaemon(true);
            t.start();
        }

        void close() {
            over = true;
            HouseWire.Line l = line;
            if (l != null) Hermes.background(() -> shut(l));
        }

        private static void shut(HouseWire.Line l) {
            try {
                l.close();
            } catch (IOException e) {
                // it was gone already
            }
        }

        private void tell(Runnable r) {
            main.post(() -> {
                if (!over) r.run();
            });
        }

        private void run() {
            for (long wait = 1000; !over; wait = Math.min(wait * 2, 15_000)) {
                try {
                    listen();
                } catch (Trouble t) {
                    tell(() -> bad.accept(t));
                } catch (RuntimeException e) {
                    Journal.put(c, "failed", "tool", "house watch", "error", e.getClass().getSimpleName());
                    tell(() -> bad.accept(new Trouble("odd", false)));
                }
                if (!over) SystemClock.sleep(wait);
            }
        }

        private void listen() throws Trouble {
            Trouble last = null;
            if (!may(c)) throw new Trouble("locked", false);
            for (Map.Entry<String, HouseWire.Home> w : ways(c).entrySet()) {
                try (HouseWire.Line l = new HouseWire.Line(w.getKey(), w.getValue())) {
                    line = l;
                    if (over) return;
                    greet(c, w, l);
                    JSONArray ids = new JSONArray();
                    for (Thing t : of) ids.put(t.id());
                    l.send(new JSONObject().put("id", 1).put("type", "subscribe_entities").put("entity_ids", ids).toString());
                    l.patient();
                    Map<String, JSONObject> all = new HashMap<>();
                    while (!over) {
                        JSONObject o = new JSONObject(l.next());
                        if (o.optString("type").equals("result") && !o.optBoolean("success")) throw new Trouble("odd", false);
                        if (!o.optString("type").equals("event")) continue;
                        change(all, o.getJSONObject("event"));
                        Map<String, JSONObject> copy = Map.copyOf(all);
                        tell(() -> now.accept(copy));
                    }
                    return;
                } catch (IOException e) {
                    last = new Trouble("offline", false);
                } catch (JSONException e) {
                    last = new Trouble("odd", false);
                } finally {
                    line = null;
                }
            }
            throw last;
        }

        /** Home Assistant's short form: "a" is new or whole, "c" what changed, "r" what is gone. What was handed out isn't touched. */
        private static void change(Map<String, JSONObject> all, JSONObject e) throws JSONException {
            JSONObject a = e.optJSONObject("a"), c = e.optJSONObject("c");
            JSONArray r = e.optJSONArray("r");
            if (a != null) for (String id : (Iterable<String>) a::keys) {
                JSONObject o = a.getJSONObject(id), t = o.optJSONObject("a");
                all.put(id, new JSONObject().put("state", o.optString("s")).put("attributes", t == null ? new JSONObject() : t));
            }
            if (c != null) for (String id : (Iterable<String>) c::keys) {
                if (!all.containsKey(id)) continue;
                JSONObject o = new JSONObject(all.get(id).toString()), more = c.getJSONObject(id).optJSONObject("+"), less = c.getJSONObject(id).optJSONObject("-");
                JSONObject t = o.getJSONObject("attributes");
                if (more != null) {
                    if (more.has("s")) o.put("state", more.getString("s"));
                    JSONObject n = more.optJSONObject("a");
                    if (n != null) for (String k : (Iterable<String>) n::keys) t.put(k, n.get(k));
                }
                JSONArray gone = less == null ? null : less.optJSONArray("a");
                for (int n = 0; gone != null && n < gone.length(); n++) t.remove(gone.getString(n));
                all.put(id, o);
            }
            for (int n = 0; r != null && n < r.length(); n++) all.remove(r.getString(n));
        }
    }

    /** The cover of what plays, small; null when there is none to show. Only what Home Assistant itself hands out. */
    static void picture(Context c, String path, int size, Consumer<android.graphics.Bitmap> then) {
        Context app = c.getApplicationContext();
        Hermes.background(() -> {
            android.graphics.Bitmap out = null;
            try {
                if (may(app)) for (Map.Entry<String, HouseWire.Home> w : ways(app).entrySet()) {
                    try {
                        byte[] b = HouseWire.picture(w.getKey(), w.getValue(), path);
                        if (b == null) break;
                        android.graphics.BitmapFactory.Options o = new android.graphics.BitmapFactory.Options();
                        o.inJustDecodeBounds = true;
                        android.graphics.BitmapFactory.decodeByteArray(b, 0, b.length, o);
                        o.inJustDecodeBounds = false;
                        for (o.inSampleSize = 1; Math.min(o.outWidth, o.outHeight) / (o.inSampleSize * 2) >= size; ) o.inSampleSize *= 2;
                        out = android.graphics.BitmapFactory.decodeByteArray(b, 0, b.length, o);
                        break;
                    } catch (IOException e) {
                        // the other address, or no picture
                    }
                }
            } catch (Trouble t) {
                // the panel says so already
            }
            android.graphics.Bitmap got = out;
            main.post(() -> then.accept(got));
        });
    }

    // ------------------------------------------------------------------ the card on Today

    /** The lights that are on, as last seen while it matters: when you're out, or late. Null: nothing to show. */
    static volatile List<Thing> left;

    /** Looks, when it matters; true when there is something new to draw. Not on the main thread. */
    static boolean glance(Context c) {
        List<Thing> was = left, lights = new ArrayList<>(), on = new ArrayList<>();
        for (Thing t : things(c)) if (t.kind().equals(HouseGate.LIGHT)) lights.add(t);
        try {
            int h = LocalTime.now().getHour();
            if (lights.isEmpty() || !ready(c) || !may(c) || h >= 5 && h < 22 && wifi(c, Keys.get(c, WIFI)) != null) left = null;
            else {
                Map<String, JSONObject> now = states(c, lights);
                for (Thing t : lights) if (now.get(t.id()) != null && now.get(t.id()).optString("state").equals("on")) on.add(t);
                left = on.isEmpty() ? null : on;
            }
        } catch (Trouble t) {
            left = null;
        }
        return !java.util.Objects.equals(was, left);
    }

    // ------------------------------------------------------------------ finding it, signing in

    /** One that answered on this Wi-Fi. */
    record Found(String name, String address) {
    }

    /** Looks for Home Assistant on this Wi-Fi until closed; `changed` on the main thread. */
    static final class Search implements NsdManager.DiscoveryListener {
        final Map<String, Found> all = new TreeMap<>();
        private final Map<String, NsdManager.ServiceInfoCallback> asked = new HashMap<>();
        private final NsdManager nsd;
        private final Runnable changed;
        private boolean over;

        Search(Context c, Runnable changed) {
            nsd = c.getSystemService(NsdManager.class);
            this.changed = changed;
            nsd.discoverServices("_home-assistant._tcp", NsdManager.PROTOCOL_DNS_SD, (Network) null, main::post, this);
        }

        void close() {
            if (over) return;
            over = true;
            try {
                nsd.stopServiceDiscovery(this);
            } catch (IllegalArgumentException e) {
                // it hadn't begun
            }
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
                    byte[] name = s.getAttributes().get("location_name"), own = s.getAttributes().get("internal_url");
                    String at = own == null || own.length == 0 ? null : HouseWire.address(new String(own, StandardCharsets.UTF_8));
                    // the address it answered from, unless it goes by a secure one of its own
                    if (at == null || HouseWire.open(at)) for (InetAddress a : s.getHostAddresses()) if (a instanceof Inet4Address && HouseWire.inside(a)) at = "http://" + a.getHostAddress() + ":" + s.getPort();
                    if (at == null || over) return;
                    all.put(id, new Found(name == null || name.length == 0 ? "Home Assistant" : new String(name, StandardCharsets.UTF_8), at));
                    changed.run();
                }

                @Override
                public void onServiceLost() {
                    if (all.remove(id) != null && !over) changed.run();
                }

                @Override
                public void onServiceInfoCallbackRegistrationFailed(int error) {
                }

                @Override
                public void onServiceInfoCallbackUnregistered() {
                }
            };
            asked.put(id, k);
            nsd.registerServiceInfoCallback(i, main::post, k);
        }

        @Override
        public void onDiscoveryStarted(String type) {
        }

        @Override
        public void onDiscoveryStopped(String type) {
        }

        @Override
        public void onServiceLost(NsdServiceInfo i) {
        }

        @Override
        public void onStartDiscoveryFailed(String type, int error) {
            over = true;
        }

        @Override
        public void onStopDiscoveryFailed(String type, int error) {
        }
    }

    /** Can this address be used from here, and is it Home Assistant? Null when it is; else what to tell you. For an open one, `wifi` gets the name of this Wi-Fi. */
    static String check(Context c, String base, String[] wifi) {
        HouseWire.Home h = null;
        Wifi w = wifi(c);
        if (w != null) wifi[0] = w.name;
        if (HouseWire.open(base)) {
            if (w == null) return "That address only works on your home Wi-Fi, and the phone isn't on any Wi-Fi.";
            if (w.name == null && !Stay.on(c)) return "I can't see which Wi-Fi this is, and I only use that address on your own. Turn on Location in the phone's settings, let me use it, and try again.";
            h = on(w.net);
        }
        try {
            HouseWire.Reply r = HouseWire.ask(base, h, "/auth/providers", null, null, null);
            return r.code() == 200 && r.body().contains("\"type\"") ? null : "Something answers at that address, but it isn't Home Assistant.";
        } catch (IOException e) {
            Journal.put(c, "house not there", "error", e.getCause() == null ? e.getClass().getSimpleName() : e.getCause().getClass().getSimpleName());
            return HouseWire.open(base) ? "Nothing answers there on this Wi-Fi." : "I couldn't reach that address safely. Check it, and that its certificate is valid.";
        }
    }

    /** Swaps the code from the sign-in page for a pass of her own; true when it is kept. Not on the main thread. */
    static boolean signedIn(Context c, String base, String wifi, String client, String code) {
        try {
            HouseWire.Home h = !HouseWire.open(base) ? null : Stay.on(c) ? here(c) : wifi(c, wifi);
            HouseWire.Reply r = HouseWire.ask(base, h, "/auth/token", null, FORM, "grant_type=authorization_code&code=" + form(code) + "&client_id=" + form(client));
            if (r.code() != 200) return false;
            return keep(c, base, wifi, REFRESH, new JSONObject(r.body()).getString("refresh_token"), client);
        } catch (IOException | JSONException e) {
            Journal.put(c, "failed", "tool", "house sign in", "error", e.getClass().getSimpleName());
            return false;
        }
    }

    /** All of it or none. An address without encryption is the one at home. */
    static boolean keep(Context c, String base, String wifi, String as, String secret, String client) {
        // the same house again keeps its other address and Wi-Fi; another one starts from nothing, and gets nothing of the old one's
        String was = Keys.get(c, HOME), known = Keys.get(c, WIFI);
        boolean same = base.equals(was);
        if (same && known != null && wifi != null) wifi = List.of(known.split("\n")).contains(wifi) ? known : known + "\n" + wifi;
        if (was != null && !same) choose(c, List.of());
        for (String s : same ? new String[]{TOKEN, REFRESH, CLIENT} : new String[]{HOME, AWAY, TOKEN, REFRESH, CLIENT, WIFI}) Keys.forget(c, s);
        pass = null;
        boolean ok = Keys.put(c, HOME, base) && Keys.put(c, as, secret) && (client == null || Keys.put(c, CLIENT, client)) && (wifi == null || Keys.put(c, WIFI, wifi));
        if (!ok) for (String s : new String[]{HOME, TOKEN, REFRESH, CLIENT, WIFI}) Keys.forget(c, s);
        Health.refused(c, Health.HOUSE, false);
        return ok;
    }

    static String why(Trouble t) {
        return switch (t.why) {
            case "key" -> "Home Assistant wants you to sign in again. That's in the Nyx app: Settings, Setup and connections.";
            case "away" -> "You're not on your home Wi-Fi, and I have no way in from outside.";
            case "wifi" -> "I can't tell whether this is your home Wi-Fi. Turn on Location and I can.";
            case "locked" -> "Unlock the phone first, then ask me again.";
            case "offline" -> t.sent ? "Home Assistant didn't answer, so I'm not sure that happened." : "I can't reach Home Assistant right now.";
            default -> "Home Assistant gave me an answer I don't understand.";
        };
    }
}
