package house.owl.nyx.personal;

import android.content.Context;
import android.content.SharedPreferences;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.io.File;
import java.io.IOException;
import java.security.GeneralSecurityException;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.function.Consumer;
import java.util.function.Predicate;

import house.owl.nyx.brain.Keep;

/**
 * What you asked and what she said, one encrypted file a day, only on this phone; brain/Keep says what may be in it. Also private
 * chat, and what Hermes still has to delete at home. See README, "History and memory".
 */
final class History {
    /** 0: nothing is kept; -1: until you delete it. */
    static final int[] DAYS = {0, 7, 30, 90, -1};
    private static final long TOGETHER_MS = 5 * 60_000, AGAIN_MS = 10 * 60_000, PRIVATE_MS = 10 * 60_000;
    private static final ExecutorService one = Executors.newSingleThreadExecutor();
    private static final Handler main = new Handler(Looper.getMainLooper());

    /** `talk`: what belongs together. `response`, `session`: where Hermes has it; null when it doesn't. */
    record Entry(String id, long at, String talk, String asked, String said, String by, String response, String session) {
        LocalDate day() {
            return Instant.ofEpochMilli(at).atZone(ZoneId.systemDefault()).toLocalDate();
        }

        private JSONObject json() throws JSONException {
            return new JSONObject().put("id", id).put("at", at).put("talk", talk).put("asked", asked).put("said", said).put("by", by).put("response", response).put("session", session);
        }

        private static Entry of(JSONObject o) throws JSONException {
            return new Entry(o.getString("id"), o.getLong("at"), o.getString("talk"), o.getString("asked"), o.optString("said", null), o.optString("by", null), o.optString("response", null), o.optString("session", null));
        }
    }

    private History() {
    }

    private static SharedPreferences prefs(Context c) {
        return c.getSharedPreferences("history", 0);
    }

    static int days(Context c) {
        return prefs(c).getInt("days", 30);
    }

    static void days(Context c, int n) {
        prefs(c).edit().putInt("days", n).apply();
        tidy(c);
        pay(c, true);
    }

    // ------------------------------------------------------------------ private chat

    private static volatile boolean hidden;

    /** Nothing of this is kept on the phone, and Hermes deletes its copy when it ends. */
    static boolean hidden() {
        return hidden;
    }

    /** Told when a private chat begins or ends, for the screen that shows it. */
    static Runnable changed;
    private static Runnable over;

    /** A private chat ends by itself ten minutes after the last question. */
    static void touch(Context c) {
        if (over != null) main.removeCallbacks(over);
        over = null;
        if (!hidden) return;
        Context app = c.getApplicationContext();
        main.postDelayed(over = () -> hide(app, false), PRIVATE_MS);
    }

    static void hide(Context c, boolean on) {
        if (hidden == on) return;
        hidden = on;
        touch(c);
        Hermes.forget();                                  // neither goes on where the other was
        synchronized (History.class) {
            talk = null;
        }
        if (!on) release(c);
        Journal.put(c, "private chat", "on", on);
        if (changed != null) changed.run();
    }

    /** A conversation of a private chat: written down at once, so that it is deleted even if she is stopped in the middle. */
    static synchronized void hold(Context c, String session) {
        if (session == null) return;
        Set<String> s = new HashSet<>(prefs(c).getStringSet("held", Set.of()));
        if (s.add(session)) prefs(c).edit().putStringSet("held", s).commit();
    }

    private static void release(Context c) {
        synchronized (History.class) {
            Set<String> held = prefs(c).getStringSet("held", Set.of());
            if (!held.isEmpty()) {
                Set<String> all = new HashSet<>(prefs(c).getStringSet("owed", Set.of()));
                all.addAll(held);
                prefs(c).edit().putStringSet("owed", all).remove("held").commit();
            }
        }
        pay(c, true);
    }

    private static boolean started;

    /** Once for each time she is started: what a private chat left behind, what is too old, what Hermes still has to delete. */
    static void start(Context c) {
        if (started) return;
        started = true;
        Context app = c.getApplicationContext();
        tidy(app);
        if (hidden) pay(app, false);
        else release(app);
    }

    // ------------------------------------------------------------------ writing

    private static String talk, talkSession;
    private static long talkAt;

    /** Which conversation this belongs to: the one before, unless that was a while ago or Hermes began a new one. */
    private static synchronized String together(String session) {
        long now = SystemClock.elapsedRealtime();
        if (talk == null || now - talkAt > TOGETHER_MS || session != null && talkSession != null && !session.equals(talkSession)) {
            talk = UUID.randomUUID().toString();
            talkSession = null;
        }
        if (session != null) talkSession = session;
        talkAt = now;
        return talk;
    }

    /** You go on with an old one: what comes next belongs to it. */
    static synchronized void resume(String old) {
        talk = old;
        talkSession = null;
        talkAt = SystemClock.elapsedRealtime();
    }

    /** Written, or written again with what she said last. */
    static void put(Context c, String id, long at, Keep.Kept k, String by, String response, String session) {
        if (k == null || hidden || days(c) == 0) return;
        Context app = c.getApplicationContext();
        Entry e = new Entry(id, at, together(session), k.asked(), k.said(), by, response, session);
        one.execute(() -> {
            LocalDate day = e.day();
            List<Entry> all = read(app, day);
            int n = 0;
            while (n < all.size() && !all.get(n).id.equals(id)) n++;
            if (n < all.size()) all.set(n, e);
            else all.add(e);
            write(app, day, all);
        });
    }

    /** One line about something that was done. */
    static void did(Context c, String line) {
        put(c, UUID.randomUUID().toString(), System.currentTimeMillis(), new Keep.Kept(line, null), null, null, null);
    }

    private static File dir(Context c) {
        File d = new File(c.getFilesDir(), "history");
        d.mkdirs();
        return d;
    }

    static boolean any(Context c) {
        return !kept(c).isEmpty();
    }

    private static List<LocalDate> kept(Context c) {
        List<LocalDate> out = new ArrayList<>();
        String[] names = dir(c).list();
        if (names != null) for (String s : names) if (s.matches("\\d{4}-\\d\\d-\\d\\d")) out.add(LocalDate.parse(s));
        out.sort(null);
        return out;
    }

    private static List<Entry> read(Context c, LocalDate day) {
        List<Entry> out = new ArrayList<>();
        try {
            String s = Vault.read(new File(dir(c), day.toString()));
            JSONArray a = new JSONArray(s == null ? "[]" : s);
            for (int n = 0; n < a.length(); n++) out.add(Entry.of(a.getJSONObject(n)));
        } catch (GeneralSecurityException | IOException | JSONException | RuntimeException e) {
            Journal.put(c, "history not read", "error", e.getClass().getSimpleName());
        }
        return out;
    }

    private static void write(Context c, LocalDate day, List<Entry> all) {
        File f = new File(dir(c), day.toString());
        try {
            if (all.isEmpty()) {
                f.delete();
                return;
            }
            JSONArray a = new JSONArray();
            for (Entry e : all) a.put(e.json());
            Vault.write(f, a.toString());
        } catch (GeneralSecurityException | IOException | JSONException | RuntimeException e) {
            Journal.put(c, "history not kept", "error", e.getClass().getSimpleName());
        }
    }

    // ------------------------------------------------------------------ reading

    /** All of it, the oldest first. */
    static void all(Context c, Consumer<List<Entry>> then) {
        Context app = c.getApplicationContext();
        one.execute(() -> {
            old(app);
            List<Entry> out = new ArrayList<>();
            for (LocalDate d : kept(app)) out.addAll(read(app, d));
            main.post(() -> then.accept(out));
        });
    }

    // ------------------------------------------------------------------ deleting

    /** Gone here at once; at home the whole conversation it was in goes, as soon as Hermes can be reached. */
    static void delete(Context c, Predicate<Entry> which, Runnable then) {
        Context app = c.getApplicationContext();
        one.execute(() -> {
            Set<String> sessions = new HashSet<>();
            for (LocalDate d : kept(app)) for (Entry e : read(app, d)) if (which.test(e) && e.session != null) sessions.add(e.session);
            for (LocalDate d : kept(app)) {
                List<Entry> now = new ArrayList<>();
                boolean changed = false;
                for (Entry e : read(app, d)) {
                    boolean gone = which.test(e), cut = e.session != null && sessions.contains(e.session);
                    changed |= gone || cut;
                    // the rest of that conversation stays here, but Hermes no longer has it
                    if (!gone) now.add(cut ? new Entry(e.id, e.at, e.talk, e.asked, e.said, e.by, null, null) : e);
                }
                if (changed) write(app, d, now);
            }
            owe(app, sessions);
            main.post(() -> {
                Hermes.forget();
                then.run();
            });
            pay(app, true);
        });
    }

    /** Everything she kept of what you said: the history, the list of what went to Hermes, and what she got wrong. */
    static void everything(Context c, Runnable then) {
        Hermes.clearSent(c);
        Mistakes.forget(c);
        synchronized (History.class) {
            talk = null;
        }
        delete(c, e -> true, () -> {
            // a day that couldn't be read goes too
            for (LocalDate d : kept(c)) new File(dir(c), d.toString()).delete();
            then.run();
        });
    }

    private static void tidy(Context c) {
        Context app = c.getApplicationContext();
        one.execute(() -> old(app));
    }

    /** Hermes deletes by itself what is too old, so nothing is owed for these. */
    private static void old(Context c) {
        int days = days(c);
        if (days < 0) return;
        LocalDate first = LocalDate.now().minusDays(days);
        for (LocalDate d : kept(c)) if (days == 0 || d.isBefore(first)) new File(dir(c), d.toString()).delete();
        if (days == 0) {
            Hermes.clearSent(c);
            return;
        }
        Hermes.oldSent(c, first);
        Mistakes.old(c, first);
    }

    // ------------------------------------------------------------------ what Hermes still has to delete

    private static synchronized void owe(Context c, Set<String> sessions) {
        if (sessions.isEmpty()) return;
        Set<String> all = new HashSet<>(prefs(c).getStringSet("owed", Set.of()));
        all.addAll(sessions);
        prefs(c).edit().putStringSet("owed", all).commit();
    }

    /** Conversations deleted here that Hermes still has. */
    static int owed(Context c) {
        return prefs(c).getStringSet("owed", Set.of()).size();
    }

    /** Does Hermes keep to your number of days? Only once it has said so. */
    static boolean agreed(Context c) {
        return prefs(c).getInt("agreed", Integer.MIN_VALUE) == days(c);
    }

    private static boolean paying;
    private static long triedAt;

    /** Asks Hermes to delete them, and tells it how long to keep the rest. Quietly again later when it can't be reached. */
    static void pay(Context c, boolean now) {
        Context app = c.getApplicationContext();
        synchronized (History.class) {
            if (paying || !Hermes.ready(app) || owed(app) == 0 && agreed(app)) return;
            if (!now && triedAt > 0 && SystemClock.elapsedRealtime() - triedAt < AGAIN_MS) return;
            paying = true;
            triedAt = SystemClock.elapsedRealtime();
        }
        Hermes.background(() -> {
            try {
                while (true) {
                    int days = days(app);
                    List<String> some = new ArrayList<>(prefs(app).getStringSet("owed", Set.of()));
                    if (some.isEmpty() && agreed(app)) break;
                    some = some.subList(0, Math.min(20, some.size()));
                    JSONObject a = Hermes.door(app, "[[history " + days + " " + String.join(",", some) + "]]", null);
                    if (!a.optBoolean("ok")) throw new IOException("refused");
                    Set<String> busy = new HashSet<>();
                    JSONArray b = a.optJSONArray("busy");
                    for (int n = 0; b != null && n < b.length(); n++) busy.add(b.getString(n));
                    synchronized (History.class) {
                        Set<String> left = new HashSet<>(prefs(app).getStringSet("owed", Set.of()));
                        for (String s : some) if (!busy.contains(s)) left.remove(s);
                        prefs(app).edit().putStringSet("owed", left).putInt("agreed", days).commit();
                    }
                    Journal.put(app, "history deleted at home", "conversations", some.size() - busy.size(), "busy", busy.size());
                    if (!busy.isEmpty()) break;
                }
            } catch (IOException | JSONException | RuntimeException e) {
                Journal.put(app, "history not deleted at home", "error", e.getClass().getSimpleName());
            } finally {
                synchronized (History.class) {
                    paying = false;
                }
            }
        });
    }
}
