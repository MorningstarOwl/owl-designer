"""Which TV shows what, as a table: the Video grid of the Network page. Pure functions on a design.

The rows are the Screen blocks, the columns whatever has a picture (Computer blocks, cameras, and other Screens). Routing a source to a
screen makes it that screen's resting picture, with Show on Automatic: a phone or a Jellyfin film still takes over for as long as it lasts.
The wire is added when it is missing and kept afterwards, so the canvas shows every source a TV has had.

Nyx cast blocks are columns too, but not something a TV rests on: their wire, with the Screen's `phones`, is what lets phones onto that TV."""
import copy

from . import screen as V

PICTURE = {"computer": "picture", "rtsp": "video", "screen": "picture"}       # engine: the output that carries its picture


VERSION = 2             # of a design. 2: phones cast to a Screen through a wire from a Nyx cast block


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


def _wire_id(design, taken, prefix):
    ids, n = {w.get("id") for w in design.get("wires") or [] if isinstance(w, dict)} | set(taken), 1
    while f"{prefix}{n}" in ids:
        n += 1
    return f"{prefix}{n}"


def current(design, types, hub=None):
    """A design as this version has it. Before version 2 a Screen with `phones` took casts without a wire: it gets one from the cast block on its
    machine, so that nothing changes. (Without such a block no phone ever listed that TV.) Any design may come in, also half a one."""
    if not isinstance(design, dict) or not isinstance(design.get("blocks"), list) or not isinstance(design.get("wires"), list):
        return design
    if isinstance(design.get("version"), int) and design["version"] >= VERSION:
        return design
    new = copy.deepcopy(design)
    new["version"] = VERSION
    blocks = [b for b in new["blocks"] if isinstance(b, dict) and isinstance(b.get("id"), str)]
    for b in blocks:
        if _engine(types, b) != "screen" or not types[b["type"]].coerce(b.get("params"))["phones"] or V.cast_card(new, types, b["id"]):
            continue
        card = next((c["id"] for c in blocks if _engine(types, c) == "cast" and (c.get("host") or hub) == (b.get("host") or hub)), None)
        if card:
            new["wires"].append({"id": _wire_id(new, (), "wnyx"), "from": f"{card}|picture", "to": f"{b['id']}|cast"})
    return new


def refusal(design, types, bid, source, hub=None):
    """Why this screen cannot show this source, or None. The compiler refuses the same wires."""
    b = _block(design, source)
    e = _engine(types, b)
    if e == "cast":
        there, here = b.get("host") or hub, _block(design, bid).get("host") or hub
        return None if there == here else f"a phone sends its picture straight to the TV's machine, and this card is on {there}"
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
            new.setdefault("wires", []).append({"id": _wire_id(new, taken, "wpic"), "from": f"{source}|{PICTURE[_engine(types, _block(new, source))]}", "to": f"{bid}|{rest}"})
    b = _block(new, bid)
    b["params"] = dict(b.get("params") or {}, show=V.AUTO, rest=rest)
    return new


def casting(design, types, bid, card, taken=(), hub=None):
    """The design with the Nyx cast block `card` allowed onto the Screen `bid`; None = no phone is. What the TV rests on stays."""
    b = _block(design, bid)
    if _engine(types, b) != "screen":
        raise RouteError(f"no Screen block {bid} in the design")
    if card is not None:
        if _engine(types, _block(design, card)) != "cast":
            raise RouteError(f"no Nyx cast block {card} in the design")
        why = refusal(design, types, bid, card, hub)
        if why:
            raise RouteError(why)
    new = copy.deepcopy(design)
    b, p = _block(new, bid), types[b["type"]].coerce(b.get("params"))
    b["params"] = dict(b.get("params") or {}, phones=card is not None)
    if card is not None and p["show"] not in (V.AUTO, V.PHONE):        # one source by name lets no cast through: rest on it instead
        b["params"].update(show=V.AUTO, **({"rest": p["show"]} if p["show"] in (*V.INPUTS, V.NOTHING) else {}))
    if card is None and p["show"] == V.PHONE:
        b["params"]["show"] = V.AUTO
    if card is not None and V.cast_card(new, types, bid) != card:
        new["wires"] = [w for w in new.get("wires") or [] if w.get("to") != f"{bid}|cast"]
        new["wires"].append({"id": _wire_id(new, taken, "wnyx"), "from": f"{card}|picture", "to": f"{bid}|cast"})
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
    new.setdefault("wires", [])
    card = next((b["id"] for b in blocks if b.get("host") == host and _engine(types, b) == "cast"), None)
    if card and params.get("phones"):
        new["wires"].append({"id": _wire_id(new, taken, "wnyx"), "from": f"{card}|picture", "to": f"{bid}|cast"})
    new.setdefault("blocks", []).append({"id": bid, "type": "screen", "host": host, "label": label, "params": dict(params, show=V.AUTO, rest=V.NOTHING)})
    if sound:
        new["wires"].append({"id": _wire_id(new, taken, "wtv"), "from": f"{bid}|out", "to": f"{sound}|in"})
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


def follow_casting(draft, types, before, bid, card, taken=(), hub=None):
    """follow() for casting()."""
    a, b = _block(draft, bid), _block(before, bid)
    if _engine(types, a) != "screen" or b is None:
        return draft
    pa, pb = (types[x["type"]].coerce(x.get("params")) for x in (a, b))
    if any(pa[k] != pb[k] for k in ("show", "rest", "phones")) or V.cast_card(draft, types, bid) != V.cast_card(before, types, bid):
        return draft
    try:
        return casting(draft, types, bid, card, taken, hub)
    except RouteError:
        return draft


def _name(design, types, bid):
    """What people call a block or a device that a wire goes to."""
    b = _block(design, bid)
    if b:
        return _label(types, b) if b.get("type") in types else bid
    dev = (design.get("devices") or {}).get(bid) or {}
    return dev.get("label") or (dev.get("seen") or {}).get("label") or bid


def casts(design, types, hub=None, levels=None):
    """The Nyx cast blocks for the Network page: [{block, label, host, room, sound: {to: [names], signal}}]. levels = Controls.meter_values();
    signal None = not known."""
    out = []
    for b in design.get("blocks") or []:
        if not isinstance(b, dict) or _engine(types, b) != "cast":
            continue
        m = (levels or {}).get(f"{b['id']}.out.level") or {}
        to = [_name(design, types, str(w.get("to")).rpartition("|")[0]) for w in design.get("wires") or [] if w.get("from") == f"{b['id']}|out"]
        out.append({"block": b["id"], "label": _label(types, b), "host": b.get("host") or hub,
                    "room": str(types[b["type"]].coerce(b.get("params"))["room"] or "").strip() or _label(types, b),
                    "sound": {"to": to, "signal": None if m.get("stale", True) else bool(m.get("signal"))}})
    return out


def table(design, types, hub=None, heard=lambda bid: None, levels=None):
    """{sources, casts, screens} for the grid. hub = the machine of a block that names none; heard(screen) = the last word of its machine
    (screen.Follow.now), None = silent. A screen's `cast` is the Nyx cast block whose phones may use it."""
    cards = casts(design, types, hub, levels)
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
            "cast": V.cast_card(design, types, bid) if p["phones"] else None,
            "refuses": {i: why for i in [s["id"] for s in blocks] + [c["block"] for c in cards] if (why := refusal(design, types, bid, i, hub))}})
    for b in blocks:
        e, p = _engine(types, b), types[b["type"]].coerce(b.get("params"))
        if e == "screen" and all(b["id"] in s["refuses"] for s in screens):
            continue                        # a TV that no other can follow is a row only
        detail = (f"{p['lines']}p{p['fps']} H.265, up to {p['mbps']} Mb/s" if e == "computer" else "camera" if e == "rtsp" else "whatever is on that TV")
        sources.append({"block": b["id"], "label": _label(types, b), "kind": {"rtsp": "camera"}.get(e, e), "host": b.get("host") or hub, "detail": detail})
    return {"sources": sorted(sources, key=lambda s: ("computer", "camera", "screen").index(s["kind"])), "casts": cards, "screens": screens}
