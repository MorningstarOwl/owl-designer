"""Health issues, Prometheus metrics and the deploy history."""
import os, sys, tempfile, unittest
from types import SimpleNamespace

sys.path.insert(0, os.path.join(os.path.dirname(__file__), ".."))
from owlnode.dsp import health as HL  # noqa: E402


def status(port_state="SLAVE", offset=120, lost=0, pps=1000, active=True, ref="ptp", error=None):
    if error:
        return {"error": error}
    return {"name": "kitchen", "label": "Kitchen", "registered": True, "clock": {"ref_type": ref},
            "ptp": {"port_state": port_state, "offset_ns": offset},
            "receivers": {"rx-1": {"key": "rx1", "master_enable": active, "latency_ms": 6,
                                   "wire": {"pkts_per_s": pps, "lost_total": lost}}}}


class Proc:
    def __init__(self, restarts=0, running=True):
        self.total_restarts, self._running = restarts, running

    def running(self):
        return self._running


def world(st, procs=None, sats=None, design_error=None):
    inv = SimpleNamespace(nmos={"nodes": [{"id": "n1", "label": "Kitchen"}], "status": {"n1": st}}, error=None, sats=sats or {})
    dep = SimpleNamespace(design={"name": "x"}, design_error=design_error, procs=procs or {}, repairs=3, ops=None)
    return dep, inv


class Issues(unittest.TestCase):
    def kinds(self, h):
        return sorted(i["kind"] for i in h["issues"])

    def test_all_good(self):
        dep, inv = world(status())
        self.assertTrue(HL.Health(dep, inv).check()["ok"])

    def test_ptp_problems(self):
        for st in (status(port_state="LISTENING"), status(offset=500_000), status(port_state=None)):
            dep, inv = world(st)
            self.assertEqual(self.kinds(HL.Health(dep, inv).check()), ["ptp"], st)
        dep, inv = world(status(offset=60_000))                            # a healthy clock swings this much
        self.assertTrue(HL.Health(dep, inv).check()["ok"])
        late = status(offset=90_000_000)                                   # one late message, the clock itself is fine
        late["ptp"]["typical_ns"] = 8_000
        dep, inv = world(late)
        self.assertTrue(HL.Health(dep, inv).check()["ok"])
        dep, inv = world(status(port_state=None, ref="internal"))          # a system-clock test node: fine
        self.assertTrue(HL.Health(dep, inv).check()["ok"])

    def test_loss_is_a_rate_not_a_total(self):
        dep, inv = world(status(lost=500))
        h = HL.Health(dep, inv)
        self.assertTrue(h.check(now=1000)["ok"])                             # old losses: not news
        inv.nmos["status"]["n1"] = status(lost=512)
        r = h.check(now=1010)
        self.assertEqual(self.kinds(r), ["loss"])
        self.assertIn("12 packet(s) lost", r["issues"][0]["text"])
        self.assertTrue(h.check(now=1100)["ok"])                             # a quiet minute later: gone

    def test_silent_receiver_restarts_unreachable_and_design(self):
        dep, inv = world(status(pps=0), procs={"vol": Proc(2)}, sats={"deck": SimpleNamespace(ok=False)}, design_error="boom")
        h = HL.Health(dep, inv)
        h.check(now=0)
        dep.procs["vol"].total_restarts = 3
        self.assertEqual(self.kinds(h.check(now=5)), ["design", "node", "restart", "silent"])

    def test_parked_receiver_is_not_silent(self):
        dep, inv = world(status(pps=0, active=False))
        self.assertTrue(HL.Health(dep, inv).check()["ok"])

    def test_node_down(self):
        dep, inv = world(status(error="timed out"))
        self.assertEqual(self.kinds(HL.Health(dep, inv).check()), ["node"])

    def test_missing_sound_card_on_a_machine_that_is_up(self):
        # sleepy-owl, 2026-12-02: back from a move with its TV's S/PDIF receiver unplugged; health said nothing
        absent = "no device {} in the inventory (unplugged, an app not running, or a satellite that is down)"
        cub = "pw:sleepy-owl:alsa_input.usb-0c76_Cubilux_SPDIF_Receiver-00.analog-stereo"
        dep, inv = world(status(), sats={"sleepy-owl": SimpleNamespace(ok=True), "deck": SimpleNamespace(ok=False)})
        dep.cfg = SimpleNamespace(name="livingroom")
        dep.desired = SimpleNamespace(pending={
            "wbt1": absent.format(cub), "wbt9": absent.format(cub),
            "wb1": absent.format("pw:livingroom:SqueezeLiteBedroom"),               # an app: comes and goes
            "wd1": absent.format("pw:deck:alsa_output.usb-x"),                      # its node is down: a node issue
            "wh1": absent.format("pw:livingroom:alsa_output.pci-0000_00_1f.3.analog-stereo")})
        h = HL.Health(dep, inv)
        self.assertEqual(self.kinds(h.check(now=0)), ["node"])                      # a minute's grace
        r = h.check(now=61)
        self.assertEqual(self.kinds(r), ["device", "device", "node"])
        dev = [i for i in r["issues"] if i["kind"] == "device"]
        self.assertEqual(sorted(i["where"] for i in dev), ["livingroom", "sleepy-owl"])
        self.assertIn("alsa_input.usb-0c76_Cubilux_SPDIF_Receiver-00.analog-stereo is missing", r["issues"][1]["text"]
                      if r["issues"][1]["where"] == "sleepy-owl" else r["issues"][2]["text"])
        self.assertIn("wires wbt1, wbt9 wait for it", next(i["text"] for i in dev if i["where"] == "sleepy-owl"))
        dep.desired.pending = {}                                                    # plugged back in
        self.assertEqual(self.kinds(h.check(now=62)), ["node"])
        dep.desired.pending = {"wbt1": absent.format(cub)}
        self.assertEqual(self.kinds(h.check(now=63)), ["node"])                     # the grace starts again


class Metrics(unittest.TestCase):
    def test_exposition(self):
        dep, inv = world(status(offset=-250, lost=7), procs={"vol": Proc(1)})
        taps = SimpleNamespace(stats=lambda: {"vol-out": {"rms_dbfs": [-20.0, -18.5]}})
        text = HL.metrics(dep, inv, taps, HL.Health(dep, inv), "0.9.1")
        for line in ('owl_info{version="0.9.1"} 1', 'owl_ptp_locked{node="kitchen"} 1', 'owl_ptp_offset_ns{node="kitchen"} -250',
                     'owl_rx_lost_packets_total{node="kitchen",receiver="rx1"} 7', 'owl_block_restarts_total{block="vol"} 1',
                     'owl_meter_rms_dbfs{tap="vol-out"} -18.5', "owl_health_ok 1", "# TYPE owl_rx_lost_packets_total counter"):
            self.assertIn(line, text)
        self.assertEqual(text.count("# HELP owl_rx_active"), 1)
        # the issue kind is a label (it once went into the metric's TYPE: "# TYPE owl_health_issues ptp")
        self.assertIn("# TYPE owl_health_issues gauge", text)
        self.assertIn('owl_health_issues{kind="device"} 0', text)


def bedroom(stalled=True, no_packets=True, graph=True, tx_enabled=True):
    """2026-12-05, 19:45: the hub (livingroom) sends the bedroom's voice replies unicast to Sleepy-Owl, a Wi-Fi node.
    Its sender stalled in the hub's PipeWire graph ("running", no error, ERR +375/s, nothing sent); Sleepy-Owl's
    unicast receiver, which no wire monitor watches, got nothing. Before graphstat, every check here said ok."""
    g1 = {"err": 52_500, "err_per_s": 375.0, "stalled": stalled, "stalled_s": 140, "wait": "---", "state": "R", "time": 1}
    g2 = {"err": 0, "err_per_s": 0.0, "stalled": False, "stalled_s": 0, "wait": "5.8us", "state": "R", "time": 1}
    hub = {"name": "livingroom", "label": "Living room", "registered": True, "clock": {"ref_type": "internal"},
           "senders": {"tx-1": {"key": "tx1", "master_enable": tx_enabled, "group": "192.168.1.195", "port": 5004,
                                "multicast_group": "239.69.1.10",
                                "process": dict({"running": True, "heals": 0}, **({"graph": g1} if graph else {}))},
                       "tx-2": {"key": "tx2", "master_enable": True, "group": "239.69.1.11", "port": 5004,
                                "multicast_group": "239.69.1.11",
                                "process": dict({"running": True, "heals": 0}, **({"graph": g2} if graph else {}))}},
           "receivers": {}}
    rx = {"running": True}
    if graph:
        rx.update(graph=dict(g2), no_packets=no_packets, rtp_receiving=True, igmp_fail_lines=4)
    so = {"name": "sleepy-owl", "label": "Sleepy-Owl", "registered": True, "clock": {"ref_type": "internal"},
          "link": "wifi", "senders": {},
          "receivers": {"rx-so": {"key": "rx1", "master_enable": True, "sender_id": "tx-1", "latency_ms": 40,
                                  "transport": {"multicast_ip": "192.168.1.195", "destination_port": 5004},
                                  "wire": None, "process": rx}}}
    inv = SimpleNamespace(nmos={"nodes": [{"id": "n-hub", "label": "Living room"}, {"id": "n-so", "label": "Sleepy-Owl"}],
                                "devices": [{"id": "d-hub", "node_id": "n-hub"}, {"id": "d-so", "node_id": "n-so"}],
                                "status": {"n-hub": hub, "n-so": so}},
                          error=None, sats={},
                          senders={"tx-1": {"id": "tx-1", "label": "Living room TX", "device_id": "d-hub"},
                                   "tx-2": {"id": "tx-2", "label": "Living room TX 2", "device_id": "d-hub"}},
                          receivers={"rx-so": {"id": "rx-so", "label": "Sleepy-Owl RX", "device_id": "d-so"}})
    dep = SimpleNamespace(design={"name": "house"}, design_error=None, procs={}, repairs=0, ops=None)
    return dep, inv


class StalledUnicast(unittest.TestCase):
    def test_the_blind_spot_of_2026_12_05_was_green(self):
        dep, inv = bedroom(graph=False)                  # a 0.14.1 hub and node: no graph report, no PipeWire view
        self.assertTrue(HL.Health(dep, inv).check()["ok"])

    def test_a_stalled_hub_sender_and_its_silent_wifi_receiver(self):
        dep, inv = bedroom()
        r = HL.Health(dep, inv).check()
        self.assertEqual(sorted((i["kind"], i["where"]) for i in r["issues"]),
                         [("silent", "Sleepy-Owl"), ("stalled", "Living room")])
        st = next(i["text"] for i in r["issues"] if i["kind"] == "stalled")
        self.assertEqual(st, "Living room tx1: stalled in its PipeWire graph for 140 s (ERR +375/s, WAIT ---; PipeWire "
                             "still calls it running), so it sends nothing to 192.168.1.195 (unicast)")
        si = next(i["text"] for i in r["issues"] if i["kind"] == "silent")
        self.assertEqual(si, "Sleepy-Owl rx1: patched but no packets arrive (unicast from Living room TX; its PipeWire "
                             "receives nothing)")

    def test_each_side_alone_and_a_parked_sender(self):
        dep, inv = bedroom(no_packets=False)          # an older Sleepy-Owl: the hub's own view still says it
        self.assertEqual([i["kind"] for i in HL.Health(dep, inv).check()["issues"]], ["stalled"])
        dep, inv = bedroom(stalled=False)             # the sender is fine, the Wi-Fi drops it (AF41, 2026-12-04)
        self.assertEqual([i["kind"] for i in HL.Health(dep, inv).check()["issues"]], ["silent"])
        dep, inv = bedroom(no_packets=False, tx_enabled=False)
        self.assertTrue(HL.Health(dep, inv).check()["ok"])

    def test_metrics_and_the_home_assistant_sensor(self):
        dep, inv = bedroom()
        h = HL.Health(dep, inv)
        text = HL.metrics(dep, inv, None, h, "0.14.2")
        for line in ('owl_health_issues{kind="stalled"} 1', 'owl_health_issues{kind="silent"} 1', "owl_health_ok 0",
                     'owl_tx_stalled{node="livingroom",sender="tx1"} 1', 'owl_tx_stalled{node="livingroom",sender="tx2"} 0',
                     'owl_tx_unicast{node="livingroom",sender="tx1"} 1', 'owl_tx_unicast{node="livingroom",sender="tx2"} 0',
                     'owl_tx_graph_errors_total{node="livingroom",sender="tx1"} 52500',
                     'owl_tx_stall_heals_total{node="livingroom",sender="tx1"} 0',
                     'owl_rx_pipewire_no_packets{node="sleepy-owl",receiver="rx1"} 1',
                     "# TYPE owl_tx_graph_errors_total counter"):
            self.assertIn(line, text)
        from owlnode.dsp import controls as C, mqtt as M
        ctl = SimpleNamespace(dep=SimpleNamespace(design=dep.design, design_error=None, state={}, repairs=0), inv=inv,
                              cfg=SimpleNamespace(node_id="n-hub"), health=h)
        s = C.Controls.system_values(ctl)
        pubs = {}
        br = SimpleNamespace(_last_sys={}, base="owl/hub", _pub=lambda t, v, retain=False: pubs.__setitem__(t, v))
        M.Bridge.publish_system(br, s)
        self.assertEqual(pubs["owl/hub/system/health/state"], "ON")       # the "Needs attention" problem sensor
        attrs = pubs["owl/hub/system/health/attributes"]
        self.assertEqual(attrs["count"], 2)
        self.assertTrue(any("stalled in its PipeWire graph" in t for t in attrs["issues"]), attrs)

    def test_the_designer_shows_the_wire_quiet(self):
        from owlnode.dsp import deploy as D
        dep = D.Deployer.__new__(D.Deployer)
        _, dep.inv = bedroom()
        self.assertEqual(dep._wire_quiet("rx-so", "tx-1"), "sender tx1 is stalled in its PipeWire graph: it sends nothing")
        _, dep.inv = bedroom(stalled=False)
        self.assertEqual(dep._wire_quiet("rx-so", "tx-1"), "patched, no packets arriving (its PipeWire receives nothing)")
        _, dep.inv = bedroom(stalled=False, no_packets=False)
        self.assertIsNone(dep._wire_quiet("rx-so", "tx-1"))


class History(unittest.TestCase):
    def test_keeps_the_last_n_and_reads_back(self):
        from owlnode.dsp import deploy as D
        d = tempfile.mkdtemp(prefix="owl-hist-")
        saved = D.HISTORY, D.HISTORY_KEEP
        D.HISTORY, D.HISTORY_KEEP = d, 3
        try:
            dep = D.Deployer.__new__(D.Deployer)
            dep.types, dep.cfg = {}, SimpleNamespace(name="hub")
            dep.event = lambda m: None
            for i in range(5):
                dep._remember({"name": f"d{i}", "blocks": [{}] * i, "wires": []}, "deploy")
            h = dep.history()
            self.assertEqual([x["name"] for x in h], ["d4", "d3", "d2"])
            self.assertEqual(dep.history_item(h[1]["id"])["design"]["name"], "d3")
            with self.assertRaises(D.DeployError):
                dep.history_item("../../etc/passwd")
        finally:
            D.HISTORY, D.HISTORY_KEEP = saved

    def test_a_new_entry_is_kept_when_the_clock_has_not_moved_on(self):
        # Five deploys in one millisecond, then two after the clock stepped back a second: each new one is kept and
        # the oldest go. (The id used to be the first free millisecond from now, which could name the new entry
        # before the kept ones, and pruning then deleted it straight away.)
        from unittest import mock
        from owlnode.dsp import deploy as D
        d = tempfile.mkdtemp(prefix="owl-hist-")
        saved = D.HISTORY, D.HISTORY_KEEP
        D.HISTORY, D.HISTORY_KEEP = d, 3
        try:
            dep = D.Deployer.__new__(D.Deployer)
            dep.event = lambda m: None
            with mock.patch.object(D.time, "time", return_value=1796578923.0):
                for i in range(5):
                    dep._remember({"name": f"d{i}", "blocks": [], "wires": []}, "deploy")
            self.assertEqual([x["name"] for x in dep.history()], ["d4", "d3", "d2"])
            with mock.patch.object(D.time, "time", return_value=1796578922.0):
                for i in (5, 6):
                    dep._remember({"name": f"d{i}", "blocks": [], "wires": []}, "rollback")
            self.assertEqual([x["name"] for x in dep.history()], ["d6", "d5", "d4"])
        finally:
            D.HISTORY, D.HISTORY_KEEP = saved


if __name__ == "__main__":
    unittest.main()
