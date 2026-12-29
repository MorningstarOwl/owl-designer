package house.owl.nyx;

import android.app.Activity;
import android.content.Context;
import android.view.View;

import java.io.Closeable;
import java.io.File;
import java.io.FileNotFoundException;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.security.MessageDigest;
import java.util.Set;

/**
 * What the kiosk gets from the app it is in. This one is the bedroom kiosk's own (house.owl.nyx): its addresses and keys as they always
 * were. The merged app compiles the kiosk's classes with its own Site (nyx-personal/app/src/house/owl/nyx/Site.java), which has none
 * built in. Whatever is added here has to be added there.
 */
public final class Site {
    private Site() {
    }

    /** May the kiosk run on this phone at all? */
    static boolean here(Context c) {
        return true;
    }

    /** Is being made an administrator enough to set the kiosk up? */
    static boolean ready(Context c) {
        return true;
    }

    /** She has just been given the phone, or gave it away. */
    static void given(Context c) {
    }

    static void gone(Context c) {
    }

    /** Her mind's small files (prompt, tools, lines) in the APK, a folder of assets. */
    public static final String BRAIN = "brain";

    /** The folder with "models" in it. */
    public static File files(Context c) {
        return c.getFilesDir();
    }

    // ------------------------------------------------------------------ the house

    private static org.json.JSONObject ha(Context c) throws IOException {
        try {
            return new org.json.JSONObject(new String(Files.readAllBytes(new File(c.getFilesDir(), "ha.json").toPath()), StandardCharsets.UTF_8));
        } catch (org.json.JSONException e) {
            throw new IOException("bad files/ha.json");
        }
    }

    public static boolean house(Context c) {
        try {
            org.json.JSONObject j = ha(c);
            return !j.optString("url").isEmpty() && !j.optString("token").isEmpty();
        } catch (IOException e) {
            return false;
        }
    }

    /** One question to Home Assistant; an answer that isn't a good one is an IOException (404: FileNotFoundException). Off the main thread. */
    public static String house(Context x, String method, String path, String body, int timeoutMs) throws IOException {
        org.json.JSONObject j = ha(x);
        HttpURLConnection c = (HttpURLConnection) new URL(j.optString("url").replaceAll("/+$", "") + path).openConnection();
        c.setRequestMethod(method);
        c.setConnectTimeout(timeoutMs);
        c.setReadTimeout(timeoutMs * 2);
        c.setRequestProperty("Authorization", "Bearer " + j.optString("token"));
        c.setRequestProperty("Content-Type", "application/json");
        try {
            if (body != null) {
                c.setDoOutput(true);
                try (OutputStream o = c.getOutputStream()) {
                    o.write(body.getBytes(StandardCharsets.UTF_8));
                }
            }
            int code = c.getResponseCode();
            if (code == 404) throw new FileNotFoundException(path);
            if (code >= 400) throw new IOException("HA answered " + code);
            try (InputStream in = c.getInputStream()) {
                return new String(in.readAllBytes(), StandardCharsets.UTF_8);
            }
        } finally {
            c.disconnect();
        }
    }

    // ------------------------------------------------------------------ Hermes

    /** An answer that comes in piece by piece. close() may be called from another thread, to give up. */
    public interface Talk extends Closeable {
        int code() throws IOException;

        String header(String name);

        InputStream in() throws IOException;

        @Override
        void close();
    }

    private static final String HERMES = "http://192.168.1.212:8642/p/nyx-bedroom/v1/chat/completions";

    private static File hermesKey(Context c) {
        return new File(c.getFilesDir(), "secrets/hermes.key");
    }

    public static boolean hermes(Context c) {
        return hermesKey(c).isFile();
    }

    /** The name of her agent there. */
    public static String agent(Context c) {
        return "nyx-bedroom";
    }

    public interface Hold {
        void on(Talk t);
    }

    /** Sends a chat request; `hold` gets the line before anything is sent, so that it can be cut. */
    public static Talk hermes(Context x, String body, String session, int connectMs, int readMs, Hold hold) throws IOException {
        String key = new String(Files.readAllBytes(hermesKey(x).toPath()), StandardCharsets.UTF_8).trim();
        HttpURLConnection c = (HttpURLConnection) new URL(HERMES).openConnection();
        c.setRequestMethod("POST");
        c.setDoOutput(true);
        c.setConnectTimeout(connectMs);
        c.setReadTimeout(readMs);
        c.setRequestProperty("Content-Type", "application/json");
        c.setRequestProperty("Accept", "text/event-stream");
        c.setRequestProperty("Authorization", "Bearer " + key);
        if (session != null) c.setRequestProperty("X-Hermes-Session-Id", session);
        Talk t = new Talk() {
            @Override
            public int code() throws IOException {
                return c.getResponseCode();
            }

            @Override
            public String header(String name) {
                return c.getHeaderField(name);
            }

            @Override
            public InputStream in() throws IOException {
                return c.getInputStream();
            }

            @Override
            public void close() {
                c.disconnect();
            }
        };
        hold.on(t);
        try (OutputStream o = c.getOutputStream()) {
            o.write(body.getBytes(StandardCharsets.UTF_8));
        }
        return t;
    }

    // ------------------------------------------------------------------ the tools over Wi-Fi

    /** Are they on? */
    static boolean tools(Context c) {
        return true;
    }

    static boolean admin(Context c, ApiServer.Req q) {
        return bearer(q, Secrets.API_TOKEN);
    }

    static boolean announcer(Context c, ApiServer.Req q) {
        return bearer(q, Secrets.ANNOUNCE_TOKEN);
    }

    static boolean bearer(ApiServer.Req q, String token) {
        String h = q.headers.get("authorization");
        if (token == null || h == null || !h.startsWith("Bearer ")) return false;
        byte[] got = h.substring(7).trim().getBytes(StandardCharsets.UTF_8);
        byte[] want = token.getBytes(StandardCharsets.UTF_8);
        return want.length >= 16 && MessageDigest.isEqual(got, want);
    }

    // ------------------------------------------------------------------ the screen

    /** Music Assistant's own page, or null where the app has its own player. */
    static final String MUSIC_URL = "http://192.168.1.172:8095/";
    /** What opens in it: MA on the house server, and HA's own sign-in page (its external URL) for "Sign in with HA". */
    static final Set<String> MUSIC_HOSTS = Set.of("192.168.1.172", "haos.schumannmedia.net");

    /** What an app puts in front of her: a bar of its own instead of the corner buttons and the menu. */
    public interface Front {
        View view();

        /** How much of the bottom of the picture its bar takes when the phone is upright, in pixels. */
        int height();

        /** Upright or on its side, and whether the clock is up instead of her. */
        void arrange(boolean landscape, boolean clock);

        /** How dark she is for the night, 0 to 1. */
        void night(float dim);

        /** Music and lights; false: there is nothing to open. */
        boolean room(boolean open);

        /** She talks, an alarm rings, or the clock comes: whatever was open goes. */
        void clear();

        boolean busy();

        void resume();

        void pause();
    }

    /** What the front asks of the home screen. */
    public interface Home {
        void alarms(String tab);

        void clock(boolean on);

        void chat();

        void emotes();

        /** What her other look is called ("Gothic look"), or null if she has no other here. */
        String otherLook();

        void changeLook();
    }

    static Front front(Activity a, Home home) {
        return null;
    }

    // How she talks. This app has the one way that is written in her lines and her prompt; the merged app has a setting.

    /** For Hermes, after its own character: how she sounds right now. Null: nothing. */
    public static String tone(Context c, boolean calm) {
        return null;
    }

    /** In place of the "Personality" part of the small model's prompt. Null: as it is written there. */
    public static String persona(Context c) {
        return null;
    }

    /** Which of her ready lines she uses first ("sweet", "executive"), or "". */
    public static String manner(Context c) {
        return "";
    }

    /** She asks before anything that reaches far. */
    public static boolean careful(Context c) {
        return false;
    }

    /** A voice made on another computer at home, in place of the phone's own; null: there is none in this app. */
    public static house.owl.nyx.voice.Tts.Far far(Context c) {
        return null;
    }

    /** What a model wrote, a piece at a time, before she says it: a style without pet names has none, whatever the model does. */
    public static String tidy(Context c, String said) {
        return said;
    }

    /** -1 short, 0 as usual, 1 longer. */
    public static int length(Context c) {
        return 0;
    }

    /** Something is wrong: no style at all then. */
    public static boolean grave(String heard) {
        return false;
    }

    /** "Be more professional", "call me Sam": a move, or null. */
    public static house.owl.nyx.brain.Move restyle(String heard) {
        return null;
    }

    /** Does that, and returns what she says to it. */
    public static String restyle(Context c, house.owl.nyx.brain.Move m) {
        return "";
    }

    /** The clock also when the phone stands upright. */
    static final boolean UPRIGHT_CLOCK = false;
    /** The clock comes on by itself, until someone says otherwise. */
    static final boolean AUTO_CLOCK = false;

    /** Someone wants out, by the seven taps or by asking her. False: the kiosk does what it always did. */
    public static boolean leave(Context c) {
        return false;
    }

    /** Until when the phone is on a break from the kiosk (wall clock), or 0. */
    static long breakUntil(Context c) {
        return 0;
    }
}
