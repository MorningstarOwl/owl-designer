package house.owl.nyx.brain;

import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.regex.Pattern;

/**
 * What she may touch in the house over her own connection to Home Assistant, and the only place where a command for it is made.
 * Her sign-in can reach whatever its user can, the front door too, so the app itself has to refuse: a short list of kinds and of
 * commands, everything else is no. Locks, alarms, garage doors and gates never. Plain Java: tests/HouseExam.java.
 */
public final class HouseGate {
    public static final String LIGHT = "light", SWITCH = "switch", FAN = "fan", CLIMATE = "climate", MEDIA = "media", COVER = "cover",
            WARMTH = "temperature", DAMP = "humidity", OPENING = "opening";
    /** Things she may change; the others she may only look at. */
    private static final Set<String> CHANGES = Set.of(LIGHT, SWITCH, FAN, CLIMATE, MEDIA, COVER);
    private static final int MOST = 60;

    /** One thing in the house. `sort`: Home Assistant's device class ("tv", "blind"), or "". `room` may be "". */
    public record Thing(String id, String name, String room, String kind, String sort) {
    }

    /** What to send: where, and the body. Only `call` makes one that does anything. */
    public record Call(String path, String body) {
    }

    private HouseGate() {
    }

    private static final Pattern ID = Pattern.compile("[a-z0-9_]{1,40}\\.[a-z0-9_]{1,200}");
    /** In the name of anything at all: she leaves it alone. Rather one lamp too many than one lock ("clock" and "block" are fine). */
    private static final Pattern NEVER = Pattern.compile("(?<![cbf])lock|latch|(?<![a-z])(?:dead)?bolts?(?![a-z])|deadbolt|(?<![a-z])strike|opener|alarm|siren|disarm|(?<![a-z])arm(?:ed)?(?![a-z])|securit|keypad|intercom|buzzer|panic");
    private static final Pattern DOOR = Pattern.compile("(?<!in)(?<!out)door|(?<![a-z])gates?(?![a-z])|garage|entrance|(?<![a-z])entry(?![a-z])");
    private static final Pattern LAMP = Pattern.compile("light|lamp|chandelier|lantern"), SHADE = Pattern.compile("blind|curtain|shade|shutter|drape"), GARAGE = Pattern.compile("garage|(?<![a-z])gates?(?![a-z])|opener");
    private static final Set<String> SHADES = Set.of("blind", "curtain", "shade", "shutter", "awning"), OPENINGS = Set.of("door", "window", "opening", "garage_door");
    /** A switch on a device that also has one of these may well work it. */
    private static final Set<String> GUARDS = Set.of("lock", "alarm_control_panel", "siren");

    /** Does this make the device it is on one whose switches she leaves alone? */
    public static boolean guards(String id, String sort) {
        return GUARDS.contains(domain(id)) || domain(id).equals("cover") && !SHADES.contains(sort);
    }

    public static String domain(String id) {
        return id.contains(".") ? id.substring(0, id.indexOf('.')) : "";
    }

    /**
     * What kind of thing this is to her, or null for one she may not even list. `sort`: its device class. `aside`: hidden in Home
     * Assistant, or one of a device's own settings. `guarded`: on a device with a lock or an alarm.
     */
    public static String kind(String id, String name, String sort, boolean aside, boolean guarded) {
        if (id == null || !ID.matcher(id).matches() || aside) return null;
        String words = words(id, name), d = domain(id), s = sort == null ? "" : sort;
        // only looked at, never changed
        if (d.equals("sensor")) return s.equals(WARMTH) || s.equals(DAMP) ? s : null;
        if (d.equals("binary_sensor")) return OPENINGS.contains(s) ? OPENING : null;
        if (NEVER.matcher(words).find()) return null;
        return switch (d) {
            case "light" -> LIGHT;
            case "fan" -> guarded ? null : FAN;
            case "climate" -> CLIMATE;
            case "media_player" -> MEDIA;
            case "switch" -> guarded || DOOR.matcher(words).find() && !LAMP.matcher(words).find() ? null : SWITCH;
            case "cover" -> !SHADES.contains(s) || guarded || GARAGE.matcher(words).find() || DOOR.matcher(words).find() && !SHADE.matcher(words).find() ? null : COVER;
            default -> null;
        };
    }

    private static String words(String id, String name) {
        return (id.substring(id.indexOf('.') + 1).replace('_', ' ') + " " + (name == null ? "" : name)).toLowerCase(Locale.US);
    }

    /** Did you ask for a lock, a door, a gate or an alarm? Not when it is the light there. */
    public static boolean guarded(String heard) {
        String s = heard.toLowerCase(Locale.US);
        return NEVER.matcher(s).find() || DOOR.matcher(s).find() && !LAMP.matcher(s).find() && !SHADE.matcher(s).find();
    }

    static final Set<String> COLORS = Set.of("red", "orange", "yellow", "green", "blue", "purple", "pink", "white", "cyan", "magenta", "turquoise", "lavender", "gold");

    /**
     * The command, for things of one kind; null when it isn't one she may give. `value`: percent, degrees, or 1 and 0 for yes and no.
     * Every thing is looked at again here, by what it is called now, whatever was chosen or stored before.
     */
    public static Call call(String act, Double value, String color, List<Thing> things) {
        if (things.isEmpty() || things.size() > MOST) return null;
        String kind = things.get(0).kind();
        StringBuilder ids = new StringBuilder();
        for (Thing t : things) {
            if (!CHANGES.contains(t.kind()) || !kind.equals(t.kind()) || !kind.equals(kind(t.id(), t.name(), t.sort(), false, false))) return null;
            ids.append(ids.length() == 0 ? "" : ",").append('"').append(t.id()).append('"');
        }
        double v = value == null ? Double.NaN : value;
        String service = null, more = null;
        switch (act) {
            case "on" -> service = "turn_on";
            case "off" -> service = "turn_off";
            case "level" -> {
                if (!(v >= 0 && v <= 100)) return null;
                int n = (int) Math.round(v);
                switch (kind) {
                    case LIGHT -> {
                        service = n == 0 ? "turn_off" : "turn_on";
                        more = n == 0 ? null : "\"brightness_pct\":" + n;
                    }
                    case FAN -> {
                        service = "set_percentage";
                        more = "\"percentage\":" + n;
                    }
                    case COVER -> {
                        service = "set_cover_position";
                        more = "\"position\":" + n;
                    }
                    case MEDIA -> {
                        service = "volume_set";
                        more = "\"volume_level\":" + n / 100.0;
                    }
                    default -> {
                    }
                }
            }
            case "step" -> {
                if (!(Math.abs(v) >= 1 && Math.abs(v) <= 50)) return null;
                if (kind.equals(LIGHT)) {
                    service = "turn_on";
                    more = "\"brightness_step_pct\":" + (int) Math.round(v);
                } else if (kind.equals(MEDIA)) service = v > 0 ? "volume_up" : "volume_down";
            }
            case "color" -> {
                if (!kind.equals(LIGHT) || color == null) return null;
                service = "turn_on";
                if (color.equals("warm white")) more = "\"color_temp_kelvin\":2700";
                else if (color.equals("cool white")) more = "\"color_temp_kelvin\":5000";
                else if (COLORS.contains(color)) more = "\"color_name\":\"" + color + "\"";
                else return null;
            }
            case "degrees" -> {
                if (!kind.equals(CLIMATE) || !(v >= 5 && v <= 95)) return null;
                service = "set_temperature";
                more = "\"temperature\":" + (v == Math.rint(v) ? String.valueOf((long) v) : String.valueOf(v));
            }
            case "open", "close" -> service = kind.equals(COVER) ? act + "_cover" : null;
            case "play", "pause", "stop" -> service = kind.equals(MEDIA) ? "media_" + act : kind.equals(COVER) && act.equals("stop") ? "stop_cover" : null;
            case "next", "previous" -> service = kind.equals(MEDIA) ? "media_" + act + "_track" : null;
            case "mute" -> {
                if (!kind.equals(MEDIA)) return null;
                service = "volume_mute";
                more = "\"is_volume_muted\":" + (v == 1);
            }
            default -> {
            }
        }
        if (service == null || kind.equals(COVER) && service.startsWith("turn_")) return null;
        return new Call("/api/services/" + domain(things.get(0).id()) + "/" + service, "{\"entity_id\":[" + ids + "]" + (more == null ? "" : "," + more) + "}");
    }
}
