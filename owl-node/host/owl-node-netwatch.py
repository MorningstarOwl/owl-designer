#!/usr/bin/env python3
"""owl-node host helper (runs as root, outside the containers): bring a node's network back when it comes up without
one. Found 2026-12-02: sleepy-owl (Pi 5 on Wi-Fi) was rebooted while being moved and stayed off the network until
someone plugged a cable in; nothing on the node noticed, and its wake word and audio were gone all that time.

Every --interval seconds it asks: does the paired hub answer (a TCP connect to the hub's and the registry's ports from
/var/lib/owl-node/hub.json)? If not, does the default gateway answer a ping? Either one = this node's network works
(a hub that is down is not this node's problem: nothing is done). Neither, continuously:

  after --reconnect-s (120)   reconnect the media interface (Wi-Fi: radio off and on; nmcli device connect)
  after --restart-s   (300)   restart NetworkManager (or systemd-networkd / dhcpcd where that is what runs)
  after --reboot-s    (900)   reboot, at most --max-reboots (2) times in a row without the network coming back in
                              between; after that it goes round the first two steps again. --reboot-s 0: never reboot

What it saw and did is in /run/owl-node/netwatch.json and the journal (install.sh keeps the journal across reboots).

  owl-node-netwatch.py [--iface wlan0] [--interval 15] [--reconnect-s 120] [--restart-s 300] [--reboot-s 900]
                       [--max-reboots 2] [--once] [--dry-run]
"""
import argparse, json, os, re, shutil, socket, subprocess, tempfile, time
from urllib.parse import urlsplit

HUB_FILE = "/var/lib/owl-node/hub.json"
NODE_YAML = "/etc/owl-node/node.yaml"
STATE_FILE = "/var/lib/owl-node/netwatch.json"        # survives the reboot it may cause
STATUS_FILE = "/run/owl-node/netwatch.json"


def log(msg):
    print(f"owl-node-netwatch: {msg}", flush=True)


def write_json(path, data):
    d = os.path.dirname(path)
    try:
        os.makedirs(d, exist_ok=True)
        fd, tmp = tempfile.mkstemp(dir=d, prefix=".netwatch-")
        with os.fdopen(fd, "w") as f:
            json.dump(data, f)
        os.chmod(tmp, 0o644)
        os.replace(tmp, path)
    except OSError as e:
        log(f"cannot write {path}: {e}")


def read_json(path, default):
    try:
        with open(path) as f:
            return json.load(f)
    except (OSError, ValueError):
        return default


# ------------------------------------------------------------------------------------------------------- what to ask
def hub_targets(rec):
    """(host, port) pairs of the paired hub: its designer/dsp URL and its registry. Empty when not paired."""
    out = []
    for k, default in (("hub", 8361), ("registry", 8010)):
        u = urlsplit(str((rec or {}).get(k) or ""))
        if u.hostname:
            try:
                port = u.port or default
            except ValueError:
                port = default
            if (u.hostname, port) not in out:
                out.append((u.hostname, port))
    return out


def media_iface(text):
    """interfaces: {media: wlan0} (or a block form) in node.yaml -> 'wlan0'."""
    m = re.search(r"^\s*(?:interfaces:\s*\{[^}]*?\bmedia:\s*|media:\s*)\"?([A-Za-z0-9_.:-]+)", text or "", re.M)
    return m.group(1) if m else None


def default_gateway(route_text):
    """`ip -4 route show default` -> the first gateway, or None (no default route: the usual way a lost Wi-Fi shows)."""
    m = re.search(r"^default via (\S+)", route_text or "", re.M)
    return m.group(1) if m else None


def tcp_ok(host, port, timeout=3):
    try:
        with socket.create_connection((host, port), timeout=timeout):
            return True
    except OSError:
        return False


def ping_ok(host, timeout=2):
    try:
        return subprocess.run(["ping", "-c", "1", "-W", str(timeout), host], capture_output=True, timeout=timeout + 3).returncode == 0
    except (OSError, subprocess.TimeoutExpired):
        return False


def probe():
    """-> {hub: bool|None (None: not paired), gateway: str|None, gateway_ok: bool}"""
    targets = hub_targets(read_json(HUB_FILE, None))
    hub = any(tcp_ok(h, p) for h, p in targets) if targets else None
    try:
        routes = subprocess.run(["ip", "-4", "route", "show", "default"], capture_output=True, text=True, timeout=5).stdout
    except (OSError, subprocess.TimeoutExpired):
        routes = ""
    gw = default_gateway(routes)
    return {"hub": hub, "gateway": gw, "gateway_ok": bool(gw) and not hub and ping_ok(gw)}


# ---------------------------------------------------------------------------------------------------- what to do
def decide(state, now, seen, a):
    """One step of the watchdog. state (persisted): {offline_since, step, reboots}; seen: probe(). -> action or None:
    'reconnect', 'restart', 'reboot'. Pure, so the tests drive it with a clock."""
    online = bool(seen.get("hub")) or bool(seen.get("gateway_ok"))
    if online:
        if state.get("offline_since") is not None:
            log(f"network back after {now - state['offline_since']:.0f} s")
        state.update(offline_since=None, step=0, reboots=0)
        return None
    if state.get("offline_since") is None:
        state.update(offline_since=now, step=0)
        log("no network: neither the hub nor the gateway answers" if seen.get("hub") is not None
            else "no network: the gateway does not answer (not paired with a hub)")
    gone = now - state["offline_since"]
    step = state.get("step", 0)
    if step < 1 and gone >= a.reconnect_s:
        state["step"] = 1
        return "reconnect"
    if step < 2 and gone >= a.restart_s:
        state["step"] = 2
        return "restart"
    if step < 3 and a.reboot_s and gone >= a.reboot_s:
        if state.get("reboots", 0) < a.max_reboots:
            state["step"] = 3
            state["reboots"] = state.get("reboots", 0) + 1
            return "reboot"
        log(f"still no network after {state['reboots']} reboot(s): not rebooting again; reconnecting every "
            f"{a.reboot_s:.0f} s until it comes back")
        state.update(offline_since=now, step=0)
    return None


def run(cmd, dry):
    log(("would run: " if dry else "run: ") + " ".join(cmd))
    if dry:
        return
    try:
        r = subprocess.run(cmd, capture_output=True, text=True, timeout=60)
        if r.returncode:
            log(f"  -> exit {r.returncode}: {(r.stderr or r.stdout).strip()[:200]}")
    except (OSError, subprocess.TimeoutExpired) as e:
        log(f"  -> {e}")


def act(action, iface, dry):
    nm = shutil.which("nmcli") is not None
    wifi = bool(iface) and (os.path.isdir(f"/sys/class/net/{iface}/wireless") or iface.startswith("wl"))
    if action == "reconnect":
        if nm and wifi:
            run(["nmcli", "radio", "wifi", "off"], dry)
            time.sleep(0 if dry else 3)
            run(["nmcli", "radio", "wifi", "on"], dry)
            time.sleep(0 if dry else 5)
        if nm and iface:
            run(["nmcli", "device", "connect", iface], dry)
        elif iface:
            run(["ip", "link", "set", iface, "down"], dry)
            run(["ip", "link", "set", iface, "up"], dry)
    elif action == "restart":
        for unit in ("NetworkManager", "systemd-networkd", "dhcpcd"):
            if subprocess.run(["systemctl", "is-active", "-q", unit]).returncode == 0:
                run(["systemctl", "restart", unit], dry)
                break
        else:
            log("no network service to restart (NetworkManager, systemd-networkd, dhcpcd)")
    elif action == "reboot":
        run(["systemctl", "reboot"], dry)


def main():
    ap = argparse.ArgumentParser(description=__doc__, formatter_class=argparse.RawDescriptionHelpFormatter)
    ap.add_argument("--iface", help="the media interface (default: from node.yaml)")
    ap.add_argument("--interval", type=float, default=15)
    ap.add_argument("--reconnect-s", type=float, default=120)
    ap.add_argument("--restart-s", type=float, default=300)
    ap.add_argument("--reboot-s", type=float, default=900)
    ap.add_argument("--max-reboots", type=int, default=2)
    ap.add_argument("--once", action="store_true")
    ap.add_argument("--dry-run", action="store_true")
    a = ap.parse_args()
    try:
        iface = a.iface or media_iface(open(NODE_YAML).read())
    except OSError:
        iface = a.iface
    state = read_json(STATE_FILE, {}) or {}
    state.update(offline_since=None, step=0)       # a fresh start (boot) waits the full times again
    log(f"watching (media {iface or '?'}, reconnect {a.reconnect_s:.0f} s, restart {a.restart_s:.0f} s, "
        f"reboot {a.reboot_s:.0f} s{' (never)' if not a.reboot_s else ''}, reboots in a row so far {state.get('reboots', 0)})")
    saved = state.get("reboots", 0)
    while True:
        now = time.time()
        seen = probe()
        action = decide(state, now, seen, a)
        if state.get("reboots", 0) != saved:              # only when it changes: this is an SD card
            saved = state.get("reboots", 0)
            write_json(STATE_FILE, {"reboots": saved})
        write_json(STATUS_FILE, dict(seen, time=now, iface=iface, offline_since=state.get("offline_since"),
                                     step=state.get("step", 0), reboots=state.get("reboots", 0), action=action))
        if action:
            log(f"offline {now - state['offline_since']:.0f} s: {action}")
            act(action, iface, a.dry_run)
        if a.once:
            break
        time.sleep(a.interval)


if __name__ == "__main__":
    main()
