#!/usr/bin/env python3
"""Bridge between the Nyx Voice PE's control port and parliament's Nyx. Standard library only.

  ring   follows the living room satellite's state from the hub engine (listening, thinking, speaking),
         thinking and the volume arc in their own colour (hot pink) rather than the listening violet
  dial   steps the Voice PE speaker's PipeWire volume and shows it on the ring
  button tap = talk to Nyx (the same push-to-talk as tapping the avatar)
  night  dims the ring in the avatar's night window

    nyx-pe-bridge.py                 run (finds /dev/serial/by-id/*Nyx_Voice_PE*)
    nyx-pe-bridge.py --send 'led think'   one command, print the replies for a second

Environment: NYX_PE_ENGINE (127.0.0.1:8362), NYX_PE_SATELLITE (empty = the primary), NYX_PE_AVATAR_DIR
(/home/grace/owl-avatar, for its VoiceFeed client), NYX_PE_STEP (volume % per detent, 3), NYX_PE_NIGHT
(defaults to OWL_AVATAR_NIGHT or 22:00-07:00), NYX_PE_BRIGHT_DAY / NYX_PE_BRIGHT_NIGHT (60 / 8).
"""
import argparse, glob, json, os, re, select, subprocess, sys, termios, threading, time, urllib.request

ENGINE = os.environ.get("NYX_PE_ENGINE", "127.0.0.1:8362")
SATELLITE = os.environ.get("NYX_PE_SATELLITE", "") or None
AVATAR_DIR = os.environ.get("NYX_PE_AVATAR_DIR", "/home/grace/owl-avatar")
STEP = int(os.environ.get("NYX_PE_STEP", "3"))
# the speaker the dial turns: part of a PipeWire sink name (the Voice PE's own speaker unless set)
SINK = os.environ.get("NYX_PE_SINK", "Nyx_Voice_PE")
NIGHT = os.environ.get("NYX_PE_NIGHT") or os.environ.get("OWL_AVATAR_NIGHT") or "22:00-07:00"
BRIGHT_DAY = int(os.environ.get("NYX_PE_BRIGHT_DAY", "60"))
BRIGHT_NIGHT = int(os.environ.get("NYX_PE_BRIGHT_NIGHT", "8"))
# Thinking and the volume arc get their own ring colour (hot pink) so those two states never look like listening.
# Empty string keeps the firmware default, i.e. the ring colour everywhere.
ACCENT = os.environ.get("NYX_PE_ACCENT", "255 20 147")

LED_FOR_STATE = {"listening": "listen", "processing": "think", "responding": "speak"}


def log(*a):
    print(time.strftime("%H:%M:%S"), *a, flush=True)


def find_port():
    ports = sorted(glob.glob("/dev/serial/by-id/*Nyx_Voice_PE*"))
    return ports[0] if ports else None


class Port:
    """The CDC-ACM line protocol (see firmware/main/ctrl.c)."""

    def __init__(self, path):
        self.fd = os.open(path, os.O_RDWR | os.O_NOCTTY | os.O_NONBLOCK)
        attrs = termios.tcgetattr(self.fd)
        attrs[0] = attrs[1] = attrs[3] = 0          # raw: no input/output/local processing
        attrs[2] = termios.CS8 | termios.CREAD | termios.CLOCAL
        termios.tcsetattr(self.fd, termios.TCSANOW, attrs)
        termios.tcflush(self.fd, termios.TCIFLUSH)
        self.buf = b""
        self.wlock = threading.Lock()

    def send(self, line):
        with self.wlock:
            os.write(self.fd, (line + "\n").encode())

    def lines(self, timeout):
        """Yields complete lines received within `timeout` seconds (raises OSError when the device goes away)."""
        end = time.time() + timeout
        while True:
            left = end - time.time()
            if left <= 0:
                return
            r, _, _ = select.select([self.fd], [], [], left)
            if not r:
                return
            try:
                data = os.read(self.fd, 4096)
            except BlockingIOError:
                continue  # another reader (nyx-pe-bridge --send) took the bytes first
            if not data:
                raise OSError("device closed")
            self.buf += data
            while b"\n" in self.buf:
                line, self.buf = self.buf.split(b"\n", 1)
                yield line.decode(errors="replace").strip()

    def close(self):
        try:
            os.close(self.fd)
        except OSError:
            pass


# ---------------------------------------------------------------- PipeWire volume

def pw_sink():
    """The PipeWire sink the dial turns (the first whose name contains SINK), or None."""
    try:
        out = subprocess.run(["pactl", "list", "short", "sinks"], capture_output=True, text=True, timeout=5).stdout
    except (OSError, subprocess.SubprocessError):
        return None
    for line in out.splitlines():
        f = line.split("\t")
        if len(f) > 1 and SINK in f[1]:
            return f[1]
    return None


def pw_volume(sink):
    out = subprocess.run(["pactl", "get-sink-volume", sink], capture_output=True, text=True, timeout=5).stdout
    m = re.search(r"(\d+)%", out)
    return int(m.group(1)) if m else None


def pw_step(sink, delta):
    vol = pw_volume(sink)
    if vol is None:
        return None
    vol = max(0, min(100, vol + delta))
    subprocess.run(["pactl", "set-sink-volume", sink, f"{vol}%"], timeout=5)
    return vol


# ---------------------------------------------------------------- the engine

def stop_ringing():
    """Stops every looping sound on the hub (an alarm ringing); returns the blocks stopped."""
    base = f"http://{ENGINE}/api/dsp"
    try:
        with urllib.request.urlopen(f"{base}/sounds", timeout=3) as r:
            playing = json.load(r).get("playing") or {}
    except (OSError, ValueError):
        return []
    stopped = []
    for blk, st in playing.items():
        if not st.get("loop"):
            continue
        req = urllib.request.Request(f"{base}/controls/set", method="POST",
                                     data=json.dumps({"key": f"{blk}.stop", "source": "voice-pe-button"}).encode(),
                                     headers={"Content-Type": "application/json"})
        try:
            urllib.request.urlopen(req, timeout=3).close()
            stopped.append(blk)
        except OSError as e:
            log(f"stop {blk}: {e}")
    return stopped

def voice_feed():
    if AVATAR_DIR not in sys.path:
        sys.path.insert(0, AVATAR_DIR)
    try:
        from owl_avatar.feed import VoiceFeed
    except ImportError as e:
        log(f"no VoiceFeed ({e}): the ring won't follow Nyx and the button can't talk")
        return None
    host, _, port = ENGINE.partition(":")
    feed = VoiceFeed(host or "127.0.0.1", int(port or 8362), satellite=SATELLITE, log=lambda *a: log("engine:", *a))
    feed.start()
    return feed


def is_night(now=None):
    try:
        a, b = NIGHT.split("-")
        t = time.localtime(now)
        m = t.tm_hour * 60 + t.tm_min
        s = int(a[:2]) * 60 + int(a[3:5])
        e = int(b[:2]) * 60 + int(b[3:5])
        return (s <= m < e) if s < e else (m >= s or m < e)
    except ValueError:
        return False


# ---------------------------------------------------------------- main loop

def serve(port, feed):
    sink = None
    last_led = None
    last_bri = None
    last_accent = None
    while True:
        for line in port.lines(0.1):
            if line.startswith("#"):
                log("pe", line[1:].strip())
            elif line.startswith("hello"):
                log("pe", line)
                last_led = last_bri = last_accent = None   # a fresh boot: re-send everything
            elif line.startswith("dial "):
                sink = sink or pw_sink()
                if sink:
                    vol = pw_step(sink, int(line.split()[1]) * STEP)
                    if vol is not None:
                        port.send(f"vol {vol}")
                    log("pe", line, "-> volume", vol)
            elif line == "btn down":
                stopped = stop_ringing()
                if stopped:
                    log("pe", line, "-> stopped", ", ".join(stopped))
                    continue
                log("pe", line, "-> push-to-talk")
                if feed and not feed.send_ptt():
                    log("push-to-talk: engine not reachable")
            elif line.startswith(("mute ", "jack ", "btn ", "stats", "pong")):
                log("pe", line)
        st, connected = feed.snapshot() if feed else ({}, False)
        if ACCENT and ACCENT != last_accent:
            port.send(f"accent {ACCENT}")
            last_accent = ACCENT
        led = LED_FOR_STATE.get(st.get("state"), "idle") if connected else "idle"
        if led != last_led:
            port.send(f"led {led}")
            last_led = led
        bri = BRIGHT_NIGHT if is_night() else BRIGHT_DAY
        if bri != last_bri:
            port.send(f"bri {bri}")
            last_bri = bri


def main():
    ap = argparse.ArgumentParser(description=__doc__, formatter_class=argparse.RawDescriptionHelpFormatter)
    ap.add_argument("--send", help="send one command and print the replies for a second")
    ap.add_argument("--port", help="the serial device (default: found by id)")
    a = ap.parse_args()

    if a.send:
        path = a.port or find_port()
        if not path:
            sys.exit("no Nyx Voice PE found")
        p = Port(path)
        p.send(a.send)
        try:
            for line in p.lines(1.0):
                print(line)
        except OSError:
            pass  # the device left (reboot, bootloader)
        return

    feed = voice_feed()
    while True:
        path = a.port or find_port()
        if not path:
            time.sleep(2)
            continue
        try:
            port = Port(path)
        except OSError as e:
            log(f"open {path}: {e}")
            time.sleep(2)
            continue
        log(f"connected to {path}")
        try:
            port.send("info")
            serve(port, feed)
        except OSError as e:
            log(f"lost the Voice PE: {e}")
        finally:
            port.close()
        time.sleep(1)


if __name__ == "__main__":
    main()
