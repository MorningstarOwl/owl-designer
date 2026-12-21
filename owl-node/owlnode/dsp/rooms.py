"""The design's rooms, in the one shape that carries a location: area, the other words that mean it, and its reach.

Two readers: the MQTT bridge publishes this retained so `owl_router` inside Home Assistant learns it without being
configured with the hub's address, and `GET /api/dsp/rooms` answers it for the designer and for anyone debugging why
"the bedroom" did or did not resolve.

A satellite with no area is not a room and is not in the list: it cannot be located, and saying so by omission is right —
the Deploy dialog already warns about it.
"""
from __future__ import annotations

import json


def rooms_of(voices) -> list:
    """[{area, aliases, scope, block, label, port}], by area name. A voice with no area is dropped."""
    out = []
    for v in voices or []:
        area = str(v.get("area") or "").strip()
        if not area:
            continue
        out.append({
            "area": area,
            "aliases": [str(a).strip() for a in (v.get("aliases") or []) if str(a).strip()],
            "scope": str(v.get("scope") or "room"),
            "block": v.get("block") or v.get("satellite"),
            "label": v.get("label"),
            "port": v.get("port"),
        })
    out.sort(key=lambda r: str(r["area"]).lower())
    return out


def rooms_payload(hub, voices) -> str:
    """The retained MQTT body: one JSON line, so a subscriber parses one message, not a stream."""
    return json.dumps({"hub": hub, "rooms": rooms_of(voices)}, separators=(",", ":"), sort_keys=True)
