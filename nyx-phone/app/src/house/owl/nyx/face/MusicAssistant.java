package house.owl.nyx.face;

import android.graphics.Bitmap;
import android.graphics.BitmapFactory;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.util.UUID;

/**
 * The small part of Music Assistant's own HTTP JSON-RPC API the landscape control panel needs.
 *
 * The WebView is still the sign-in and library browser. It also holds MA's short-lived access token in
 * localStorage; HomeActivity reads that after the page loads and gives it to us. It is kept in memory only,
 * never logged or written to disk, and every request carries it as a Bearer token.
 */
public final class MusicAssistant {
    private static final String API = "http://192.168.1.172:8095/api";
    private static volatile String token = "";

    private MusicAssistant() {
    }

    public static void token(String value) {
        token = value == null ? "" : value;
    }

    public static boolean ready() {
        return !token.isEmpty();
    }

    /** POST one command; MA answers with a JSON value (usually an object or an array). */
    public static String call(String command, JSONObject args) throws Exception {
        String t = token;
        if (t.isEmpty()) throw new IllegalStateException("Music Assistant is not signed in yet");
        JSONObject body = new JSONObject();
        body.put("message_id", UUID.randomUUID().toString());
        body.put("command", command);
        body.put("args", args == null ? new JSONObject() : new JSONObject(args.toString()));
        if (!"players/all".equals(command)) {
            android.util.Log.i("NyxMusic", "api " + command + " " + body);
        }
        byte[] payload = body.toString().getBytes(StandardCharsets.UTF_8);
        HttpURLConnection c = (HttpURLConnection) new URL(API).openConnection();
        c.setConnectTimeout(4000);
        c.setReadTimeout(8000);
        c.setRequestMethod("POST");
        c.setDoOutput(true);
        c.setRequestProperty("Content-Type", "application/json; charset=utf-8");
        c.setRequestProperty("Authorization", "Bearer " + t);
        c.setFixedLengthStreamingMode(payload.length);
        c.getOutputStream().write(payload);
        int code = c.getResponseCode();
        InputStream in = code >= 200 && code < 300 ? c.getInputStream() : c.getErrorStream();
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        if (in != null) {
            byte[] buf = new byte[8192];
            int n;
            while ((n = in.read(buf)) > 0) out.write(buf, 0, n);
            in.close();
        }
        c.disconnect();
        String text = out.toString("UTF-8");
        if (code < 200 || code >= 300) {
            throw new IllegalStateException("Music Assistant HTTP " + code + ": " + text);
        }
        return text.isEmpty() ? "null" : text;
    }

    public static JSONArray players() throws Exception {
        return new JSONArray(call("players/all", null));
    }

    public static void playerCommand(String playerId, String command, JSONObject args) throws Exception {
        JSONObject a = args == null ? new JSONObject() : new JSONObject(args.toString());
        a.put("player_id", playerId);
        call("players/cmd/" + command, a);
    }

    public static void playPause(String playerId) throws Exception {
        playerCommand(playerId, "play_pause", null);
    }

    public static void next(String playerId) throws Exception {
        playerCommand(playerId, "next", null);
    }

    public static void previous(String playerId) throws Exception {
        playerCommand(playerId, "previous", null);
    }

    public static void volume(String playerId, int level) throws Exception {
        JSONObject a = new JSONObject();
        a.put("volume_level", Math.max(0, Math.min(100, level)));
        playerCommand(playerId, "volume_set", a);
    }

    public static void power(String playerId, boolean on) throws Exception {
        JSONObject a = new JSONObject();
        a.put("powered", on);
        playerCommand(playerId, "power", a);
    }

    public static Bitmap image(String url) throws Exception {
        HttpURLConnection c = (HttpURLConnection) new URL(url).openConnection();
        c.setConnectTimeout(4000);
        c.setReadTimeout(8000);
        try (InputStream in = c.getInputStream()) {
            return BitmapFactory.decodeStream(in);
        } finally {
            c.disconnect();
        }
    }
}
