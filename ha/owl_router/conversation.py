"""Owl Router v2 — the room layer in front of the conversation agent.

What it does now (and why it changed):

- v1 (2026-11-20) asked the d3:4b decision model two questions over a flat 23-device allowlist and switched a device
  when both answers cleared 0.9. It was bypassed on 2026-12-19 in favour of calling Hermes directly, and that decision
  stands: **there is no model call here any more.**
- v2 adds the one thing the house was missing: **location**. It sits in the pipeline where HA still knows which
  satellite spoke (`user_input.device_id` -> device registry -> area), so "turn off the lights" in the bedroom is the
  bedroom's lights. The rules live in `room.py`, copied at deploy time from the owl-designer repo's `nyx/room.py`, and
  tested against the phone's behaviour (`nyx/tests/test_room.py`).
- Anything it is not sure about goes to the fallback agent with one bracketed line: `[room: Master Bedroom] …`, so the
  one SOUL can serve every room and the phone.

It keeps the owner's 2026-12-19 settings: HA's local intent matcher stays off, the sentence automations stay off, and
nothing here needs the decision model, Ollama or targets.json.

Two safety affordances:

- `dry_run` (in the entry, or a file `owl_router.dry_run` in the HA config dir) makes it say what it would do and act
  on nothing.
- the `owl_router.resolve` service answers "what would this sentence do, here?" without acting — for tuning.
"""

from __future__ import annotations

import logging
import json
import os
import re
import time
from typing import Any

from homeassistant.components import conversation
from homeassistant.components.conversation import ConversationInput, ConversationResult
from homeassistant.config_entries import ConfigEntry
from homeassistant.core import HomeAssistant
from homeassistant.helpers import area_registry as ar
from homeassistant.helpers import device_registry as dr
from homeassistant.helpers import entity_registry as er
from homeassistant.helpers import intent
from homeassistant.helpers.entity_platform import AddConfigEntryEntitiesCallback
from homeassistant.util import ulid

from . import room as R
from .const import (
    CONF_DRY_RUN,
    CONF_EXTRA_ALIASES,
    CONF_FALLBACK_AGENT,
    CONF_ROOM,
    CONF_WHOLE_HOUSE,
    DOMAIN,
)

_LOGGER = logging.getLogger(__name__)

# Only these can be switched by the room layer. Locks, covers, media and everything safety-shaped stay with the brain.
DOMAINS = ("light", "fan", "switch")

# The hub's retained rooms topic (owl-node dsp/mqtt.py: owl-dsp/<hub>/rooms). One per hub; the wildcard covers a rename.
ROOMS_TOPIC = "owl-dsp/+/rooms"

OFF = re.compile(r"\b(?:turn|switch|shut|power)\b[^.]*\boff\b|\b(?:kill|cut)\b|\blights? out\b")
ON = re.compile(r"\b(?:turn|switch|power)\b[^.]*\bon\b|\blights? on\b")

ACTION_WORD = {"turn_off": "turned off", "turn_on": "turned on", "set_brightness": "set"}


def _action(text: str) -> str | None:
    """The verb, if it is unambiguous. Brightness is decided by the resolver (it needs a number)."""
    t = R.normalize(text)
    if OFF.search(t):
        return "turn_off"
    if ON.search(t):
        return "turn_on"
    return None


# ---------------------------------------------------------------------------- the house, one pass
def area_of(hass: HomeAssistant, device_id: str | None, satellite_id: str | None) -> tuple[str | None, str]:
    """Which area spoke: the satellite's HA device area, which the owl-node block's `area` param sets."""
    if not device_id and satellite_id:
        ent = er.async_get(hass).async_get(satellite_id)
        device_id = getattr(ent, "device_id", None) if ent else None
    if not device_id:
        return None, "no device on the request"
    dev = dr.async_get(hass).async_get(device_id)
    if dev is None or not dev.area_id:
        return None, "the device has no area"
    area = ar.async_get(hass).async_get_area(dev.area_id)
    if area is None:
        return None, f"area {dev.area_id} is gone"
    return area.name, "device area"


def house(hass: HomeAssistant, extra_aliases: dict[str, str] | None = None
          ) -> tuple[list[str], dict[str, str], dict[str, list[R.Device]]]:
    """Every area, every spoken alias, and the switchable devices per area."""
    registry = ar.async_get(hass)
    areas = [a.name for a in registry.async_list_areas()]
    aliases: dict[str, str] = {}
    for a in registry.async_list_areas():
        for word in getattr(a, "aliases", None) or ():
            aliases[word] = a.name
    aliases.update(extra_aliases or {})

    er_ = er.async_get(hass)
    dr_ = dr.async_get(hass)
    by_area: dict[str, list[R.Device]] = {}
    for ent in er_.entities.values():
        if ent.domain not in DOMAINS or ent.disabled_by or getattr(ent, "hidden_by", None):
            continue
        if getattr(ent, "entity_category", None):
            continue        # HA's own mark for configuration/diagnostic entities: Crossfade, Mute, Status Light, ...
        area_id = ent.area_id
        if area_id is None and ent.device_id:
            dev = dr_.async_get(ent.device_id)
            area_id = dev.area_id if dev else None
        if area_id is None:
            continue
        area = registry.async_get_area(area_id)
        if area is None:
            continue
        state = hass.states.get(ent.entity_id)
        name = (state.name if state else None) or ent.name or ent.original_name or ent.entity_id
        by_area.setdefault(area.name, []).append(R.Device(ent.entity_id, name, ent.domain))
    return areas, aliases, by_area


def plan(hass: HomeAssistant, text: str, area: str, whole: bool = False,
         extra_aliases: dict[str, str] | None = None) -> tuple[R.Match, str | None]:
    """Resolve `text` for a node in `area`; also returns the verb it understood."""
    areas, aliases, by_area = house(hass, extra_aliases)
    m = R.resolve(text, R.Room(area, whole_house=whole), areas, by_area, aliases)
    action = "set_brightness" if (m.pct is not None and not OFF.search(R.normalize(text))) else _action(text)
    return m, action


def _available(hass: HomeAssistant, entity_id: str) -> bool:
    st = hass.states.get(entity_id)
    return st is not None and st.state not in ("unavailable", "unknown")


# ---------------------------------------------------------------------------- the agent
async def _subscribe_rooms(hass: HomeAssistant) -> None:
    """Listen for the hub's rooms (area, spoken aliases, reach), retained on MQTT by owl-node's bridge.

    This is how the design's location reaches Home Assistant: the block says "Master Bedroom, also called bedroom, may
    reach the house", the hub publishes it, and the room layer here stops needing to be told twice. No MQTT, or no hub,
    is not an error: the router then has only Home Assistant's own area aliases and the configured whole-house list.
    """
    try:
        from homeassistant.components import mqtt
    except ImportError:  # the MQTT integration is not loaded in this install
        _LOGGER.info("owl_router: no MQTT integration; rooms come from Home Assistant's areas only")
        return
    data = hass.data.setdefault(DOMAIN, {})
    data.setdefault("rooms", {})

    async def _on_rooms(msg) -> None:
        try:
            payload = json.loads(msg.payload)
        except (TypeError, ValueError):
            _LOGGER.warning("owl_router: %s is not JSON; ignoring it", msg.topic)
            return
        rooms: dict[str, dict] = {}
        for r in payload.get("rooms") or []:
            area = str(r.get("area") or "").strip()
            if not area:
                continue
            rooms[area] = {
                "aliases": [str(a).strip() for a in (r.get("aliases") or []) if str(a).strip()],
                "scope": str(r.get("scope") or "room"),
            }
        data["rooms"] = rooms
        _LOGGER.info("owl_router: %d rooms from hub %r: %s", len(rooms), payload.get("hub"),
                     ", ".join(f"{a}{' (+house)' if rooms[a]['scope'] == 'house' else ''}" for a in sorted(rooms)) or "none")

    try:
        await mqtt.async_subscribe(hass, ROOMS_TOPIC, _on_rooms, qos=1)
        _LOGGER.info("owl_router: listening for the hub's rooms on %s", ROOMS_TOPIC)
    except Exception as err:  # MQTT configured but not started, broker refused, ...
        _LOGGER.warning("owl_router: could not subscribe to %s: %r", ROOMS_TOPIC, err)


def _rooms(hass: HomeAssistant) -> dict[str, dict]:
    """The design's rooms as last heard: {area: {aliases, scope}}."""
    return (hass.data.get(DOMAIN) or {}).get("rooms") or {}


async def async_setup_entry(
    hass: HomeAssistant, entry: ConfigEntry, async_add_entities: AddConfigEntryEntitiesCallback
) -> None:
    await _subscribe_rooms(hass)
    async_add_entities([OwlRouterAgent(hass, entry)])


class OwlRouterAgent(conversation.ConversationEntity):
    _attr_has_entity_name = True
    _attr_name = None

    def __init__(self, hass: HomeAssistant, entry: ConfigEntry) -> None:
        self.hass = hass
        self.entry = entry
        self._attr_unique_id = entry.entry_id
        self._attr_device_info = {
            "identifiers": {(DOMAIN, entry.entry_id)},
            "name": entry.data.get("name") or "Owl Router",
            "manufacturer": "owlhouse",
            "model": "Owl Router (room layer)",
        }

    @property
    def supported_languages(self) -> list[str] | str:
        return "*"

    def _dry(self) -> bool:
        return bool(self.entry.data.get(CONF_DRY_RUN)) or os.path.exists(
            self.hass.config.path("owl_router.dry_run")
        )

    def _what(self, match: R.Match, cls: str | None) -> str:
        if len(match.devices) > 1:
            return {"light": "the lights", "fan": "the fans", "switch": "the switches"}.get(cls or "", "the devices")
        d = match.devices[0]
        if cls and R.local_name(d.name, match.area or "") in ("", "light", "lamp", "fan", "switch"):
            return {"light": "the lights", "fan": "the fan", "switch": "the switch"}.get(cls, d.name)
        return d.name

    def _reply(self, action: str, match: R.Match, cls: str | None, spoken_room: str, dry: bool) -> str:
        """The sentence she says. It names the room whenever the action was not simply in the room you're in."""
        what = self._what(match, cls)
        acted = match.area or spoken_room
        where = "" if (len(match.devices) == 1 and acted == spoken_room) else f" in the {acted}"
        if dry:
            if action == "set_brightness":
                return f"Would set {what}{where} to {match.pct} percent."
            return f"Would have {ACTION_WORD[action]} {what}{where}."
        if action == "set_brightness":
            return f"Set {what}{where} to {match.pct} percent."
        return f"{ACTION_WORD[action].capitalize()} {what}{where}."

    def _result(self, speech: str, user_input: ConversationInput) -> ConversationResult:
        resp = intent.IntentResponse(language=user_input.language)
        resp.async_set_speech(speech)
        return ConversationResult(response=resp, conversation_id=user_input.conversation_id or ulid.ulid_now())

    async def _execute(self, action: str, devices: list[R.Device], pct: int | None,
                       user_input: ConversationInput) -> None:
        by_domain: dict[str, list[str]] = {}
        for d in devices:
            by_domain.setdefault(d.domain, []).append(d.entity_id)
        for domain, ids in by_domain.items():
            service = "turn_on" if action in ("turn_on", "set_brightness") else "turn_off"
            data: dict[str, Any] = {"entity_id": ids if len(ids) > 1 else ids[0]}
            if action == "set_brightness":
                data["brightness_pct"] = pct
            await self.hass.services.async_call(domain, service, data, blocking=True, context=user_input.context)

    async def _room_turn(self, user_input: ConversationInput, area: str, dry: bool,
                         t0: float) -> ConversationResult | None:
        """The room path: act when sure, else say why not. None means "let the agent answer"."""
        cfg = self.entry.data
        text = user_input.text
        # the design's says-so wins over configuration: a block's aliases add to the spoken names, and a block that may
        # reach the house may reach it without anyone editing the integration's options
        whole, aliases = R.context(area, _rooms(self.hass), cfg.get(CONF_WHOLE_HOUSE) or [],
                                   cfg.get(CONF_EXTRA_ALIASES))
        m, action = plan(self.hass, text, area, whole, aliases or None)
        if m.ok and action:
            live = [d for d in m.devices if _available(self.hass, d.entity_id)]
            if live:
                m.devices = live
                cls = live[0].domain
                speech = self._reply(action, m, cls, area, dry)
                if not dry:
                    try:
                        await self._execute(action, live, m.pct, user_input)
                    except Exception as err:  # a failed service call must not fake a success
                        _LOGGER.warning("owl_router: %s failed: %r", action, err)
                        speech = None
                if speech:
                    _LOGGER.info(
                        "HANDLED %.3fs %r -> %s %s [%s] (%s)%s",
                        time.monotonic() - t0, text, action,
                        ",".join(d.entity_id for d in live), area, m.why, " DRY" if dry else "",
                    )
                    return self._result(speech, user_input)
        _LOGGER.info("DEFER %.3fs %r [%s] (%s) -> %s", time.monotonic() - t0, text, area, m.why,
                     cfg.get(CONF_FALLBACK_AGENT))
        return None

    async def async_process(self, user_input: ConversationInput) -> ConversationResult:
        cfg = self.entry.data
        text = user_input.text
        t0 = time.monotonic()
        dry = self._dry()

        area, why_area = area_of(self.hass, user_input.device_id, user_input.satellite_id)
        if area and cfg.get(CONF_ROOM, True):
            try:
                answer = await self._room_turn(user_input, area, dry, t0)
            except Exception as err:   # the room layer must never be the reason she cannot answer
                _LOGGER.warning("owl_router: the room layer failed (%r); passing the request on", err)
                answer = None
            if answer is not None:
                return answer
        elif not area:
            _LOGGER.info("DEFER %.3fs %r (%s) -> %s", time.monotonic() - t0, text, why_area,
                         cfg.get(CONF_FALLBACK_AGENT))

        # Fallback, with the room attached once (the SOUL explains the line; it is never spoken).
        said = text if not area or R.normalize(area) in R.normalize(text) else f"[room: {area}] {text}"
        return await conversation.async_converse(
            self.hass,
            said,
            user_input.conversation_id,
            user_input.context,
            language=user_input.language,
            agent_id=cfg[CONF_FALLBACK_AGENT],
            device_id=user_input.device_id,
            satellite_id=user_input.satellite_id,
            extra_system_prompt=user_input.extra_system_prompt,
        )
