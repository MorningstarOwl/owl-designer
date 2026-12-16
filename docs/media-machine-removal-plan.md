# Taking the media machine out of the Owl setup

Plan of 2026-12-08. The media machine (`livingroom`, owls-nest-voice, 192.168.1.126) leaves the owl-designer setup
entirely (user, 2026-12-08). It stays in service for its other jobs (Ollama, the Pi workers' tunnel); only owl-node,
its Owl streams and its squeezelite players go. The hub (parliament) keeps the Home Assistant identity `livingroom`,
so the hub's MQTT device and the voice satellites don't change.

Done before this plan: the living room voice assistant moved to parliament's Whisplay HAT+ (see the hub move plan),
and the TV's optical receiver (Cubilux USB SPDIF) moved from the media machine to Loud-Owl (the user, 2026-12-08).

## Decisions

- **TV input on Loud-Owl** (the user moved it). It keeps its PipeWire name,
  `alsa_input.usb-0c76_Cubilux_SPDIF_Receiver-00.analog-stereo`.
- **Living room players on Loud-Owl** ("Living Room Speaker", "Living Room Announce"), next to the big speakers.
- **Bedroom player on sleepy-owl** ("Master Bedroom"), into the Bedroom TV ducker locally; the Wi-Fi music stream
  (`tx4` *Living Room to Bedroom*) goes away.
- **Announcements always reach the big speakers**, whatever the Loud-Owl source router is set to, and duck the music.
- **The box speakers and box mic go** with the media machine; Loud-Owl is the living room's only speaker system, and
  the Whisplay on parliament is the voice assistant's.

(The user moved the receiver and said to proceed without picking the other three; they are the recommended options.)

## What depends on the media machine today

- Blocks with `host: livingroom`: `duck1` Announcement ducker, `vol1` Living room volume, `duckb` Reply ducker (box),
  `lim1` Speaker limiter, `m1` Speaker level, `m4` TV level, `srclo` Loud-Owl source, `duckr` Reply ducker (Loud-Owl).
- 19 wires, including the TV (`w14`, `wr1`, `wr3a`), the players (`w1`, `w2`, `wbm1`), the box chain (`w3`, `w5`, `w6`,
  `wv4`, `wv5`) and the streams to parliament (`w7`, `wr5`) and Loud-Owl (`wr4`).
- Presets: Day, Night, TV, Music, Party, Movie and Bedtime set `vol1`; all but Day/Night/Shh set `srclo`.
- Home Assistant: the Music Assistant players `media_player.living_room_speaker`, `media_player.living_room_announce`
  and `media_player.master_bedroom`, used by about 20 automations (door, doorbell and laundry announcements, the
  bedroom music voice commands). Music Assistant identifies a squeezelite player by its MAC: moved with the same MAC,
  name and model, it stays the same player and the same HA entity.
- The Audio dashboard (`owlhouse/scripts/ha/dashboards/build-audio.py`): the box volume, mute and level tiles.
- `owlhouse/scripts/audio/living-room-routes.py`: it writes the box chain and the presets into the design, so it must
  change with it or a re-run would bring the box chain back.

## Afterwards

| Machine | Blocks | Local devices |
|---|---|---|
| **parliament** (hub) | `aec1`, `m2`, `assist1`, `vrep`, `aecb`, `refgb`, `assistb`, `vrepb` | Whisplay mic and speaker |
| **loud-owl** | `duck1`, `srclo`, `duckr`, `m4`, `eqlo`, `vollo`, `limlo`, `mlo` | TV receiver, RCA DAC, players `squeezelite-living-room`, `squeezelite-announce` |
| **sleepy-owl** | `duckt`, `volb` | bedroom mic, TV input, DAC, player `squeezelite-bedroom` |

Living room chain on Loud-Owl, all local: music → `duck1` (ducked by announcements, no longer mixing them in) →
`srclo` in2/in3; TV → `srclo` in1/in3 and `m4`; `srclo` → `duckr` (ducked by replies) → `eqlo` → `vollo` → `limlo` →
DAC. Announcements: `squeezelite-announce` monitor → `duck1|sidechain` and → `eqlo|in`, so they bypass the router.

Streams that cross the network:

| From → to | What |
|---|---|
| parliament → loud-owl | the living room replies (`vrep`) into `duckr|sidechain` |
| loud-owl → parliament | what the big speakers play (`limlo` out) into `aec1|reference` |
| parliament → sleepy-owl, sleepy-owl → parliament | the bedroom voice, as today |

`aec1`'s reference becomes `vrep` (the Whisplay) plus `limlo` out (everything Loud-Owl plays, announcements included).

## Steps

1. **Players.** Install `squeezelite` and `pulseaudio-utils` on Loud-Owl and sleepy-owl, with the package's own
   system `squeezelite.service` masked first (it would register a stray player). Copy the user units and env files
   from the media machine. For each player, stop and disable it on the media machine, then start it on its new
   machine with the same MAC, name and model, playing into its null sink (`squeezelite-living-room`,
   `squeezelite-announce`, `squeezelite-bedroom`). Check Music Assistant sees each player again.
2. **Design.** Move `duck1`, `srclo`, `duckr`, `m4` to loud-owl. Delete `vol1`, `duckb`, `lim1`, `m1` and their wires.
   Repoint the player and TV wires to loud-owl and sleepy-owl. Add the announcement → `eqlo` wire, turn off `duck1`'s
   `mix_sidechain`, and change `wr5` to `limlo|out → aec1|reference`. Take `vol1` out of the presets and the box items
   out of the panels. Preview, deploy, and make the same edit to the draft.
3. **Home Assistant and owlhouse.** `build-audio.py` without the box tiles; `living-room-routes.py` matching the new
   layout; apply the dashboard (after checking the live one has no hand edits).
4. **The media machine.** Remove its owl-node install (`install.sh --remove`) and take it out of the hub's node list.
   Remove its player units and env files (backups kept in `~/owl-squeezelite-backup-20261207`).
5. **Checks.** All wires ok, health clean. Quiet tones: the TV receiver into `m4`, each player's sink into its
   chain, the announcement reaching `limlo` with the router on TV. Then by ear: TV, music, an announcement, and
   "Hey Mycroft" with music playing.

Each step that restarts a machine's audio interrupts that room for a few seconds. TV audio on the big speakers stays
off from the receiver's move until step 2.

## Rollback

The media machine's units, env files and node.yaml are kept until 2026-12-15. The design before step 2 is saved as
`~/owl-hub-backups/2026-12-08-before-media-removal.json` on wiseowl, and in parliament's `dsp-history`.

## Done (2026-12-08, 09:00–09:45)

All five steps ran as planned.

1. **Players.** squeezelite-pulseaudio on Loud-Owl (user units `owl-squeezelite` and `owl-squeezelite-announce`,
   sinks `squeezelite-living-room` and `squeezelite-announce`) and on sleepy-owl (`owl-squeezelite-bedroom`, sink
   `squeezelite-bedroom`). They kept their MACs, names and models, so Music Assistant and Home Assistant kept the same
   three player entities.
2. **Design.** Deployed with no errors and the draft edited the same way. Loud-Owl now runs `duck1`, `srclo`, `duckr`,
   `m4`, `eqlo`, `vollo`, `limlo` and `mlo`. New wire `wa1` (announcements → `eqlo`), `wr4` lost its 20 ms latency
   (both ends on Loud-Owl), and the panels' box meters now show `mlo` / `limlo` / `vollo`. Streams: Loud-Owl `tx1` →
   Parliament RX 2 (`wr5`, the AEC reference); Parliament `tx1` → Loud-Owl RX 1 (`wv3`, replies into `duckr`).
   Parliament RX 3 and RX 4 are now unused. 32 wires, all ok.
3. **Home Assistant.** The Owl entities for `vol1`, `lim1`, `m1` and `duckb` went away with the blocks; no automation
   or script used them. `build-audio.py` lost the box tiles (the announcement ducking and the music player tiles moved
   into the living room speakers section), and its bedroom text names the player on sleepy-owl. `living-room-routes.py`
   now describes this layout, and running it against the live design changes nothing. The dashboard was applied (the
   live one matched the last generated one).
4. **Media machine.** The hub dropped it (`DELETE /api/dsp/nodes/livingroom`, which also unpairs it); `install.sh
   --remove` took its containers, units, `/etc/owl-node` and `/opt/owl-node`; the player units and env files are gone
   and their null sinks unloaded. Backups on the media machine: `~/owl-node-backup-20261208` (its `/etc/owl-node`,
   with node.yaml, and the current player units and env files) and `~/owl-squeezelite-backup-20261207`. Left there:
   `owl-ptp4l.service` (owned by the old N1 `aes67/install.sh`), the user unit `owl-aes67.service` (inactive) and the
   old owl-node images.
5. **Checks.** −35 dBFS tones: music through `duck1` → `srclo` → `duckr` → `eqlo` → `vollo` → `limlo` and on into the
   AEC reference on parliament; an announcement with the router on TV reaches `eqlo` and `limlo` (nothing through
   `srclo`); bedroom music reaches `duckt` and `volb`. The TV meter `m4` was silent (TV off): TV audio is still to be
   confirmed by ear. Home Assistant: DSP ok, design *Living room*, clock MASTER; "needs attention" flickered with
   Loud-Owl's PTP offset briefly at 12–18 µs, 14 minutes after Loud-Owl had rebooted.

Rollback after `install.sh --remove`: reinstall owl-node on the media machine from `~/owl-node-src/owl-node`, copy
node.yaml back from the backup, add it again in the designer by address, then put the saved design back.

## Afterwards: the TV on optical, and LG Sound Sync (2026-12-08, 09:50–10:10)

- With the TV's sound output on plain optical, the TV sent a bitstream: the receiver measured constant −10 dBFS
  white noise (no left/right correlation), and it played as loud static once the TV scene set Loud-Owl to 0 dB.
  Loud-Owl was muted and the router moved off the TV until the signal was clean.
- The user turned on **LG Sound Sync** on the TV. From then on the TV sends PCM (normal music statistics at the
  receiver) and webOS still reports `sound_output: external_optical`.
- Sound Sync carries the remote's volume inside the S/PDIF stream, but the Cubilux USB receiver passes only PCM to
  Linux (no IEC958 status or user bits), so Owl can't read it there. Instead the Home Assistant automation
  `audio_tv_volume_to_loud_owl` (owlhouse `build-audio.py`) follows the LG webOS entity's `volume_level` and
  `is_volume_muted` onto Loud-Owl's volume: 0.5 dB per TV step, TV 10 = −27 dB, TV 0 = −60 dB, at most +6 dB. It
  acts only while the TV's output is `external_optical`, and touches the mute only when the TV's mute changes.
- The TV, Music and Movie presets no longer set `vollo.gain_db` (they jumped Loud-Owl to 0 or +3 dB); Party and
  Bedtime still do. The live design, the draft and owlhouse `living-room-routes.py` agree.
