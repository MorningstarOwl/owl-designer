package house.owl.nyx.brain;

import android.content.Context;
import android.util.Log;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.File;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * The house through Home Assistant (Phase 4 B3), on the LAN with the token in files/ha.json (the face's weather
 * uses the same file).
 *
 * - Lights, fans, switches and simple state questions go to HA's own local intent handler
 *   (`conversation.home_assistant`, POST /api/conversation/process): it knows the house's names and areas, and only
 *   what is exposed to Assist. Never the Owl Router or Hermes agents: anything HA can't resolve here is the big
 *   brain's (Mind escalates it). Locks, doors, the alarm system and cameras never reach this class (Rules).
 * - A room's temperature or humidity: that area's sensors, read through HA's template API.
 * - The weather: `weather.openweathermap` now, and its daily forecast (weather.get_forecasts).
 *
 * "In here" is the phone's own room (files/brain.json {"room": "Master Bedroom"}); "bedroom" means the master bedroom
 * unless brain.json's "aliases" say otherwise. A lights or fans command that names no room means her room too
 * ("turn off the lights" from the phone: the master bedroom's), as a Voice PE in a room would.
 */
public final class House {
    static final String TAG = "NyxHouse";
    private static final int TIMEOUT_MS = 4000;
    private final Context ctx;
    private String url = "", token = "", weatherEntity = "weather.openweathermap", room = "";
    private final Map<String, String> aliases = new LinkedHashMap<>();
    private List<String[]> areas;            // {id, name}
    private long areasAt;

    public House(Context c) {
        ctx = c.getApplicationContext();
        try {
            JSONObject j = new JSONObject(read(new File(ctx.getFilesDir(), "ha.json")));
            url = j.optString("url", "").replaceAll("/+$", "");
            token = j.optString("token", "");
            weatherEntity = j.optString("weather", weatherEntity);
        } catch (Exception e) {
            Log.w(TAG, "no files/ha.json: the house is out of reach");
        }
        aliases.put("bedroom", "master bedroom");
        aliases.put("main bedroom", "master bedroom");
        aliases.put("foyer", "front foyer");
        aliases.put("entryway", "front foyer");
        aliases.put("laundry", "laundry room");
        try {
            File f = new File(ctx.getFilesDir(), "brain.json");
            if (f.isFile()) {
                JSONObject b = new JSONObject(read(f));
                room = b.optString("room", "");
                JSONObject al = b.optJSONObject("aliases");
                if (al != null) for (java.util.Iterator<String> it = al.keys(); it.hasNext(); ) {
                    String k = it.next();
                    aliases.put(k.toLowerCase(Locale.US), al.getString(k).toLowerCase(Locale.US));
                }
            }
        } catch (Exception e) {
            Log.w(TAG, "bad files/brain.json", e);
        }
    }

    public boolean configured() {
        return !url.isEmpty() && !token.isEmpty();
    }

    /** What HA did or said. ok=false with reason "unreachable" when the LAN or HA is down. */
    public static final class Result {
        public boolean ok, unreachable;
        public String type = "", speech = "", code = "";
        public List<String> names = new ArrayList<>();
        public List<String> areas = new ArrayList<>();
        public JSONObject raw;
    }

    // ------------------------------------------------------------------ talking to HA

    private String call(String method, String path, String body) throws Exception {
        HttpURLConnection c = (HttpURLConnection) new URL(url + path).openConnection();
        c.setRequestMethod(method);
        c.setConnectTimeout(TIMEOUT_MS);
        c.setReadTimeout(TIMEOUT_MS * 2);
        c.setRequestProperty("Authorization", "Bearer " + token);
        c.setRequestProperty("Content-Type", "application/json");
        if (body != null) {
            c.setDoOutput(true);
            try (OutputStream o = c.getOutputStream()) {
                o.write(body.getBytes(StandardCharsets.UTF_8));
            }
        }
        int code = c.getResponseCode();
        try (InputStream in = code < 400 ? c.getInputStream() : c.getErrorStream()) {
            String s = in == null ? "" : new String(in.readAllBytes(), StandardCharsets.UTF_8);
            if (code >= 400) throw new java.io.IOException("HA answered " + code);
            return s;
        } finally {
            c.disconnect();
        }
    }

    /** "In here" → the phone's room; "bedroom" → "master bedroom" (whole words, once each). */
    String rooms(String text) {
        String t = text.toLowerCase(Locale.US).replaceAll("[.!?]+$", "");
        if (!room.isEmpty()) t = t.replaceAll("\\b(?:in here|here|in this room)\\b", "in the " + room.toLowerCase(Locale.US));
        for (Map.Entry<String, String> a : aliases.entrySet()) {
            if (!t.contains(a.getValue())) t = t.replaceAll("\\b" + Pattern.quote(a.getKey()) + "\\b", a.getValue());
        }
        return t;
    }

    private static final Pattern GENERIC = Pattern.compile("\\b(?:lights?|lamps?|fans?)\\b");
    private static final Pattern WHOLE_HOUSE = Pattern.compile("\\b(?:all|every\\w*|house|home|downstairs|upstairs)\\b");

    /** A lights or fans command naming no room (after rooms()) gets "in the <her room>"; anything else is as said. */
    String here(String t) {
        if (room.isEmpty() || !GENERIC.matcher(t).find() || WHOLE_HOUSE.matcher(t).find()) return t;
        String r = room.toLowerCase(Locale.US);
        if (t.contains(r)) return t;
        try {
            for (String[] a : areas()) {
                String n = a[1].toLowerCase(Locale.US);
                if (t.contains(n) || t.replace("'", "").contains(n.replace("'", ""))) return t;
            }
        } catch (Exception e) {
            Log.w(TAG, "no areas, so no room added: " + e);
            return t;
        }
        return t + " in the " + r;
    }

    /** HA's own intent handler on `text`; with her room added (here()), and as said if that finds nothing. */
    public Result conversation(String text) {
        String said = rooms(text), mine = here(said);
        Result r = conversation1(mine);
        if (!mine.equals(said) && !r.ok && !r.unreachable) {
            Log.i(TAG, "nothing in her room for \"" + mine + "\"; as said");
            r = conversation1(said);
        }
        return r;
    }

    // ------------------------------------------------------------------ a room's own lights and fans

    /**
     * A lights or fans command, resolved in one room before HA's sentence matcher sees it: the room `text` names, or
     * hers when it names none. HA's matcher only knows full names ("Master Bedroom Main Lights"), so "turn off the
     * main lights" from the bedroom fell to its fuzzy match and turned off the kitchen's, and "turn the lights up to
     * 100%" read as a cover position and set the bedroom speaker's volume. Here a device is named the way you would
     * name it in its room ("main lights", "Grace's lamp"), and brightness goes to the room's lights; anything else is
     * HA's (conversation()).
     */
    public Result control(String text, String action, Integer pct) {
        Result r = null;
        try {
            if (configured()) r = direct(rooms(text), action, pct);
        } catch (Exception e) {
            Log.w(TAG, "her room's devices failed, so HA's words: " + e);
        }
        return r != null ? r : conversation(text);
    }

    private static final Pattern LAMP = Pattern.compile("\\blamps?\\b");
    private static final Pattern LIGHT = Pattern.compile("\\b(?:lights?|lamps?|bulbs?)\\b");

    private Result direct(String t, String action, Integer pct) throws Exception {
        if (action == null || !action.matches("turn_on|turn_off|toggle|set_brightness")) return null;
        // the room: the only one named, else hers (unless it's the whole house)
        List<String[]> named = new ArrayList<>();
        String bare = t.replace("'s", "s").replace("'", "");
        for (String[] a : areas()) {
            String n = a[1].toLowerCase(Locale.US);
            if (t.contains(n) || bare.contains(n.replace("'s", "s").replace("'", ""))) named.add(a);
        }
        String[] area = null;
        if (named.size() == 1) area = named.get(0);
        else if (named.isEmpty() && !room.isEmpty() && !WHOLE_HOUSE.matcher(t).find())
            for (String[] a : areas()) if (a[1].equalsIgnoreCase(room)) area = a;
        if (area == null) return null;

        // a device named as you'd name it in its room: "main lights" for "Master Bedroom Main Lights"
        // longest name wins; on a tie, the one said exactly ("cabinet lights": "Cabinet Lights", not "Cabinet Light")
        String said = " " + words(t, area[1], true) + " ", exact = " " + words(t, area[1], false) + " ";
        List<String[]> devices = devices(area[0]), hit = new ArrayList<>();
        String[] best = null;
        int bestScore = 0;
        for (String[] d : devices) {
            String n = words(d[1], area[1], true);
            if (n.isEmpty() || !said.contains(" " + n + " ")) continue;
            int score = n.length() * 2 + (exact.contains(" " + words(d[1], area[1], false) + " ") ? 1 : 0);
            if (score > bestScore) {
                best = d;
                bestScore = score;
            }
        }
        boolean brightness = "set_brightness".equals(action) && pct != null;
        if (best != null) {
            if (brightness && !best[0].startsWith("light.")) return null;
            hit.add(best);
        } else if (brightness && LIGHT.matcher(t).find()) {
            // "turn the lights up to 100%", "dim the lamps": the room's lights (lamps only, when that's the word)
            boolean lamps = LAMP.matcher(t).find() && !t.matches(".*\\blights?\\b.*");
            for (String[] d : devices)
                if (d[0].startsWith("light.") && (!lamps || d[1].toLowerCase(Locale.US).contains("lamp"))) hit.add(d);
        }
        if (hit.isEmpty()) return null;

        Result r = new Result();
        JSONArray ids = new JSONArray();
        for (String[] d : hit) {
            ids.put(d[0]);
            r.names.add(d[1]);
        }
        String domain = hit.get(0)[0].substring(0, hit.get(0)[0].indexOf('.'));
        JSONObject body = new JSONObject().put("entity_id", hit.size() == 1 ? hit.get(0)[0] : ids);
        String service = action;
        if (brightness) {
            service = "turn_on";
            body.put("brightness_pct", Math.max(1, Math.min(100, pct)));
        }
        call("POST", "/api/services/" + domain + "/" + service, body.toString());
        if (hit.size() > 1) r.areas.add(area[1]);
        r.ok = true;
        r.type = "action_done";
        r.code = "direct";
        r.speech = domain + "." + service + " in " + area[1];
        Log.i(TAG, "in the " + area[1] + ": " + domain + "." + service + " " + ids + " for \"" + t + "\"");
        return r;
    }

    /** "Master Bedroom Main Lights" in the master bedroom → "main light": the room's name off, singular, no 's. */
    static String words(String s, String area, boolean singular) {
        String t = (" " + s.toLowerCase(Locale.US).replaceAll("[^a-z0-9' ]", " ") + " ").replace("'s ", "s ").replace("'", "");
        String a = area.toLowerCase(Locale.US).replace("'s", "s").replace("'", "");
        t = t.replace(" " + a + " ", " ");
        if (a.startsWith("master ")) t = t.replace(" " + a.substring(7) + " ", " ");
        if (singular) t = t.replaceAll(" (light|lamp|fan|bulb)s ", " $1 ");
        return t.replaceAll("\\s+", " ").trim();
    }

    private final Map<String, List<String[]>> devices = new java.util.HashMap<>();
    private final Map<String, Long> devicesAt = new java.util.HashMap<>();

    /** An area's working lights and fans: {entity_id, name}, cached for a minute. */
    synchronized List<String[]> devices(String areaId) throws Exception {
        Long at = devicesAt.get(areaId);
        if (at != null && System.currentTimeMillis() - at < 60_000) return devices.get(areaId);
        String s = call("POST", "/api/template", new JSONObject().put("template",
                "{% for e in area_entities('" + areaId + "') if e.split('.')[0] in ['light', 'fan']"
                        + " and states(e) not in ['unavailable', 'unknown'] %}{{ e }}|{{ state_attr(e, 'friendly_name') }}\n{% endfor %}").toString());
        List<String[]> out = new ArrayList<>();
        for (String line : s.split("\n")) {
            String[] p = line.split("\\|", 2);
            if (p.length == 2 && !p[1].isBlank()) out.add(new String[]{p[0].trim(), p[1].trim()});
        }
        devices.put(areaId, out);
        devicesAt.put(areaId, System.currentTimeMillis());
        return out;
    }

    private Result conversation1(String text) {
        Result r = new Result();
        if (!configured()) {
            r.unreachable = true;
            r.code = "no ha.json";
            return r;
        }
        try {
            String body = new JSONObject().put("text", text).put("language", "en")
                    .put("agent_id", "conversation.home_assistant").toString();
            JSONObject res = new JSONObject(call("POST", "/api/conversation/process", body)).getJSONObject("response");
            r.raw = res;
            r.type = res.optString("response_type");
            r.speech = res.optJSONObject("speech") == null ? "" : res.getJSONObject("speech").getJSONObject("plain").optString("speech");
            JSONObject data = res.optJSONObject("data");
            if (data != null) {
                r.code = data.optString("code", "");
                JSONArray ok = data.optJSONArray("success");
                if (ok != null) for (int i = 0; i < ok.length(); i++) {
                    JSONObject o = ok.getJSONObject(i);
                    if ("entity".equals(o.optString("type"))) r.names.add(o.optString("name"));
                    if ("area".equals(o.optString("type"))) r.areas.add(o.optString("name"));
                }
            }
            r.ok = r.type.equals("action_done") || r.type.equals("query_answer");
        } catch (Exception e) {
            r.unreachable = true;
            r.code = e.toString();
            Log.w(TAG, "HA conversation failed: " + e);
        }
        return r;
    }

    // ------------------------------------------------------------------ a room's readings

    /** The areas: {id, name}, cached for 10 minutes. */
    synchronized List<String[]> areas() throws Exception {
        if (areas != null && System.currentTimeMillis() - areasAt < 600_000) return areas;
        String s = call("POST", "/api/template", new JSONObject().put("template",
                "{% for a in areas() %}{{ a }}|{{ area_name(a) }}\n{% endfor %}").toString());
        List<String[]> out = new ArrayList<>();
        for (String line : s.split("\n")) {
            String[] p = line.split("\\|", 2);
            if (p.length == 2) out.add(new String[]{p[0].trim(), p[1].trim()});
        }
        areas = out;
        areasAt = System.currentTimeMillis();
        return out;
    }

    /** The area named in `text` (after rooms()), or null. Longest name first ("master bedroom" over "bedroom"). */
    String[] area(String text) throws Exception {
        String t = rooms(text);
        String[] best = null;
        for (String[] a : areas()) {
            String n = a[1].toLowerCase(Locale.US).replace("'", "'");
            String bare = n.replace("'s", "s").replace("'", "");
            if ((t.contains(n) || t.replace("'", "").contains(bare)) && (best == null || n.length() > best[1].length())) best = a;
        }
        return best;
    }

    /** A room's temperature or humidity: "68 degrees" / "36 percent", or null when it has no such sensor. */
    public String reading(String text, Result r) {
        String dc = text.toLowerCase(Locale.US).matches(".*\\b(?:humid|humidity)\\b.*") ? "humidity" : "temperature";
        try {
            String[] a = area(text);
            if (a == null) return null;
            String tpl = "{% set ns = namespace(v=[]) %}{% for e in area_entities('" + a[0] + "') %}"
                    + "{% if e.startswith('sensor.') and state_attr(e, 'device_class') == '" + dc + "'"
                    + " and states(e) | is_number %}{% set ns.v = ns.v + [states(e) | float] %}{% endif %}{% endfor %}"
                    + "{{ (ns.v | sum / ns.v | length) | round(0) | int if ns.v else '' }}";
            String v = call("POST", "/api/template", new JSONObject().put("template", tpl).toString()).trim();
            if (v.isEmpty()) return null;
            r.ok = true;
            r.names.add(a[1]);
            return v + (dc.equals("humidity") ? " percent" : " degrees");
        } catch (Exception e) {
            r.unreachable = true;
            r.code = e.toString();
            return null;
        }
    }

    // ------------------------------------------------------------------ the weather

    /** Now: {condition, temperature, humidity, wind}. Forecast days: {condition, high, low, rain%}. */
    public static final class Weather {
        public String condition = "";
        public double temp = Double.NaN, humidity = Double.NaN, wind = Double.NaN;
        public List<double[]> days = new ArrayList<>();      // {high, low, rain%}
        public List<String> dayConditions = new ArrayList<>();
        public List<String> dayNames = new ArrayList<>();
    }

    public Weather weather(boolean forecast) throws Exception {
        if (!configured()) throw new java.io.IOException("no ha.json");
        Weather w = new Weather();
        JSONObject st = new JSONObject(call("GET", "/api/states/" + weatherEntity, null));
        w.condition = st.optString("state", "");
        JSONObject a = st.optJSONObject("attributes");
        if (a != null) {
            w.temp = a.optDouble("temperature", Double.NaN);
            w.humidity = a.optDouble("humidity", Double.NaN);
            w.wind = a.optDouble("wind_speed", Double.NaN);
        }
        if (forecast) {
            String body = new JSONObject().put("entity_id", weatherEntity).put("type", "daily").toString();
            JSONObject res = new JSONObject(call("POST", "/api/services/weather/get_forecasts?return_response", body));
            JSONObject sr = res.optJSONObject("service_response");
            JSONObject ent = sr == null ? null : sr.optJSONObject(weatherEntity);
            JSONArray f = ent == null ? null : ent.optJSONArray("forecast");
            if (f != null) for (int i = 0; i < f.length(); i++) {
                JSONObject d = f.getJSONObject(i);
                w.days.add(new double[]{d.optDouble("temperature", Double.NaN), d.optDouble("templow", Double.NaN),
                        d.optDouble("precipitation_probability", Double.NaN)});
                w.dayConditions.add(d.optString("condition", ""));
                String dt = d.optString("datetime", "");
                String name = "";
                try {
                    name = java.time.OffsetDateTime.parse(dt).atZoneSameInstant(java.time.ZoneId.systemDefault())
                            .getDayOfWeek().getDisplayName(java.time.format.TextStyle.FULL, Locale.US);
                } catch (Exception ignored) {
                }
                w.dayNames.add(name);
            }
        }
        return w;
    }

    /** HA's condition names as she'd say them. */
    public static String condition(String c) {
        switch (c) {
            case "clear-night": return "clear";
            case "partlycloudy": return "partly cloudy";
            case "lightning-rainy": return "stormy";
            case "lightning": return "stormy";
            case "snowy-rainy": return "sleety";
            case "windy-variant": return "windy";
            case "exceptional": return "wild";
            case "pouring": return "pouring";
            default: return c.replace('-', ' ');
        }
    }

    private static String read(File f) throws Exception {
        return new String(Files.readAllBytes(f.toPath()), StandardCharsets.UTF_8);
    }

    static String lower(String s) {
        Matcher m = Pattern.compile("^(?:the )?(.*)$").matcher(s.toLowerCase(Locale.US));
        return m.find() ? m.group(1) : s;
    }
}
