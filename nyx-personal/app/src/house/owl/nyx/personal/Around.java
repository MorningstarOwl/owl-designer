package house.owl.nyx.personal;

import android.Manifest;
import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.location.LocationManager;
import android.location.LocationRequest;
import android.net.Uri;
import android.os.SystemClock;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.function.Consumer;

import house.owl.nyx.brain.Move;
import house.owl.nyx.brain.PlaceWords;
import house.owl.nyx.brain.PlaceWords.Here;
import house.owl.nyx.brain.PlaceWords.Place;
import house.owl.nyx.brain.Say;

/** "Find tacos": three picks out loud, then directions, a call or a text with the address. Without a key, or when the search fails, Google Maps opens instead. */
final class Around {
    static final String MAPS = "com.google.android.apps.maps";
    private static final long KEEP_MS = 10 * 60_000;
    // the places being talked about; in memory only, and only for a while
    private static List<Place> all = List.of();
    private static int from, chosen = -1;
    private static Here here;
    private static String what;
    private static long at = -KEEP_MS, offered = -KEEP_MS;

    private final Context c;
    private final Hands.Ui ui;
    private final Hands hands;
    private final Folks folks;

    Around(Context c, Hands.Ui ui, Hands hands, Folks folks) {
        this.c = c;
        this.ui = ui;
        this.hands = hands;
        this.folks = folks;
    }

    private static List<Place> now() {
        if (SystemClock.elapsedRealtime() - at > KEEP_MS) all = List.of();
        return all.isEmpty() ? all : all.subList(from, Math.min(from + 3, all.size()));
    }

    /** Something about the places she just found, or null. `asked`: you're answering her; cutting in on her with the side button counts too. */
    static Move about(String heard, boolean asked) {
        return PlaceWords.follow(heard, now(), chosen, asked || SystemClock.elapsedRealtime() - offered < 45_000);
    }

    // ------------------------------------------------------------------ finding

    void find(Move m, String heard) {
        String q = m.str("what");
        where(q, l -> {
            if (!Places.ready(c)) {
                map(q, l, l == null ? "Here's what I found." : "Here's what's around you.");
                return;
            }
            boolean hours = Boolean.TRUE.equals(m.args.get("hours")), near = PlaceWords.nearest(heard), open = !hours && PlaceWords.open(heard);
            int ticket = ui.wait("Looking…");
            // nearest by distance alone gives a hospital's wards and offices: take what Google calls hospitals, then the nearest
            boolean hospital = q.matches("(?:hospitals?|emergency rooms?|er|the er)");
            boolean coins = q.matches(".*\\b(?:bitcoin|crypto)\\b.*");
            Places.search(c, hospital ? "hospital emergency room" : q.matches("atms?|cash machines?") ? "bank atm" : q, open, near && !hospital, l, g -> {
                // "the closest ATM" is for cash
                Places.Found f = coins ? g : new Places.Found(g.places().stream().filter(x -> !x.name().matches("(?i).*\\b(?:bitcoin|crypto)\\b.*")).toList(), g.error());
                if (!ui.waiting(ticket)) return;                   // put away, or asked something else meanwhile
                if (f.error() != null) {
                    map(q, l, switch (f.error()) {
                        case "limit" -> "That's all my place searches for today, so here's Google Maps.";
                        case "key" -> "Google didn't take my Maps key, so here's Google Maps.";
                        case "offline" -> "I couldn't get online, so here's Google Maps.";
                        default -> "Google's place search isn't answering, so here's Google Maps.";
                    });
                    return;
                }
                if (f.places().isEmpty()) {
                    ui.after(open ? "I can't find any that are open right now." : "I couldn't find that around here.", List.of(new Hands.Choice("Look in Google Maps", () -> map(q, l, null), true)));
                    return;
                }
                all = hours ? f.places().subList(0, 1) : PlaceWords.order(f.places(), near, PlaceWords.best(heard), l, LocalDateTime.now());
                from = 0;
                chosen = -1;
                here = l;
                what = q;
                at = SystemClock.elapsedRealtime();
                if (hours) hours(0, m.str("day"));
                else offer();
            });
        });
    }

    /** Directions to a place by name, without a choice to make: the best match, and of a chain the one closest to you. `not`: when the search is no help. */
    void to(String name, String mode, Runnable not) {
        boolean near = name.matches("(?i)(?:the )?(?:nearest|closest) .*");
        String q = name.replaceFirst("(?i)^(?:the )?(?:nearest|closest) ", "");
        where(q, l -> {
            int ticket = ui.wait("Looking…");
            Places.search(c, q, false, near, l, f -> {
                if (!ui.waiting(ticket)) return;
                if (f.places().isEmpty()) {
                    not.run();
                    return;
                }
                Place x = PlaceWords.one(f.places(), l);
                String far = l == null ? "" : PlaceWords.far(PlaceWords.miles(l, x));
                go(x, mode, far.isEmpty() ? "" : ", " + far);
            });
        });
    }

    private void where(String q, Consumer<Here> then) {
        if (c.checkSelfPermission(Manifest.permission.ACCESS_FINE_LOCATION) != PackageManager.PERMISSION_GRANTED || !Places.ready(c) && q.matches(".*\\b(?:in|near|on|at) .+")) {
            then.accept(null);
            return;
        }
        LocationManager lm = c.getSystemService(LocationManager.class);
        String provider = lm.hasProvider(LocationManager.FUSED_PROVIDER) ? LocationManager.FUSED_PROVIDER : LocationManager.GPS_PROVIDER;
        long t0 = SystemClock.elapsedRealtime();
        android.location.Location last = lm.getLastKnownLocation(provider);
        if (last != null && SystemClock.elapsedRealtimeNanos() - last.getElapsedRealtimeNanos() < 120_000_000_000L && last.getAccuracy() < 500) {
            then.accept(new Here(last.getLatitude(), last.getLongitude()));
            return;
        }
        int ticket = ui.wait("Looking…");
        lm.getCurrentLocation(provider, new LocationRequest.Builder(0).setQuality(LocationRequest.QUALITY_BALANCED_POWER_ACCURACY)
                .setDurationMillis(5_000).build(), null, c.getMainExecutor(), l -> {
            Journal.put(c, "location", "found", l != null, "ms", SystemClock.elapsedRealtime() - t0);
            if (ui.waiting(ticket)) then.accept(l == null ? null : new Here(l.getLatitude(), l.getLongitude()));
        });
    }

    private void offer() {
        offered = SystemClock.elapsedRealtime();
        List<Place> some = now();
        LocalDateTime t = LocalDateTime.now();
        if (some.size() == 1) {
            pick(0);
            return;
        }
        List<Hands.Choice> list = new ArrayList<>();
        for (int k = 0; k < some.size(); k++) {
            int n = k;
            Place x = some.get(k);
            boolean twin = some.stream().filter(y -> y.name().equals(x.name())).count() > 1;
            list.add(new Hands.Choice(PlaceWords.label(x, here, t) + (twin ? "\n" + x.address().split(",")[0] : ""), () -> pick(n)));
        }
        list.add(new Hands.Choice("Show on the map", () -> map(what, here, null), true));
        ui.offer("Which one?", PlaceWords.spoken(some, here, t) + " Which one?", "Google Maps", list, this::answer);
    }

    private void answer(String heard) {
        Move m = about(heard, true);
        if (m != null) hands.run(m, heard);
        else hands.run(heard);
    }

    // ------------------------------------------------------------------ and then

    void run(Move m) {
        List<Place> some = now();
        String action = m.str("action");
        int k = m.args.get("which") instanceof Integer w ? w : -1;
        if (k == -2) {                                       // the closest
            k = 0;
            for (int j = 1; here != null && j < some.size(); j++) if (PlaceWords.miles(here, some.get(j)) < PlaceWords.miles(here, some.get(k))) k = j;
        }
        if (action.equals("done")) {
            ui.quiet();
            return;
        }
        if (some.isEmpty()) {                                // it took a while to unlock
            ui.say("I've lost track of those. Ask me again?");
            return;
        }
        at = SystemClock.elapsedRealtime();
        if (action.equals("others")) {
            if (from + 3 >= all.size()) ui.after("That's all I found. Google Maps has more.", List.of(new Hands.Choice("Look in Google Maps", () -> map(what, here, null), true)));
            else {
                from += 3;
                chosen = -1;
                offer();
            }
            return;
        }
        if (k < 0) {
            if (action.equals("map")) map(what, here, null);
            else ui.listenFor("Which one?", a -> {
                Move n = about(a, true);
                if (n == null || !n.tool.equals("place")) hands.run(a);
                else if (n.str("action").equals("pick")) {
                    Move again = new Move("place");
                    again.args.putAll(m.args);
                    hands.run(again.arg("which", n.args.get("which")), a);
                } else hands.run(n, a);
            });
            return;
        }
        chosen = k;
        Place x = some.get(k);
        switch (action) {
            case "go" -> go(x, m.str("mode"));
            case "call" -> call(x);
            case "text" -> send(x, m.str("who"));
            case "number" -> tell(k, x.phone().isEmpty() ? "Google has no number for " + x.name() + "." : x.name() + "'s number is " + x.phone() + ".");
            case "address" -> tell(k, x.name() + " is at " + x.address().replaceFirst(",? [A-Z]{2} \\d{5}(?:-\\d{4})?(?:, USA)?$", "") + ".");
            case "hours" -> hours(k, m.str("day"));
            case "map" -> open("https://www.google.com/maps/search/?api=1&query=" + Uri.encode(x.name() + ", " + x.address()) + "&query_place_id=" + Uri.encode(x.id()), null);
            default -> pick(k);
        }
    }

    private void pick(int k) {
        Place x = now().get(k);
        say(k, PlaceWords.label(x, here, LocalDateTime.now()) + "\n" + x.address(), PlaceWords.about(x, here, LocalDateTime.now(), ". ") + (x.phone().isEmpty() ? ". Want directions?" : ". Want directions, or should I call?"));
    }

    private void hours(int k, String day) {
        Place x = now().get(k);
        String s = day == null ? PlaceWords.hours(x, LocalDateTime.now()) : PlaceWords.on(x, LocalDate.parse(day), LocalDate.now());
        tell(k, s.isEmpty() ? "Google doesn't have those hours for " + x.name() + "." : x.name() + " is " + s + ".");
    }

    /** An answer about one place. */
    private void tell(int k, String answer) {
        String street = now().get(k).address();
        say(k, answer.contains(street.split(",")[0]) ? answer : answer + "\n" + street, answer);
    }

    /** One place, with what can be done about it. */
    private void say(int k, String shown, String line) {
        chosen = k;
        offered = SystemClock.elapsedRealtime();
        Place x = now().get(k);
        List<Hands.Choice> list = new ArrayList<>();
        list.add(new Hands.Choice("Directions", () -> go(x, null)));
        if (!x.phone().isEmpty()) list.add(new Hands.Choice("Call " + x.phone(), () -> call(x)));
        list.add(new Hands.Choice("Text the address", () -> send(x, null)));
        if (all.size() > 1) list.add(new Hands.Choice("Back to the others", this::offer));
        ui.offer(shown, line, "Google Maps", list, this::answer);
    }

    private void go(Place x, String mode) {
        go(x, mode, "");
    }

    private void go(Place x, String mode, String far) {
        offered = -KEEP_MS;
        ui.soon((mode == null ? "Directions to " : mode.equals("walking") ? "Walking to " : "Biking to ") + x.name() + far + ".", x.address() + "\nGoogle Maps", () ->
                open("https://www.google.com/maps/dir/?api=1&destination=" + Uri.encode(x.name() + ", " + x.address()) + "&destination_place_id=" + Uri.encode(x.id())
                        + "&travelmode=" + (mode == null ? "driving" : mode) + "&dir_action=navigate", null));
    }

    private void call(Place x) {
        offered = -KEEP_MS;
        if (x.phone().isEmpty()) ui.say("Google has no number for " + x.name() + ".");
        else ui.review("Call " + x.name() + "?", x.phone() + "\nGoogle Maps", "Call", new Hands.Aloud("Call " + x.name() + "?", null, null), () -> hands.dial(x.phone(), false));
    }

    private void send(Place x, String who) {
        offered = -KEEP_MS;
        if (who == null) ui.listenFor("Who should I send it to?", a -> send(x, a.replaceFirst("(?i)^(?:to|text|send it to) ", "").replaceFirst("[.!?]+$", "")));
        else folks.text(who, x.name() + "\n" + x.address() + (x.uri().isEmpty() ? "" : "\n" + x.uri()));
    }

    // ------------------------------------------------------------------ Google Maps itself

    private void map(String q, Here l, String line) {
        open("geo:" + (l == null ? "0,0" : String.format(Locale.US, "%.5f,%.5f", l.lat(), l.lng())) + "?q=" + Uri.encode(q), line);
    }

    void open(String uri, String line) {
        Intent i = new Intent(Intent.ACTION_VIEW, Uri.parse(uri)).setPackage(MAPS);
        if (i.resolveActivity(c.getPackageManager()) == null) ui.say("Google Maps isn't on this phone.");
        else ui.open(i, line);
    }
}
