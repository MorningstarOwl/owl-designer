# Owl Router — the room layer

**What it is.** A Home Assistant conversation agent that sits between the voice satellite and the agent that answers
(Hermes), and gives every request a **room**: the area of the satellite that heard it.

```
satellite in the bedroom (owl-node block `area: Master Bedroom`)
  └─ HA pipeline ─ owl_router
       device_id → device registry → area
       1. room rules (room.py): "the lights" / "the fan" / "Grace's lamp" inside that area — deterministic, ~10 ms
       2. everything else → the fallback agent, with one line:   [room: Master Bedroom] turn the music up
```

**Why v2 exists.** v1 (2026-11-20) asked the `d3:4b` decision model two questions over a flat 23-device allowlist. It
was bypassed on 2026-12-19 in favour of calling Hermes directly, and **that bypass stands**: v2 makes no model call,
needs no Ollama and no `targets.json`, and does not ask Home Assistant's local intent matcher or the sentence
automations to be turned back on. It only adds the room.

**The rules** are `owl-designer/nyx/room.py`, one module shared (by copy at deploy) with the hub. Twenty-two tests:
`python3 -m unittest discover -s nyx/tests -v`. In order:

1. "here" / "in here" / "this room" → the node's area.
2. a named area wins (longest name first; HA area aliases such as *foyer* → *Front Foyer* are honoured).
3. a device class with no area ("the lights", "the fans") → the node's area.
4. "all/every/everywhere/house/downstairs" → only if the room is listed in `whole_house_areas`; otherwise she asks.
5. a device named as you would say it in its room ("main lights" → *Master Bedroom Main Lights*) → those devices.
6. anything else → the fallback agent, with the room line.

It never acts on a guess: a singular noun with more than one candidate, a device that lives in another room, two rooms
named, an indicator light ("the LED ring"), or a brightness request with no number all fall through to the agent.

## Settings (per config entry)

| Key | Default | What |
|---|---|---|
| `fallback_agent` | `conversation.hermes_agent` | who answers when the room layer does not |
| `room_layer` | `true` | resolve the room (`false` = pass everything through with the room line) |
| `dry_run` | `false` | say what it *would* do; act on nothing |
| `whole_house_areas` | `[]` | areas where "all the lights" may mean the whole house |
| `aliases` | `{}` | extra spoken names, on top of HA's own area aliases |

A file `owl_router.dry_run` in the HA config directory also turns dry-run on — handy for tuning without editing the
entry.

## Deploy

```bash
ha/owl_router/install.sh --check      # what would change
ha/owl_router/install.sh              # deploy + restart HA core
ha/owl_router/install.sh --rollback   # restore the previous version and restart
```

Backups go to `/config/owl_router.bak-<stamp>` (outside `custom_components/`, where a stray copy would be loaded as a
duplicate integration).

## Checking it, without speaking

```yaml
service: owl_router.resolve
data:
  text: "turn off the main lights"
  area: "Master Bedroom"
```

answers with the kind (`devices` / `area` / `house` / `denied` / `none`), the area, the verb, and the entities it would
touch. It acts on nothing — it is the same code path the agent uses. Logs: `ssh root@192.168.1.172 'ha core logs | grep
owl_router'` — `HANDLED …` lines carry the room and the reason, `DEFER …` lines say why it stepped aside.

## Rollback to v1 (the decision-model router)

The v1 files are in the backup directory the first deploy made. To bring the old behaviour back: restore that backup
and set both pipelines' `conversation_engine` back to `conversation.owl_router` / `conversation.owl_router_living_room`
with `prefer_local_intents: true` (settings snapshot: `~/owlhouse/ha/tools/pipelines_before_owl_router_20261120.json`).
