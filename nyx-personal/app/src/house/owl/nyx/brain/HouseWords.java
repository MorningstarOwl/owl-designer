package house.owl.nyx.brain;

import java.util.ArrayList;
import java.util.Collection;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import house.owl.nyx.brain.HouseGate.Thing;

/**
 * "Turn off the kitchen lights" -> what to do, and to which of the things you chose. By rule only, from your own words: no model
 * reads them, and nothing from the web gets here. What it isn't sure of is null, and goes to Hermes as before.
 * Plain Java: tests/HouseExam.java.
 */
public final class HouseWords {
    /** What was asked. `act`: one of HouseGate.call's, or "state", "warmth", "damp". `label`: the things as you called them. `rooms`: ask which of these first. */
    public record Plan(String act, Double value, String color, List<Thing> things, String label, List<String> rooms, String asked) {
        /** Only looking? */
        public boolean looks() {
            return act.matches("state|warmth|damp");
        }

        /** You picked one of `rooms`; null is all of them. */
        public Plan in(String room) {
            List<Thing> some = new ArrayList<>(things);
            if (room != null) some.removeIf(t -> !t.room().equals(room));
            return new Plan(act, value, color, some, room == null ? label : "the " + room.toLowerCase(Locale.US) + " " + noun(some), List.of(), asked);
        }
    }

    /** How a thing is right now. `at`: its brightness or temperature; `set`: what a thermostat aims for; both may be null. */
    public record Now(String state, Double at, Double set, String unit) {
        public boolean gone() {
            return state == null || state.equals("unavailable") || state.equals("unknown");
        }

        boolean on() {
            return !gone() && !state.equals("off") && !state.equals("standby") && !state.equals("idle") && !state.equals("closed");
        }
    }

    private HouseWords() {
    }

    /** Not one simple thing to do now: a second request, a time, a condition, an exception, a "don't". */
    private static final Pattern MORE = Pattern.compile("\\b(?:and|then|when|if|unless|until|till|after|before|except|but|or|later|tomorrow|tonight|every(?: ?day| morning| evening| night| hour)|minutes?|hours?|seconds?|o'?clock|noon|midnight|sunset|sunrise|bedtime|not|don't|dont|never|without|instead|half|(?:at|by|around) \\d{1,2}(?::\\d\\d)?(?: ?[ap]\\.?m\\b\\.?)|for (?:a|an|the next|\\d+)|in (?:a|an|\\d+))\\b");
    private static final Pattern POLITE = Pattern.compile("^(?:please |can you |could you |will you |would you |go ahead and |i want you to |i need you to )+");
    private static final Pattern ON_OFF = Pattern.compile("^(?:turn|switch|shut|power|put) (on|off) (.+)$|^(?:turn|switch|shut|power|put) (.+) (on|off)$|^(.+) (on|off)$");
    private static final Pattern LEVEL = Pattern.compile("^(?:set|dim|turn|put|change|brighten|make|lower|raise|bump|crank)(?: (?:up|down))? (.+?) (?:(?:up |down )?to|at) (\\d{1,3}(?:\\.\\d)?) ?(%|percent|degrees?|°)?(?: fahrenheit| celsius| brightness| bright| volume)?$");
    private static final Pattern STEP = Pattern.compile("^(?:turn|bring|crank|bump)(?: (up|down))? (.+?)(?: (up|down))?(?: a (?:bit|little|notch))?$|^(dim|brighten|raise|lower) (.+?)(?: a (?:bit|little|notch))?$|^make (.+?)(?: a (?:bit|little))? (brighter|dimmer|louder|quieter|warmer|cooler)$");
    private static final Pattern COLOR = Pattern.compile("^(?:set|turn|make|change|switch) (.+?)(?: to)? (warm white|cool white|" + String.join("|", new TreeSet<>(HouseGate.COLORS)) + ")$");
    private static final Pattern COVER = Pattern.compile("^(open|close|shut|raise|lower)(?: up)? (.+)$"), MEDIA = Pattern.compile("^(play|pause|resume|unpause|stop|mute|unmute) (.+)$");
    private static final Pattern IS = Pattern.compile("^(?:is|are) (.+?) (?:still )?(?:on|off|open|closed|shut|running|playing)$|^did (?:i|we|someone|anyone) leave (.+?) (?:on|open|running)$|^(?:what|which) (lights|fans|windows|doors|tvs|blinds) are (?:still )?(?:on|open|left on)$|^(?:what's|what is|how's|how is) (.+?) (?:set to|set at|doing)$");
    private static final Pattern READING = Pattern.compile("^(?:what's|whats|what is|how's|how is) (?:the )?(temperature|temp|humidity)(?: like)?(?: (?:in|of|for) (.+)| (inside|indoors))?$|^how (?:warm|cold|hot|humid) is (?:it )?(?:in )?(.+)$|^(?:what's|whats|what is) (.+?) (temperature|temp|humidity)$");

    private static final Set<String> STOP = Set.of("the", "my", "our", "a", "an", "of", "in", "on", "at", "to", "please", "now", "there", "here", "some", "any", "over", "up", "down", "set", "level", "is", "are");
    private static final Set<String> ALL = Set.of("all", "every", "both", "everything");
    private static final Map<String, Set<String>> CALLED = Map.of(HouseGate.LIGHT, Set.of("light", "lighting"), HouseGate.FAN, Set.of("fan"),
            HouseGate.CLIMATE, Set.of("thermostat", "heat", "heater", "heating", "ac", "air", "conditioning", "conditioner", "furnace", "temperature", "cooling"),
            HouseGate.MEDIA, Set.of("volume"), HouseGate.COVER, Set.of(), HouseGate.SWITCH, Set.of(), HouseGate.OPENING, Set.of(), HouseGate.WARMTH, Set.of("temperature"), HouseGate.DAMP, Set.of("humidity"));

    private static List<String> tokens(String s) {
        List<String> out = new ArrayList<>();
        String t = s.toLowerCase(Locale.US).replace('’', '\'').replaceAll("'s\\b", "").replaceAll("\\ba ?/? ?c\\b", "ac").replaceAll("\\b(?:television|tele)", "tv").replaceAll("\\bx-?mas\\b", "christmas").replaceAll("[^\\p{L}\\p{N}]+", " ").strip();
        for (String w : t.split(" ")) if (!w.isEmpty()) out.add(one(w));
        return out;
    }

    private static String one(String w) {
        return w.length() > 2 && w.endsWith("s") && !w.endsWith("ss") && !w.equals("christmas") ? w.substring(0, w.length() - 1) : w;
    }

    /** Every word that may mean this thing. */
    private static Set<String> names(Thing t) {
        Set<String> s = new LinkedHashSet<>(tokens(t.name()));
        s.addAll(tokens(t.room()));
        s.addAll(CALLED.get(t.kind()));
        if (t.kind().equals(HouseGate.MEDIA)) s.addAll(switch (t.sort()) {
            case "tv" -> Set.of("tv");
            case "speaker", "receiver" -> Set.of("speaker");
            default -> Set.<String>of();
        });
        if (!t.sort().isEmpty() && t.kind().matches("cover|opening")) s.addAll(tokens(t.sort().replace('_', ' ')));
        if (t.kind().equals(HouseGate.COVER)) s.addAll(Set.of("blind", "shade"));
        return s;
    }

    static String noun(Collection<Thing> things) {
        String kind = things.isEmpty() ? "" : things.iterator().next().kind();
        for (Thing t : things) if (!t.kind().equals(kind)) return "things";
        return switch (kind) {
            case HouseGate.LIGHT -> "lights";
            case HouseGate.FAN -> things.size() == 1 ? "fan" : "fans";
            case HouseGate.COVER -> "blinds";
            case HouseGate.CLIMATE -> things.size() == 1 ? "thermostat" : "thermostats";
            default -> things.size() == 1 ? things.iterator().next().name() : "things";
        };
    }

    /** What you asked for with the things you chose, or null when it isn't clearly one of them. */
    public static Plan plan(String heard, List<Thing> all) {
        String t = POLITE.matcher(Rules.digits(PhoneRules.bare(heard))).replaceFirst("").replaceFirst(",? (?:please|for me|now|right now)$", "").strip();
        // "is anything on" and names of your own things may hold such words, but a lock never comes by here
        if (MORE.matcher(t).find()) return null;
        Matcher m = READING.matcher(t);
        if (m.matches()) return reading(m, all);
        m = IS.matcher(t);
        if (m.matches()) {
            String what = first(m.group(1), m.group(2), m.group(3), m.group(4));
            if (what.equals("lights") || what.matches("any (?:lights|fans|windows|doors)")) what = "all " + what.replaceFirst("^any ", "");
            Plan p = aim("state", null, null, what, all, Set.of(HouseGate.LIGHT, HouseGate.SWITCH, HouseGate.FAN, HouseGate.CLIMATE, HouseGate.MEDIA, HouseGate.COVER, HouseGate.OPENING), true);
            return p == null ? null : new Plan(p.act, null, null, p.things, p.label, List.of(), t);
        }
        if (HouseGate.guarded(t)) return null;
        m = COLOR.matcher(t);
        if (m.matches()) return aim("color", null, m.group(2), m.group(1), all, Set.of(HouseGate.LIGHT), false);
        m = LEVEL.matcher(t);
        if (m.matches()) {
            double v = Double.parseDouble(m.group(2));
            String unit = m.group(3) == null ? "" : m.group(3);
            Plan p = unit.matches("%|percent") ? null : aim("degrees", v, null, m.group(1), all, Set.of(HouseGate.CLIMATE), false);
            if (p != null) return p;
            if (unit.startsWith("d") || unit.equals("°") || v > 100) return null;
            // "the TV to 30" could be a channel: only its volume
            boolean loud = t.contains("volume");
            return aim("level", v, null, m.group(1), all, loud ? Set.of(HouseGate.MEDIA) : Set.of(HouseGate.LIGHT, HouseGate.FAN, HouseGate.COVER), false);
        }
        m = ON_OFF.matcher(t);
        if (m.matches()) {
            String act = first(m.group(1), m.group(4), m.group(6));
            return aim(act, null, null, first(m.group(2), m.group(3), m.group(5)), all, Set.of(HouseGate.LIGHT, HouseGate.SWITCH, HouseGate.FAN, HouseGate.CLIMATE, HouseGate.MEDIA), false);
        }
        m = COVER.matcher(t);
        if (m.matches()) {
            Plan p = aim(m.group(1).matches("open|raise") ? "open" : "close", null, null, m.group(2), all, Set.of(HouseGate.COVER), false);
            if (p != null || m.group(1).matches("open|close|shut")) return p;
        }
        m = STEP.matcher(t);
        if (m.matches()) {
            String way = first(m.group(1), m.group(3), m.group(4), m.group(7));
            if (way == null) return null;
            double up = way.matches("up|brighten|raise|brighter|louder|warmer") ? 1 : -1;
            Set<String> to = way.matches("dim|brighten|brighter|dimmer") ? Set.of(HouseGate.LIGHT) : way.matches("louder|quieter") ? Set.of(HouseGate.MEDIA) : way.matches("warmer|cooler") ? Set.of(HouseGate.CLIMATE)
                    : Set.of(HouseGate.LIGHT, HouseGate.CLIMATE, HouseGate.MEDIA);
            return aim("step", 25 * up, null, first(m.group(2), m.group(5), m.group(6)), all, to, false);
        }
        m = MEDIA.matcher(t);
        if (m.matches()) {
            String a = m.group(1);
            return aim(a.endsWith("mute") ? "mute" : a.matches("resume|unpause") ? "play" : a, a.equals("mute") ? Double.valueOf(1) : a.equals("unmute") ? Double.valueOf(0) : null, null, m.group(2), all, Set.of(HouseGate.MEDIA), false);
        }
        return null;
    }

    private static String first(String... s) {
        for (String x : s) if (x != null) return x;
        return null;
    }

    private static Plan reading(Matcher m, List<Thing> all) {
        String t = m.group(), where = first(m.group(2), m.group(4), m.group(5), "");
        String kind = t.contains("humid") ? HouseGate.DAMP : HouseGate.WARMTH;
        boolean home = where.isEmpty() ? m.group(3) != null : where.matches("(?:inside|indoors|(?:the |my )?house|home|at home|here)");
        // "the temperature" by itself is the weather
        if (where.isEmpty() && !home) return null;
        List<Thing> hits = new ArrayList<>();
        Set<String> want = new LinkedHashSet<>(tokens(where));
        want.removeAll(STOP);
        for (Thing x : all) if ((x.kind().equals(kind) || kind.equals(HouseGate.WARMTH) && x.kind().equals(HouseGate.CLIMATE)) && (home || !want.isEmpty() && names(x).containsAll(want))) hits.add(x);
        if (hits.isEmpty()) return null;
        return new Plan(kind.equals(HouseGate.DAMP) ? "damp" : "warmth", null, null, hits, home ? "inside" : where, List.of(), t);
    }

    /** Which things you meant. `look`: for a question it is fine to have several. */
    private static Plan aim(String act, Double value, String color, String target, List<Thing> all, Set<String> kinds, boolean look) {
        List<String> said = tokens(target);
        boolean every = said.stream().anyMatch(ALL::contains), whole = said.contains("everything");
        Set<String> want = new LinkedHashSet<>(said);
        want.removeAll(STOP);
        want.removeAll(ALL);
        String label = target.replaceFirst("^(?:the |my |our )?", "").replaceFirst("^(all|every|both)(?: of)?(?: the| my)? ", "$1 the ").strip();
        label = label.startsWith("all ") || label.startsWith("both ") || label.startsWith("every") ? label.replaceFirst("^every the ", "every ") : "the " + label;
        label = proper(label);
        List<Thing> hits = new ArrayList<>();
        if (whole) {
            // everything in a room is what you see and hear there, not what else is plugged in; the whole house at once is for Hermes
            if (!act.equals("off") || want.isEmpty()) return null;
            for (Thing t : all) if (t.kind().matches("light|fan|media") && !t.room().isEmpty() && new LinkedHashSet<>(tokens(t.room())).equals(want)) hits.add(t);
            return hits.isEmpty() ? null : new Plan(act, value, color, hits, label, List.of(), null);
        }
        if (want.isEmpty() || want.equals(Set.of("volume"))) return null;               // the volume by itself is the phone's
        for (Thing t : all) if (kinds.contains(t.kind()) && names(t).containsAll(want)) hits.add(t);
        if (hits.isEmpty()) return null;
        // its whole name wins: "kitchen light" is the one called that, "kitchen lights" all of them there
        boolean many = every || target.matches("(?i).*\\b(?:lights|lamps|fans|blinds|curtains|shades|shutters|tvs|speakers|windows|doors)\\b.*");
        List<Thing> exact = new ArrayList<>();
        for (Thing t : hits) if (new LinkedHashSet<>(tokens(t.name())).equals(want)) exact.add(t);
        if (exact.size() == 1 && !many) return new Plan(act, value, color, exact, label, List.of(), null);
        // a room you named beats a thing that only has the word in its name: "bedroom lights" aren't the guest bedroom's
        Set<String> generic = new LinkedHashSet<>();
        for (Thing t : hits) generic.addAll(CALLED.get(t.kind()));
        generic.addAll(Set.of("tv", "speaker", "blind", "curtain", "shade", "shutter", "window", "door"));
        Set<String> place = new LinkedHashSet<>(want);
        place.removeAll(generic);
        List<Thing> there = new ArrayList<>();
        for (Thing t : hits) if (!t.room().isEmpty() && new LinkedHashSet<>(tokens(t.room())).equals(place)) there.add(t);
        if (!there.isEmpty()) hits = there;
        if (exact.isEmpty() && place.equals(want)) {
            // only a room, or part of a name: fine for one thing, a guess for more
            if (hits.size() > 1 || !new LinkedHashSet<>(tokens(hits.get(0).name())).containsAll(want)) return null;
        }
        // "turn on the light" with a fan by the same name: one kind at a time, unless you only ask
        Set<String> sorts = new LinkedHashSet<>();
        for (Thing t : hits) sorts.add(t.kind());
        if (sorts.size() > 1 && !look) return null;
        if (hits.size() == 1 || every || look || !there.isEmpty() && (many || hits.get(0).kind().equals(HouseGate.LIGHT))) return new Plan(act, value, color, hits, label, List.of(), null);
        Set<String> rooms = new LinkedHashSet<>();
        for (Thing t : hits) rooms.add(t.room());
        if (rooms.size() == 1 && many) return new Plan(act, value, color, hits, label, List.of(), null);
        rooms.remove("");
        // several, and you didn't say where
        return rooms.size() < 2 ? null : new Plan(act, value, color, hits, "all of them", new ArrayList<>(rooms), null);
    }

    /** One request holds one kind: "everything in the kitchen" is more than one command. */
    public static List<List<Thing>> byKind(List<Thing> things) {
        Map<String, List<Thing>> m = new java.util.LinkedHashMap<>();
        for (Thing t : things) m.computeIfAbsent(t.kind(), k -> new ArrayList<>()).add(t);
        return new ArrayList<>(m.values());
    }

    // ------------------------------------------------------------------ what she says

    private static String up(String s) {
        return s.isEmpty() ? s : s.substring(0, 1).toUpperCase(Locale.US) + s.substring(1);
    }

    public static String number(double v) {
        return v == Math.rint(v) ? String.valueOf((long) v) : String.format(Locale.US, "%.1f", v);
    }

    /** After it is done. */
    public static String done(Plan p, Double set) {
        boolean are = p.things.size() > 1 || p.label.matches(".*(?:s|them)$") && !p.label.endsWith("ss");
        String is = are ? " are " : " is ", it = up(p.label);
        return switch (p.act) {
            case "on", "off" -> it + is + p.act + ".";
            case "level" -> p.things.get(0).kind().equals(HouseGate.MEDIA) ? "Volume at " + number(p.value) + " percent." : it + is + "at " + number(p.value) + " percent.";
            case "step" -> p.things.get(0).kind().equals(HouseGate.LIGHT) ? (p.value > 0 ? "A little brighter." : "A little dimmer.") : p.value > 0 ? "A little louder." : "A little quieter.";
            case "color" -> it + is + p.color + " now.";
            case "degrees" -> it + is + "set to " + number(set == null ? p.value : set) + ".";
            case "open" -> "Opening " + p.label + ".";
            case "close" -> "Closing " + p.label + ".";
            case "play" -> "Playing.";
            case "pause" -> "Paused.";
            case "stop" -> "Stopped.";
            case "next" -> "Next one.";
            case "previous" -> "Back one.";
            case "mute" -> p.value == 1 ? "Muted." : "Sound's back on.";
            default -> "Done.";
        };
    }

    private static String list(List<String> s, int most) {
        if (s.size() > most) return String.join(", ", s.subList(0, most - 1)) + ", and " + (s.size() - most + 1) + " more";
        return s.size() < 2 ? String.join("", s) : s.size() == 2 ? s.get(0) + " and " + s.get(1) : String.join(", ", s.subList(0, s.size() - 1)) + ", and " + s.get(s.size() - 1);
    }

    /** The answer to a question about them. */
    public static String answer(Plan p, Map<String, Now> now) {
        List<Thing> there = new ArrayList<>(), on = new ArrayList<>();
        for (Thing t : p.things) if (now.get(t.id()) != null && !now.get(t.id()).gone()) there.add(t);
        if (there.isEmpty()) return p.things.size() == 1 ? up(called(p.things.get(0))) + " isn't answering." : "None of them are answering.";
        if (!p.act.equals("state")) {
            boolean damp = p.act.equals("damp");
            List<String> s = new ArrayList<>();
            // a sensor in the room knows better than a thermostat
            boolean sensor = there.stream().anyMatch(t -> !t.kind().equals(HouseGate.CLIMATE));
            for (Thing t : there) {
                Now n = now.get(t.id());
                if (n.at == null || sensor && t.kind().equals(HouseGate.CLIMATE)) continue;
                s.add(number(Math.rint(n.at)) + (damp ? " percent" : " degrees") + (there.size() == 1 ? "" : " " + (t.room().isEmpty() ? "at " + called(t) : "in the " + t.room().toLowerCase(Locale.US))));
            }
            return s.isEmpty() ? "It isn't telling me." : "It's " + list(new ArrayList<>(new LinkedHashSet<>(s)), 4) + ".";
        }
        for (Thing t : there) if (now.get(t.id()).on()) on.add(t);
        String missing = there.size() == p.things.size() ? "" : there.size() == p.things.size() - 1 ? " One isn't answering." : " " + (p.things.size() - there.size()) + " aren't answering.";
        if (p.things.size() == 1) {
            Thing t = there.get(0);
            Now n = now.get(t.id());
            String it = up(called(t));
            if (t.kind().equals(HouseGate.CLIMATE)) return n.state.equals("off") ? it + " is off." : it + " is " + (n.set == null ? "on" : "set to " + number(n.set)) + (n.at == null ? "." : ", and it's " + number(n.at) + " now.");
            if (t.kind().equals(HouseGate.OPENING) || t.kind().equals(HouseGate.COVER)) return it + " is " + (n.on() ? "open." : "closed.");
            if (t.kind().equals(HouseGate.MEDIA)) return it + " is " + (n.state.equals("playing") ? "playing." : n.state.equals("paused") ? "paused." : n.on() ? "on." : "off.");
            return it + " is " + (n.on() ? "on" + (n.at == null ? "" : ", at " + number(n.at) + " percent") + "." : "off.");
        }
        boolean open = there.stream().allMatch(t -> t.kind().matches("opening|cover"));
        String yes = open ? "open" : "on";
        if (on.isEmpty()) return (open ? "Everything's closed." : p.label.startsWith("all ") ? "No, everything's off." : up(p.label) + " are off.") + missing;
        if (on.size() == there.size() && on.size() > 3) return "All " + on.size() + " of them are " + yes + "." + missing;
        List<String> s = new ArrayList<>();
        for (Thing t : on) s.add(called(t));
        return up(list(s, 4)) + (on.size() == 1 ? " is " : " are ") + yes + "." + missing;
    }

    private static String proper(String s) {
        return s.replaceAll("\\btv\\b", "TV").replaceAll("\\bac\\b", "AC").replaceAll("\\bled\\b", "LED").replaceAll("\\bchristmas\\b", "Christmas");
    }

    /** "the kitchen island light"; its room too when the name doesn't say. */
    static String called(Thing t) {
        String n = t.name().strip(), low = n.equals(n.toUpperCase(Locale.US)) ? n : n.toLowerCase(Locale.US);
        low = proper(low);
        if (t.room().isEmpty() || new LinkedHashSet<>(tokens(n)).containsAll(tokens(t.room()))) return "the " + low.replaceFirst("^the ", "");
        return "the " + low.replaceFirst("^the ", "") + " in the " + t.room().toLowerCase(Locale.US);
    }
}
