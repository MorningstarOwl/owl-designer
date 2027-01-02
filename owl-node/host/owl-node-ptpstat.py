#!/usr/bin/env python3
"""owl-node host helper (runs as root, outside the container): ptp4l's own view of the clock, every 2 s, as
/run/owl-node/ptp.json for the agent (NMOS clock 'locked' + gmid, the Routing page's PTP badge).

pmc needs root, and Ubuntu's ptp4l AppArmor profile only lets ptp4l answer clients bound under /run/phc2sys.*,
so pmc binds /run/phc2sys.owlnode (N1 finding). Keeping this on the host keeps the container unprivileged.

It also watches the clock over time (class Watch):
  typical_ns   the median error of the last 10 s. One late message does not change it.
  trouble      how often in the last 24 h the clock was off or its messages were held up for 10 s or more.
  Durations use the monotonic clock: a Pi without a clock battery boots with an old time that NTP then corrects.
  a follower that creeps back from a real difference (the hub restarted and its clock moved by less than
  step_threshold) is put right at once by restarting ptp4l; creeping at 100 ppm could take hours.

  owl-node-ptpstat.py [--uds /var/run/ptp4l] [--out /run/owl-node/ptp.json] [--interval 2] [--once]
"""
import argparse, collections, json, os, re, statistics, subprocess, tempfile, time


def query(uds):
    cmd = ["pmc", "-u", "-b", "0", "-i", "/run/phc2sys.owlnode", "-s", uds,
           "GET PORT_DATA_SET", "GET TIME_STATUS_NP", "GET PARENT_DATA_SET"]
    out = subprocess.run(cmd, capture_output=True, text=True, timeout=5).stdout
    f = dict(re.findall(r"^\s+(\w+)\s+(\S+)\s*$", out, re.M))
    if "portState" not in f:
        return {"time": time.time(), "error": "ptp4l did not answer pmc", "port_state": None}
    gm = f.get("gmIdentity") or f.get("grandmasterIdentity")
    try:
        off = int(float(f.get("master_offset", "0")))
    except ValueError:
        off = None
    return {"time": time.time(), "port_state": f["portState"], "offset_ns": off,
            "gm": gm, "gm_present": f.get("gmPresent") == "true",
            "steps_removed": int(f.get("stepsRemoved", 0) or 0) if f.get("stepsRemoved", "0").isdigit() else None,
            "clock_class": f.get("gm.ClockClass") or f.get("grandmasterClockClass")}


class Watch:
    """The clock over time. add() takes one status every 2 s and returns it with typical_ns and trouble."""
    OFF_NS = 100_000          # like owlnode/ptp.py TOLERANCE_NS
    TYPICAL_S = 10
    SHORT_S = 10              # shorter trouble is not worth telling
    CREEP_S = 180
    CREEP_MIN_NS = 5_000_000  # below this it is back by itself within a minute
    COOLDOWN_S = 900

    def __init__(self, restart=None):
        self.samples = collections.deque()          # (time, port state, offset)
        self.restart, self.last_restart = restart, None
        self.bad_since = None
        self.episodes = collections.deque()         # (start, end)
        self.followed = False                       # nothing counts before the clock was right once
        self.hub_lost, self.gm = True, None         # since it was last right: was the hub away, or another one?

    def add(self, st, now=None):
        now = time.monotonic() if now is None else now
        if st.get("port_state") not in ("SLAVE", "UNCALIBRATED", None) or st.get("gm") not in (self.gm, None):
            self.hub_lost = True
        self.gm = st.get("gm") or self.gm
        self.samples.append((now, st.get("port_state"), st.get("offset_ns")))
        while self.samples and now - self.samples[0][0] > self.CREEP_S + 10:
            self.samples.popleft()
        recent = [s for s in self.samples if now - s[0] <= self.TYPICAL_S]
        offs = [abs(o) for _, state, o in recent if state in ("SLAVE", "UNCALIBRATED") and o is not None]
        typical = int(statistics.median(offs)) if offs else None
        leads = st.get("port_state") == "MASTER"
        good = leads or (any(s[1] == "SLAVE" for s in recent) and typical is not None and typical <= self.OFF_NS)
        if good and not leads:
            self.hub_lost = False
        self._episode(now, good)
        if self._creeping(now):
            self.last_restart = now
            self.samples.clear()
            if self.restart:
                self.restart()
        return dict(st, typical_ns=0 if leads else typical, trouble=self._trouble(now, st["time"] - now))

    def _episode(self, now, good):
        if good:
            if self.bad_since is not None and now - self.bad_since >= self.SHORT_S:
                self.episodes.append((self.bad_since, now))
            self.bad_since, self.followed = None, True
        elif self.followed and self.bad_since is None:
            self.bad_since = now
        while self.episodes and now - self.episodes[0][1] > 86400:
            self.episodes.popleft()

    def _trouble(self, now, wall):
        eps = list(self.episodes)
        if self.bad_since is not None and now - self.bad_since >= self.SHORT_S:
            eps.append((self.bad_since, now))
        return {"day": len(eps), "last": eps[-1][0] + wall if eps else None, "longest_s": round(max((b - a for a, b in eps), default=0))}

    def _creeping(self, now):
        """A steady slide towards zero at the servo's top speed after the hub was away: the clocks really differ. Late
        messages scatter, and an evenly full network (which slides too) does not make the hub disappear."""
        if not self.hub_lost or self.last_restart is not None and now - self.last_restart < self.COOLDOWN_S:
            return False
        s = [x for x in self.samples if now - x[0] <= self.CREEP_S]
        if len(s) < 60 or now - s[0][0] < self.CREEP_S * 0.9 or any(x[1] not in ("SLAVE", None) for x in s):
            return False
        full = len(s)
        s = [x for x in s if x[1] and x[2] is not None]                 # ptp4l does not answer every question
        if len(s) < 0.9 * full:
            return False
        offs = [x[2] for x in s]
        if min(abs(o) for o in offs) < self.CREEP_MIN_NS or min(offs) * max(offs) < 0:
            return False
        third = len(s) // 3
        t0, t1 = (statistics.median(x[0] for x in part) for part in (s[:third], s[-third:]))
        o0, o1 = (statistics.median(x[2] for x in part) for part in (s[:third], s[-third:]))
        slope = (o1 - o0) / (t1 - t0)                                   # ns per s = ppb
        if slope * o0 > 0 or not 30_000 <= abs(slope) <= 200_000:
            return False
        return statistics.median(abs(o - (o0 + slope * (t - t0))) for t, _, o in s) < 500_000


def restart_ptp4l():
    print("the clock differs from the hub's and would take long to creep back: restarting owl-ptp4l", flush=True)
    subprocess.run(["systemctl", "try-restart", "--no-block", "owl-ptp4l.service"], timeout=10)


def main():
    ap = argparse.ArgumentParser(description=__doc__, formatter_class=argparse.RawDescriptionHelpFormatter)
    ap.add_argument("--uds", default="/var/run/ptp4l")
    ap.add_argument("--out", default="/run/owl-node/ptp.json")
    ap.add_argument("--interval", type=float, default=2)
    ap.add_argument("--once", action="store_true")
    a = ap.parse_args()
    watch = Watch(restart_ptp4l)
    while True:
        try:
            st = query(a.uds)
        except Exception as e:
            st = {"time": time.time(), "error": str(e), "port_state": None}
        if a.once:
            print(json.dumps(st))
            return
        try:
            st = watch.add(st)
        except Exception as e:              # the plain status matters more than the history
            print(f"clock history: {e}", flush=True)
        d = os.path.dirname(a.out)
        os.makedirs(d, exist_ok=True)
        fd, tmp = tempfile.mkstemp(dir=d, prefix=".ptp-")
        with os.fdopen(fd, "w") as fh:
            json.dump(st, fh)
        os.chmod(tmp, 0o644)
        os.replace(tmp, a.out)
        time.sleep(a.interval)


if __name__ == "__main__":
    main()
