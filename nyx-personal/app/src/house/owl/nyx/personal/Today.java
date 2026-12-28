package house.owl.nyx.personal;

import android.Manifest;
import android.app.AlarmManager;
import android.app.KeyguardManager;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.pm.PackageManager;
import android.provider.AlarmClock;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.LocalTime;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.function.Consumer;

import house.owl.nyx.brain.CalWords.Event;
import house.owl.nyx.brain.Say;

/**
 * What the Today screen has to show: only what matters now, the most urgent first, five at most. Nothing at all while the
 * phone is locked. `load` reads your calendar and texts, off the main thread; `cards` only puts them in words.
 */
final class Today {
    static final int MOST = 5;
    static final String PROBLEM = "problem", TIMER = "timer", ALARM = "alarm", EVENT = "event", RUNDOWN = "rundown", CAST = "cast", TEXTS = "texts", HOUSE = "house", KIOSK = "kiosk";
    /** In the order they come, until you move one up. A problem always comes first. */
    static final List<String> KINDS = List.of(TIMER, ALARM, EVENT, KIOSK, HOUSE, RUNDOWN, CAST, TEXTS);
    private static final int SOON_HOURS = 12;

    /** `id` changes when there is something new to say, so that one you put away stays away until then. `go`: the word on it. */
    record Card(String kind, String id, int icon, String title, String line, String go, Consumer<HomeActivity> then) {
    }

    private List<Event> events = List.of();
    private List<Messages.Msg> texts = List.of();

    static String name(String kind) {
        return switch (kind) {
            case TIMER -> "Timers";
            case ALARM -> "Alarms";
            case EVENT -> "Your next event";
            case RUNDOWN -> "Your rundown";
            case CAST -> "Casting";
            case TEXTS -> "New texts";
            case HOUSE -> "Lights left on";
            case KIOSK -> "Kiosk mode, while charging";
            default -> "Problems";
        };
    }

    // ------------------------------------------------------------------ what there is

    static boolean locked(Context c) {
        return c.getSystemService(KeyguardManager.class).isKeyguardLocked();
    }

    /** Takes a moment: not on the main thread. */
    static Today load(Context c) {
        Today t = new Today();
        if (locked(c)) return t;
        Set<String> hidden = hidden(c);
        try {
            LocalDate d = PhoneClock.now().toLocalDate();
            if (!hidden.contains(EVENT) && Cal.allowed(c)) t.events = Cal.between(c, d, d.plusDays(1));
        } catch (RuntimeException e) {
            Journal.put(c, "failed", "tool", "today calendar", "error", e.getClass().getSimpleName());
        }
        try {
            if (!hidden.contains(TEXTS) && c.checkSelfPermission(Manifest.permission.READ_SMS) == PackageManager.PERMISSION_GRANTED) {
                List<Messages.Msg> all = new ArrayList<>(Messages.find(c, true, null, true, 40));
                long day = System.currentTimeMillis() - 24 * 3_600_000L;
                all.removeIf(m -> m.at() < day);
                t.texts = all;
            }
        } catch (RuntimeException e) {
            Journal.put(c, "failed", "tool", "today texts", "error", e.getClass().getSimpleName());
        }
        return t;
    }

    List<Card> cards(Context c) {
        List<Card> out = new ArrayList<>();
        if (locked(c)) return out;
        Set<String> hidden = hidden(c), gone = gone(c);
        problem(c, out);
        for (String kind : order(c)) {
            if (hidden.contains(kind)) continue;
            switch (kind) {
                case TIMER -> timers(c, out);
                case ALARM -> alarm(c, out);
                case EVENT -> event(c, out);
                case RUNDOWN -> rundown(c, out);
                case CAST -> cast(out);
                case HOUSE -> house(out);
                case KIOSK -> kiosk(c, out);
                case TEXTS -> texts(out);
                default -> {
                }
            }
        }
        out.removeIf(x -> gone.contains(x.id));
        return out.size() > MOST ? new ArrayList<>(out.subList(0, MOST)) : out;
    }

    /** What is in her way right now, also when you put its card away; null when all is well. */
    static Card trouble(Context c) {
        List<Card> one = new ArrayList<>();
        problem(c, one);
        return one.isEmpty() ? null : one.get(0);
    }

    /** One at a time: the one that is most in her way. */
    private static void problem(Context c, List<Card> out) {
        String day = LocalDate.now().toString();
        boolean ears = Health.hears(c) || StartActivity.without(c, "ears"), role = Health.assistant(c) || StartActivity.without(c, "role"), voice = Health.voice(c) || StartActivity.without(c, "voice");
        int n = (ears ? 0 : 1) + (role ? 0 : 1) + (voice ? 0 : 1);
        Consumer<HomeActivity> setup = h -> h.startActivity(new Intent(h, ConnectActivity.class));
        Fetch.State files = voice ? null : Fetch.state(c, Fetch.VOICE);
        if (StartActivity.unfinished(c)) add(out, "start " + day, "Finish setting me up", StartActivity.far(c), "Go on", h -> h.startActivity(new Intent(h, StartActivity.class)));
        else if (n > 1) add(out, "setup " + n + day, "Finish setting me up", n + " things left", "Set up", setup);
        else if (!ears) add(out, "ears " + day, "I can't hear you", "Let me use the microphone", "Allow", h -> h.allow(null, new String[]{Manifest.permission.RECORD_AUDIO}));
        else if (!role) add(out, "role " + day, "The side button isn't mine", "Pick Nyx as the digital assistant", "Fix", setup);
        else if (!voice && (!files.going() || files.why() != null)) add(out, "voice " + day, "I have no voice", files.why() == null ? "Its files aren't on this phone" : files.why().equals("wifi") ? "It's waiting for Wi-Fi" : files.why().equals("offline") ? "It's waiting for the internet" : "The download stopped", "See", h -> h.startActivity(StartActivity.page(h, StartActivity.FILES)));
        else if (Hermes.lost(c)) add(out, "address " + day, "I need Hermes's address", "Type it once, in setup", "Fix", setup);
        else if (Hermes.ready(c) && Health.refused(c, Health.HERMES)) add(out, "hermes " + day, "Hermes won't let me in", "The phone's own things still work", "Fix", setup);
        else if (Health.own(c) != null) add(out, "own " + day, house.owl.nyx.brain.CloudWords.name(Health.own(c)) + " didn't take your key", "Everything else works", "Fix", setup);
        else if (Gmail.ready(c) && Health.refused(c, Health.GMAIL)) add(out, "gmail " + day, "Gmail: sign in again", "Everything else works", "Fix", setup);
        else if (House.ready(c) && Health.refused(c, Health.HOUSE)) add(out, "house " + day, "Home Assistant: sign in again", "Everything else works", "Fix", setup);
        else if (Rundown.at(c) != null && !Rundown.allowed(c)) add(out, "notes " + day, "I can't offer your rundown", "Notifications are off", "Allow", h -> h.allow(null, new String[]{Manifest.permission.POST_NOTIFICATIONS}));
    }

    private static void add(List<Card> out, String id, String title, String line, String go, Consumer<HomeActivity> then) {
        out.add(new Card(PROBLEM, id, R.drawable.ui_warn, title, line, go, then));
    }

    private void event(Context c, List<Card> out) {
        LocalDateTime now = PhoneClock.now();
        Event next = null;
        for (Event e : events) if (!e.allDay() && e.end().isAfter(now) && e.start().isAfter(now.minusMinutes(30)) && e.start().isBefore(now.plusHours(SOON_HOURS)) && next == null) next = e;
        for (Event e : events) if (next == null && e.allDay() && e.start().toLocalDate().equals(now.toLocalDate())) next = e;
        if (next == null) return;
        Event e = next;
        String place = place(e.place());
        String title = e.allDay() ? e.name() : e.name() + ", " + Say.clock(e.start().toLocalTime());
        String line = e.allDay() ? "Today" : away(now, e.start());
        if (place != null) line += " · " + place;
        Consumer<HomeActivity> open = h -> h.leave(new Intent(Intent.ACTION_VIEW, android.content.ContentUris.withAppendedId(android.provider.CalendarContract.Events.CONTENT_URI, e.id()))
                .putExtra(android.provider.CalendarContract.EXTRA_EVENT_BEGIN_TIME, e.begin()));
        out.add(new Card(EVENT, "event " + e.id() + " " + e.begin(), R.drawable.ui_calendar, title, line, place == null || e.allDay() ? "Open" : "Directions",
                place == null || e.allDay() ? open : h -> h.move(new house.owl.nyx.brain.Move("navigate").arg("where", place), "Directions to " + place)));
    }

    /** Somewhere you can go, or null: a video call has no directions. */
    static String place(String s) {
        if (s == null || s.isBlank() || s.matches("(?is).*(?:https?://|www\\.|\\bzoom\\b|\\bmeet\\.google|microsoft teams|\\bwebex\\b|\\bonline\\b).*")) return null;
        return s.strip().replaceAll("\\s*\\n\\s*", ", ");
    }

    static String away(LocalDateTime now, LocalDateTime at) {
        long m = (Duration.between(now, at).toSeconds() + 59) / 60;
        return m <= 0 ? "Now" : m < 60 ? "In " + m + (m == 1 ? " minute" : " minutes") : m < 90 ? "In an hour" : "In " + Math.round(m / 60.0) + " hours";
    }

    /** While the phone has power: that is when it lies somewhere you could look at it. */
    private static void kiosk(Context c, List<Card> out) {
        if (WakeService.plugged(c)) out.add(new Card(KIOSK, "kiosk " + LocalDate.now(), R.drawable.ui_night, "Kiosk mode", "A quiet clock for your nightstand", "Start", h -> h.startActivity(Kiosk.intent(h))));
    }

    private static void rundown(Context c, List<Card> out) {
        int h = LocalTime.now().getHour();
        if (h < 4 || h >= 12 || Rundown.given(c)) return;
        out.add(new Card(RUNDOWN, "rundown " + LocalDate.now(), R.drawable.ui_sun, "Your rundown", "Ready to hear", "Play", x -> x.ask("give me my morning rundown")));
    }

    private static void cast(List<Card> out) {
        Cast.Room r = Cast.room;
        if (r == null) return;
        boolean there = Cast.playing && (!Cast.picture || Cast.showing);
        out.add(new Card(CAST, "cast " + r.id(), R.drawable.ui_cast, r.name(), !there ? "Connecting…" : Cast.picture ? "Your screen is on the TV" : "Playing this phone's sound", "Stop", h -> {
            Cast.stop(h);
            h.soon();
        }));
    }

    /** When you're out, or late in the evening. It turns off just these, not whatever is on by then. */
    private static void house(List<Card> out) {
        List<house.owl.nyx.brain.HouseGate.Thing> on = House.left;
        if (on == null) return;
        Set<String> rooms = new LinkedHashSet<>();
        for (house.owl.nyx.brain.HouseGate.Thing t : on) rooms.add(t.room().isEmpty() ? t.name() : t.room());
        List<String> some = new ArrayList<>(rooms);
        StringBuilder id = new StringBuilder("house");
        for (house.owl.nyx.brain.HouseGate.Thing t : on) id.append(' ').append(t.id());
        out.add(new Card(HOUSE, id + " " + LocalDate.now(), R.drawable.ui_home, on.size() == 1 ? "1 light left on" : on.size() + " lights left on", some.size() > 3 ? String.join(", ", some.subList(0, 2)) + " and " + (some.size() - 2) + " more" : String.join(", ", some), "Turn off", h -> h.lightsOff(on)));
    }

    private void texts(List<Card> out) {
        if (texts.isEmpty()) return;
        Set<String> who = new LinkedHashSet<>();
        for (Messages.Msg m : texts) if (m.name() != null) who.add(m.name().split(" ")[0]);
        for (Messages.Msg m : texts) if (m.name() == null) who.add(m.from());
        List<String> some = new ArrayList<>(who);
        String line = some.size() > 3 ? String.join(", ", some.subList(0, 2)) + " and " + (some.size() - 2) + " more" : String.join(", ", some);
        out.add(new Card(TEXTS, "texts " + texts.get(0).at(), R.drawable.ui_text, texts.size() == 1 ? "1 new text" : texts.size() + " new texts", line, "Read", h -> h.ask("read my new texts")));
    }

    // ------------------------------------------------------------------ the clock's

    private static void alarm(Context c, List<Card> out) {
        AlarmManager.AlarmClockInfo a = c.getSystemService(AlarmManager.class).getNextAlarmClock();
        if (a == null) return;
        LocalDateTime at = LocalDateTime.ofInstant(Instant.ofEpochMilli(a.getTriggerTime()), ZoneId.systemDefault()), now = LocalDateTime.now();
        if (!at.isAfter(now) || at.isAfter(now.plusHours(SOON_HOURS))) return;
        out.add(new Card(ALARM, "alarm " + a.getTriggerTime(), R.drawable.ui_alarm, "Alarm, " + Say.clock(at.toLocalTime()), away(now, at), "Open", h -> h.leave(new Intent(AlarmClock.ACTION_SHOW_ALARMS))));
    }

    /**
     * The Samsung clock tells nobody about its timers, so she writes down the ones she sets herself. One you stop in the clock
     * is still here until its time is up; hold its card to put it away.
     */
    static void timer(Context c, int seconds, String label) {
        JSONArray a = timers(c);
        try {
            a.put(new JSONObject().put("end", System.currentTimeMillis() + seconds * 1000L).put("label", label));
        } catch (JSONException e) {
            return;
        }
        prefs(c).edit().putString("timers", a.toString()).apply();
    }

    private static JSONArray timers(Context c) {
        JSONArray out = new JSONArray();
        try {
            JSONArray a = new JSONArray(prefs(c).getString("timers", "[]"));
            for (int k = 0; k < a.length(); k++) if (a.getJSONObject(k).getLong("end") > System.currentTimeMillis()) out.put(a.getJSONObject(k));
        } catch (JSONException e) {
            // none, then
        }
        return out;
    }

    private static void timers(Context c, List<Card> out) {
        JSONArray a = timers(c);
        List<Card> some = new ArrayList<>();
        for (int k = 0; k < a.length(); k++) {
            JSONObject o = a.optJSONObject(k);
            long end = o.optLong("end");
            String label = o.optString("label");
            some.add(new Card(TIMER, "timer " + end, R.drawable.ui_timer, label.isEmpty() ? "Timer" : label.substring(0, 1).toUpperCase(Locale.US) + label.substring(1), left(end - System.currentTimeMillis()) + " left", "Open",
                    h -> h.leave(new Intent(AlarmClock.ACTION_SHOW_TIMERS))));
        }
        some.sort((x, y) -> x.id.compareTo(y.id));
        out.addAll(some.subList(0, Math.min(2, some.size())));
    }

    static String left(long ms) {
        long s = Math.max(0, (ms + 999) / 1000);
        return s >= 3600 ? String.format(Locale.US, "%d:%02d:%02d", s / 3600, s / 60 % 60, s % 60) : String.format(Locale.US, "%d:%02d", s / 60, s % 60);
    }

    // ------------------------------------------------------------------ what you want to see

    private static SharedPreferences prefs(Context c) {
        return c.getSharedPreferences("today", 0);
    }

    static Set<String> hidden(Context c) {
        return new HashSet<>(prefs(c).getStringSet("hidden", Set.of()));
    }

    static void hide(Context c, String kind, boolean hide) {
        Set<String> s = hidden(c);
        if (hide) s.add(kind);
        else s.remove(kind);
        prefs(c).edit().putStringSet("hidden", s).apply();
    }

    private static Set<String> gone(Context c) {
        return new LinkedHashSet<>(List.of(prefs(c).getString("gone", "").split("\n")));
    }

    /** This one, not its kind. The last twenty are enough to remember. */
    static void away(Context c, String id) {
        List<String> s = new ArrayList<>(gone(c));
        while (s.size() >= 20) s.remove(0);
        s.add(id);
        prefs(c).edit().putString("gone", String.join("\n", s)).apply();
    }

    static List<String> order(Context c) {
        List<String> out = new ArrayList<>();
        for (String s : prefs(c).getString("order", "").split(",")) if (KINDS.contains(s) && !out.contains(s)) out.add(s);
        for (String s : KINDS) if (!out.contains(s)) out.add(s);
        return out;
    }

    /** Before that other kind, which is now right above it. */
    static void before(Context c, String kind, String other) {
        List<String> o = order(c);
        o.remove(kind);
        o.add(o.indexOf(other), kind);
        prefs(c).edit().putString("order", String.join(",", o)).apply();
    }
}
