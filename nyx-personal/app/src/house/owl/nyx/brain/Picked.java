package house.owl.nyx.brain;

import java.util.Map;

/** Turns the on-phone model's tool call into a Move, or null when it makes no sense. Plain Java. */
public final class Picked {
    private Picked() {
    }

    /** The numbers come from what was said, not from the model: it is bad at them ("nine minutes" became 9 seconds). */
    private static final java.util.regex.Pattern SOUND = java.util.regex.Pattern.compile("\\b(?:play\\w*|music|songs?|tracks?|tunes?|(?:un)?paus\\w*|resume|skip|next|previous|last one|back|stop|podcast|audio\\w*|books?|videos?|continue|again|restart|sound|spotify|youtube|radio|albums?|playlist|rewind|forward|quiet|shut up|listening|halt|one more time)\\b");

    private static final java.util.regex.Pattern LIGHT = java.util.regex.Pattern.compile("\\b(?:flash\\w*|torch|\\w*lights?|lit|dark\\w*|black|dim|lamp|beam|see|bright\\w*|illuminat\\w*|shin\\w*|(?:turn|switch) (?:it|that) o(?:n|ff))\\b");
    private static final java.util.regex.Pattern LOUD = java.util.regex.Pattern.compile("\\b(?:volume|loud\\w*|quiet\\w*|sounds?|nois\\w*|hear\\w*|ears?|mut\\w*|unmute|silen\\w*|soft\\w*|shush|crank|blast\\w*|deaf\\w*|percent|turn|up|down|lower|raise|level|max\\w*|full)\\b|%");

    public static Move move(String name, Map<String, Object> a, String heard) {
        String t = Rules.clean(heard);
        Integer secs = Rules.duration(t.replaceAll("\\b(?:a )?quarter of an hour\\b", "15 minutes"));
        if (name.equals("timer") || name.equals("alarm") && "set".equals(s(a, "action")) && Rules.clock(t) == null && secs != null) {
            if (secs != null) {
                a.put("action", "set");
                a.put("seconds", secs);
                name = "timer";
            } else {
                a.remove("seconds");
            }
        }
        // "let Emma know I'm running late" once became an alarm for 5:00
        if (name.equals("alarm") && "set".equals(s(a, "action")) && !t.matches(".*(?:\\d|\\b(?:one|two|three|four|five|six|seven|eight|nine|ten|eleven|twelve|noon|midnight)\\b).*"))
            a.remove("time");
        // "I just made myself a cup of tea" once started the music
        if (name.equals("media") && !SOUND.matcher(t).find()) return new Move("chat");
        // "mark my text messages as read" once turned on the flashlight: she acts only when your words have something to do with it
        if (name.equals("flashlight") && !LIGHT.matcher(t).find() || name.equals("volume") && !LOUD.matcher(t).find()) return new Move("chat");
        Move m = make(name, a);
        if (m != null) m.by = "model";
        return m;
    }

    private static Move make(String name, Map<String, Object> a) {
        String action = s(a, "action");
        switch (name) {
            case "timer" -> {
                if (!"set".equals(action)) return new Move("timer").arg("action", "show");
                Integer n = n(a, "seconds");
                return n == null || n < 1 ? new Move("timer").arg("action", "need_time")
                        : new Move("timer").arg("action", "set").arg("seconds", n).arg("label", s(a, "label"));
            }
            case "alarm" -> {
                if ("snooze".equals(action)) return new Move("alarm").arg("action", "snooze");
                if (!"set".equals(action)) return new Move("alarm").arg("action", "list");
                String t = s(a, "time");
                return t == null || !t.matches("(?:[01]\\d|2[0-3]):[0-5]\\d") ? new Move("alarm").arg("action", "need_time")
                        : new Move("alarm").arg("action", "set").arg("time", t);
            }
            case "time" -> {
                return new Move("time").arg("date", "date".equals(s(a, "what")));
            }
            case "battery" -> {
                return new Move("battery");
            }
            case "flashlight" -> {
                return new Move("flashlight").arg("on", !Boolean.FALSE.equals(a.get("on")));
            }
            case "volume" -> {
                Integer n = n(a, "level");
                if ("set".equals(s(a, "change")) && n != null) return new Move("volume").arg("level", Math.max(0, Math.min(100, n)));
                return new Move("volume").arg("by", "down".equals(s(a, "change")) ? -20 : 20);
            }
            case "media" -> {
                return action != null && action.matches("play|pause|next|previous") ? new Move("media").arg("action", action) : null;
            }
            case "play_music" -> {
                return with("play", "what", s(a, "what"));
            }
            case "open_app" -> {
                return with("open", "app", s(a, "app"));
            }
            case "call" -> {
                String who = s(a, "who");
                // a number must come from your own words, never from the model
                return who == null || who.matches(".*\\d{3}.*") ? null : new Move("call").arg("who", who).arg("ask", true);
            }
            case "find_place" -> {
                return with("find", "what", s(a, "what"));
            }
            case "navigate" -> {
                Move m = with("navigate", "where", s(a, "where"));
                String mode = s(a, "mode");
                return m == null || mode == null || mode.equals("driving") ? m : m.arg("mode", mode);
            }
            case "calendar" -> {
                // back through her own reading of days and times, never the model's
                String what = s(a, "what"), when = s(a, "when"), on = when == null ? "" : " " + when;
                Move m = CalWords.parse(switch (action == null ? "read" : action) {
                    case "add" -> "add " + (what == null ? "an event" : what) + " to my calendar" + on;
                    case "free" -> "am I free" + on;
                    default -> what == null ? "what's on my calendar" + on : "when is my " + what.replaceFirst("(?i)^my ", "") + " appointment" + on;
                }, PhoneRules.clock.get());
                return m != null ? m : CalWords.parse("what's on my calendar", PhoneRules.clock.get());
            }
            case "read_messages" -> {
                String who = s(a, "who");
                return who == null ? new Move("read_messages").arg("unread", true) : new Move("read_messages").arg("who", who);
            }
            case "talk" -> {
                return new Move("chat");
            }
            case "not_yet" -> {
                return new Move("not_yet").arg("what", s(a, "what"));
            }
            default -> {
                return null;
            }
        }
    }

    private static Move with(String tool, String key, String value) {
        return value == null ? null : new Move(tool).arg(key, value);
    }

    private static String s(Map<String, Object> a, String k) {
        Object o = a.get(k);
        return o == null || o.toString().isBlank() ? null : o.toString().strip();
    }

    private static Integer n(Map<String, Object> a, String k) {
        return a.get(k) instanceof Number x ? x.intValue() : null;
    }

    /** What she has a proper answer for when she can't do it; the rest was often no request at all. */
    public static boolean cant(String what) {
        return what != null && what.matches("email|mail_change|messages|home|thing|lock|weather|web|reminders|settings");
    }
}
