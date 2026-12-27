package house.owl.nyx.personal;

import android.Manifest;
import android.app.AlarmManager;
import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.pm.PackageManager;
import android.location.LocationManager;
import android.location.LocationRequest;
import android.os.Handler;
import android.os.Looper;

import org.json.JSONException;
import org.json.JSONObject;

import java.io.IOException;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.LocalTime;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.function.Consumer;

import house.owl.nyx.brain.CalWords;
import house.owl.nyx.brain.Say;

/** The morning rundown: weather, your day, new texts, and the email that matters. At your time a quiet notification offers it; she never starts talking by herself. */
public final class Rundown extends BroadcastReceiver {
    private static final String CHANNEL = "rundown";
    private static final int LATE_MS = 5_000;
    private static final Handler main = new Handler(Looper.getMainLooper());

    // ------------------------------------------------------------------ when

    static LocalTime at(Context c) {
        String s = c.getSharedPreferences("rundown", 0).getString("at", null);
        return s == null ? null : LocalTime.parse(s);
    }

    static boolean allowed(Context c) {
        return c.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED && c.getSystemService(NotificationManager.class).areNotificationsEnabled();
    }

    /** null turns it off. */
    static void set(Context c, LocalTime t) {
        c.getSharedPreferences("rundown", 0).edit().putString("at", t == null ? null : t.toString()).apply();
        plan(c);
    }

    private static PendingIntent alarm(Context c) {
        return PendingIntent.getBroadcast(c, 1, new Intent(c, Rundown.class).setAction("house.owl.nyx.personal.RUNDOWN"), PendingIntent.FLAG_IMMUTABLE | PendingIntent.FLAG_UPDATE_CURRENT);
    }

    private static void plan(Context c) {
        AlarmManager am = c.getSystemService(AlarmManager.class);
        LocalTime t = at(c);
        if (t == null) {
            am.cancel(alarm(c));
            return;
        }
        LocalDateTime next = LocalDate.now().atTime(t);
        if (!next.isAfter(LocalDateTime.now())) next = next.plusDays(1);
        // Android may be a few minutes late with this; being exact needs a permission meant for alarm clocks
        am.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, next.atZone(ZoneId.systemDefault()).toInstant().toEpochMilli(), alarm(c));
    }

    @Override
    public void onReceive(Context c, Intent i) {
        // the others: a restart, an update, another time zone or clock
        if ("house.owl.nyx.personal.RUNDOWN".equals(i.getAction())) offer(c);
        plan(c);
    }

    static void offer(Context c) {
        NotificationManager nm = c.getSystemService(NotificationManager.class);
        nm.createNotificationChannel(new NotificationChannel(CHANNEL, "Morning rundown", NotificationManager.IMPORTANCE_LOW));
        PendingIntent tap = PendingIntent.getActivity(c, 2, new Intent(c, TalkActivity.class).putExtra("words", "give me my morning rundown").addFlags(Intent.FLAG_ACTIVITY_NEW_TASK), PendingIntent.FLAG_IMMUTABLE | PendingIntent.FLAG_UPDATE_CURRENT);
        nm.notify(1, new Notification.Builder(c, CHANNEL).setSmallIcon(R.drawable.note).setColor(0xFFF39AC7).setContentTitle("Your morning rundown is ready")
                .setContentText("Tap and I'll read it to you.").setContentIntent(tap).setAutoCancel(true).setTimeoutAfter(5 * 3_600_000L).build());
        Journal.put(c, "rundown offered", "shown", allowed(c));
    }

    // ------------------------------------------------------------------ what

    private static SharedPreferences prefs(Context c) {
        return c.getSharedPreferences("rundown", 0);
    }

    /** Whether you have had today's. */
    static boolean given(Context c) {
        return LocalDate.now().toString().equals(prefs(c).getString("given", null));
    }

    /** "Clear sky, 64°" from the last rundown, for three hours; Today asks nobody for it. */
    static String lastSky(Context c) {
        long ago = System.currentTimeMillis() - prefs(c).getLong("sky_at", 0);
        return ago < 0 || ago > 3 * 3_600_000L ? null : prefs(c).getString("sky", null);
    }

    static void give(Context c, Hands.Ui ui, Mail mail, boolean hello) {
        c.getSystemService(NotificationManager.class).cancel(1);
        int ticket = ui.wait("Getting your day together…");
        int hour = LocalTime.now().getHour();
        String hi = hour < 12 ? "Good morning, gorgeous. " : hour < 18 ? "Here's your day. " : "Here's where things stand. ";
        String[] sky = {null}, texts = {""};
        boolean[] done = {false, false, false};                    // the weather, the texts, said
        // the email starts now and is ready, or nearly, when she has said the rest
        Emails email = new Emails();
        if (Gmail.ready(c)) email.start(c);
        else email.none = true;
        Runnable first = () -> {
            if (done[2] || !ui.waiting(ticket)) return;
            done[2] = true;
            prefs(c).edit().putString("given", LocalDate.now().toString()).apply();
            StringBuilder b = new StringBuilder(hi);
            if (sky[0] != null) b.append(sky[0]).append(' ');
            if (Cal.allowed(c)) {
                LocalDate d = PhoneClock.now().toLocalDate();
                b.append(CalWords.agenda(Cal.between(c, d, d), d, d, null, PhoneClock.now()).replace("You have nothing today.", "Your calendar is clear today.")).append(' ');
            }
            b.append(texts[0]);
            if (email.none) ui.after(b.toString().strip(), List.of());
            else ui.part(b.toString().strip(), () -> {
                int t = ui.wait("Now your email…");
                email.when((all, lines, bad) -> {
                    if (!ui.waiting(t)) return;
                    if (bad != null) ui.after(Mail.trouble(bad), List.of());
                    else if (all.isEmpty()) ui.after("No new email." + Mail.half(), List.of());
                    else ui.after(said(all, lines) + Mail.half(), mail.choices(all, lines));
                });
            });
        };
        Runnable maybe = () -> {
            if (done[0] && done[1]) first.run();
        };
        weather(c, s -> {
            sky[0] = s;
            done[0] = true;
            maybe.run();
        });
        texts(c, s -> {
            texts[0] = s;
            done[1] = true;
            maybe.run();
        });
        main.postDelayed(first, LATE_MS);
    }

    private static String said(List<Gmail.Letter> all, Map<Integer, Mail.Line> lines) {
        return Mail.said(all, lines, true);
    }

    private interface Mails {
        void got(List<Gmail.Letter> all, Map<Integer, Mail.Line> lines, String trouble);
    }

    /** Your email, on its way while she talks. */
    private static final class Emails {
        boolean none;
        private boolean there;
        private List<Gmail.Letter> all = List.of();
        private Map<Integer, Mail.Line> lines;
        private String bad;
        private Mails then;

        void start(Context c) {
            Mail.fetch(c, Mail.NEW, 12, (got, why) -> {
                all = got;
                bad = why;
                if (why != null || got.isEmpty()) ready();
                else Mail.sum(c, got, l -> {
                    lines = l;
                    ready();
                });
            });
        }

        private void ready() {
            there = true;
            if (then != null) then.got(all, lines, bad);
        }

        void when(Mails m) {
            then = m;
            if (there) m.got(all, lines, bad);
        }
    }

    private static void texts(Context c, Consumer<String> then) {
        if (c.checkSelfPermission(Manifest.permission.READ_SMS) != PackageManager.PERMISSION_GRANTED) {
            then.accept("");
            return;
        }
        Context app = c.getApplicationContext();
        Hermes.background(() -> {
            String s = "";
            try {
                List<Messages.Msg> all = new ArrayList<>(Messages.find(app, true, null, true, 40));
                long day = System.currentTimeMillis() - 24 * 3_600_000L;
                all.removeIf(m -> m.at() < day);
                all.sort((x, y) -> Boolean.compare(y.name() != null, x.name() != null));             // people first, short numbers last
                Map<String, Integer> by = new LinkedHashMap<>();
                for (Messages.Msg m : all) by.merge(m.from(), 1, Integer::sum);
                List<String> who = new ArrayList<>();
                for (Map.Entry<String, Integer> k : by.entrySet()) if (who.size() < 3) who.add(by.size() == 1 ? k.getKey() : k.getValue() + " from " + k.getKey());
                if (!all.isEmpty()) s = "You have " + (all.size() == 1 ? "a new text" : all.size() + " new texts") + (by.size() == 1 ? " from " + who.get(0) : ": " + String.join(", ", who) + (by.size() > 3 ? " and others" : "")) + ".";
            } catch (RuntimeException e) {
                Journal.put(app, "failed", "tool", "rundown texts", "error", e.getClass().getSimpleName());
            }
            String got = s;
            main.post(() -> then.accept(got));
        });
    }

    /** From WiseOwl, for where you are to about ten kilometres; without your location, for home. */
    private static void weather(Context c, Consumer<String> then) {
        if (!Hermes.ready(c)) {
            then.accept(null);
            return;
        }
        Context app = c.getApplicationContext();
        Consumer<android.location.Location> ask = l -> Hermes.background(() -> {
            String s = null;
            try {
                String at = l == null ? "" : String.format(Locale.US, " %.1f %.1f", l.getLatitude(), l.getLongitude());
                JSONObject o = Hermes.door(app, "[[weather" + at + "]]", l == null ? "[weather] at home" : "[weather]" + at);
                s = sky(o);
                if (s != null) prefs(app).edit().putString("sky", o.getString("sky").replaceFirst("(?i)^sky is clear$", "Clear sky") + ", " + o.getInt("now") + "°").putLong("sky_at", System.currentTimeMillis()).apply();
            } catch (IOException | JSONException | RuntimeException e) {
                Journal.put(app, "failed", "tool", "rundown weather", "error", e.getClass().getSimpleName());
            }
            String got = s;
            main.post(() -> then.accept(got));
        });
        if (c.checkSelfPermission(Manifest.permission.ACCESS_COARSE_LOCATION) != PackageManager.PERMISSION_GRANTED) {
            ask.accept(null);
            return;
        }
        LocationManager lm = c.getSystemService(LocationManager.class);
        String provider = lm.hasProvider(LocationManager.FUSED_PROVIDER) ? LocationManager.FUSED_PROVIDER : LocationManager.NETWORK_PROVIDER;
        android.location.Location last = lm.getLastKnownLocation(provider);
        if (last != null && System.currentTimeMillis() - last.getTime() < 3 * 3_600_000L) ask.accept(last);
        else lm.getCurrentLocation(provider, new LocationRequest.Builder(0).setQuality(LocationRequest.QUALITY_LOW_POWER).setDurationMillis(2_500).build(), null, c.getMainExecutor(), ask);
    }

    static String sky(JSONObject o) throws JSONException {
        if (o.has("error")) return null;
        int now = o.getInt("now"), high = o.getInt("high"), low = o.getInt("low"), wet = o.optInt("wet");
        String s = "It's " + now + " degrees with " + o.getString("sky").toLowerCase(Locale.US).replaceFirst("^sky is clear$", "clear sky").replaceFirst("^clear sky$", "clear skies").replaceFirst("^overcast clouds$", "an overcast sky");
        if (high - now >= 3) s += ", going up to " + high;
        else if (now - low >= 3) s += ", dropping to " + low;
        return s + "." + (wet >= 30 ? " There's a " + wet + " percent chance of " + (o.optBoolean("snow") ? "snow" : "rain") + "." : "");
    }
}
