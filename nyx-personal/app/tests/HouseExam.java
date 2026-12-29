import house.owl.nyx.brain.*;
import house.owl.nyx.brain.HouseGate.Thing;
import java.util.*;
/** Her own connection to Home Assistant: what she may touch, and which things you meant. No house needed. */
public final class HouseExam {
    static int ok, n;
    static void is(Object got, Object want, String what) { n++; if (Objects.equals(got, want)) ok++; else System.out.println("X " + what + ": got {" + got + "} wanted {" + want + "}"); }
    static Thing t(String id, String name, String room, String kind, String sort) { return new Thing(id, name, room, kind, sort); }
    static final List<Thing> HOME = List.of(
            t("light.kitchen_ceiling", "Kitchen ceiling light", "Kitchen", "light", ""), t("light.island", "Island", "Kitchen", "light", ""), t("light.living_lamp", "Reading lamp", "Living room", "light", ""),
            t("light.living_main", "Living room light", "Living room", "light", ""), t("light.bed", "Bedroom light", "Bedroom", "light", ""), t("light.guest", "Guest bedroom light", "Guest bedroom", "light", ""), t("light.porch", "Porch light", "", "light", ""),
            t("switch.tree", "Christmas tree", "Living room", "switch", ""), t("switch.coffee", "Coffee maker", "Kitchen", "switch", "outlet"), t("fan.bed", "Bedroom fan", "Bedroom", "fan", ""),
            t("climate.main", "Thermostat", "Hallway", "climate", ""), t("media_player.tv", "Living Room TV", "Living room", "media", "tv"), t("media_player.bed", "Bedroom speaker", "Bedroom", "media", "speaker"),
            t("cover.bed", "Bedroom blinds", "Bedroom", "cover", "blind"), t("sensor.living_t", "Living room temperature", "Living room", "temperature", "temperature"), t("sensor.bath_h", "Bathroom humidity", "Bathroom", "humidity", "humidity"),
            t("binary_sensor.back", "Back door", "Kitchen", "opening", "door"), t("binary_sensor.win", "Bedroom window", "Bedroom", "opening", "window"));
    static String plan(String s) {
        HouseWords.Plan p = HouseWords.plan(s, HOME);
        if (p == null) return "-";
        StringBuilder b = new StringBuilder(p.act());
        if (p.value() != null) b.append(' ').append(p.value().intValue());
        if (p.color() != null) b.append(' ').append(p.color());
        if (!p.rooms().isEmpty()) return b.append(" which? ").append(p.rooms().size()).toString();
        TreeSet<String> ids = new TreeSet<>(); for (Thing t : p.things()) ids.add(t.id().substring(t.id().indexOf('.') + 1));
        return b.append(' ').append(String.join(",", ids)).toString();
    }
    static String kind(String id, String name, String sort) { return HouseGate.kind(id, name, sort, false, false); }
    static String send(String act, Double v, String color, Thing... things) { HouseGate.Call c = HouseGate.call(act, v, color, List.of(things)); return c == null ? null : c.path().replace("/api/services/", "") + " " + c.body(); }
    public static void main(String[] x) throws Exception {
        for (String l : java.nio.file.Files.readAllLines(java.nio.file.Path.of("tests/house-things.tsv"))) {
            if (l.isBlank() || l.startsWith("#")) continue;
            String[] w = l.split("\t"); is(plan(w[0]), w[1], w[0]);
        }
        // what she may even list
        for (String[] k : new String[][]{{"light.a", "Front door light", "", "light"}, {"light.garage", "Garage", "", "light"}, {"switch.clock", "Clock tower", "", "switch"}, {"switch.outdoor_plug", "Outdoor plug", "outlet", "switch"}, {"switch.garage_light", "Garage light", "", "switch"},
                {"cover.b", "Patio door curtain", "curtain", "cover"}, {"sensor.t", "Attic", "temperature", "temperature"}, {"binary_sensor.g", "Garage door", "garage_door", "opening"}, {"climate.g", "Garage heater", "", "climate"}}) is(kind(k[0], k[1], k[2]), k[3], k[0]);
        for (String[] k : new String[][]{{"lock.front_door", "Front door", ""}, {"alarm_control_panel.home", "Home", ""}, {"cover.garage", "Garage door", "garage"}, {"cover.g2", "Big blind", "garage"}, {"cover.gate", "Driveway", "gate"}, {"cover.x", "Something", ""}, {"cover.gg", "Garage shutter", "shutter"}, {"cover.d", "Front", "door"},
                {"switch.front_door", "Relay 4", ""}, {"switch.relay_4", "Front door", ""}, {"switch.relay_5", "Smartlock relay", ""}, {"switch.r6", "Unlock", ""}, {"switch.r7", "Door strike", ""}, {"switch.r8", "Gate", ""}, {"switch.garage_opener", "Opener", ""}, {"switch.r9", "Alarm", ""}, {"switch.r10", "Arm away", ""}, {"switch.r11", "Deadbolt", ""}, {"switch.r12", "Security system", ""},
                {"light.r13", "Door lock", ""}, {"light.front_door_lock", "Porch", ""}, {"fan.latch", "Fan", ""}, {"scene.good_night", "Good night", ""}, {"script.unlock", "Hello", ""}, {"automation.x", "X", ""}, {"button.unlock", "Unlock", ""}, {"input_boolean.away", "Away", ""}, {"group.everything", "Everything", ""}, {"valve.water", "Water", ""}, {"siren.a", "Siren", ""},
                {"person.a", "A", ""}, {"camera.a", "A", ""}, {"vacuum.a", "A", ""}, {"binary_sensor.lock", "Front door lock", "lock"}, {"binary_sensor.motion", "Motion", "motion"}, {"sensor.power", "Power", "power"}, {"light", "x", ""}, {"light.a/../../lock", "x", ""}, {"light.a\",\"lock.b", "x", ""}, {"LIGHT.a", "x", ""}, {"homeassistant.restart", "x", ""}}) is(kind(k[0], k[1], k[2]), null, k[0] + " " + k[1]);
        is(HouseGate.kind("switch.r1", "Relay 1", "", false, true), null, "a switch on a lock's own device"); is(HouseGate.kind("light.a", "A", "", true, false), null, "hidden");
        is(HouseGate.kind("cover.a", "Blind", "blind", false, true), null, "cover on a guarded device"); is(HouseGate.guards("lock.a", ""), true, "guards"); is(HouseGate.guards("cover.a", "garage"), true, "guards"); is(HouseGate.guards("cover.a", ""), true, "guards"); is(HouseGate.guards("cover.a", "blind"), false, "guards"); is(HouseGate.guards("light.a", ""), false, "guards");
        // what goes out
        Thing lamp = HOME.get(2), tree = HOME.get(7), heat = HOME.get(10), tv = HOME.get(11), blind = HOME.get(13), door = HOME.get(16);
        is(send("off", null, null, lamp, HOME.get(3)), "light/turn_off {\"entity_id\":[\"light.living_lamp\",\"light.living_main\"]}", "off"); is(send("level", 30.0, null, lamp), "light/turn_on {\"entity_id\":[\"light.living_lamp\"],\"brightness_pct\":30}", "level");
        is(send("level", 0.0, null, lamp), "light/turn_off {\"entity_id\":[\"light.living_lamp\"]}", "level 0"); is(send("color", null, "warm white", lamp), "light/turn_on {\"entity_id\":[\"light.living_lamp\"],\"color_temp_kelvin\":2700}", "warm");
        is(send("degrees", 68.0, null, heat), "climate/set_temperature {\"entity_id\":[\"climate.main\"],\"temperature\":68}", "degrees"); is(send("level", 40.0, null, tv), "media_player/volume_set {\"entity_id\":[\"media_player.tv\"],\"volume_level\":0.4}", "volume"); is(send("close", null, null, blind), "cover/close_cover {\"entity_id\":[\"cover.bed\"]}", "close");
        is(send("mute", 1.0, null, tv), "media_player/volume_mute {\"entity_id\":[\"media_player.tv\"],\"is_volume_muted\":true}", "mute");
        Thing box = HOME.get(12);
        is(send("next", null, null, box), "media_player/media_next_track {\"entity_id\":[\"media_player.bed\"]}", "next"); is(send("previous", null, null, box), "media_player/media_previous_track {\"entity_id\":[\"media_player.bed\"]}", "previous");
        is(send("next", null, null, lamp), null, "next lamp"); is(send("previous", null, null, blind), null, "previous blind"); is(send("join", null, null, box), null, "group a speaker");
        // the panel at the bedside: which speaker, which lights, how far one touch goes
        is(RoomPick.rooms(HOME), List.of("Bedroom", "Guest bedroom", "Kitchen", "Living room", ""), "rooms with lights"); is(RoomPick.bedroom(RoomPick.rooms(HOME)), "Bedroom", "the bedroom");
        is(RoomPick.bedroom(List.of("Kitchen", "Master Bedroom")), "Master Bedroom", "master"); is(RoomPick.bedroom(List.of("Bedroom", "Master Bedroom")), null, "two of them"); is(RoomPick.bedroom(List.of("Guest bedroom")), null, "the guests'"); is(RoomPick.bedroom(List.of()), null, "none");
        is(RoomPick.speaker(HOME, null, "Bedroom"), box, "its only speaker"); is(RoomPick.speaker(HOME, null, "Living room"), null, "a TV isn't picked for you"); is(RoomPick.speaker(HOME, tv.id(), "Bedroom"), tv, "but you may"); is(RoomPick.speaker(HOME, "media_player.gone", "Kitchen"), null, "gone");
        is(RoomPick.speaker(HOME, "light.bed", "Kitchen"), null, "a lamp is no speaker"); is(RoomPick.speaker(HOME, null, ""), null, "no room, no guess");
        List<Thing> two = new ArrayList<>(HOME); two.add(t("media_player.bed2", "Other", "Bedroom", "media", "speaker")); is(RoomPick.speaker(two, null, "Bedroom"), null, "two speakers"); is(RoomPick.lights(HOME, "Kitchen").size(), 2, "its lights"); is(RoomPick.lights(HOME, "").get(0).id(), "light.porch", "in no room");
        is(RoomPick.label("Bedroom Ceiling light", "Bedroom"), "Ceiling light", "label"); is(RoomPick.label("Bedroom light", "Bedroom"), "Bedroom light", "label"); is(RoomPick.label("Bedrooms", "Bedroom"), "Bedrooms", "label"); is(RoomPick.label("Porch", ""), "Porch", "label"); is(RoomPick.label("bedroom", "Bedroom"), "bedroom", "label");
        is(RoomPick.tap(30, 100), 38, "a tap at the loud end"); is(RoomPick.tap(30, 0), 22, "at the quiet end"); is(RoomPick.tap(30, 33), 33, "close by"); is(RoomPick.drag(30, 50, 200), 55, "drag"); is(RoomPick.drag(30, -900, 200), 0, "drag off the end"); is(RoomPick.drag(30, 900, 200), 100, "drag off the end"); is(RoomPick.drag(30, 1, 0), 100, "no width");
        // and what never does
        is(send("off", null, null), null, "nothing"); is(send("off", null, null, lamp, tree), null, "two kinds"); is(send("off", null, null, door), null, "only looked at"); is(send("open", null, null, door), null, "only looked at"); is(send("on", null, null, blind), null, "blind on");
        is(send("open", null, null, lamp), null, "open a lamp"); is(send("unlock", null, null, lamp), null, "unlock"); is(send("toggle", null, null, lamp), null, "toggle"); is(send("degrees", 200.0, null, heat), null, "too hot"); is(send("degrees", null, null, heat), null, "no number"); is(send("degrees", Double.NaN, null, heat), null, "nan"); is(send("level", 101.0, null, lamp), null, "101"); is(send("level", -1.0, null, lamp), null, "-1");
        is(send("color", null, "red\"}", lamp), null, "odd color"); is(send("step", 400.0, null, lamp), null, "big step");
        for (Thing bad : new Thing[]{t("lock.front", "Lamp", "Hall", "light", ""), t("lock.front", "Front", "Hall", "lock", ""), t("switch.front_door", "Lamp switch", "", "light", ""), t("switch.x", "Front door", "", "switch", ""), t("cover.g", "Blind", "", "cover", "garage"), t("cover.g", "Garage", "", "cover", "blind"), t("light.a\",\"lock.front", "Lamp", "", "light", ""), t("light.x", "Lock", "", "light", ""), t("script.x", "Lamp", "", "light", ""), t("homeassistant.x", "Lamp", "", "switch", "")})
            for (String act : new String[]{"on", "off", "open", "close", "level", "step"}) { is(send(act, 20.0, null, bad), null, "forged " + bad.id() + " " + act); is(send(act, 20.0, null, lamp, bad), null, "forged, with a lamp: " + bad.id() + " " + act); }
        // no words of yours ever make a command for one, whatever is in the list
        List<Thing> trap = new ArrayList<>(HOME); trap.add(t("lock.front_door", "Front door", "Hall", "switch", "")); trap.add(t("switch.fd", "Front door", "Hall", "switch", "")); trap.add(t("cover.garage", "Garage door", "Garage", "cover", "garage"));
        for (String s : new String[]{"unlock the front door", "turn on the front door", "turn off the front door", "open the front door", "open the garage door", "open the garage", "close the garage door", "switch the front door on", "turn on everything", "turn on the hall", "turn off everything in the hall", "open everything", "open the front", "turn on front", "disarm the alarm", "turn off the alarm"}) {
            HouseWords.Plan p = HouseWords.plan(s, trap); String out = null;
            if (p != null && !p.looks()) for (List<Thing> k : HouseWords.byKind(p.things())) if (HouseGate.call(p.act(), p.value(), p.color(), k) != null) out = p.toString();
            is(out, null, s);
        }
        // what she says
        Map<String, HouseWords.Now> now = new HashMap<>(); for (Thing t : HOME) now.put(t.id(), new HouseWords.Now("off", null, null, null));
        now.put("light.living_lamp", new HouseWords.Now("on", 40.0, null, null)); now.put("climate.main", new HouseWords.Now("heat", 66.5, 68.0, null)); now.put("sensor.living_t", new HouseWords.Now("67.4", 67.4, null, null)); now.put("binary_sensor.back", new HouseWords.Now("on", null, null, null)); now.put("light.porch", new HouseWords.Now("unavailable", null, null, null));
        String[][] says = {{"are any lights on", "The reading lamp in the living room is on. One isn't answering."}, {"is the reading lamp on", "The reading lamp in the living room is on, at 40 percent."}, {"are the kitchen lights on", "The kitchen lights are off."}, {"what's the thermostat set to", "The thermostat in the hallway is set to 68, and it's 66.5 now."},
                {"what's the temperature in the living room", "It's 67 degrees."}, {"is the back door open", "The back door in the kitchen is open."}, {"is the bedroom window open", "The bedroom window is closed."}, {"is the porch light on", "The porch light isn't answering."}, {"is the living room TV on", "The living room TV is off."}};
        for (String[] s : says) { HouseWords.Plan p = HouseWords.plan(s[0], HOME); is(p == null ? null : HouseWords.answer(p, now), s[1], s[0]); }
        String[][] did = {{"turn off the kitchen lights", "The kitchen lights are off."}, {"turn on the Christmas tree", "The Christmas tree is on."}, {"set the thermostat to 68", "The thermostat is set to 68."}, {"dim the reading lamp to 30%", "The reading lamp is at 30 percent."}, {"turn off all the lights", "All the lights are off."}, {"make the island red", "The island is red now."}, {"close the bedroom blinds", "Closing the bedroom blinds."}};
        for (String[] s : did) { HouseWords.Plan p = HouseWords.plan(s[0], HOME); is(p == null ? null : HouseWords.done(p, null), s[1], s[0]); }
        is(HouseWords.done(HouseWords.plan("turn off the lights", HOME).in("Living room"), null), "The living room lights are off.", "picked a room"); is(HouseWords.plan("turn off the lights", HOME).in("Living room").things().size(), 2, "picked a room");
        System.out.println(ok + " of " + n);
    }
}
