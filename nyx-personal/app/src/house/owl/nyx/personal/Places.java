package house.owl.nyx.personal;

import android.content.Context;
import android.content.SharedPreferences;
import android.content.pm.PackageInfo;
import android.content.pm.PackageManager;
import android.os.Build;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.io.IOException;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.time.Instant;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.function.Consumer;

import house.owl.nyx.brain.PlaceWords.Here;
import house.owl.nyx.brain.PlaceWords.Place;

/**
 * Google's place search (Places API, Text Search). What leaves the phone: the words searched for and roughly where you
 * are (to about 100 metres). What comes back is kept in memory for a few minutes only, as Google's terms ask.
 */
final class Places {
    static final String KEY = "google_maps";
    /** 1,000 searches a month are free at this price level: 31 days of 32 stay under it. */
    static final int A_DAY = 32;
    private static final String GOOGLE = "https://places.googleapis.com/v1/places:searchText";
    /** Rating, hours and the phone number are the "Enterprise" level; reviews and photos would cost more. */
    private static final String FIELDS = "places.id,places.displayName,places.formattedAddress,places.location,places.rating,places.userRatingCount,places.businessStatus,"
            + "places.nationalPhoneNumber,places.googleMapsUri,places.currentOpeningHours.openNow,places.currentOpeningHours.nextOpenTime,places.currentOpeningHours.nextCloseTime,"
            + "places.currentOpeningHours.weekdayDescriptions";
    private static final ExecutorService one = Executors.newSingleThreadExecutor();
    private static final Handler main = new Handler(Looper.getMainLooper());
    /** A made-up Google on the connected computer; only ever on the emulator. */
    private static volatile String pretend;

    /** `error` is null, or "limit" (ours or Google's), "key", "offline", "google". */
    record Found(List<Place> places, String error) {
    }

    private Places() {
    }

    static void pretend(String url) {
        if (Build.HARDWARE.equals("ranchu")) pretend = url.isEmpty() ? null : url;
    }

    static boolean ready(Context c) {
        return pretend != null || Keys.has(c, KEY);
    }

    static void search(Context c, String what, boolean openNow, boolean nearest, Here here, Consumer<Found> then) {
        Context app = c.getApplicationContext();
        one.execute(() -> {
            long t0 = SystemClock.elapsedRealtime();
            Found f = search(app, what, openNow, nearest, here);
            Journal.put(app, "places", "found", f.places().size(), "error", f.error(), "ms", SystemClock.elapsedRealtime() - t0, "today", used(app));
            main.post(() -> then.accept(f));
        });
    }

    private static Found search(Context c, String what, boolean openNow, boolean nearest, Here here) {
        if (used(c) >= A_DAY) return new Found(List.of(), "limit");
        String to = pretend, key = to != null ? "pretend" : Keys.get(c, KEY);
        if (key == null) return new Found(List.of(), "key");
        HttpURLConnection h = null;
        try {
            JSONObject q = new JSONObject().put("textQuery", what).put("pageSize", 9).put("languageCode", "en");
            if (openNow) q.put("openNow", true);
            if (here != null) {
                if (nearest) q.put("rankPreference", "DISTANCE");
                q.put("locationBias", new JSONObject().put("circle", new JSONObject().put("radius", 8000.0)
                        .put("center", new JSONObject().put("latitude", round(here.lat())).put("longitude", round(here.lng())))));
            }
            h = (HttpURLConnection) new URL(to != null ? to : GOOGLE).openConnection();
            h.setConnectTimeout(4_000);
            h.setReadTimeout(6_000);
            h.setRequestMethod("POST");
            h.setDoOutput(true);
            h.setRequestProperty("Content-Type", "application/json");
            h.setRequestProperty("X-Goog-Api-Key", key);
            h.setRequestProperty("X-Goog-FieldMask", FIELDS);
            // so the key can be limited to this app
            h.setRequestProperty("X-Android-Package", c.getPackageName());
            h.setRequestProperty("X-Android-Cert", fingerprint(c, ""));
            count(c);
            h.getOutputStream().write(q.toString().getBytes(StandardCharsets.UTF_8));
            int code = h.getResponseCode();
            if (code != 200) {
                String why = text(h.getErrorStream());
                boolean bad = code == 401 || code == 403 || why.contains("API_KEY_INVALID");
                Journal.put(c, "places refused", "code", code, "reason", reason(why));
                return new Found(List.of(), code == 429 ? "limit" : bad ? "key" : "google");
            }
            return new Found(read(new JSONObject(text(h.getInputStream()))), null);
        } catch (IOException e) {
            Journal.put(c, "places failed", "error", e.getClass().getSimpleName());
            return new Found(List.of(), "offline");
        } catch (JSONException | RuntimeException e) {
            Journal.put(c, "places failed", "error", e.getClass().getSimpleName());
            return new Found(List.of(), "google");
        } finally {
            if (h != null) h.disconnect();
        }
    }

    /** Google's own word for what's wrong, such as SERVICE_DISABLED. */
    private static String reason(String body) {
        try {
            JSONObject e = new JSONObject(body).getJSONObject("error");
            JSONArray d = e.optJSONArray("details");
            for (int k = 0; d != null && k < d.length(); k++) if (d.getJSONObject(k).has("reason")) return d.getJSONObject(k).getString("reason");
            return e.optString("status");
        } catch (JSONException e) {
            return "";
        }
    }

    private static double round(double v) {
        return Math.round(v * 1000) / 1000.0;
    }

    private static String text(InputStream in) throws IOException {
        if (in == null) return "";
        try (in) {
            return new String(in.readNBytes(1_000_000), StandardCharsets.UTF_8);
        }
    }

    static List<Place> read(JSONObject o) throws JSONException {
        List<Place> out = new ArrayList<>();
        JSONArray a = o.optJSONArray("places");
        for (int k = 0; a != null && k < a.length(); k++) {
            JSONObject p = a.getJSONObject(k), at = p.optJSONObject("location"), n = p.optJSONObject("displayName"), h = p.optJSONObject("currentOpeningHours");
            if (at == null || n == null || p.optString("businessStatus", "OPERATIONAL").startsWith("CLOSED")) continue;
            List<String> week = new ArrayList<>();
            JSONArray w = h == null ? null : h.optJSONArray("weekdayDescriptions");
            for (int d = 0; w != null && d < w.length(); d++) week.add(w.getString(d));
            out.add(new Place(p.getString("id"), n.getString("text"), p.optString("formattedAddress").replaceFirst(", USA$", ""), at.optDouble("latitude", 0), at.optDouble("longitude", 0), p.optDouble("rating", 0),
                    p.optInt("userRatingCount"), h == null || !h.has("openNow") ? null : h.getBoolean("openNow"), when(h, "nextOpenTime"), when(h, "nextCloseTime"),
                    p.optString("nationalPhoneNumber", ""), p.optString("googleMapsUri", ""), week));
        }
        return out;
    }

    private static Instant when(JSONObject h, String k) {
        try {
            return h == null || !h.has(k) ? null : java.time.OffsetDateTime.parse(h.getString(k)).toInstant();
        } catch (JSONException | java.time.format.DateTimeParseException e) {
            return null;
        }
    }

    // ------------------------------------------------------------------ how many today

    private static SharedPreferences prefs(Context c) {
        return c.getSharedPreferences("places", 0);
    }

    static int used(Context c) {
        return LocalDate.now().toString().equals(prefs(c).getString("day", "")) ? prefs(c).getInt("used", 0) : 0;
    }

    private static void count(Context c) {
        int n = used(c) + 1;
        prefs(c).edit().putString("day", LocalDate.now().toString()).putInt("used", n).apply();
    }

    /** The app's signature, as Google wants it for limiting a key to this app. */
    static String fingerprint(Context c, String between) {
        try {
            PackageInfo i = c.getPackageManager().getPackageInfo(c.getPackageName(), PackageManager.GET_SIGNING_CERTIFICATES);
            byte[] d = MessageDigest.getInstance("SHA-1").digest(i.signingInfo.getApkContentsSigners()[0].toByteArray());
            StringBuilder b = new StringBuilder();
            for (byte x : d) b.append(b.length() > 0 ? between : "").append(String.format("%02X", x));
            return b.toString();
        } catch (PackageManager.NameNotFoundException | java.security.NoSuchAlgorithmException e) {
            return "";
        }
    }
}
