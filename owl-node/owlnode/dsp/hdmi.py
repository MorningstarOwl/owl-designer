"""The TV on this machine's HDMI: what it calls itself, and which of its inputs the cable is in. Both are in the EDID, the
block of data every TV hands out over the cable; the input is the first digit of the address it gives us for CEC (2.0.0.0:
input 2, also with a receiver in between). Nothing is sent to the TV, and it may be on standby.

On the node: Tv.look() goes into the dsp role's status; kit/join.sh runs this file by itself (so: no imports of ours).
On the hub: match_input() and suggest() turn that into what Home Assistant calls the same input and the same TV."""
import glob, json, os, re, sys, time

DRM = "/sys/class/drm"
PROGRAMS = "screen.json"            # in the state directory; screen/install.sh writes it: what it has set up on this machine
LOOK_S = 5


def parse(edid):
    """{name, input} of an EDID; either may be None. None when it is not one."""
    if len(edid) < 128 or edid[:8] != b"\x00\xff\xff\xff\xff\xff\xff\x00":
        return None
    name = port = None
    for i in (54, 72, 90, 108):                                     # the descriptors; fc = the display's name
        d = edid[i:i + 18]
        if d[:3] == b"\0\0\0" and d[3] == 0xFC:
            name = clean(d[5:18].split(b"\n")[0].decode("ascii", "replace"))
    for start in range(128, len(edid) - 127, 128):
        ext = edid[start:start + 128]
        if ext[0] != 2:                                             # only CTA-861 blocks carry HDMI's own data
            continue
        i, end = 4, min(ext[2], 127)
        while i < end:
            tag, n = ext[i] >> 5, ext[i] & 31
            if tag == 3 and n >= 5 and ext[i + 1:i + 4] == b"\x03\x0c\x00" and i + 5 < 128:
                port = port or ext[i + 4] >> 4 or None
            i += 1 + n
    return {"name": name if re.search("[A-Za-z]", name or "") else None, "input": port}       # some TVs give a part number: no name to people


def clean(s, n=60):
    return re.sub(r"[^\x20-\x7e]", "", str(s or "")).strip()[:n]


def connected(drm=DRM):
    """The first HDMI output something is plugged into: {output, name, input}, or None."""
    for d in sorted(glob.glob(os.path.join(glob.escape(drm), "card*-HDMI-*"))):
        try:
            with open(os.path.join(d, "status")) as f:
                if f.read().strip() != "connected":
                    continue
            with open(os.path.join(d, "edid"), "rb") as f:
                e = parse(f.read(4096)) or {"name": None, "input": None}
        except OSError:
            continue
        return dict(e, output=os.path.basename(d).split("-", 1)[1])
    return None


def programs(state_dir):
    """What screen/install.sh set up here: {sink, moonlight, phones, jellyfin}, or None."""
    try:
        with open(os.path.join(state_dir, PROGRAMS)) as f:
            p = json.load(f)
        return {"sink": str(p["sink"]), **{k: p.get(k) is True for k in ("moonlight", "phones", "jellyfin")}}
    except (OSError, ValueError, KeyError, TypeError):
        return None


class Tv:
    """Looked at again every few seconds: the hub asks for the status twice a second."""

    def __init__(self, state_dir, drm=DRM, clock=time.monotonic):
        self.state_dir, self.drm, self.clock, self.at, self.seen = state_dir, drm, clock, None, None

    def look(self):
        if self.at is None or self.clock() - self.at >= LOOK_S:
            self.seen = {"connected": connected(self.drm), "programs": programs(self.state_dir)}
            self.at = self.clock()
        return self.seen


# ---------------------------------------------------------------- on the hub
def reported(status):
    """A node's `tv` as the hub uses it: {connected, programs} with nothing in it but what belongs there; None from a node
    that does not say (owl-node before this)."""
    t = (status or {}).get("tv")
    if not isinstance(t, dict):
        return None
    c, p = t.get("connected"), t.get("programs")
    if isinstance(c, dict):
        n = c.get("input")
        c = {"output": clean(c.get("output"), 20), "name": clean(c.get("name")) or None,
             "input": n if isinstance(n, int) and not isinstance(n, bool) and 0 < n < 16 else None}
    else:
        c = None
    if isinstance(p, dict) and re.fullmatch(r"[a-z0-9-]{1,30}", str(p.get("sink"))):
        p = {"sink": p["sink"], **{k: p.get(k) is True for k in ("moonlight", "phones", "jellyfin")}}
    else:
        p = None
    return {"connected": c, "programs": p}


def match_input(inputs, n):
    """What Home Assistant calls input n: "HDMI 2", also with the space Roku uses or an "(eARC)" behind it. None when none
    or more than one says so (an input that was given a name of its own)."""
    hits = [s for s in inputs or [] if isinstance(s, str) and n and re.match(rf"hdmi[\s_-]*{int(n)}(?!\d)", s, re.I)]
    return hits[0] if len(hits) == 1 else None


def suggest(tvs, name):
    """The TV of Home Assistant's that this must be, or None: the only one that is free, or the only free one whose name
    shares a word with what the TV calls itself. tvs: [{entity, name, inputs, used_by}]"""
    free = [t for t in tvs if not t["used_by"] and t["inputs"]] or [t for t in tvs if not t["used_by"]]
    if len(free) == 1:
        return free[0]["entity"]
    words = lambda s: {w for w in re.findall(r"[a-z0-9]{2,}", str(s or "").lower())} - {"tv", "hdmi", "the", "smart"}      # noqa: E731
    hits = [t for t in free if words(t["name"]) & words(name)]
    return hits[0]["entity"] if len(hits) == 1 else None


if __name__ == "__main__":          # kit/join.sh: the TV's name on one line, or nothing and 1
    it = connected()
    print((it["name"] or "a TV") if it else "")
    sys.exit(0 if it else 1)
