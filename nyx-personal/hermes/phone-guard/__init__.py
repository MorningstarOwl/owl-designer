"""House rules for the agent `nyx-phone` that no model can talk its way past. Every doubt is a refusal.

- A house command runs only in a turn whose first line, written by the app, says the phone is unlocked, and only for
  MAX_AGE seconds after it.
- Nothing about a lock, whatever the tool, service or field. (The lock is also missing from HASS_ENTITY_ALLOWLIST.)
- ha_assist never: Home Assistant's own voice assistant can work the front door lock and ignores that list.
- After a web search or a page in the same conversation, no command: what a page says must not reach the house.
"""
import json
import logging
import re
import threading
import time

log = logging.getLogger(__name__)
MAX_AGE = 90
HEAD = re.compile(r"\A\[phone: [^\]\n]{5,80}; unlocked\]\n")
WEB = {"searx_search", "read_webpage"}
READ = {"ha_list_entities", "ha_get_state", "ha_list_services"}
DOMAINS = {"automation", "button", "climate", "fan", "homeassistant", "light", "media_player", "remote", "scene", "script", "select", "switch"}
ONLY = {"homeassistant": {"turn_on", "turn_off", "toggle"}, "scene": {"turn_on"}, "automation": {"trigger", "turn_on", "turn_off"}}
LOCK = re.compile(r"(?<![a-z])lock\.|door_lock|\bunlock|smart_lock", re.I)
_turns, _mutex = {}, threading.Lock()                       # turn id -> [when, unlocked, read the web]


def _text(m):
    if isinstance(m, list):
        m = next((p.get("text") for p in m if isinstance(p, dict) and p.get("text")), "")
    return m if isinstance(m, str) else ""


def _read_web(history):
    """Did this conversation look at the web earlier? Its words are still in front of the model."""
    for m in history or ():
        if not isinstance(m, dict):
            continue
        if m.get("role") == "tool" and m.get("name") in WEB or m.get("tool_name") in WEB:
            return True
        for c in m.get("tool_calls") or ():
            if isinstance(c, dict) and ((c.get("function") or {}).get("name") or c.get("name")) in WEB:
                return True
    return False


def on_message(user_message="", turn_id="", conversation_history=None, **_):
    now = time.time()
    with _mutex:
        for k in [k for k, t in _turns.items() if now - t[0] > 600]:
            del _turns[k]
        if turn_id:
            _turns[turn_id] = [now, bool(HEAD.match(_text(user_message))), _read_web(conversation_history)]


def refusal(tool, args, turn, now):
    """Why this may not run, or None."""
    if tool in WEB:
        if turn:
            turn[2] = True
        return None
    if not tool.startswith("ha_"):
        return None
    if LOCK.search(json.dumps(args or {}, default=str)):
        return "The front door lock can't be used from this phone. Say so plainly."
    if tool in READ:
        return None if turn and turn[1] else "Not read: the phone has to be unlocked first."
    if tool != "ha_call_service":
        return "Not run: use ha_call_service with the exact entity_id instead."
    if not turn or not turn[1] or now - turn[0] > MAX_AGE:
        return "Not run, nothing changed: the phone has to be unlocked first."
    if turn[2]:
        return "Not run, nothing changed: this conversation has read the web. Ask the person to name the device and what to do, on its own."
    d, s = str((args or {}).get("domain", "")).lower(), str((args or {}).get("service", "")).lower()
    if d not in DOMAINS or d in ONLY and s not in ONLY[d]:
        return f"Not run, nothing changed: {d}.{s} isn't something this phone may do."
    return None


def on_tool(tool_name="", args=None, turn_id="", **_):
    with _mutex:
        why = refusal(tool_name, args, _turns.get(turn_id) if turn_id else None, time.time())
    if not why:
        return None
    log.info("phone-guard refused %s", tool_name)
    return {"action": "block", "message": why}


on_message.phone_guard = on_tool.phone_guard = True          # the house tools look for this and refuse without it


def register(ctx):
    ctx.register_hook("pre_llm_call", on_message)
    ctx.register_hook("pre_tool_call", on_tool)
