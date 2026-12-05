"""AES67 to a node on Wi-Fi goes unicast: Wi-Fi carries multicast at its lowest rate with no retries, so a 1 ms-packet
stream arrived at sleepy-owl with ~95% of its packets gone (the bedroom assistant's replies were a crackle). The hub
aims a sender whose only receiver is on a Wi-Fi node at that node, puts it back on multicast when that stops being
so, and re-patches receivers whose transport file went stale (a sender that moved address or was re-aimed)."""
import os, tempfile, unittest
from types import SimpleNamespace

from owlnode import agent, audio, sdp

TX, RX, RX2 = "tx-hub", "rx-pi", "rx-wired"
HUB_DEV, PI_DEV, WIRED_DEV = "dev-hub", "dev-pi", "dev-wired"


def sender(group, src="192.168.1.126"):
    return {"id": "caee166c-45cc-585b-b43e-d7a9e23c1c9f", "session": "owl-livingroom", "label": "Living Room",
            "channels": 2, "port": 5004, "group": group}


class Sdp(unittest.TestCase):
    def test_multicast_unchanged(self):
        t = sdp.sender_sdp(sender("239.69.1.126"), "192.168.1.126")
        self.assertIn("c=IN IP4 239.69.1.126/32", t)
        self.assertIn("a=source-filter: incl IN IP4 239.69.1.126 192.168.1.126", t)

    def test_unicast_has_no_ttl_or_source_filter(self):
        t = sdp.sender_sdp(sender("192.168.1.195"), "192.168.1.126")
        self.assertIn("c=IN IP4 192.168.1.195\r\n", t)
        self.assertNotIn("source-filter", t)
        f = sdp.parse(t)
        self.assertEqual((f["group"], f["source_ip"], f["port"]), ("192.168.1.195", "192.168.1.126", 5004))

    def test_is_multicast(self):
        self.assertTrue(sdp.is_multicast("239.69.1.126"))
        self.assertTrue(sdp.is_multicast("224.0.0.1"))
        for ip in ("192.168.1.195", "240.0.0.1", "", None, "auto"):
            self.assertFalse(sdp.is_multicast(ip), ip)


class RxConf(unittest.TestCase):
    def conf(self, group):
        n = SimpleNamespace(name="sleepy-owl", media_if="wlan0", quantum=144)
        r = {"key": "rx1", "id": "rx-id", "node": "aes67-rx-sleepy-owl-1", "label": "Sleepy-Owl RX 1", "channels": 2,
             "latency_ms": 6}
        a = {"transport_params": [{"multicast_ip": group, "destination_port": 5004}], "format": {"channels": 2}}
        return audio.rx_conf(n, r, a, 200)

    def test_multicast_listens_on_its_group(self):
        self.assertIn('source.ip = "239.69.1.126"', self.conf("239.69.1.126"))

    def test_unicast_listens_on_any_address(self):
        # PipeWire 1.6 connect()s a unicast source.ip as the peer: the node's own address would refuse every packet
        c = self.conf("192.168.1.195")
        self.assertIn('source.ip = "0.0.0.0"', c)
        self.assertNotIn("192.168.1.195", c.split("source.ip", 1)[1].split("\n", 1)[0])


class MediaLink(unittest.TestCase):
    def test_wireless_dir_means_wifi(self):
        with tempfile.TemporaryDirectory() as d:
            os.makedirs(os.path.join(d, "wlan0", "wireless"))
            os.makedirs(os.path.join(d, "eth0"))
            self.assertEqual(agent.media_link("wlan0", d), "wifi")
            self.assertEqual(agent.media_link("eth0", d), "wired")
            self.assertEqual(agent.media_link("nope", d), "wired")
            self.assertEqual(agent.media_link(None, d), "wired")


def status(link, ip, senders=None, receivers=None):
    return {"link": link, "ip": ip, "senders": senders or {}, "receivers": receivers or {}}


class Aim(unittest.TestCase):
    def dep(self, tx_group="239.69.1.126", pi_link="wifi", rx_tp=None, state=None, aim_code=200):
        from owlnode.dsp.deploy import Deployer
        d = Deployer.__new__(Deployer)
        d.state, d.calls, d.events = dict(state or {}), [], []
        d.event = d.events.append
        rx_tp = rx_tp or {"multicast_ip": tx_group, "source_ip": "192.168.1.126"}
        d.inv = SimpleNamespace(
            senders={TX: {"id": TX, "device_id": HUB_DEV}},
            receivers={RX: {"id": RX, "device_id": PI_DEV}, RX2: {"id": RX2, "device_id": WIRED_DEV}},
            nmos={"devices": [{"id": HUB_DEV, "node_id": "hub"}, {"id": PI_DEV, "node_id": "pi"},
                              {"id": WIRED_DEV, "node_id": "loud"}],
                  "status": {
                      "hub": status("wired", "192.168.1.126", senders={TX: {
                          "group": tx_group, "multicast_group": "239.69.1.126", "source_ip": "192.168.1.126",
                          "port": 5004}}),
                      "pi": status(pi_link, "192.168.1.195", receivers={RX: {"key": "rx1", "transport": rx_tp}}),
                      "loud": status("wired", "192.168.1.248", receivers={RX2: {"key": "rx1", "transport": {}}}),
                  }})
        d.ctl = SimpleNamespace(aim_sender=lambda sid, ip=None, port=None: (d.calls.append((sid, ip, port)), (aim_code, {}))[1])
        return d

    def test_only_receiver_on_wifi_gets_unicast(self):
        d = self.dep()
        repatch, ch = d._aim_senders(SimpleNamespace(patches={RX: TX}))
        self.assertEqual(d.calls, [(TX, "192.168.1.195", 5004)])
        self.assertEqual(repatch, {RX})
        self.assertEqual(d.state["unicast"], {TX: ["192.168.1.195", 5004]})
        self.assertTrue(ch)

    def test_already_aimed_is_left_alone(self):
        d = self.dep(tx_group="192.168.1.195", state={"unicast": {TX: ["192.168.1.195", 5004]}})
        repatch, ch = d._aim_senders(SimpleNamespace(patches={RX: TX}))
        self.assertEqual((d.calls, repatch, ch), ([], set(), []))

    def test_wired_receiver_stays_multicast(self):
        d = self.dep(pi_link="wired")
        d._aim_senders(SimpleNamespace(patches={RX: TX}))
        self.assertEqual(d.calls, [])
        self.assertEqual(d.state["unicast"], {})

    def test_shared_sender_stays_multicast_and_warns_once(self):
        d = self.dep()
        for _ in range(2):
            d._aim_senders(SimpleNamespace(patches={RX: TX, RX2: TX}))
        self.assertEqual(d.calls, [])
        self.assertEqual(len(d.events), 1)
        self.assertIn("Wi-Fi", d.events[0])

    def test_dropped_from_design_goes_back_to_multicast(self):
        d = self.dep(tx_group="192.168.1.195", state={"unicast": {TX: ["192.168.1.195", 5004]}})
        d._aim_senders(SimpleNamespace(patches={}))
        self.assertEqual(d.calls, [(TX, None, None)])
        self.assertEqual(d.state["unicast"], {})

    def test_refused_aim_is_kept_for_a_retry(self):
        d = self.dep(aim_code=500)
        repatch, ch = d._aim_senders(SimpleNamespace(patches={RX: TX}))
        self.assertEqual((repatch, ch), (set(), []))
        self.assertTrue(d.events)

    def test_second_receiver_gets_its_own_port(self):
        d = self.dep()
        d.inv.nmos["status"]["pi"]["receivers"][RX]["key"] = "rx2"
        d._aim_senders(SimpleNamespace(patches={RX: TX}))
        self.assertEqual(d.calls, [(TX, "192.168.1.195", 5006)])

    def test_older_sender_node_is_skipped(self):
        d = self.dep()
        del d.inv.nmos["status"]["hub"]["senders"][TX]["multicast_group"]
        d._aim_senders(SimpleNamespace(patches={RX: TX}))
        self.assertEqual(d.calls, [])


class Stale(unittest.TestCase):
    def test_moved_source_is_stale(self):
        # sleepy-owl moved from its cable (.194) to Wi-Fi (.195): the hub's receiver kept the old transport file
        d = Aim().dep(rx_tp={"multicast_ip": "239.69.1.126", "source_ip": "192.168.1.194"})
        self.assertTrue(d._stale_patch(RX, TX))

    def test_matching_is_not_stale(self):
        self.assertFalse(Aim().dep()._stale_patch(RX, TX))

    def test_unknown_is_not_stale(self):
        d = Aim().dep()
        d.inv.nmos["status"]["pi"]["receivers"] = {}
        self.assertFalse(d._stale_patch(RX, TX))


if __name__ == "__main__":
    unittest.main()
