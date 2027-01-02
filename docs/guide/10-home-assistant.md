# 10. Home Assistant

[← The Network tab](09-network.md) · [Guide](README.md) · **Home Assistant** · [Recipes →](11-recipes.md)

Owl Designer works without Home Assistant, but it is made for it. There are three links, each optional:

| | What it gives you | What it needs |
|---|---|---|
| **The add-on** | The designer in Home Assistant's sidebar, behind its login | The add-on repository ([Installing](02-install.md#3-the-home-assistant-add-on-optional)) |
| **MQTT** | An entity for every control, meter and preset; health sensors | An MQTT broker (the Mosquitto add-on) |
| **The voice satellite** | Talking to Assist in any room, over the music | Home Assistant's Wyoming integration and an Assist pipeline |

## Entities over MQTT

Give the hub your broker once, at install time:

```bash
owl-node/install.sh --hub --mqtt mqtt://user:password@192.0.2.5:1883
```

or in `/var/lib/owl-node/mqtt.json` on the hub (`{"host": "192.0.2.5", "port": 1883, "username": "…", "password":
"…"}`). The password is never logged, shown by the API or copied to other machines. Home Assistant then finds one
device for the hub, with:

| Entity | For |
|---|---|
| `number` | every numeric parameter: live ones as sliders, others as boxes under *Configuration* (changing one restarts its block) |
| `switch` | every on/off parameter (*Mute*, *Loop until stopped*) |
| `select` | every choice (the Router's input, the wake word model), and **Preset** |
| `button` | every trigger (a Sound player's *Play* and *Stop*, *Push to talk*) and **Recall …** per preset |
| `sensor` | every meter (dBFS), what the assistant heard and replied, a Stream out's listeners |
| diagnostic sensors | the running design's name, the engine's state, PTP state and offset, NMOS nodes |
| `binary_sensor` **Needs attention** | on when something needs a look; its attributes list what ([Monitoring](13-operations.md#monitoring)) |

Entity ids are `<kind>.owl_dsp_<hub>_<control key>`, with the key's dots as underscores: the gain of the block
`vol1` on the hub `livingroom` is `number.owl_dsp_livingroom_vol1_gain_db`. A block's control keys are in its
inspector under **Advanced**. Name blocks before you build automations on them: the entity's name follows the label,
the id follows the block id.

Deploying a new design updates the entities: new controls appear, those of removed blocks go away.

### Automation ideas

- Turn the music down when a call starts: set `number.…_vol1_gain_db` to -30, back afterwards.
- Ring the doorbell: press `button.owl_dsp_<hub>_bell_play` when the doorbell's binary sensor turns on (the
  [doorbell recipe](11-recipes.md#a-doorbell-that-dips-the-music)).
- A night preset at 22:00: select *Evening* on the **Preset** select.
- Tell someone when **Needs attention** stays on for 5 minutes.

## Rooms and TVs

With Home Assistant's address and a token, the designer offers your rooms in a list instead of a text field, and a
**Screen** block can turn its TV on and pick its input. Make a long-lived access token in Home Assistant (your profile,
**Security**), and on the hub put both into `/opt/owl-node/.env`:

```
OWL_HA_URL=http://192.0.2.5:8123
OWL_HA_TOKEN=<the token>
```

Then run `owl-node/install.sh --hub` again. Every later run keeps the two lines, and `--dry-run` does not show the
token. It is a secret: it can do in Home Assistant what its user can do. `install.sh --remove` moves the file to `/var/lib/owl-node.removed-…/opt`; delete that folder to be rid of it.

## The voice assistant

The hub is a **Wyoming voice satellite**: Home Assistant's Assist hears you through the room's microphone, with the
music and the TV taken out by the echo canceller, and answers through the room's speakers, ducking the music.

### Wire it

![The voice chain: the room mic and the speaker feed into the echo canceller; its clean mic into the assistant; the assistant's replies into the ducker's sidechain](../images/hub-close-up.png)

1. **Echo canceller.** Add an **AEC** block (*Voice*). Wire the room's microphone into its **mic (voice to keep)**,
   and what the room's speakers play into its **reference (sound to remove)**: the output of your limiter (after the
   volume, so it matches what comes out of the speakers), plus the TV if it has its own speakers (an optical or HDMI
   audio capture). Several reference wires add up (Σ). Set **Mic channels** to the mic's (1 for most USB mics;
   Deploy… warns when they differ).
2. **Assistant.** Add a **Voice assistant** block (*Voice*). Wire the AEC's **clean mic** into its **listen**.
3. **Replies.** Wire the assistant's **reply** into a **Ducker**'s **sidechain** in the music chain, with **Mix
   sidechain into output** on: the reply plays over the music, and the music dips while it does.
4. **Deploy…** The dialog's *Voice assistant* line says what it will hear and where it will reply.

The microphone's placement matters more than any setting: close to where people talk, away from the speakers. The
AEC removes what you wired into its reference, so anything that plays in the room and is not in the reference (a
radio on a shelf) is heard as if someone spoke.

### Connect Home Assistant

1. The hub announces itself on the network: Home Assistant offers it under **Settings → Devices & services →
   Discovered**. (Or add the **Wyoming Protocol** integration by hand: host = the hub's address, port = 10700.)
2. On the new device, choose the **Assist pipeline** (the device's *Assistant* select).
3. Turn on **Wake word**: on a Panels page (the *Wake word* toggle) or with the device's switch in Home Assistant. It
   stays on across restarts and reboots.
4. Say the wake word. Two short rising blips say it heard you; then speak your command.

The wake word is detected on the hub (openWakeWord, or microWakeWord for a custom microWakeWord model), so nothing
goes to Home Assistant until it fires, and then only the command. Choose the word with the **Wake word model** control
(on a Panels page, or the select in Home Assistant). Custom models go in `/var/lib/owl-node/wake-models/` on the hub:
an openWakeWord `<name>.tflite`, or a microWakeWord `<name>.json` manifest with the `.tflite` it names (the same two
files a Home Assistant Voice PE takes, so one trained word can serve both; see `wake-words/` in the repository). The
select picks new files up when the voice controls are rebuilt (a deploy or a dsp restart). **Wake word model 2**
(default *none*) listens for a second word at the same time, to try a new word next to the old one. Without the wake
word, the **Push to talk** button (Panels, Home Assistant) opens the mic for one command.

If Home Assistant takes long to answer (a large language model loading), the satellite plays two soft pulses every few
seconds until the reply starts, so nobody says the wake word again. `OWL_VOICE_THINK=0` in the hub's environment turns
that off.

The satellite answers only the address Home Assistant first connected from. If Home Assistant moves, the assistant's
inspector can forget the old address while Home Assistant is offline; `install.sh --voice-allow IP` adds another.

### What it is doing

<img src="../images/inspector-voice.png" alt="The voice assistant's inspector: its port and area, and Voice assistant now" width="300" align="right">

Select the **Voice assistant** block. **Voice assistant now** shows:

- **Wyoming** port, what it **hears** and what it **replies into** (PipeWire node names);
- **Home Assistant**: connected, and from which address; **Answers only**: the address it trusts;
- **Wake word**: on or off, the model, and how many times it fired;
- **Last heard**: the last command, as Home Assistant understood it.

The same values are controls (*Voice state*, *Heard*, *Reply*, *Assist link*) for Panels and Home Assistant.

<br clear="right">

### One assistant per room

Add another **Voice assistant** block for each room, with its own **Wyoming port** (10701, 10702, …) and **Area**
(*Master Bedroom*), and deploy. Each is a satellite of its own: Home Assistant discovers it as
`owl-dsp-<hub>-<block id>` (or add it by the hub's address and that port), in that area, with its own wake-word switch
and controls.

The assistant's *listen* and *reply* are on the hub. For a room whose microphone is on a node:

1. Put that room's **AEC on the hub**. Wire the node's mic into its *mic* (it crosses the network in the node's
   sender) and the signal you send to that room's speakers into its *reference*.
2. Wire the AEC's *clean mic* into the room's assistant.
3. Wire the assistant's *reply* into a block on the hub that feeds that room (a ducker's sidechain, or a mixer), so
   the answer travels to the room with its music.

A Wi-Fi node is good enough for a room's microphone: the voice tolerates the drift that music in step would not.

Next: [Recipes →](11-recipes.md)
