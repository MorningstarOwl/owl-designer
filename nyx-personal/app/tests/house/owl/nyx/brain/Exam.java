package house.owl.nyx.brain;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

/** Scores PhoneRules on an exam file: phrase, tab, what should happen. */
public final class Exam {
    static String shown(Move m) {
        StringBuilder b = new StringBuilder(switch (m.tool) {
            case "timer" -> "timer " + (m.str("action").equals("set") ? "set " + m.str("seconds") : m.str("action"));
            case "alarm" -> "alarm " + m.str("action") + (m.str("time") != null ? " " + m.str("time") : m.str("seconds") != null ? " +" + m.str("seconds") : "")
                    + (m.str("days") != null ? " days=" + m.str("days") : "");
            case "volume" -> "volume " + (m.str("level") != null ? m.str("level") : m.str("by").startsWith("-") ? "down" : "up");
            case "flashlight" -> "flashlight " + (m.str("on").equals("true") ? "on" : "off");
            case "media" -> "media " + m.str("action");
            case "play" -> "play " + m.str("what") + (m.str("app") != null ? " @" + m.str("app") : "");
            case "open" -> "open " + m.str("app");
            case "call" -> "call " + (m.str("number") != null ? m.str("number") : m.str("who")) + (m.str("type") != null ? " " + m.str("type") : "")
                    + (m.str("speaker") != null ? " speaker" : "");
            case "find" -> (m.str("hours") != null ? "hours " : "find ") + m.str("what") + (m.str("day") != null ? " " + m.str("day") : "");
            case "place" -> "place " + m.str("action") + (m.str("which") != null ? " " + m.str("which") : "") + (m.str("who") != null ? " " + m.str("who") : "") + (m.str("mode") != null ? " " + m.str("mode") : "") + (m.str("day") != null ? " " + m.str("day") : "");
            case "navigate" -> "navigate " + m.str("where") + (m.str("mode") != null ? " " + m.str("mode") : "");
            case "calendar" -> calendar(m);
            case "text" -> "text " + m.str("who") + ": " + m.str("body");
            case "reply" -> "reply" + (m.str("who") == null ? "" : " " + m.str("who")) + ": " + m.str("body");
            case "read_messages" -> "messages" + on(" ", m.str("action")) + (m.str("sent") != null ? " to" : "") + (m.str("who") != null ? " " + m.str("who") : m.str("unread") != null ? " unread" : "")
                    + (m.str("count") != null ? " x" + m.str("count") : "");
            case "contact" -> "contact " + m.str("who") + " " + m.str("what");
            case "learn" -> "learn " + m.str("relation") + " = " + m.str("who");
            case "not_yet" -> "not_yet";
            case "mail" -> "mail " + m.str("action") + on(" ", m.str("who")) + on(" about ", m.str("about")) + on(" ", m.str("what")) + on(": ", m.str("body"));
            case "settings" -> "settings" + on(" ", m.str("page"));
            case "style" -> "style" + on(" ", m.str("set")) + (m.str("always") != null ? " always" : "") + (m.str("back") != null ? " back" : "");
            case "callme" -> "callme" + on(" ", m.str("name")) + on(" -", m.str("drop"));
            case "voice" -> "voice" + on(" ", m.str("set"));
            case "look" -> "look" + on(" ", m.str("which"));
            case "wake" -> "wake" + on(" ", m.str("mode"));
            case "kiosk" -> "kiosk " + (m.str("on").equals("true") ? "on" : "off");
            case "rundown" -> "rundown " + m.str("action") + on(" ", m.str("time"));
            default -> m.tool;
        });
        return b.toString();
    }

    private static String on(String before, String v) {
        return v == null ? "" : before + v;
    }

    private static String calendar(Move m) {
        String days = on(" ", m.str("from")) + (m.str("to") == null || m.str("to").equals(m.str("from")) ? "" : ".." + m.str("to")) + on(" ", m.str("part"));
        return "cal " + m.str("action") + switch (m.str("action")) {
            case "add" -> " " + m.str("title") + " |" + on(" ", m.str("from")) + on(" ", m.str("time")) + on(" +", m.str("minutes")) + (m.str("all_day") != null ? " all day" : "");
            case "when" -> " " + m.str("what") + " |" + days;
            case "remove", "move" -> " " + m.str("what") + " |" + on(" ", m.str("on")) + on(" ", m.str("at")) + (m.str("action").equals("remove") ? "" : " >" + on(" ", m.str("to_day")) + on(" ", m.str("to_time")) + on(" ", m.str("by")));
            default -> days + on(" ", m.str("time"));
        };
    }

    private static String bare(String s) {
        return s.replaceAll(" (?:the|a|an|some)(?= )", "");
    }

    /** Three made-up places, for the follow-ups: "asked", "later" or "chosen" (the second, later), then the words. */
    static final List<PlaceWords.Place> SOME = List.of(place("Tacos Chiwas", 4.6, 1204), place("The Rusty Taco", 4.8, 310), place("Joe's Taco Shop", 5.0, 3));

    private static PlaceWords.Place place(String name, double rating, int count) {
        return new PlaceWords.Place("x", name, "1 Main St", 33.4, -111.8, rating, count, true, null, null, "555", "u", List.of());
    }

    private static Move move(String heard) {
        String[] w = heard.split(": ", 2);
        if (w.length < 2 || !w[0].matches("asked|later|chosen|picked")) return PhoneRules.parse(heard);
        Move m = PlaceWords.follow(w[1], SOME, w[0].matches("chosen|picked") ? 1 : -1, w[0].matches("asked|picked"));
        return m != null ? m : PhoneRules.parse(w[1]);
    }

    public static void main(String[] a) throws Exception {
        // Phase 2's exams are written for one day, a Thursday
        if (a[0].contains("phase2") || a[0].contains("places")) PhoneRules.clock = () -> java.time.LocalDateTime.of(2026, 12, 24, 9, 30);
        int ok = 0, all = 0;
        for (String line : Files.readAllLines(Path.of(a[0]))) {
            if (line.isBlank() || line.startsWith("#")) continue;
            String[] p = line.split("\t");
            all++;
            Move m = move(p[0]);
            String got = shown(m);
            // "play some jazz" and "play jazz" are the same request
            boolean one = false;
            for (String w : p[1].split("(?<! )\\|")) one |= bare(got).equals(bare(w));
            if (one || !p[1].contains(" ") && got.startsWith(p[1].equals("read_messages") ? "messages" : p[1])) ok++;
            else System.out.println("  " + p[0] + "\n      wanted " + p[1] + ", got " + got + "   " + m.args);
        }
        System.out.println(ok + " of " + all);
        System.exit(a.length > 1 && ok < Integer.parseInt(a[1]) ? 1 : 0);
    }
}
