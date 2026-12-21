"""Config flow for Owl Router (one entry per fallback agent).

New entries ask for the four things v2 needs. Entries created by v1 keep loading: their extra keys (ollama_url,
model, threshold, keep_alive, timeout) are simply ignored.
"""

from __future__ import annotations

from typing import Any

import voluptuous as vol

from homeassistant.config_entries import ConfigFlow, ConfigFlowResult
from homeassistant.const import CONF_NAME

from .const import CONF_DRY_RUN, CONF_FALLBACK_AGENT, CONF_ROOM, DEFAULT_FALLBACK_AGENT, DEFAULT_NAME, DOMAIN

SCHEMA = vol.Schema(
    {
        vol.Required(CONF_NAME, default=DEFAULT_NAME): str,
        vol.Required(CONF_FALLBACK_AGENT, default=DEFAULT_FALLBACK_AGENT): str,
        vol.Required(CONF_ROOM, default=True): bool,
        vol.Required(CONF_DRY_RUN, default=False): bool,
    }
)


class OwlRouterConfigFlow(ConfigFlow, domain=DOMAIN):
    VERSION = 1

    async def async_step_user(self, user_input: dict[str, Any] | None = None) -> ConfigFlowResult:
        if user_input is not None:
            await self.async_set_unique_id(user_input[CONF_FALLBACK_AGENT])
            self._abort_if_unique_id_configured()
            return self.async_create_entry(title=user_input[CONF_NAME], data=user_input)
        return self.async_show_form(step_id="user", data_schema=SCHEMA)
