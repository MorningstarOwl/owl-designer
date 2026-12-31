package house.owl.nyx.personal;

import android.content.Context;
import android.content.SharedPreferences;
import android.net.ConnectivityManager;
import android.net.Network;
import android.net.NetworkCapabilities;
import android.os.SystemClock;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.io.File;
import java.io.IOException;
import java.net.InetAddress;
import java.net.Socket;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.BooleanSupplier;
import java.util.function.Consumer;

import house.owl.nyx.brain.HouseWire;
import house.owl.nyx.brain.VoiceWire;
import house.owl.nyx.voice.Tts;

/**
 * Which voice she has: the phone's own, or one that a computer at home makes (VoiceWire). That one is used only on Wi-Fi and only while the
 * computer shows the certificate it had when it was set up; whenever it doesn't answer, the phone's own voice says the rest.
 */
final class Voices {
    /** `gain`: how much louder it has to be to sound like the phone's own. */
    record One(String id, String title, String what, float gain) {
    }

    /** After a failure the phone's own voice speaks for so long before she tries again. */
    private static final long REST_MS = 30_000, BUSY_REST_MS = 3_000;
    /** "Sup?" is missing: these voices make "up" of it. */
    private static final List<String> WORDS = List.of("Mm.", "Okay.", "Hi?", "Huh?", "Yes.", "Here.", "Yeah?");
    private static volatile long failed = -REST_MS;
    /** She is speaking with it, or was a moment ago: the making of her short words waits, for that computer does one thing at a time. */
    private static final java.util.concurrent.atomic.AtomicInteger talking = new java.util.concurrent.atomic.AtomicInteger();
    private static volatile long talked;
    private static final Map<String, float[]> made = new ConcurrentHashMap<>();
    private static boolean making;

    private Voices() {
    }

    private static SharedPreferences prefs(Context c) {
        return c.getSharedPreferences("voice", 0);
    }

    static VoiceWire.Place place(Context c) {
        String at = prefs(c).getString("far", null), pin = prefs(c).getString("far_pin", null);
        return at == null || pin == null ? null : VoiceWire.place(at, pin);
    }

    /** What that computer had when it was last asked. */
    static List<One> list(Context c) {
        return place(c) == null ? List.of() : read(prefs(c).getString("far_list", "[]"));
    }

    /** Saved voices with a title; the others are its owner's experiments. */
    private static List<One> read(String json) {
        List<One> l = new ArrayList<>();
        try {
            JSONArray a = new JSONArray(json);
            List<JSONObject> all = new ArrayList<>();
            for (int i = 0; i < a.length(); i++) {
                JSONObject o = a.getJSONObject(i), m = o.optJSONObject("metadata");
                if (o.optBoolean("saved") && m != null && !m.optString("title").isBlank() && o.optString("id").matches("[\\w-]{1,64}")) all.add(o);
            }
            all.sort(java.util.Comparator.comparingInt(o -> o.optJSONObject("metadata").optInt("order", 99)));
            for (JSONObject o : all) {
                JSONObject m = o.getJSONObject("metadata");
                double db = Math.max(-20, Math.min(20, m.optDouble("gain_db", 0)));
                l.add(new One(o.getString("id"), cut(m.getString("title"), 30), cut(o.optString("description"), 80), (float) Math.pow(10, db / 20)));
            }
        } catch (JSONException e) {
            l.clear();
        }
        return l;
    }

    private static String cut(String s, int most) {
        String t = s.replaceAll("\\s+", " ").strip();
        return t.length() > most ? t.substring(0, most) : t;
    }

    /** The one she has now, or null: the phone's own. */
    static One now(Context c) {
        String id = prefs(c).getString("who", null);
        if (id != null) for (One o : list(c)) if (o.id.equals(id)) return o;
        return null;
    }

    static void choose(Context c, One o) {
        if (o == null) prefs(c).edit().remove("who").apply();
        else prefs(c).edit().putString("who", o.id).apply();
        failed = -REST_MS;
        talked = SystemClock.elapsedRealtime();              // she says something in it first
        words(c);
    }

    // ------------------------------------------------------------------ one to hear before you choose it

    /** Stands for the phone's own voice. */
    static final One OWN = new One("", "The phone's own", "", 1);
    private static volatile One trial;
    private static volatile long trialEnds;

    /** What she says next is in this voice, whatever is chosen; null: that's over. It ends by itself too. */
    static void trial(One o) {
        if (o != null) {
            trialEnds = SystemClock.elapsedRealtime() + 20_000;
            failed = -REST_MS;
        }
        trial = o;
    }

    private static One speaking(Context c) {
        One t = trial;
        return t == null || SystemClock.elapsedRealtime() > trialEnds ? now(c) : t == OWN ? null : t;
    }

    private static volatile long letDown = -1;

    /** It has let her down since then, so what you heard was the phone's own. */
    static boolean failedSince(long then) {
        return letDown >= then;
    }

    /** "Use your cozy voice". Returns what she says to it, which is already in that voice. */
    static String done(Context c, String set) {
        String yes = Manner.now(c).executive() ? "Understood. " : "Okay. ";
        if (set.equals("own")) {
            choose(c, null);
            return yes + "This is my own voice.";
        }
        List<One> all = list(c);
        for (int once = 0; once < 2; once++) {
            for (One o : all) if (o.title.equalsIgnoreCase(set)) {
                choose(c, o);
                return yes + "This is my " + set + " voice.";
            }
            if (once > 0 || place(c) == null) break;
            Thread t = new Thread(() -> look(c, null));      // perhaps that computer has it by now
            t.start();
            try {
                t.join(3000);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
            all = list(c);
        }
        return all.isEmpty() ? "I only have my own voice on this phone." : "I don't have that voice here. Have a look under Voice, in my settings.";
    }

    static void forget(Context c) {
        prefs(c).edit().remove("who").remove("far").remove("far_pin").remove("far_list").apply();
    }

    // ------------------------------------------------------------------ the way there

    /** She could have that voice made now, as far as the phone knows. */
    static boolean reach(Context c) {
        return home(c) != null;
    }

    /** The Wi-Fi, if the phone is on one. Quick, unlike House.here: it doesn't ask for the network's name. */
    private static HouseWire.Home home(Context c) {
        ConnectivityManager m = c.getSystemService(ConnectivityManager.class);
        Network n = m.getActiveNetwork();
        NetworkCapabilities k = n == null ? null : m.getNetworkCapabilities(n);
        boolean test = android.os.Build.HARDWARE.equals("ranchu");                     // the emulator has only a pretend cable or SIM
        if (k == null || !test && !k.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) && !k.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET)) return null;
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

    /**
     * Asks a computer for its voices, off the main thread. A new address: its certificate is remembered from now on. Null when it went
     * well, else what to tell you.
     */
    static String look(Context c, String typed) {
        VoiceWire.Place had = place(c), p = typed == null ? had : VoiceWire.place(typed, null);
        if (p == null) return "That isn't an address with a port, like 192.168.1.10:10203.";
        HouseWire.Home h = home(c);
        if (h == null) return "The phone isn't on Wi-Fi.";
        String[] pin = {p.pin()};
        try {
            String got = VoiceWire.voices(p, h, x -> pin[0] = x);
            if (read(got).isEmpty()) return "It answered, but it has no voices for her yet.";
            prefs(c).edit().putString("far", p.at()).putString("far_pin", pin[0]).putString("far_list", got).apply();
            failed = -REST_MS;
            return null;
        } catch (IOException e) {
            Journal.put(c, "failed", "tool", "voices", "error", String.valueOf(e.getMessage()));
            return String.valueOf(e).contains("another device") || String.valueOf(e.getCause()).contains("another device")
                    ? "Something else answers at that address now, so nothing was sent. If you set that computer up again, type its address once more." : "It doesn't answer.";
        }
    }

    // ------------------------------------------------------------------ for Tts

    static Tts.Far far(Context any) {
        Context c = any.getApplicationContext();
        return new Tts.Far() {
            @Override
            public boolean on() {
                return SystemClock.elapsedRealtime() - failed >= REST_MS && speaking(c) != null && home(c) != null;
            }

            @Override
            public boolean say(String text, Consumer<float[]> to, BooleanSupplier stop) throws IOException {
                One o = speaking(c);
                VoiceWire.Place p = place(c);
                HouseWire.Home h = home(c);
                talking.incrementAndGet();
                try {
                    if (o == null || p == null || h == null) throw new IOException("not in reach");
                    boolean all = VoiceWire.say(p, h, o.id, text, o.gain, to, stop);
                    if (all) words(c);
                    return all;
                } catch (IOException e) {
                    if (stop.getAsBoolean()) return false;
                    letDown = SystemClock.elapsedRealtime();
                    failed = letDown - (String.valueOf(e.getMessage()).contains("409") ? REST_MS - BUSY_REST_MS : 0);
                    Journal.put(c, "failed", "tool", "voice from home", "error", String.valueOf(e.getMessage()));
                    throw e;
                } catch (RuntimeException e) {                     // no permission for the network, a strange answer: her own voice then
                    failed = letDown = SystemClock.elapsedRealtime();
                    throw new IOException(e);
                } finally {
                    talked = SystemClock.elapsedRealtime();
                    talking.decrementAndGet();
                }
            }

            @Override
            public float[] word(String text) {
                One o = speaking(c);
                return o == null ? null : made.computeIfAbsent(o.id + " " + text, k -> stored(c, o, text));
            }
        };
    }

    private static File file(Context c, One o, String word) {
        return new File(c.getFilesDir(), "far/" + o.id + "-" + word.replaceAll("\\W", "").toLowerCase(java.util.Locale.US) + ".f32");
    }

    private static float[] stored(Context c, One o, String word) {
        try {
            byte[] b = Files.readAllBytes(file(c, o, word).toPath());
            float[] f = new float[b.length / 4];
            ByteBuffer.wrap(b).order(ByteOrder.LITTLE_ENDIAN).asFloatBuffer().get(f);
            return f.length == 0 ? null : f;
        } catch (IOException e) {
            return null;
        }
    }

    /** Her short words in the voice she has now, made once, in the background: she can't wait for a computer to say "Mm." */
    private static void words(Context any) {
        Context c = any.getApplicationContext();
        One o = now(c);
        if (o == null) return;
        synchronized (Voices.class) {
            if (making) return;
            boolean all = true;
            for (String w : WORDS) all &= file(c, o, w).exists();
            if (all) return;
            making = true;
        }
        Thread t = new Thread(() -> {
            try {
                VoiceWire.Place p = place(c);
                HouseWire.Home h = home(c);
                for (String w : WORDS) {
                    File f = file(c, o, w);
                    if (f.exists() || p == null || h == null) continue;
                    java.io.ByteArrayOutputStream b = new java.io.ByteArrayOutputStream();
                    do {
                        b.reset();
                        do SystemClock.sleep(200); while (talking.get() > 0 || SystemClock.elapsedRealtime() - talked < 1_500);
                    } while (!VoiceWire.say(p, h, o.id, w, o.gain, x -> {
                        ByteBuffer y = ByteBuffer.allocate(x.length * 4).order(ByteOrder.LITTLE_ENDIAN);
                        y.asFloatBuffer().put(x);
                        b.write(y.array(), 0, y.capacity());
                    }, () -> talking.get() > 0));
                    float[] x = new float[b.size() / 4];
                    ByteBuffer.wrap(b.toByteArray()).order(ByteOrder.LITTLE_ENDIAN).asFloatBuffer().get(x);
                    x = Tts.trimmed(x, w.equals("Mm.") || w.equals("Okay.") ? 120 : 0);
                    if (x.length < Tts.PLAY_RATE / 8 || x.length > Tts.PLAY_RATE * 3 / 2) x = new float[0];      // not a word; kept empty, so it isn't asked for each time
                    ByteBuffer y = ByteBuffer.allocate(x.length * 4).order(ByteOrder.LITTLE_ENDIAN);
                    y.asFloatBuffer().put(x);
                    //noinspection ResultOfMethodCallIgnored
                    f.getParentFile().mkdirs();
                    File part = new File(f.getPath() + ".part");
                    Files.write(part.toPath(), y.array());
                    if (!part.renameTo(f)) throw new IOException("not kept");
                }
            } catch (IOException | RuntimeException e) {
                Journal.put(c, "failed", "tool", "her short words", "error", String.valueOf(e.getMessage()));
            } finally {
                synchronized (Voices.class) {
                    making = false;
                }
            }
        }, "nyx-words");
        t.setDaemon(true);
        t.start();
    }
}
