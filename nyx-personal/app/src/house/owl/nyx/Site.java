package house.owl.nyx;

import android.app.Activity;
import android.content.Context;
import android.view.View;

import java.io.Closeable;
import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.util.Set;

import house.owl.nyx.brain.Move;
import house.owl.nyx.brain.Style;
import house.owl.nyx.brain.StyleWords;
import house.owl.nyx.personal.Stay;

/**
 * What the kiosk's classes get from this app. It takes the place of the bedroom kiosk's own Site (nyx-phone), which has its addresses and
 * keys built in; here they are what you gave her on this phone, and nothing of the kiosk runs unless the phone stays in one place (Stay).
 */
public final class Site {
    private Site() {
    }

    static boolean here(Context c) {
        return Stay.on(c);
    }

    static boolean ready(Context c) {
        return Stay.on(c);
    }

    static void given(Context c) {
        Stay.given(c);
    }

    static void gone(Context c) {
        Stay.gone(c);
    }

    /** The phone's own brain folder is another one. */
    public static final String BRAIN = "kiosk";

    public static File files(Context c) {
        File f = c.getExternalFilesDir(null);
        return f == null ? c.getFilesDir() : f;
    }

    public static boolean house(Context c) {
        return Stay.house(c);
    }

    public static String house(Context c, String method, String path, String body, int timeoutMs) throws IOException {
        return Stay.house(c, method, path, body);
    }

    public interface Talk extends Closeable {
        int code() throws IOException;

        String header(String name);

        InputStream in() throws IOException;

        @Override
        void close();
    }

    public interface Hold {
        void on(Talk t);
    }

    public static boolean hermes(Context c) {
        return Stay.hermes(c);
    }

    public static String agent(Context c) {
        return Stay.agent(c);
    }

    public static Talk hermes(Context c, String body, String session, int connectMs, int readMs, Hold hold) throws IOException {
        return Stay.hermes(c, body, session, readMs, hold);
    }

    static boolean tools(Context c) {
        return Stay.tools(c);
    }

    /** Signed, and the body is what was signed. */
    static boolean admin(Context c, ApiServer.Req q) {
        InputStream in = Stay.signed(c, q.method, q.target, q.headers.get("authorization"), q.body, q.length);
        if (in == null) return false;
        q.body = in;
        return true;
    }

    /** Home Assistant can't sign, so for this one the key itself comes along. All it can do is make her say something. */
    static boolean announcer(Context c, ApiServer.Req q) {
        return Stay.announcer(c, q.headers.get("authorization"));
    }

    static final String MUSIC_URL = "about:blank";
    static final Set<String> MUSIC_HOSTS = Set.of();

    public interface Front {
        View view();

        int height();

        void arrange(boolean landscape, boolean clock);

        void night(float dim);

        boolean room(boolean open);

        void clear();

        boolean busy();

        void resume();

        void pause();
    }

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
        return Stay.front(a, home);
    }

    public static String tone(Context c, boolean calm) {
        return Stay.tone(c, calm);
    }

    public static String persona(Context c) {
        return Stay.persona(c);
    }

    public static String manner(Context c) {
        return Stay.manner(c);
    }

    public static boolean careful(Context c) {
        return Stay.manner(c).equals(Style.EXECUTIVE);
    }

    public static house.owl.nyx.voice.Tts.Far far(Context c) {
        return Stay.far(c);
    }

    public static String tidy(Context c, String said) {
        return Stay.tidy(c, said);
    }

    public static int length(Context c) {
        return Stay.length(c);
    }

    public static boolean grave(String heard) {
        return Style.grave(heard);
    }

    public static Move restyle(String heard) {
        return StyleWords.parse(heard);
    }

    public static String restyle(Context c, Move m) {
        return Stay.restyle(c, m);
    }

    static final boolean UPRIGHT_CLOCK = true, AUTO_CLOCK = true;

    public static boolean leave(Context c) {
        return Stay.leave(c);
    }

    static long breakUntil(Context c) {
        return Stay.breakUntil(c);
    }
}
