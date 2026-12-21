"""Which room does a spoken request mean?

The house's location model, in one place and with no Home Assistant imports, so the same rules can run inside
Home Assistant (the conversation agent, `ha/owl_router/`) and, later, inside the hub's engine.

A **room** is the area a node stands in. The node declares it (the block's `area`, which reaches Home Assistant as the
satellite device's area); this module turns "turn off the lights" into that area's lights, and refuses to guess when
it cannot be sure.

The rules, in order — first hit wins:

  1. deixis        "here", "in here", "this room"                        -> the node's area
  2. named area    "the kitchen lights", "in the master bedroom"        -> that area (longest name wins)
  3. device class  "the lights", "the fans", with no area named         -> the node's area
  4. whole house   "all the lights", "everything", "downstairs"         -> only if the room may, else ask
  5. device name   "main lights", "Grace's lamp" inside that area       -> those devices
  6. nothing       anything else                                        -> no match; let the brain answer

Rules 1-5 are deterministic and only act on a **single unambiguous** match inside **one** area. Anything else is
rule 6. That is the safety property: no match, no action.

Ported from the phone's `brain/House.java`, which has been resolving rooms on the S23+ since 2026-12-11; its cases are
in `tests/test_room.py`.
"""
from __future__ import annotations

import re
from dataclasses import dataclass, field

__all__ = [
    "Room", "Device", "Match",
    "normalize", "stems", "local_name", "areas_in", "resolve", "is_status_light", "context",
]

# Words that mean "the whole house".
WHOLE = re.compile(r"\b(all|every|everything|everywhere|whole house|the house|the home|downstairs|upstairs)\b")
# Deixis: "here".
HERE = re.compile(r"\b(in here|here|this room|in this room|my room)\b")
# Device classes this module will act on. Anything else is the brain's job.
CLASSES = {
    "light": re.compile(r"\b(lights?|lamps?|bulbs?)\b"),
    "fan": re.compile(r"\b(fans?)\b"),
    "switch": re.compile(r"\b(switches|switch|outlets?|plugs?|sockets?)\b"),
}
# A device whose name is one of these is infrastructure, not decor: never switch it as "the lights".
STATUS = re.compile(r"\b(status light|status led|led ring|indicator|led indicator|backlight)\b")
# Configuration and diagnostics that sit in a room but are not room devices: a media player's Crossfade/Autoplay/Mute,
# the Voice PE's wake sound, a thermostat's circulation fan, a fridge's ice maker. Home Assistant flags most of these
# with entity_category (the router filters on that too); this catches the rest by name.
INFRA = re.compile(
    r"\b(thermostat|refrigerator|freezer|speaker|voice|connect aux|crossfade|autoplay|mute|wake sound|"
    r"timer ringing|sendspin|bluetooth|sabbath|child lock|ice|do not disturb|diagnostic)\b"
)
# Words a room command may carry and still mean "all of this room's <class>".
FILLER = {
    "turn", "switch", "shut", "power", "kill", "cut", "set", "dim", "brighten", "raise", "lower", "make", "put",
    "please", "can", "could", "would", "will", "you", "your", "the", "a", "an", "all", "some", "these", "those",
    "my", "our", "both", "it", "them", "its", "their", "this", "that", "and", "to", "for", "in", "at", "on", "off",
    "up", "down", "out", "now", "again", "here", "lights", "light", "lamps", "lamp", "bulbs", "bulb", "fans", "fan",
    "switches", "switch", "outlets", "outlet", "plugs", "plug", "sockets", "socket", "percent", "room",
    "everything", "every", "everywhere", "downstairs", "upstairs", "whole", "home",
}


@dataclass(frozen=True)
class Room:
    """The area a node stands in. `aliases` are extra words that mean it ("bedroom" for "Master Bedroom")."""

    area: str
    aliases: tuple[str, ...] = ()
    # may a whole-house command ("all the lights") be carried out from this room? Off unless the owner says so.
    whole_house: bool = False

    def names(self) -> tuple[str, ...]:
        return tuple(n for n in (self.area, *self.aliases) if n)


@dataclass(frozen=True)
class Device:
    entity_id: str
    name: str
    domain: str = ""

    def __post_init__(self) -> None:
        if not self.domain and "." in self.entity_id:
            object.__setattr__(self, "domain", self.entity_id.split(".", 1)[0])


@dataclass
class Match:
    """What a request resolved to.

    kind: "devices"  -> `devices` are the targets (act)
          "area"     -> no specific device, but the request is about `area` (let the brain answer there)
          "house"    -> the whole house is meant and allowed
          "denied"   -> the whole house is meant but this room may not (ask)
          "none"     -> nothing understood; the brain answers as it likes
    """

    kind: str
    area: str | None = None
    devices: list[Device] = field(default_factory=list)
    why: str = ""
    pct: int | None = None

    @property
    def ok(self) -> bool:
        return self.kind == "devices" and bool(self.devices)


_PUNCT = re.compile(r"[.!?,;:]+$")
_APOS = re.compile(r"['’]s\b")


def normalize(text: str) -> str:
    """Lower case, no trailing punctuation, possessive 's kept as a word ("grace's lamp" -> "grace s lamp")."""
    t = (text or "").strip().lower()
    t = _PUNCT.sub("", t)
    t = _APOS.sub("s", t)                  # "grace's" -> "graces"
    t = re.sub(r"[\"'’]", "", t)
    return re.sub(r"\s+", " ", t).strip()


def stems(text: str) -> list[str]:
    """Tokens with a naive plural stripped, so "main lights" and "main light" compare equal."""
    out = []
    for w in normalize(text).split():
        if len(w) > 3 and w.endswith("ies"):
            w = w[:-3] + "y"
        elif len(w) > 3 and w.endswith("s") and not w.endswith("ss"):
            w = w[:-1]
        out.append(w)
    return out


def is_status_light(name: str) -> bool:
    return bool(STATUS.search(normalize(name)))


def is_infrastructure(name: str) -> bool:
    """Not a room device: a status light, a player's Crossfade switch, a thermostat's fan, a fridge's ice maker."""
    n = normalize(name)
    return bool(STATUS.search(n) or INFRA.search(n))


def local_name(friendly: str, area: str) -> str:
    """A device named the way you would say it in its room: "Master Bedroom Main Lights" -> "main light"."""
    f = normalize(friendly)
    a = normalize(area)
    if a:
        f = re.sub(r"\b" + re.escape(a) + r"\b", " ", f)
    return " ".join(stems(f)).strip()


def areas_in(text: str, areas: list[str], aliases: dict[str, str] | None = None) -> list[str]:
    """Every area named in `text`, longest name first (so "master bedroom" beats "bedroom").

    `aliases` maps a word to an area name ("bedroom" -> "Master Bedroom"); it is applied only when the word is present
    and the area's own name is not.
    """
    t = " " + normalize(text) + " "
    found: list[str] = []
    for name in sorted(areas, key=len, reverse=True):
        n = normalize(name)
        if n and f" {n} " in t and name not in found:
            found.append(name)
    for word, name in (aliases or {}).items():
        w = normalize(word)
        if not w or name not in areas or name in found:
            continue
        if f" {w} " in t:
            found.append(name)
    return found


def _class_of(text: str) -> tuple[str | None, bool]:
    """The device class the request names, and whether it was plural ("lights" vs "light").

    A singular noun means one particular device: it may only act when exactly one device of that class is in the room,
    otherwise she asks. A plural means the room's devices of that class ("the lights" = all of them).
    """
    t = normalize(text)
    for cls, rx in CLASSES.items():
        m = rx.search(t)
        if m:
            return cls, m.group(1).endswith("s")
    return None, False


def _devices_of_class(devices: list[Device], cls: str) -> list[Device]:
    domain = {"light": "light", "fan": "fan", "switch": "switch"}[cls]
    return [d for d in devices if d.domain == domain and not is_infrastructure(d.name)]


def _generic(stems_list: list[str]) -> bool:
    """A local name that is only a device class ("light", "lamp", "fan") names no particular device."""
    return all(s in {"light", "lamp", "bulb", "fan", "switch", "plug", "outlet", "socket"} for s in stems_list)


def _match_by_name(text: str, area: str, devices: list[Device], unique: bool = True) -> list[Device]:
    """Devices whose room-local name appears in `text`; longest name wins, and a tie means ambiguous (no match).

    `unique=False` is for the cross-room check: there, *any* real name that matches elsewhere is reason enough to stay
    out of it, even when that room has two devices with the same name.
    """
    said = stems(text)
    best: list[Device] = []
    best_len = 0
    for d in devices:
        if is_infrastructure(d.name):
            continue
        local = stems(local_name(d.name, area))
        if not local:
            continue
        contig = any(said[i:i + len(local)] == local for i in range(max(0, len(said) - len(local) + 1)))
        if not contig:
            continue
        if len(local) > best_len:
            best, best_len = [d], len(local)
        elif len(local) == best_len:
            best.append(d)
    # two different devices of the same longest name = ambiguous ("the lamp" with two lamps)
    if unique and len({d.entity_id for d in best}) > 1:
        return []
    return best


def _aliases_of(area: str | None, aliases: dict[str, str] | None) -> list[str]:
    """The spoken names that mean `area` (the block's aliases, and Home Assistant's own): words the resolver consumed."""
    if not area:
        return []
    return [w for w, a in (aliases or {}).items() if a == area]


def _leftover(text: str, area: str | None, areas: list[str], consumed=()) -> list[str]:
    """Words left once verbs, determiners, the class word, area names and numbers are taken out.

    "turn off the lights" -> nothing left, so it may mean the room's lights. "turn off the cabinet lights" -> "cabinet"
    is left, which is not in this room, so she must not fall back to every light here.

    `consumed` is the spoken names that already found this area — the block's `aliases` ("lounge" for "Living Room").
    Without it, "turn off the lounge lights" would resolve the room and then be refused for saying a word that is not a
    device: the alias *is* the room, said the other way.
    """
    drop: set[str] = set()
    for w in FILLER:
        drop.update(stems(w))
    for a in areas:
        drop.update(stems(a))
    if area:
        drop.update(stems(area))
    for w in consumed or ():
        drop.update(stems(w))
    drop.update(str(n) for n in range(0, 101))
    return [s for s in stems(text) if s not in drop]


def _pct(text: str) -> int | None:
    m = re.search(r"\b(\d{1,3})\s*(?:%|percent)\b", normalize(text))
    if not m:
        return None
    return max(1, min(100, int(m.group(1))))


_STOP = {"the", "room", "front", "back", "yard", "house", "area", "side"}


def _room_words(text: str, area: str | None, areas: list[str], named: list[str]) -> list[str]:
    """Other rooms whose *distinctive* word the request also says ("bedroom" for "Master Bedroom").

    If someone says "the kitchen and the bedroom" and only one of those is a full area name, acting on the one we
    recognised would be a guess. Better to hand the whole sentence to the brain.
    """
    said = set(stems(text))
    out = []
    for name in areas:
        if name == area or name in named:
            continue
        for w in normalize(name).split():
            if len(w) < 4 or w in _STOP:
                continue
            if w in said:
                out.append(name)
                break
    return out


def context(area: str, rooms: dict | None, whole_house=(), extra_aliases: dict | None = None):
    """The reach and spoken names in force in `area`: what the design says, plus what was configured by hand.

    `rooms` is the hub's answer (`GET /api/dsp/rooms`, or the retained MQTT topic): {area: {aliases, scope}}. The design
    wins on what it states; the configuration fills in the rest, so an old install with a hand-written alias map keeps
    working and a block can add "bedroom" without anyone editing Home Assistant.

    Returns (whole_house_allowed_here, {word: area}).
    """
    here = (rooms or {}).get(area) or {}
    aliases = dict(extra_aliases or {})
    for a, r in (rooms or {}).items():
        for word in r.get("aliases") or []:
            if word:
                aliases.setdefault(word, a)
    return (area in (whole_house or ())) or (here.get("scope") == "house"), aliases


def resolve(
    text: str,
    room: Room,
    areas: list[str],
    devices_by_area: dict[str, list[Device]],
    aliases: dict[str, str] | None = None,
) -> Match:
    """Resolve one spoken request. See the module docstring for the rules."""
    t = normalize(text)
    if not t:
        return Match("none", area=room.area, why="empty")

    named = areas_in(t, areas, aliases)
    cls, plural = _class_of(t)
    pct = _pct(t)

    # An indicator named in the request ("turn off the LED ring") is not a room command.
    if STATUS.search(t):
        return Match("area", area=room.area, why="names a status light")

    # 4. the whole house, before the room rules: "all the lights" is not "the lights in here"
    if WHOLE.search(t) and not named:
        if room.whole_house:
            return Match("house", area=None, why="whole house, allowed here", pct=pct)
        return Match("denied", area=room.area, why="whole house, but this room may not", pct=pct)

    # 1 & 2: the area meant. "here" only counts when no area is named.
    if len(named) > 1:
        return Match("none", area=None, why=f"more than one area named: {', '.join(named)}")
    if named:
        area = named[0]
    elif HERE.search(t) or cls:
        area = room.area
    else:
        area = None

    if area is None:
        return Match("none", area=None, why="no room in the request")

    others = _room_words(t, area, areas, named)
    if others:
        return Match("none", area=area, why=f"also names {', '.join(others)}")

    classes = [c for c, rx in CLASSES.items() if rx.search(t)]
    if len(classes) > 1:
        return Match("area", area=area, why=f"asks for more than one kind of device: {', '.join(classes)}")

    devices = devices_by_area.get(area, [])
    if not devices:
        return Match("area", area=area, why=f"no devices known in {area}")

    by_name = _match_by_name(t, area, devices)
    if by_name:
        return Match("devices", area=area, devices=by_name, why="named in the room", pct=pct)

    # A device named in *another* room is not "the lights in here": never act on it from this room. "The lamp" with
    # nothing to match in this room stays a class command below, so only a real name trips this.
    for other, devs in devices_by_area.items():
        if other == area:
            continue
        for d in _match_by_name(t, other, devs, unique=False):
            if not _generic(stems(local_name(d.name, other))):
                return Match("area", area=area, why=f"names {d.name!r} in {other}, not here")

    if cls:
        left = _leftover(t, area, areas, _aliases_of(area, aliases))
        if left:
            return Match("area", area=area, why=f"names something that is not a device here: {' '.join(left)}")
        of_class = _devices_of_class(devices, cls)
        if of_class and (plural or len(of_class) == 1):
            return Match("devices", area=area, devices=of_class, why=f"the {cls}s in the room", pct=pct)
        if of_class:
            return Match("area", area=area, why=f"which {cls}? {len(of_class)} of them in the room")

    return Match("area", area=area, why="the room, but no device matched it")
