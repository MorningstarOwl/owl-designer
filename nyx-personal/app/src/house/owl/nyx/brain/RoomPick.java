package house.owl.nyx.brain;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.TreeSet;

import house.owl.nyx.brain.HouseGate.Thing;

/** What the bedside panel is for: which speaker, which room's lights, and how far one touch goes. Plain Java: tests/HouseExam.java. */
public final class RoomPick {
    /** The most a tap on a slider changes, in percent. A finger that lands wrong at night must not make it loud. */
    public static final int TAP = 8;

    private RoomPick() {
    }

    /** The rooms that have a light she may use; "" is for lights in no room, last. */
    public static List<String> rooms(List<Thing> all) {
        TreeSet<String> s = new TreeSet<>(Comparator.comparing((String r) -> r.isEmpty()).thenComparing(r -> r.toLowerCase(Locale.US)).thenComparing(r -> r));
        for (Thing t : all) if (t.kind().equals(HouseGate.LIGHT)) s.add(t.room());
        return new ArrayList<>(s);
    }

    /** The bedroom, when there is only one it can be; else null: you say it. */
    public static String bedroom(List<String> rooms) {
        String own = null;
        for (String r : rooms) if (r.toLowerCase(Locale.US).matches("(?:my |our |the |main |master |primary )?bedroom")) {
            if (own != null) return null;
            own = r;
        }
        return own;
    }

    public static List<Thing> speakers(List<Thing> all) {
        List<Thing> out = new ArrayList<>();
        for (Thing t : all) if (t.kind().equals(HouseGate.MEDIA)) out.add(t);
        out.sort(Comparator.comparing((Thing t) -> t.room().isEmpty()).thenComparing(t -> t.room().toLowerCase(Locale.US)).thenComparing(t -> t.name().toLowerCase(Locale.US)));
        return out;
    }

    /** The one you picked; before that the only one in the room that isn't a TV. Null: you say it. */
    public static Thing speaker(List<Thing> all, String picked, String room) {
        Thing only = null;
        int n = 0;
        for (Thing t : speakers(all)) {
            if (t.id().equals(picked)) return t;
            if (t.room().equals(room) && !t.sort().equals("tv")) {
                only = t;
                n++;
            }
        }
        return n == 1 && !room.isEmpty() ? only : null;
    }

    public static List<Thing> lights(List<Thing> all, String room) {
        List<Thing> out = new ArrayList<>();
        for (Thing t : all) if (t.kind().equals(HouseGate.LIGHT) && t.room().equals(room)) out.add(t);
        out.sort(Comparator.comparing(t -> t.name().toLowerCase(Locale.US)));
        return out;
    }

    /** "Bedroom Ceiling light" is "Ceiling light" when it stands under Bedroom. */
    public static String label(String name, String room) {
        if (room.isEmpty() || name.length() <= room.length() + 1 || !name.toLowerCase(Locale.US).startsWith(room.toLowerCase(Locale.US) + " ")) return name;
        String s = name.substring(room.length() + 1).strip();
        return s.isEmpty() || s.equalsIgnoreCase("light") || s.equalsIgnoreCase("lights") ? name : s.substring(0, 1).toUpperCase(Locale.US) + s.substring(1);
    }

    /** A tap goes toward where you tapped, a small step at most. Dragging goes by how far you drag, from where it stands. */
    public static int tap(int now, int at) {
        return Math.max(now - TAP, Math.min(now + TAP, at));
    }

    public static int drag(int from, float way, float width) {
        return Math.max(0, Math.min(100, Math.round(from + 100 * way / Math.max(1, width))));
    }
}
