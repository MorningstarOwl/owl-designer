package house.owl.nyx.face;

import android.content.Context;
import android.util.Log;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.File;
import java.io.FileNotFoundException;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/**
 * The weather and her mood from Home Assistant, a port of owl-avatar's weather.py. The address and token come from
 * files/ha.json in the app's files dir ({"url", "token", "weather"?, "hot"?, "mood_entity"?}), pushed there with
 * tools/nyx; never in the APK or the repo, and never logged. Weather every 10 minutes, the mood every 30 s; weather
 * older than an hour counts as unknown.
 */
final class Weather extends Thread {
    private static final long WEATHER_EVERY = 600_000, MOOD_EVERY = 30_000, STALE = 3_600_000;

    private final File config;
    private String url, token, entity, moodEntity;
    private Double hot;
    private volatile String condition, unit, mood;
    private volatile Double temperature;
    private volatile long weatherAt;
    private volatile boolean stop;

    Weather(Context ctx) {
        super("nyx-weather");
        setDaemon(true);
        config = new File(ctx.getFilesDir(), "ha.json");
    }

    private long configStamp = -1;
    private boolean configOk;

    private boolean loadConfig() {
        long stamp = config.lastModified();
        if (stamp == configStamp) return configOk;
        configStamp = stamp;
        configOk = false;
        try {
            JSONObject j = new JSONObject(new String(Files.readAllBytes(config.toPath()), StandardCharsets.UTF_8));
            url = j.getString("url").replaceAll("/+$", "");
            token = j.getString("token");
            entity = j.optString("weather", "");
            moodEntity = j.optString("mood_entity", "");
            hot = j.has("hot") ? j.getDouble("hot") : null;
            configOk = !url.isEmpty() && !token.isEmpty();
            return configOk;
        } catch (Exception e) {
            return false;
        }
    }

    private Object get(String path) throws Exception {
        HttpURLConnection c = (HttpURLConnection) new URL(url + path).openConnection();
        c.setConnectTimeout(10_000);
        c.setReadTimeout(10_000);
        c.setRequestProperty("Authorization", "Bearer " + token);
        int code = c.getResponseCode();
        if (code == 404) throw new FileNotFoundException(path);
        if (code != 200) throw new Exception("HTTP " + code);
        try (InputStream in = c.getInputStream()) {
            String s = new String(in.readAllBytes(), StandardCharsets.UTF_8);
            return s.trim().startsWith("[") ? new JSONArray(s) : new JSONObject(s);
        }
    }

    private JSONObject state(String e) throws Exception {
        return (JSONObject) get("/api/states/" + URLEncoder.encode(e, "UTF-8"));
    }

    private String findWeather() throws Exception {
        String wanted = entity.isEmpty() ? "weather.openweathermap" : entity;
        try {
            state(wanted);
            return wanted;
        } catch (FileNotFoundException ignored) {
        }
        JSONArray all = (JSONArray) get("/api/states");
        List<String> names = new ArrayList<>();
        for (int i = 0; i < all.length(); i++) {
            String id = all.getJSONObject(i).getString("entity_id");
            if (id.startsWith("weather.")) names.add(id);
        }
        Collections.sort(names);
        return names.isEmpty() ? null : names.get(0);
    }

    private void readWeather() throws Exception {
        if (entity.isEmpty() || !entity.startsWith("weather.")) {
            String e = findWeather();
            if (e == null) return;
            entity = e;
            Log.i(Rig.TAG, "weather: " + entity);
        }
        JSONObject s = state(entity);
        JSONObject a = s.optJSONObject("attributes");
        String cond = s.optString("state", null);
        Double t = a != null && a.has("temperature") ? a.getDouble("temperature") : null;
        unit = a != null ? a.optString("temperature_unit", "°C") : "°C";
        if (cond != null && !cond.equals(condition)) Log.i(Rig.TAG, "weather: " + cond + ", " + t + " " + unit);
        condition = cond;
        temperature = t;
        weatherAt = System.currentTimeMillis();
    }

    private void readMood() throws Exception {
        String st = state(moodEntity).optString("state", "");
        mood = st.isEmpty() || st.equals("unknown") || st.equals("unavailable") ? null : st;
    }

    @Override
    public void run() {
        long nextWeather = 0, nextMood = 0;
        while (!stop) {
            if (!loadConfig()) {                     // no ha.json yet: look again in a minute
                sleepMs(60_000);
                continue;
            }
            long now = System.currentTimeMillis();
            if (now >= nextWeather) {
                try {
                    readWeather();
                    nextWeather = now + WEATHER_EVERY;
                } catch (Exception e) {
                    Log.w(Rig.TAG, "weather: " + e.getClass().getSimpleName() + ": " + e.getMessage());
                    nextWeather = now + 120_000;
                }
            }
            if (!moodEntity.isEmpty() && now >= nextMood) {
                try {
                    readMood();
                } catch (Exception e) {
                    Log.w(Rig.TAG, "mood: " + e.getClass().getSimpleName());
                }
                nextMood = now + MOOD_EVERY;
            }
            sleepMs(Math.max(1000, Math.min(nextWeather, moodEntity.isEmpty() ? nextWeather : nextMood)
                    - System.currentTimeMillis()));
        }
    }

    private static void sleepMs(long ms) {
        try {
            Thread.sleep(ms);
        } catch (InterruptedException ignored) {
        }
    }

    void finish() {
        stop = true;
        interrupt();
    }

    private boolean fresh() {
        return condition != null && System.currentTimeMillis() - weatherAt < STALE;
    }

    String condition() {
        return fresh() ? condition : null;
    }

    Double temperature() {
        return fresh() ? temperature : null;
    }

    String mood() {
        return mood;
    }

    /** "rain" | "snow" | "hot" | null: which weather scene fits now. */
    String kind() {
        if (!fresh()) return null;
        String c = condition;
        if (c.equals("rainy") || c.equals("pouring") || c.equals("lightning-rainy")) return "rain";
        if (c.equals("snowy") || c.equals("snowy-rainy")) return "snow";
        Double t = temperature;
        if (c.equals("sunny") && t != null) {
            double h = hot != null ? hot : (unit != null && unit.contains("F") ? 82 : 28);
            if (t >= h) return "hot";
        }
        return null;
    }
}
