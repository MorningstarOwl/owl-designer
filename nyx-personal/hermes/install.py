#!/usr/bin/env python3
"""Puts this folder into the Hermes agent nyx-phone: her character with the house's devices listed at its end (they stay out of
the repository), the guard and the door. Run on WiseOwl after a change here or to HASS_ENTITY_ALLOWLIST. Hermes reads SOUL.md on every
message; a changed plugin needs reload.py."""
import json, os, re, shutil, urllib.request
here = os.path.dirname(os.path.abspath(__file__)); P = os.path.expanduser('~/.hermes/profiles/nyx-phone/')
env = dict(re.findall(r'^(HASS_\w+)=(.*)$', open(P + '.env').read(), re.M))
soul = open(here + '/SOUL.md').read()
if env.get('HASS_TOKEN'):
    r = urllib.request.Request(env['HASS_URL'].rstrip('/') + '/api/states', headers={'Authorization': 'Bearer ' + env['HASS_TOKEN']})
    names = {s['entity_id']: s['attributes'].get('friendly_name', '') for s in json.load(urllib.request.urlopen(r, timeout=15))}
    ids = sorted(e for e in env['HASS_ENTITY_ALLOWLIST'].split(',') if e in names)
    assert not any(e.startswith('lock.') for e in ids)
    skip = ('wheel_of_the_year', 'openweathermap', 'camera_', 'doorbell')
    soul += '\n## Devices\n' + ''.join(f'- {e}: {names[e]}\n' for e in ids if not any(x in e for x in skip))
open(P + 'SOUL.md', 'w').write(soul)
env.get('HASS_TOKEN') or print('no house token: character without devices')
for d in ('phone-guard', 'phone-door', 'phone-mail', 'phone-history', 'phone-models'):
    os.makedirs(P + 'plugins/' + d, exist_ok=True)
    for f in ('plugin.yaml', '__init__.py'): shutil.copy(f'{here}/{d}/{f}', f'{P}plugins/{d}/{f}')
# This agent's own copies of two plugins. Without a working guard the house tools don't exist and don't run.
def patch(f, old, new):
    x = open(P + f).read()
    if new in x: return
    assert x.count(old) == 1, f + ' changed: look before connecting the house'
    open(P + f, 'w').write(x.replace(old, new))
H = 'plugins/homeassistant/tools.py'
patch(H, 'def _get_config():\n', '''def _guarded() -> bool:
    """nyx-phone: True only while the phone-guard plugin's hooks are live in this profile."""
    try:
        from hermes_cli.plugins import get_plugin_manager
        hooks = get_plugin_manager()._hooks
        return all(any(getattr(cb, "phone_guard", False) for cb in hooks.get(h, ())) for h in ("pre_llm_call", "pre_tool_call"))
    except Exception:
        return False


def _get_config():
    if not _guarded():
        raise ValueError("the phone guard is not running, so the house is switched off for this agent")
''')
patch(H, '    return bool(get_secret("HASS_TOKEN"))\n', '    return _guarded() and bool(get_secret("HASS_TOKEN"))\n')
# The quick house command (ha_assist) can work the front door lock. The plugin is shared with the room Nyxes, so it is not patched
# here: it runs only for an agent whose own .env has HASS_ASSIST_COMMANDS=1, and the phone's must not.
assert '_switched_on()' in open(P + 'plugins/wiseowl-local/tools/ha_assist.py').read(), 'ha_assist has no switch per agent: look before connecting the house'
assert not re.search(r'^HASS_ASSIST_COMMANDS=', open(P + '.env').read(), re.M), 'take HASS_ASSIST_COMMANDS out of the phone agent\'s .env'
print(len(soul), 'characters')
