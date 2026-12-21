"""Constants for Owl Router v2 (the room layer)."""

DOMAIN = "owl_router"

CONF_FALLBACK_AGENT = "fallback_agent"     # conversation.hermes_agent / conversation.hermes_living_room
CONF_ROOM = "room_layer"                   # on: resolve the room before the agent answers (default)
CONF_DRY_RUN = "dry_run"                   # on: say what it would do, act on nothing (tuning and tests)
CONF_WHOLE_HOUSE = "whole_house_areas"     # areas where "all the lights" may mean the whole house
CONF_EXTRA_ALIASES = "aliases"             # {"foyer": "Front Foyer", ...} in addition to HA's own area aliases

DEFAULT_FALLBACK_AGENT = "conversation.hermes_agent"
DEFAULT_NAME = "Owl Router"
