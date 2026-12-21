"""The room rules, tested against the house's real devices.

Run: `python3 -m unittest discover -s nyx/tests -v` from the repository root.

The cases marked "phone" are behaviours the S23+ has had since 2026-12-11 (brain/House.java); they must not regress
when the same rules run in the house.
"""
import sys
import unittest
from pathlib import Path

sys.path.insert(0, str(Path(__file__).resolve().parents[2]))

from nyx.room import Device, Room, areas_in, context, local_name, normalize, resolve  # noqa: E402

AREAS = ["Living Room", "Kitchen", "Utility Room", "Terrarium", "Master Bedroom", "Laundry Room",
         "Bathroom", "Jamie's Room", "Raven's Room", "Front Yard", "Back Yard", "Front Foyer"]

DEVICES = {
    "Master Bedroom": [
        Device("light.master_bedroom_main_lights", "Master Bedroom Main Lights"),
        Device("light.graces_lamp", "Grace's Lamp"),
        Device("light.kats_lamp", "Kat's Lamp"),
        Device("light.bedroom_lamps_group", "Bedroom Lamps Group"),
        Device("light.bedroom_voice_led_ring", "Home Assistant Voice 0994d0 LED Ring"),
        Device("light.master_bedroom_home_assistant_connect_aux_2_176128_status_light",
               "Home Assistant Connect AUX-2 176128 Status Light"),
        Device("fan.master_bedroom_fan", "Master Bedroom Fan"),
        Device("switch.bedroom_heater", "Bedroom Heater"),
    ],
    "Kitchen": [
        Device("light.kitchen_main_lights", "Kitchen Main Lights"),
        Device("light.kitchen_cabinet_lights", "Kitchen Cabinet Lights"),
        # two devices with the same room-local name, which is the live house's case ("Kitchen Cabinet Light" +
        # "Kitchen Cabinet Light 2" + "Cabinet Lights"): the cross-room guard must still see the name
        Device("light.cabinet_lights", "Cabinet Lights"),
    ],
    "Living Room": [
        Device("light.living_room_lamp", "Living Room Lamp"),
        Device("light.living_room_ceiling", "Living Room Ceiling Lights"),
        # configuration that lives in the room but is not a room device
        Device("fan.thermostat_fan", "Thermostat Fan"),
        Device("switch.living_room_speaker_crossfade", "Living Room Speaker Crossfade"),
        Device("switch.christmas_tree", "Christmas Tree"),
    ],
}

BEDROOM = Room("Master Bedroom", ("bedroom", "my room"))
LIVING = Room("Living Room")


def ids(match):
    return sorted(d.entity_id for d in match.devices)


class Helpers(unittest.TestCase):
    def test_normalize(self):
        self.assertEqual(normalize("Turn off the lights!"), "turn off the lights")
        self.assertEqual(normalize("Grace's Lamp"), "graces lamp")

    def test_local_name_takes_the_room_off(self):
        self.assertEqual(local_name("Master Bedroom Main Lights", "Master Bedroom"), "main light")
        self.assertEqual(local_name("Grace's Lamp", "Master Bedroom"), "grace lamp")

    def test_areas_longest_first(self):
        self.assertEqual(areas_in("turn off the master bedroom lights", AREAS), ["Master Bedroom"])
        self.assertEqual(areas_in("the kitchen and the front foyer", AREAS), ["Front Foyer", "Kitchen"])
        # an area whose spoken name differs from its HA name needs an alias (HA's area aliases supply these)
        self.assertEqual(areas_in("the foyer lights", AREAS, {"foyer": "Front Foyer"}), ["Front Foyer"])


class Bedroom(unittest.TestCase):
    def test_the_lights_means_this_room(self):  # phone
        m = resolve("turn off the lights", BEDROOM, AREAS, DEVICES)
        self.assertTrue(m.ok, m)
        self.assertEqual(m.area, "Master Bedroom")
        self.assertEqual(ids(m), [
            "light.bedroom_lamps_group", "light.graces_lamp", "light.kats_lamp", "light.master_bedroom_main_lights",
        ])
        self.assertNotIn("light.bedroom_voice_led_ring", ids(m))

    def test_another_room_by_name(self):
        m = resolve("turn on the kitchen lights", BEDROOM, AREAS, DEVICES)
        self.assertEqual(ids(m), ["light.cabinet_lights", "light.kitchen_cabinet_lights", "light.kitchen_main_lights"])

    def test_a_device_named_as_you_say_it_here(self):  # phone: "main lights" is the bedroom's, not the kitchen's
        m = resolve("turn off the main lights", BEDROOM, AREAS, DEVICES)
        self.assertEqual(ids(m), ["light.master_bedroom_main_lights"])

    def test_a_possessive_lamp(self):  # phone
        m = resolve("turn on grace's lamp", BEDROOM, AREAS, DEVICES)
        self.assertEqual(ids(m), ["light.graces_lamp"])

    def test_a_device_in_another_room_is_not_acted_on(self):
        m = resolve("turn off the cabinet lights", BEDROOM, AREAS, DEVICES)
        self.assertEqual(m.kind, "area", m)
        self.assertIn("Kitchen", m.why)

    def test_an_unknown_noun_does_not_fall_back_to_every_light(self):
        # "fairy" is not a device anywhere: never turn off the whole room on the strength of one unknown word
        m = resolve("turn on the fairy lights", BEDROOM, AREAS, DEVICES)
        self.assertEqual(m.kind, "area", m)
        self.assertIn("fairy", m.why)

    def test_two_kinds_of_device_is_not_guessed(self):
        m = resolve("turn off the lights and the fan", BEDROOM, AREAS, DEVICES)
        self.assertEqual(m.kind, "area", m)

    def test_a_singular_noun_with_several_candidates_asks(self):
        m = resolve("turn off the lamp", BEDROOM, AREAS, DEVICES)
        self.assertEqual(m.kind, "area", m)

    def test_a_singular_noun_with_one_candidate_acts(self):
        m = resolve("turn on the fan", BEDROOM, AREAS, DEVICES)
        self.assertEqual(ids(m), ["fan.master_bedroom_fan"])

    def test_brightness_goes_to_the_rooms_lights(self):  # phone
        m = resolve("set the lights to 40 percent", BEDROOM, AREAS, DEVICES)
        self.assertEqual(m.pct, 40)
        self.assertEqual(len(m.devices), 4)

    def test_brightness_without_a_number_defers(self):
        m = resolve("dim the lights", BEDROOM, AREAS, DEVICES)
        self.assertIsNone(m.pct)
        self.assertTrue(m.ok)                     # the router decides: no pct, no action

    def test_a_status_light_is_not_a_room_command(self):
        m = resolve("turn off the led ring", BEDROOM, AREAS, DEVICES)
        self.assertEqual(m.kind, "area", m)

    def test_whole_house_is_refused_by_default(self):
        m = resolve("turn off all the lights", BEDROOM, AREAS, DEVICES)
        self.assertEqual(m.kind, "denied", m)

    def test_whole_house_when_the_room_may(self):
        room = Room("Master Bedroom", whole_house=True)
        m = resolve("turn off all the lights", room, AREAS, DEVICES)
        self.assertEqual(m.kind, "house", m)

    def test_all_the_lights_in_the_kitchen_is_just_the_kitchen(self):
        m = resolve("turn off all the lights in the kitchen", BEDROOM, AREAS, DEVICES)
        self.assertEqual(ids(m), ["light.cabinet_lights", "light.kitchen_cabinet_lights", "light.kitchen_main_lights"])

    def test_two_rooms_named_is_ambiguous(self):
        m = resolve("turn off the lights in the kitchen and the bedroom", BEDROOM, AREAS, DEVICES)
        self.assertEqual(m.kind, "none", m)

    def test_alias(self):
        m = resolve("turn off the bedroom lights", BEDROOM, AREAS, DEVICES, aliases={"bedroom": "Master Bedroom"})
        self.assertEqual(m.area, "Master Bedroom")
        self.assertTrue(m.ok)

    # the design's rooms (GET /api/dsp/rooms, or the retained MQTT topic): what context() makes of them
    def test_context_takes_the_designs_aliases(self):
        rooms = {"Master Bedroom": {"aliases": ["bedroom", "our room"], "scope": "room"}}
        whole, aliases = context("Master Bedroom", rooms)
        self.assertFalse(whole)
        self.assertEqual(aliases, {"bedroom": "Master Bedroom", "our room": "Master Bedroom"})
        m = resolve("turn off the bedroom lights", BEDROOM, AREAS, DEVICES, aliases=aliases)
        self.assertEqual(ids(m), ["light.bedroom_lamps_group", "light.graces_lamp", "light.kats_lamp",
                                  "light.master_bedroom_main_lights"])

    def test_context_reach_follows_the_room_not_the_house(self):
        rooms = {"Master Bedroom": {"aliases": [], "scope": "house"},
                 "Living Room": {"aliases": [], "scope": "room"}}
        here, _ = context("Master Bedroom", rooms)
        there, _ = context("Living Room", rooms)
        self.assertTrue(here)                       # she may reach the house from the bedroom
        self.assertFalse(there)                     # and not from the living room
        m = resolve("turn off all the lights", Room("Master Bedroom", whole_house=here), AREAS, DEVICES)
        self.assertEqual(m.kind, "house", m)

    def test_configured_aliases_survive_and_the_design_adds_to_them(self):
        whole, aliases = context("Kitchen", {"Master Bedroom": {"aliases": ["bedroom"], "scope": "room"}},
                                 whole_house=["Kitchen"], extra_aliases={"the den": "Office"})
        self.assertTrue(whole)                      # the hand-written whole-house list still counts
        self.assertEqual(aliases, {"the den": "Office", "bedroom": "Master Bedroom"})

    def test_context_with_no_rooms_is_just_the_configuration(self):
        self.assertEqual(context("Kitchen", None), (False, {}))
        self.assertEqual(context("Kitchen", {}, whole_house=["Kitchen"]), (True, {}))

    def test_an_alias_is_the_room_said_another_way_not_a_device_name(self):
        """The bug the live house found: the alias resolved the room, then the leftover check refused the word."""
        m = resolve("turn off the lounge lights", Room("Living Room"), AREAS, DEVICES,
                    aliases={"lounge": "Living Room"})
        self.assertEqual((m.kind, m.area), ("devices", "Living Room"), m)
        self.assertTrue(m.devices)

    def test_an_alias_of_another_room_is_still_that_room(self):
        m = resolve("turn off the bedroom lights", Room("Living Room"), AREAS, DEVICES,
                    aliases={"bedroom": "Master Bedroom"})
        self.assertEqual(m.area, "Master Bedroom", m)          # not "here": she named the other room out loud

    def test_here_is_this_room(self):
        m = resolve("what's the temperature in here?", BEDROOM, AREAS, DEVICES)
        self.assertEqual(m.kind, "area", m)
        self.assertEqual(m.area, "Master Bedroom")

    def test_punctuation_and_case(self):
        m = resolve("Turn Off The Lights.", BEDROOM, AREAS, DEVICES)
        self.assertTrue(m.ok, m)


class LivingRoom(unittest.TestCase):
    def test_the_lights_means_the_living_room(self):
        m = resolve("turn off the lights", LIVING, AREAS, DEVICES)
        self.assertEqual(m.area, "Living Room")
        self.assertEqual(ids(m), ["light.living_room_ceiling", "light.living_room_lamp"])

    def test_the_lamp_here_is_unambiguous(self):
        m = resolve("turn off the lamp", LIVING, AREAS, DEVICES)
        self.assertEqual(ids(m), ["light.living_room_lamp"])


if __name__ == "__main__":
    unittest.main()
