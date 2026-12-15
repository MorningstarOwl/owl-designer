package house.owl.nyx.brain;

import android.content.ContentValues;
import android.content.Context;
import android.database.Cursor;
import android.database.sqlite.SQLiteDatabase;
import android.database.sqlite.SQLiteOpenHelper;
import android.util.Log;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;

/**
 * Her own memory on the phone (plan.md §3 "Memory", decision 7: phone-only for now): SQLite in the app's
 * databases dir.
 *
 * - facts: what she was asked to remember, searched with full-text search (FTS4) on the words that carry meaning.
 *   No embedding model: with ~1.4 GB free next to her brain, ears and voice, keyword search over a few hundred
 *   facts is enough.
 * - turns: every turn (what was heard, what she said, the route), kept 30 days.
 *
 * A second database (`test()`) holds the exit test's own facts, so a test run never touches real memories.
 */
public final class Memory extends SQLiteOpenHelper {
    private static final int VERSION = 1;
    private static final long KEEP_TURNS_MS = 30L * 24 * 3600 * 1000;
    private static volatile Memory real, test;

    /** Words that don't say what a fact is about. */
    static final Set<String> STOP = new HashSet<>(Arrays.asList(("a an the and or but if of to in on at by for with "
            + "from about as is are was were be been being am do does did done have has had i me my mine you your yours "
            + "we our us it its this that these those what whats when where which who whom whose why how there here "
            + "can could would should will shall may might must please remember remind tell told say said know "
            + "nyx hey again just really very so some any all not no yes ok okay like is there then than up down "
            + "out over i'm im i've ive i'd id don't dont did didn't didnt whats what's where's wheres when's whens "
            + "today now thing things something one get got").split(" ")));

    private Memory(Context c, String name) {
        super(c.getApplicationContext(), name, null, VERSION);
    }

    public static synchronized Memory get(Context c) {
        if (real == null) real = new Memory(c, "memory.db");
        return real;
    }

    /** The exit test's scratch memory. */
    public static synchronized Memory test(Context c) {
        if (test == null) test = new Memory(c, "memory-test.db");
        return test;
    }

    @Override
    public void onCreate(SQLiteDatabase db) {
        db.execSQL("CREATE TABLE facts (id INTEGER PRIMARY KEY, text TEXT NOT NULL, at INTEGER NOT NULL)");
        db.execSQL("CREATE VIRTUAL TABLE facts_fts USING fts4(text, tokenize=porter)");
        db.execSQL("CREATE TABLE turns (id INTEGER PRIMARY KEY, at INTEGER NOT NULL, heard TEXT, said TEXT, route TEXT)");
        db.execSQL("CREATE INDEX turns_at ON turns(at)");
    }

    @Override
    public void onUpgrade(SQLiteDatabase db, int from, int to) {
    }

    // ------------------------------------------------------------------ facts

    /** Keeps a fact as it was said ("my sister's birthday is March third"). Returns its id. */
    public synchronized long remember(String fact) {
        SQLiteDatabase db = getWritableDatabase();
        ContentValues v = new ContentValues();
        v.put("text", fact);
        v.put("at", System.currentTimeMillis());
        long id = db.insert("facts", null, v);
        ContentValues f = new ContentValues();
        f.put("docid", id);
        f.put("text", fact);
        db.insert("facts_fts", null, f);
        Log.i(Mind.TAG, "remembered #" + id);
        return id;
    }

    /** The words of `q` that carry meaning, for search ("When is my sister's birthday?" → sister, birthday). */
    static List<String> keywords(String q) {
        List<String> out = new ArrayList<>();
        for (String w : q.toLowerCase(Locale.US).replace('’', '\'').split("[^a-z0-9']+")) {
            String x = w.replaceAll("'s$", "").replace("'", "");
            if (x.length() < 2 || STOP.contains(x) || STOP.contains(w)) continue;
            if (!out.contains(x)) out.add(x);
        }
        return out;
    }

    /** Facts matching `q`, best first (most of its keywords, then the newest). */
    public synchronized List<String> recall(String q, int max) {
        List<String> kw = keywords(q);
        List<String> out = new ArrayList<>();
        if (kw.isEmpty()) return out;
        StringBuilder m = new StringBuilder();
        for (String k : kw) m.append(m.length() > 0 ? " OR " : "").append(k.replaceAll("[^a-z0-9]", "")).append('*');
        try (Cursor c = getReadableDatabase().rawQuery(
                "SELECT f.text, matchinfo(facts_fts, 'x') FROM facts_fts JOIN facts f ON f.id = facts_fts.docid "
                        + "WHERE facts_fts MATCH ? ORDER BY f.at DESC LIMIT 50", new String[]{m.toString()})) {
            List<Object[]> scored = new ArrayList<>();
            while (c.moveToNext()) {
                String text = c.getString(0);
                int hits = 0;
                List<String> fw = keywords(text);
                for (String k : kw) for (String w : fw) if (w.startsWith(k) || k.startsWith(w)) {
                    hits++;
                    break;
                }
                scored.add(new Object[]{text, hits});
            }
            scored.sort((a, b) -> Integer.compare((Integer) b[1], (Integer) a[1]));   // stable: newest first among ties
            for (Object[] s : scored) if (out.size() < max && (Integer) s[1] > 0) out.add((String) s[0]);
        } catch (Exception e) {
            Log.w(Mind.TAG, "recall failed", e);
        }
        return out;
    }

    public synchronized int count() {
        try (Cursor c = getReadableDatabase().rawQuery("SELECT count(*) FROM facts", null)) {
            return c.moveToFirst() ? c.getInt(0) : 0;
        }
    }

    public synchronized void forgetAll() {
        SQLiteDatabase db = getWritableDatabase();
        db.execSQL("DELETE FROM facts");
        db.execSQL("DELETE FROM facts_fts");
        db.execSQL("DELETE FROM turns");
    }

    // ------------------------------------------------------------------ turns

    public synchronized void turn(String heard, String said, String route) {
        try {
            SQLiteDatabase db = getWritableDatabase();
            ContentValues v = new ContentValues();
            long now = System.currentTimeMillis();
            v.put("at", now);
            v.put("heard", heard);
            v.put("said", said);
            v.put("route", route);
            db.insert("turns", null, v);
            db.delete("turns", "at < ?", new String[]{String.valueOf(now - KEEP_TURNS_MS)});
        } catch (Exception e) {
            Log.w(Mind.TAG, "couldn't keep the turn", e);
        }
    }

    // ------------------------------------------------------------------ saying it back

    /** "my sister's birthday is March third" → "your sister's birthday is March third". */
    public static String toYou(String fact) {
        String[] w = fact.trim().split("\\s+");
        StringBuilder b = new StringBuilder();
        for (int i = 0; i < w.length; i++) {
            String core = w[i].replaceAll("[^A-Za-z0-9']+$", ""), tail = w[i].substring(core.length());
            boolean afterI = i > 0 && w[i - 1].equalsIgnoreCase("i");
            String y;
            switch (core.toLowerCase(Locale.US)) {
                case "i": case "me": y = "you"; break;
                case "my": y = "your"; break;
                case "mine": y = "yours"; break;
                case "myself": y = "yourself"; break;
                case "i'm": y = "you're"; break;
                case "i've": y = "you've"; break;
                case "i'll": y = "you'll"; break;
                case "i'd": y = "you'd"; break;
                case "am": y = afterI ? "are" : core; break;
                case "was": y = afterI ? "were" : core; break;
                default: y = core;
            }
            if (b.length() > 0) b.append(' ');
            b.append(y).append(tail);
        }
        return b.toString();
    }
}
