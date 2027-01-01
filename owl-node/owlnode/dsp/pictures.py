"""Which TV shows what, as a table: the Video grid of the Network page. Pure functions on a design.

The rows are the Screen blocks, the columns whatever has a picture (Computer blocks, cameras, and other Screens). Routing a source to a
screen makes it that screen's resting picture, with Show on Automatic: a phone or a Jellyfin film still takes over for as long as it lasts.
The wire is added when it is missing and kept afterwards, so the canvas shows every source a TV has had."""
import copy

from . import screen as V

PICTURE = {"computer": "picture", "rtsp": "video", "screen": "picture"}       # engine: the output that carries its picture


class RouteError(ValueError):
    """Why a source cannot go to a screen, in words for people."""


def _block(design, bid):
    return next((b for b in design.get("blocks") or [] if isinstance(b, dict) and b.get("id") == bid), None)


def _engine(types, b):
    bt = types.get(b.get("type")) if b else None
    return bt.engine if bt else None


def _label(types, b):
    return b.get("label") or types[b["type"]].label


def inputs(design, types, bid):
    """{picture input: source block} of a Screen, in the inputs' order."""
    by = {}
    for w in design.get("wires") or []:
        to, src = str(w.get("to")).rsplit("|", 1), str(w.get("from")).rsplit("|", 1)
        if to[0] == bid and to[-1] in V.INPUTS and _engine(types, _block(design, src[0])) in PICTURE:
            by.setdefault(to[-1], src[0])
    return {i: by[i] for i in V.INPUTS if i in by}


def refusal(design, types, bid, source):
    """Why this screen cannot show this source, or None. The compiler refuses the same wires."""
    b = _block(design, source)
    e = _engine(types, b)
    if e not in PICTURE:
        return "it has no picture"
    p, name = types[b["type"]].coerce(b.get("params")), _label(types, b)
    if source == bid:
        return "a TV cannot show itself"
    if e == "computer" and not p["address"]:
        return f"{name} has no address yet"
    if e == "rtsp" and not (p["url"] and p["video"]):
        return f"{name} has no link yet, or its video is off"
    wired = inputs(design, types, bid)
    if source in wired.values():
        return None
    if e == "screen":
        if any(_engine(types, _block(design, s)) == "screen" for s in inputs(design, types, source).values()):
            return f"{name} is wired to follow another TV itself"
        if any(_engine(types, o) == "screen" and bid in inputs(design, types, o["id"]).values() for o in design.get("blocks") or []):
            return f"another TV is wired to follow {_label(types, _block(design, bid))}"
    if len(wired) == len(V.INPUTS):
        return f"all {len(V.INPUTS)} picture inputs are wired"
    return None


def routed(design, types, bid, source, taken=()):
    """The design with `source` (a block id, None = nothing) as what the Screen `bid` shows. taken: wire ids not to use."""
    if _engine(types, _block(design, bid)) != "screen":
        raise RouteError(f"no Screen block {bid} in the design")
    why = refusal(design, types, bid, source) if source is not None else None
    if why:
        raise RouteError(why)
    new = copy.deepcopy(design)
    rest = V.NOTHING
    if source is not None:
        wired = inputs(new, types, bid)
        rest = next((i for i, s in wired.items() if s == source), None)
        if rest is None:
            used = {str(w.get("to")) for w in new.get("wires") or []}
            rest = next((i for i in V.INPUTS if f"{bid}|{i}" not in used), None)
            if rest is None:
                raise RouteError(f"all {len(V.INPUTS)} picture inputs are wired")
            ids, n = {w.get("id") for w in new.get("wires") or []} | set(taken), 1
            while f"wpic{n}" in ids:
                n += 1
            new.setdefault("wires", []).append({"id": f"wpic{n}", "from": f"{source}|{PICTURE[_engine(types, _block(new, source))]}", "to": f"{bid}|{rest}"})
    b = _block(new, bid)
    b["params"] = dict(b.get("params") or {}, show=V.AUTO, rest=rest)
    return new


def sounds(blocks, host):
    """Where the sound of a TV's pictures can come out on its machine, from the inventory: [{id, label, hdmi}], the HDMI cable itself first."""
    out = [{"id": b["id"], "label": b["label"], "hdmi": "hdmi" in str(b.get("node")).lower()} for b in blocks
           if b.get("host") == host and b.get("class") == "sink" and b.get("live") and b.get("inputs") and str(b.get("node")).startswith(("alsa_output.", "bluez_output."))]
    return sorted(out, key=lambda s: (not s["hdmi"], s["label"]))


def with_screen(design, types, host, bid, label, params, sound=None, taken=()):
    """The design with a Screen block `bid` on `host`, showing nothing yet; its sound wired into the device `sound`. taken: wire ids not to use."""
    blocks = [b for b in design.get("blocks") or [] if isinstance(b, dict)]
    there = next((b for b in blocks if b.get("host") == host and _engine(types, b) == "screen"), None)
    if there:
        raise RouteError(f"{host} has a TV in the design already: {_label(types, there)}")
    if any(b.get("id") == bid for b in blocks):
        raise RouteError(f"the design has a block {bid} already")
    new = copy.deepcopy(design)
    new.setdefault("blocks", []).append({"id": bid, "type": "screen", "host": host, "label": label, "params": dict(params, show=V.AUTO, rest=V.NOTHING)})
    if sound:
        ids, n = {w.get("id") for w in new.get("wires") or []} | set(taken), 1
        while f"wtv{n}" in ids:
            n += 1
        new.setdefault("wires", []).append({"id": f"wtv{n}", "from": f"{bid}|out", "to": f"{sound}|in"})
    return new


def follow(draft, types, before, bid, source, taken=()):
    """The unfinished draft of somebody's canvas after a route: the same route, unless the draft changes that very choice (or cannot have it)."""
    a, b = _block(draft, bid), _block(before, bid)
    if _engine(types, a) != "screen" or b is None:
        return draft
    pa, pb = (types[x["type"]].coerce(x.get("params")) for x in (a, b))
    if any(pa[k] != pb[k] for k in ("show", "rest")):
        return draft
    try:
        return routed(draft, types, bid, source, taken)
    except RouteError:
        return draft


def table(design, types, hub=None, heard=lambda bid: None):
    """{sources, screens} for the grid. hub = the machine of a block that names none; heard(screen) = the last word of its machine (screen.Follow.now), None = silent."""
    blocks = [b for b in design.get("blocks") or [] if isinstance(b, dict) and _engine(types, b) in PICTURE]
    screens, sources = [], []
    for b in blocks:
        if _engine(types, b) != "screen":
            continue
        bid, p, d = b["id"], types[b["type"]].coerce(b.get("params")), heard(b["id"])
        ins = inputs(design, types, bid)
        names = {**dict(V.choices(design, types, b, "rest")), **dict(V.choices(design, types, b, "show"))}
        chosen = p["rest"] if p["show"] == V.AUTO else p["show"]
        screens.append({
            "block": bid, "label": _label(types, b), "host": b.get("host") or hub, "source": ins.get(chosen),
            "resting": names.get(chosen, chosen), "held": p["show"] != V.AUTO,
            "on": {"source": ins.get(d["on"]), "name": names.get(d["on"], d["on"]), "how": d["how"]} if d else None,
            "hdmi": d.get("hdmi") if d else None, "trouble": d.get("trouble") if d else None, "reports": bool(d) and "hdmi" in d,
            "refuses": {s["id"]: why for s in blocks if (why := refusal(design, types, bid, s["id"]))}})
    for b in blocks:
        e, p = _engine(types, b), types[b["type"]].coerce(b.get("params"))
        if e == "screen" and all(b["id"] in s["refuses"] for s in screens):
            continue                        # a TV that no other can follow is a row only
        detail = (f"{p['lines']}p{p['fps']} H.265, up to {p['mbps']} Mb/s" if e == "computer" else "camera" if e == "rtsp" else "whatever is on that TV")
        sources.append({"block": b["id"], "label": _label(types, b), "kind": {"rtsp": "camera"}.get(e, e), "host": b.get("host") or hub, "detail": detail})
    return {"sources": sorted(sources, key=lambda s: ("computer", "camera", "screen").index(s["kind"])), "screens": screens}
