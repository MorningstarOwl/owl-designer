"""What PipeWire says about the audio role's own streams, without a socket of ours: a stream stuck in the graph, and a
unicast receiver that gets nothing.

Stalled (2026-12-05, the hub's unicast sender to Sleepy-Owl): PipeWire still called aes67-tx-livingroom "running", with
no error, but at every graph cycle the driver found it unfinished: pw-top's ERR for it rose by one per cycle (~375/s at
128 frames), WAIT showed no wake-up, and it sent nothing. The sibling sender in the same graph group kept ERR at 0. ERR
is the node's xrun count kept by the daemon: it survives pw-top and starts again at 0 only for a new node, so a
`pw-top -b` at any moment reads it. Trend decides "stalled": ERR rose at every one of STALL_SAMPLES consecutive samples,
by at least STALL_ERR_PER_S a second each time. An xrun burst (one rise, then flat) or a trickle of xruns is not.

No packets (a unicast receiver: the wire monitor cannot watch it, because a second socket on its port would take packets
away from PipeWire's). PipeWire's rtp-source (1.6) says so twice, both seen on 2026-12-05 and in a test daemon:
  - it logs "error while finishing IGMP recovery for 0.0.0.0" (an error: always in the log) each time it went
    igmp.deadline.sec (30 s) + igmp.check.interval.sec (5 s) without a packet: first ~35-40 s into the silence, then
    every 35 s, never while packets arrive;
  - its node property rtp.receiving turns false when a standby round (every 120 s) saw nothing, so 2-4 min into the
    silence, and true again at the next packet.
NoPackets combines them: the log line says it early, the property keeps saying it if a PipeWire stops logging the line.
"""
import subprocess, threading, time

SAMPLE_EVERY_S = 5.0
STALL_ERR_PER_S = 20      # a stalled node at 128 frames: ~375/s; a healthy one: 0, a few after a hiccup
STALL_SAMPLES = 3         # rising at each of 3 consecutive samples: ~10 s at SAMPLE_EVERY_S
IGMP_FAIL = "error while finishing IGMP recovery"
NO_PACKETS_HOLD_S = 45    # the rtp-source repeats IGMP_FAIL every ~35 s while nothing arrives


def parse_top(text):
    """`pw-top -b` output -> {node name: {"id", "state", "wait", "err"}}, from its last block (the first one has no
    measurements yet). Columns: S ID QUANT RATE WAIT BUSY W/Q B/Q ERR [FORMAT] NAME (followers: "+ NAME")."""
    blocks, cur = [], None
    for line in text.splitlines():
        f = line.split()
        if f[:2] == ["S", "ID"]:
            cur = {}
            blocks.append(cur)
        elif cur is not None and len(f) >= 10 and f[1].isdigit() and f[8].isdigit():
            cur[f[-1]] = {"id": int(f[1]), "state": f[0], "wait": f[4], "err": int(f[8])}
    return blocks[-1] if blocks else {}


def top(timeout=5.0):
    """One `pw-top -b -n 2` against the daemon PIPEWIRE_RUNTIME_DIR names -> parse_top(), or None (no pw-top, no
    profiler module in the daemon, no answer)."""
    try:
        r = subprocess.run(["pw-top", "-b", "-n", "2"], capture_output=True, text=True, timeout=timeout)
    except (OSError, subprocess.SubprocessError):
        return None
    return parse_top(r.stdout) or None


class Sampler(threading.Thread):
    """pw-top every SAMPLE_EVERY_S, off the caller's loop (on an idle graph it takes a second): .last = (time, nodes),
    nodes {} while there is no answer."""

    def __init__(self, every=SAMPLE_EVERY_S, fn=top):
        super().__init__(daemon=True, name="graphstat")
        self.every, self.fn, self.last = every, fn, (None, {})

    def run(self):
        while True:
            t0 = time.time()
            try:
                nodes = self.fn()
            except Exception:
                nodes = None
            self.last = (time.time(), nodes or {})
            time.sleep(max(0.5, self.every - (time.time() - t0)))


class Trend:
    """One node's ERR across consecutive samples. feed() -> True while it is stalled; since = the first sample of the
    stalled run."""

    def __init__(self):
        self.hist, self.since = [], None

    def feed(self, t, err):
        """A sample: its time and the node's ERR (None: the node is not in the sample). The same sample twice counts
        once; a lower count is a new node (recreated), whose history starts again."""
        if err is None:
            self.hist, self.since = [], None
            return False
        if self.hist and t <= self.hist[-1][0]:
            return self.since is not None
        if self.hist and err < self.hist[-1][1]:
            self.hist, self.since = [], None
        self.hist = (self.hist + [(t, err)])[-STALL_SAMPLES:]
        h = self.hist
        stalled = len(h) == STALL_SAMPLES and all(
            b[1] > a[1] and b[1] - a[1] >= STALL_ERR_PER_S * (b[0] - a[0]) for a, b in zip(h, h[1:]))
        if not stalled:
            self.since = None
        elif self.since is None:
            self.since = h[0][0]
        return stalled

    @property
    def stalled(self):
        return self.since is not None

    def info(self):
        h = self.hist
        rate = round((h[-1][1] - h[-2][1]) / max(h[-1][0] - h[-2][0], 1e-3), 1) if len(h) >= 2 else None
        return {"err": h[-1][1] if h else None, "err_per_s": rate, "stalled": self.stalled,
                "stalled_s": round(h[-1][0] - self.since) if self.since is not None else 0}


class NoPackets:
    """An rtp-source's log lines and its rtp.receiving property -> whether nothing arrives (see the module doc)."""

    def __init__(self):
        self.first = self.last = None
        self.count = 0
        self.receiving = None                    # the node's rtp.receiving (True / False), None: not known

    def line(self, text, now=None):
        if IGMP_FAIL not in text:
            return False
        now = time.time() if now is None else now
        if self.last is None or now - self.last > NO_PACKETS_HOLD_S:
            self.first = now                     # a new quiet stretch
        self.last = now
        self.count += 1
        return True

    def info(self, now=None):
        now = time.time() if now is None else now
        logged = self.last is not None and now - self.last <= NO_PACKETS_HOLD_S
        return {"no_packets": logged or self.receiving is False, "rtp_receiving": self.receiving,
                "no_packets_log_s": round(now - self.first) if logged else 0, "igmp_fail_lines": self.count}
