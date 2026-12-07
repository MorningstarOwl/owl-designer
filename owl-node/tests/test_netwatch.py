"""host/owl-node-netwatch.py: a node that comes up without its network gets it back (reconnect, restart the network
service, reboot at most twice in a row), and leaves the network alone when only the hub is down."""
import importlib.util, os, unittest
from types import SimpleNamespace

HERE = os.path.dirname(__file__)
spec = importlib.util.spec_from_file_location("netwatch", os.path.join(HERE, "..", "host", "owl-node-netwatch.py"))
NW = importlib.util.module_from_spec(spec)
spec.loader.exec_module(NW)

ARGS = SimpleNamespace(reconnect_s=120, restart_s=300, reboot_s=900, max_reboots=2)
DOWN = {"hub": False, "gateway": None, "gateway_ok": False}
HUB_DOWN = {"hub": False, "gateway": "192.0.2.1", "gateway_ok": True}
UP = {"hub": True, "gateway": "192.0.2.1", "gateway_ok": False}


def actions(state, seen, times, args=ARGS):
    return [(t, a) for t in times for a in [NW.decide(state, t, seen, args)] if a]


class Decide(unittest.TestCase):
    def test_escalates_once_per_step(self):
        st = {}
        got = actions(st, DOWN, range(0, 1000, 15))
        self.assertEqual([a for _, a in got], ["reconnect", "restart", "reboot"])
        self.assertEqual([t for t, _ in got], [120, 300, 900])
        self.assertEqual(st["reboots"], 1)

    def test_only_the_hub_down_is_not_this_nodes_problem(self):
        st = {}
        self.assertEqual(actions(st, HUB_DOWN, range(0, 3600, 15)), [])
        self.assertIsNone(st["offline_since"])

    def test_back_online_resets(self):
        st = {}
        actions(st, DOWN, range(0, 400, 15))                    # reconnected, restarted
        self.assertIsNone(NW.decide(st, 400, UP, ARGS))
        self.assertEqual((st["offline_since"], st["step"], st["reboots"]), (None, 0, 0))
        got = actions(st, DOWN, range(500, 700, 15))
        self.assertEqual(got[0], (620, "reconnect"))            # the clock starts again

    def test_no_reboot_loop(self):
        st = {"reboots": 2}                                     # rebooted twice already, never online in between
        got = actions(st, DOWN, range(0, 2000, 15))
        self.assertNotIn("reboot", [a for _, a in got])
        self.assertEqual(got, [(120, "reconnect"), (300, "restart"), (1020, "reconnect"), (1200, "restart"), (1920, "reconnect")])

    def test_reboot_can_be_off(self):
        got = actions({}, DOWN, range(0, 5000, 15), SimpleNamespace(**dict(vars(ARGS), reboot_s=0)))
        self.assertEqual([a for _, a in got], ["reconnect", "restart"])


class Parse(unittest.TestCase):
    def test_hub_targets(self):
        rec = {"hub": "http://192.0.2.10:8361", "registry": "http://192.0.2.10:8010", "key": "x"}
        self.assertEqual(NW.hub_targets(rec), [("192.0.2.10", 8361), ("192.0.2.10", 8010)])
        self.assertEqual(NW.hub_targets({"registry": "http://hub.lan"}), [("hub.lan", 8010)])
        self.assertEqual(NW.hub_targets(None), [])

    def test_media_iface(self):
        self.assertEqual(NW.media_iface("name: sleepy-owl\ninterfaces: {media: wlan0}\n"), "wlan0")
        self.assertEqual(NW.media_iface("interfaces:\n  media: eth0\n  phc: eth0\n"), "eth0")
        self.assertIsNone(NW.media_iface("name: x\n"))

    def test_default_gateway(self):
        self.assertEqual(NW.default_gateway("default via 192.0.2.1 dev wlan0 proto dhcp src 192.0.2.195 metric 600\n"), "192.0.2.1")
        self.assertIsNone(NW.default_gateway(""))


class Act(unittest.TestCase):
    def test_dry_run_commands(self):
        ran = []
        orig_run, orig_which = NW.run, NW.shutil.which
        NW.run = lambda cmd, dry: ran.append(cmd)
        NW.shutil.which = lambda n: "/usr/bin/" + n
        try:
            NW.act("reconnect", "wlan0", True)
        finally:
            NW.run, NW.shutil.which = orig_run, orig_which
        self.assertEqual(ran, [["nmcli", "radio", "wifi", "off"], ["nmcli", "radio", "wifi", "on"], ["nmcli", "device", "connect", "wlan0"]])


if __name__ == "__main__":
    unittest.main()
