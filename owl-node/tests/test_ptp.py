"""The sound clock: how it is judged, what the host helper remembers, and the settings that ride through late messages."""
import importlib.util, os, random, re, subprocess, sys, tempfile, unittest

ROOT = os.path.join(os.path.dirname(__file__), "..")
sys.path.insert(0, ROOT)
from owlnode import ptp  # noqa: E402

spec = importlib.util.spec_from_file_location("ptpstat", os.path.join(ROOT, "host", "owl-node-ptpstat.py"))
stat = importlib.util.module_from_spec(spec)
spec.loader.exec_module(stat)


def run(offsets, restart=None, watch=None, t=1_000.0, gm="hub", wall=1_798_000_000):
    """offsets: one per 2 s, a number (SLAVE) or a port state"""
    w = watch or stat.Watch(restart)
    for o in offsets:
        st = {"time": t, "port_state": "SLAVE", "offset_ns": o} if isinstance(o, (int, float)) else {"time": t, "port_state": o, "offset_ns": None}
        st["gm"] = gm
        st["time"] = t + wall
        out = w.add(st, t)
        t += 2
    return w, out, t


def wobble(n, seed=1):
    r = random.Random(seed)
    return [int(r.gauss(0, 15_000)) for _ in range(n)]


class Judge(unittest.TestCase):
    def test_locked(self):
        self.assertTrue(ptp.locked({"port_state": "MASTER", "offset_ns": 0}))
        self.assertTrue(ptp.locked({"port_state": "SLAVE", "offset_ns": -60_000}))
        self.assertTrue(ptp.locked({"port_state": "SLAVE", "offset_ns": 0}))
        self.assertTrue(ptp.locked({"port_state": "SLAVE", "offset_ns": 9_000_000, "typical_ns": 7_000}))
        for bad in ({}, None, {"port_state": "LISTENING"}, {"port_state": "SLAVE", "offset_ns": None}, {"port_state": "SLAVE", "offset_ns": 200_000},
                    {"port_state": "SLAVE", "offset_ns": 10, "stale": True}, {"port_state": "SLAVE", "offset_ns": 10, "typical_ns": 300_000}):
            self.assertFalse(ptp.locked(bad), bad)


class History(unittest.TestCase):
    def test_a_quiet_day_is_quiet(self):
        seen = []
        w = stat.Watch(lambda: seen.append(1))
        t = 1_000.0
        for i, o in enumerate(wobble(43_200)):                  # a day, with a late message every 20 minutes
            st = w.add({"time": t, "port_state": "SLAVE", "offset_ns": 10_000_000 if i % 600 == 599 else o}, t)
            self.assertLess(st["typical_ns"], ptp.TOLERANCE_NS)
            t += 2
        self.assertEqual((st["trouble"], seen), ({"day": 0, "last": None, "longest_s": 0}, []))

    def test_real_trouble_is_remembered_for_a_day(self):
        w, _, t = run(wobble(60))
        _, during, t2 = run([80_000_000 + 1000 * i for i in range(10)], watch=w, t=t)
        self.assertGreater(during["typical_ns"], ptp.TOLERANCE_NS)
        _, after, t3 = run(wobble(60), watch=w, t=t2)
        self.assertEqual(after["trouble"]["day"], 1)
        self.assertTrue(10 <= after["trouble"]["longest_s"] <= 40, after)
        self.assertTrue(t <= after["trouble"]["last"] - 1_798_000_000 <= t2)
        _, later, _ = run(wobble(5), watch=w, t=t3 + 86_500)
        self.assertEqual(later["trouble"]["day"], 0)

    def test_losing_the_hub_counts_and_starting_up_does_not(self):
        _, st, t = run(["LISTENING"] * 30 + wobble(30))
        self.assertEqual(st["trouble"]["day"], 0)
        w, _, t = run(wobble(30))
        _, st, _ = run(["LISTENING"] * 20 + wobble(10), watch=w, t=t)
        self.assertEqual(st["trouble"]["day"], 1)

    def test_a_corrected_date_is_not_trouble(self):
        w, _, t = run(wobble(30), wall=0)
        _, _, t = run(["LISTENING"] * 3, watch=w, t=t, wall=0)
        _, st, _ = run(wobble(30), watch=w, t=t, wall=1_798_000_000)
        self.assertEqual(st["trouble"]["day"], 0)

    def test_the_hub_has_no_error(self):
        _, st, _ = run(["MASTER"] * 10)
        self.assertEqual((st["typical_ns"], st["trouble"]["day"]), (0, 0))


class Creep(unittest.TestCase):
    def count(self, offsets):
        seen = []
        run(offsets, restart=lambda: seen.append(1))
        return len(seen)

    def test_a_hub_that_moved_is_followed_at_once(self):
        r = random.Random(2)
        for start, rate in ((2_000_000_000, 100), (-900_000_000, 97), (4_600_000_000, 45)):      # ns, ppm
            sign = 1 if start > 0 else -1
            slide = [start - sign * rate * 1000 * 2 * i + r.gauss(0, 15_000) for i in range(200)]
            self.assertEqual(self.count(wobble(60) + ["MASTER"] * 5 + slide), 1, (start, rate))        # once, then the cooldown
            missed = [None if i % 30 == 7 else o for i, o in enumerate(slide)]           # ptp4l did not answer
            self.assertEqual(self.count(wobble(60) + ["MASTER"] * 5 + missed), 1, (start, rate, "missed"))
            self.assertEqual(self.count(wobble(60) + slide), 0, "the hub was there all the time: a full network")

    def test_late_messages_are_not_a_moved_hub(self):
        r = random.Random(3)
        for lo, hi, n in ((70e6, 105e6, 33), (70e6, 105e6, 300), (1e6, 900e6, 300), (10e6, 10.2e6, 300)):
            self.assertEqual(self.count(wobble(60) + ["MASTER"] * 5 + [r.uniform(lo, hi) for _ in range(n)] + wobble(60)), 0, (lo, hi, n))

    def test_settling_after_a_long_burst_is_left_alone(self):
        self.assertEqual(self.count([max(6_400_000 - 200_000 * i, 0) + o for i, o in enumerate(wobble(200))]), 0)


class Update(unittest.TestCase):
    """install.sh on a machine that has the clock already: our own settings are renewed, anything else is left alone."""
    def keep(self, cfg, text):
        with open(os.path.join(ROOT, "install.sh")) as f:
            src = f.read()
        part = src[src.index('PTP_NEW=0\n'):src.index('  if [ "$PTP" = grandmaster ] || [ "$PTP" = backup ]')]
        with tempfile.TemporaryDirectory() as d:
            if text is not None:
                with open(os.path.join(d, cfg), "w") as f:
                    f.write(text)
            script = ('set -euo pipefail\nsudo() { "$@"; }\nrun() { "$@"; }\nsay() { :; }\nput() { cat > "$2"; }\n'
                      f'systemctl() {{ echo "ExecStart=/usr/sbin/ptp4l -f {d}/{cfg} -i eth0"; }}\nHERE="{ROOT}" PTP=keep PHC_IF=eth0\n'
                      + part.replace("/etc/linuxptp", d) + '\nfi\necho "$PTP_NEW"')
            r = subprocess.run(["bash", "-c", script], capture_output=True, text=True, timeout=20)
            self.assertEqual(r.returncode, 0, r.stderr)
            files = {}
            for n in os.listdir(d):
                with open(os.path.join(d, n)) as f:
                    files[n] = f.read()
            return r.stdout.strip(), files

    def test_old_settings_are_renewed_once(self):
        with open(os.path.join(ROOT, "ptp", "ptp4l-backup.cfg")) as f:
            new = f.read()
        n = "owl-aes67-backup.cfg"
        self.assertEqual(self.keep(n, "step_threshold 0.001\n"), ("1", {n: new, n + ".old": "step_threshold 0.001\n"}))
        self.assertEqual(self.keep(n, new), ("0", {n: new}))

    def test_someone_elses_settings_stay(self):
        self.assertEqual(self.keep("mine.cfg", "x\n"), ("0", {"mine.cfg": "x\n"}))


class Settings(unittest.TestCase):
    def test_followers_ride_through_late_messages(self):
        for f in ("backup", "follower"):
            with open(os.path.join(ROOT, "ptp", f"ptp4l-{f}.cfg")) as fh:
                cfg = dict(re.findall(r"^(\w+)\s+(\S+)$", fh.read(), re.M))
            self.assertEqual((cfg["step_threshold"], cfg["max_frequency"], cfg["first_step_threshold"]), ("5.0", "100000", "0.00002"), f)


if __name__ == "__main__":
    unittest.main()
