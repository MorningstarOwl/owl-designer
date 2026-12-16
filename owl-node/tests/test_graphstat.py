"""A stream stuck in the PipeWire graph, and a unicast receiver that gets nothing, are seen without a socket of ours
(owlnode/graphstat.py, audio.py), and a stuck stream's process alone is restarted.

2026-12-05: the hub's unicast sender to Sleepy-Owl (aes67-tx-livingroom) said "running" with no error, but pw-top's
ERR for it rose by one per graph cycle (~375/s) and it sent nothing; Sleepy-Owl's rtp-source logged the IGMP recovery
error every 35 s. Every health check stayed green."""
import os, shutil, signal, sys, tempfile, time, unittest
from types import SimpleNamespace
from unittest import mock

sys.path.insert(0, os.path.join(os.path.dirname(__file__), ".."))
from owlnode import audio, graphstat as GS  # noqa: E402

# pw-top -b -n 2 of a test daemon, one rtp-sink SIGSTOPped (owl-node's tx_conf): the first block has no measurements
TOP = """\
S   ID  QUANT   RATE    WAIT    BUSY   W/Q   B/Q  ERR FORMAT           NAME
C   53      0      0    ---     ---   ---   ---     0                  PTP0-Driver
C   61      0      0    ---     ---   ---   ---     0                  aes67-tx-livingroom
C   62      0      0    ---     ---   ---   ---     0                  aes67-tx-livingroom-2
S   ID  QUANT   RATE    WAIT    BUSY   W/Q   B/Q  ERR FORMAT           NAME
S   30      0      0    ---     ---   ---   ---     0                  Dummy-Driver
R   53    128  48000   2.7ms   0.2us  1.00  0.00    0                  PTP0-Driver
S   58      0      0    ---     ---   ---   ---     0                   + aes67-rx-livingroom-1
R   61    128  48000    +++    4.1us  +++   0.00  1131    S24BE 2 48000  + aes67-tx-livingroom
R   62    128  48000   5.8us  10.8us  0.00  0.00    0    S24BE 2 48000  + aes67-tx-livingroom-2
"""
IGMP = ("[E][19:45:12.525306] mod.rtp-source | [module-rtp-sourc:  465 on_igmp_recovery_timer_event()] "
        "error while finishing IGMP recovery for 0.0.0.0: Operation not permitted\n")


def feed(trend, samples):
    return [trend.feed(t, e) for t, e in samples]


class ParseTop(unittest.TestCase):
    def test_last_block_by_name(self):
        n = GS.parse_top(TOP)
        self.assertEqual(n["aes67-tx-livingroom"], {"id": 61, "state": "R", "wait": "+++", "err": 1131})
        self.assertEqual(n["aes67-tx-livingroom-2"]["err"], 0)
        self.assertEqual(n["PTP0-Driver"]["wait"], "2.7ms")
        self.assertEqual(n["aes67-rx-livingroom-1"]["state"], "S")          # a follower's "+ name"
        self.assertEqual(GS.parse_top(""), {})
        self.assertEqual(GS.parse_top("pw-top: can't connect: Host is down\n"), {})


class Trend(unittest.TestCase):
    def test_a_stuck_node_is_stalled_after_three_rising_samples(self):
        t = GS.Trend()
        self.assertEqual(feed(t, [(0, 10), (5, 1885), (10, 3760), (15, 5635)]), [False, False, True, True])
        self.assertEqual(t.info(), {"err": 5635, "err_per_s": 375.0, "stalled": True, "stalled_s": 15})
        self.assertEqual(t.since, 0)                                          # the first sample of the rising run

    def test_healthy_bursts_and_trickles_are_not(self):
        self.assertEqual(feed(GS.Trend(), [(0, 0), (5, 0), (10, 0), (15, 0)]), [False] * 4)
        # an xrun burst (a CPU spike, a re-patch next door), then flat
        self.assertEqual(feed(GS.Trend(), [(0, 0), (5, 750), (10, 750), (15, 752)]), [False] * 4)
        # a trickle: rising every time, but a few a second is not a node that stopped processing
        self.assertEqual(feed(GS.Trend(), [(0, 0), (5, 10), (10, 20), (15, 30)]), [False] * 4)

    def test_recovery_clears_and_a_recreated_node_starts_again(self):
        t = GS.Trend()
        feed(t, [(0, 0), (5, 1875), (10, 3750)])
        self.assertTrue(t.stalled)
        self.assertFalse(t.feed(15, 3750))                                    # it processes again
        self.assertEqual(t.info()["stalled_s"], 0)
        feed(t, [(20, 5625), (25, 7500)])
        self.assertTrue(t.stalled)
        self.assertFalse(t.feed(30, 3))                                       # a new node: its count restarted
        self.assertEqual(t.hist, [(30, 3)])
        self.assertFalse(t.feed(35, None))                                    # not in the graph at all
        self.assertEqual(t.hist, [])

    def test_the_same_sample_counts_once(self):
        t = GS.Trend()
        feed(t, [(0, 0), (5, 1875), (5, 1875), (5, 1875)])
        self.assertFalse(t.stalled)
        self.assertTrue(t.feed(10, 3750))


class NoPackets(unittest.TestCase):
    def test_igmp_recovery_error_means_nothing_arrives(self):
        q = GS.NoPackets()
        self.assertFalse(q.info(now=0)["no_packets"])
        self.assertFalse(q.line("[I][..] mod.rtp-source | using IGMP deadline of 30 second(s)\n", now=1))
        self.assertTrue(q.line(IGMP, now=35))
        self.assertTrue(q.line(IGMP, now=70))
        i = q.info(now=80)
        self.assertTrue(i["no_packets"])
        self.assertEqual((i["no_packets_log_s"], i["igmp_fail_lines"]), (45, 2))
        self.assertFalse(q.info(now=70 + GS.NO_PACKETS_HOLD_S + 1)["no_packets"])     # packets again: no more lines
        q.line(IGMP, now=500)
        self.assertEqual(q.info(now=500)["no_packets_log_s"], 0)                     # a new quiet stretch

    def test_rtp_receiving_false_also_says_so(self):
        q = GS.NoPackets()
        q.receiving = True
        self.assertFalse(q.info(now=0)["no_packets"])
        q.receiving = False
        self.assertEqual({k: v for k, v in q.info(now=0).items() if k in ("no_packets", "rtp_receiving")},
                         {"no_packets": True, "rtp_receiving": False})


class FakeProc(audio.Proc):
    """audio.Proc without a process: running() as told, heal() recorded."""

    def __init__(self, name, node, running=True):
        super().__init__(name, "", node=node)
        self._run, self.healed = running, []

    def running(self):
        return self._run

    def heal(self, why):
        self.healed.append(why)
        self.heals += 1
        self.last_heal = self.now
        self.trend = GS.Trend()


def stuck_world(seconds, base_err=0):
    """The hub's audio role after `seconds` of tx-1 stalled (sampled every 5 s); tx-2 and the driver fine."""
    base = FakeProc("base", audio.DRIVER)
    tx1, tx2 = FakeProc("tx-1", "aes67-tx-livingroom"), FakeProc("tx-2", "aes67-tx-livingroom-2")
    for t in range(0, seconds + 1, 5):
        top = {"aes67-tx-livingroom": {"err": 375 * t, "wait": "---", "state": "R"},
               "aes67-tx-livingroom-2": {"err": 0, "wait": "5.8us", "state": "R"},
               audio.DRIVER: {"err": base_err * t, "wait": "2.7ms", "state": "R"}}
        for p in (base, tx1, tx2):
            p.sample(1000 + t, top)
    return base, {"tx-1": tx1, "tx-2": tx2}


class SelfHeal(unittest.TestCase):
    def setUp(self):
        p = mock.patch.object(audio, "HEAL", True)
        p.start()
        self.addCleanup(p.stop)

    def heal(self, base, procs, now):
        for p in procs.values():
            p.now = now
        return audio.heal_stalled(procs, base, now=now)

    def test_only_the_stuck_stream_is_restarted_once_stalled_long_enough(self):
        base, procs = stuck_world(25)
        self.assertEqual(procs["tx-1"].graph["stalled_s"], 25)
        self.assertEqual(self.heal(base, procs, 1025), [])
        base, procs = stuck_world(40)
        self.assertEqual(procs["tx-1"].graph, {"err": 15000, "err_per_s": 375.0, "stalled": True, "stalled_s": 40,
                                               "wait": "---", "state": "R", "time": 1040})
        self.assertEqual(self.heal(base, procs, 1040), ["tx-1"])
        self.assertIn("stalled in the PipeWire graph for 40 s (ERR +375.0/s, WAIT ---)", procs["tx-1"].healed[0])
        self.assertEqual(procs["tx-2"].healed, [])
        self.assertFalse(procs["tx-2"].graph["stalled"])

    def test_at_most_once_per_heal_every(self):
        base, procs = stuck_world(40)
        procs["tx-1"].last_heal = 1040 - audio.HEAL_EVERY_S + 60          # healed 9 minutes ago: it stays a health issue
        self.assertEqual(self.heal(base, procs, 1040), [])
        procs["tx-1"].last_heal = 1040 - audio.HEAL_EVERY_S
        self.assertEqual(self.heal(base, procs, 1040), ["tx-1"])

    def test_not_when_the_whole_graph_is_stuck_or_heal_is_off(self):
        base, procs = stuck_world(40, base_err=375)                      # the PTP driver itself: restarts would not help
        self.assertTrue(base.trend.stalled)
        self.assertEqual(self.heal(base, procs, 1040), [])
        base, procs = stuck_world(40)
        with mock.patch.object(audio, "HEAL", False):
            self.assertEqual(self.heal(base, procs, 1040), [])
        procs["tx-1"]._run = False                                       # exited: Proc.check() restarts it anyway
        self.assertEqual(self.heal(base, procs, 1040), [])

    def test_a_stream_missing_from_pw_top_reports_nothing(self):
        p = FakeProc("tx-1", "aes67-tx-livingroom")
        p.sample(1000, {})
        self.assertIsNone(p.graph)
        p.sample(None, {})                                               # no sample yet (pw-top missing, starting)
        self.assertIsNone(p.graph)


RUNTIME = os.environ.get("XDG_RUNTIME_DIR") or os.environ.get("PIPEWIRE_RUNTIME_DIR") or ""
HAVE = all(shutil.which(b) for b in ("pipewire", "pw-top")) and os.path.exists(os.path.join(RUNTIME, "pipewire-0"))


def pipewire_version():
    """(major, minor, patch) of the PipeWire here, or None."""
    import re, subprocess
    try:
        out = subprocess.run(["pipewire", "--version"], capture_output=True, text=True, timeout=5).stdout
    except (OSError, subprocess.SubprocessError):
        return None
    m = re.search(r"libpipewire (\d+)\.(\d+)\.(\d+)", out)
    return tuple(int(x) for x in m.groups()) if m else None


# Verified on PipeWire 1.6.2 (the owl-node image's, and WiseOwl's daemon). On 1.0.5 (Ubuntu 24.04, the CI runner) a
# SIGSTOPped sender's ERR count stays 0 and an rx with nothing arriving logs no IGMP recovery error, so neither is seen;
# 1.2 and 1.4 (pinode's and parliament's host daemons) are not verified yet.
LIVE_MIN = (1, 6, 0)
PW = pipewire_version() if HAVE else None


@unittest.skipUnless(HAVE, "no PipeWire daemon (XDG_RUNTIME_DIR/pipewire-0) or no pw-top")
@unittest.skipUnless(PW is None or PW >= LIVE_MIN,
                     f"stall and no-packet detection is verified on PipeWire >= 1.6 (this is {PW})")
class Live(unittest.TestCase):
    """The audio role's own configs in a real daemon: one sender frozen (SIGSTOP: it stays "running" and its node never
    finishes a cycle, like 2026-12-05's), seen by pw-top and healed alone."""

    def setUp(self):
        d = tempfile.mkdtemp(prefix="owl-gs-")
        self.addCleanup(shutil.rmtree, d, True)
        for p in (mock.patch.object(audio, "PW_DIR", d), mock.patch.object(audio, "HEAL", True)):
            p.start()
            self.addCleanup(p.stop)
        self.n = SimpleNamespace(name="gstest", phc_if=None, system_clock="monotonic", sap=False, media_if="lo",
                                 ip="127.0.0.1", ttl=1, loopback=False, quantum=128)
        self.procs = {}
        self.addCleanup(self.stop_all)

    def stop_all(self):
        for p in self.procs.values():
            if p.p is not None and p.p.poll() is None:
                os.kill(p.p.pid, signal.SIGCONT)
            p.stop()

    def sender(self, key, port):
        s = {"key": key, "channels": 2, "group": "127.0.0.1", "port": port, "session": f"gs {key}", "id": f"id-{key}",
             "node": f"aes67-tx-gstest-{key}", "description": f"gs {key}"}
        p = audio.Proc(f"tx-{key}", audio.tx_conf(self.n, s, {"destination_ip": "127.0.0.1", "destination_port": port}),
                       node=s["node"])
        p.start()
        self.procs[p.name] = p
        return p

    def sample(self, t):
        top = GS.top() or {}
        for p in self.procs.values():
            p.sample(t, top)
        return top

    def wait_running(self, names, timeout=10):
        t0 = time.time()
        while time.time() - t0 < timeout:
            top = GS.top() or {}
            if all((top.get(n) or {}).get("state") == "R" for n in names):
                return top
            time.sleep(0.3)
        self.fail(f"{names} not running in the graph: {top}")

    def test_a_frozen_sender_is_seen_and_restarted_alone(self):
        base = self.procs["base"] = audio.Proc("base", audio.base_conf(self.n), node=audio.DRIVER)
        base.start()
        time.sleep(1)
        a, b = self.sender("a", 15204), self.sender("b", 15206)
        self.wait_running([a.node, b.node])
        os.kill(a.p.pid, signal.SIGSTOP)
        t0 = time.time()
        for i in range(GS.STALL_SAMPLES + 1):
            time.sleep(1)
            top = self.sample(t0 + i)
        self.assertTrue(a.trend.stalled, (a.graph, top.get(a.node)))
        self.assertGreater(a.graph["err_per_s"], 100)
        self.assertFalse(b.trend.stalled, (b.graph, top.get(b.node)))
        self.assertLess(b.graph["err"], 20)                               # its neighbour: a hiccup at most
        self.assertFalse(base.trend.stalled)
        pid_a, pid_b = a.p.pid, b.p.pid
        with mock.patch.object(audio, "HEAL_AFTER_S", 1):
            self.assertEqual(audio.heal_stalled({"tx-a": a, "tx-b": b}, base), ["tx-a"])
        self.assertNotEqual(a.p.pid, pid_a)
        self.assertEqual(b.p.pid, pid_b)
        self.assertEqual(a.heals, 1)
        top = self.wait_running([a.node])
        self.assertLess(top[a.node]["err"], 50, top[a.node])              # a new node: its count starts again
        t1 = time.time()
        for i in range(GS.STALL_SAMPLES + 1):
            time.sleep(1)
            self.sample(t1 + i)
        self.assertFalse(a.trend.stalled, a.graph)

    def test_a_unicast_receiver_that_gets_nothing_says_so(self):
        """A receiver as audio.rx_conf makes it for a unicast stream (0.0.0.0), with PipeWire's IGMP recovery timers
        shortened: its log reaches NoPackets through Proc's log reader."""
        base = self.procs["base"] = audio.Proc("base", audio.base_conf(self.n), node=audio.DRIVER)
        base.start()
        time.sleep(1)
        r = {"key": "rx1", "channels": 2, "latency_ms": 6, "node": "aes67-rx-gstest-1", "label": "rx1", "id": "id-rx1"}
        act = {"transport_params": [{"multicast_ip": "127.0.0.1", "destination_port": 15304}], "sender_id": "s1",
               "format": {"encoding": "L24", "channels": 2, "rate": 48000, "session": "gs"}}
        conf = audio.rx_conf(self.n, r, act).replace(
            "sess.ignore-ssrc = true", "sess.ignore-ssrc = true\n            igmp.deadline.sec = 2\n"
                                       "            igmp.check.interval.sec = 1")
        self.assertIn('source.ip = "0.0.0.0"', conf)
        conf = conf.replace("node.autoconnect = false", "node.autoconnect = false\n                node.always-process = true")
        p = self.procs["rx"] = audio.Proc("rx-rx1", conf, node=r["node"], watch_log=True)
        p.start()
        t0 = time.time()
        while time.time() - t0 < 15 and not p.info().get("no_packets"):
            time.sleep(0.5)
        self.assertTrue(p.info().get("no_packets"), p.info())
        self.assertGreaterEqual(p.info()["igmp_fail_lines"], 1)


if __name__ == "__main__":
    unittest.main()
