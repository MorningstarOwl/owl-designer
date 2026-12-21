"""Owl Router: the room layer in front of a conversation agent.

The satellite a request comes from has an area in Home Assistant (the owl-node block's `area` parameter sets it).
This integration reads that area, resolves "the lights" / "the fan" / "Grace's lamp" inside it with the rules in
`room.py` (owl-designer's `nyx/room.py`), acts when it is sure, and otherwise hands the request — with one
`[room: …]` line — to the fallback agent.

No decision model, no Ollama, no HA intent matcher: the 2026-12-19 bypass stands, this only adds location.

Service `owl_router.resolve {text, area?, whole?}` answers what a sentence would do in a room, and acts on nothing.
"""
from __future__ import annotations

import voluptuous as vol

from homeassistant.config_entries import ConfigEntry
from homeassistant.const import Platform
from homeassistant.core import HomeAssistant, ServiceCall, SupportsResponse
from homeassistant.helpers import config_validation as cv

from .const import DOMAIN

PLATFORMS = [Platform.CONVERSATION]

RESOLVE_SCHEMA = vol.Schema(
    {
        vol.Required("text"): cv.string,
        vol.Required("area"): cv.string,
        vol.Optional("whole", default=False): cv.boolean,
    }
)


async def async_setup_entry(hass: HomeAssistant, entry: ConfigEntry) -> bool:
    await hass.config_entries.async_forward_entry_setups(entry, PLATFORMS)

    if not hass.services.has_service(DOMAIN, "resolve"):
        from .conversation import plan  # imported here so setup works before the platform is loaded

        async def _resolve(call: ServiceCall) -> dict:
            m, action = plan(hass, call.data["text"], call.data["area"], call.data.get("whole", False))
            return {
                "kind": m.kind,
                "area": m.area,
                "action": action,
                "pct": m.pct,
                "why": m.why,
                "devices": [{"entity_id": d.entity_id, "name": d.name} for d in m.devices],
            }

        hass.services.async_register(
            DOMAIN, "resolve", _resolve, schema=RESOLVE_SCHEMA, supports_response=SupportsResponse.ONLY
        )

    return True


async def async_unload_entry(hass: HomeAssistant, entry: ConfigEntry) -> bool:
    return await hass.config_entries.async_unload_platforms(entry, PLATFORMS)
