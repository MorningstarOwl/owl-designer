# Moving the hub to parliament

Plan of 2026-12-07. The Owl Designer hub and house clock move from the media machine (`livingroom`, 192.168.1.126,
Ryzen 7 8745HS) to **parliament** (Raspberry Pi 5, 192.168.1.241, wired `eth0` with the PTP hardware clock `ptp0`).
The media machine stays in service as a node: it keeps its speakers, mic, TV input, Squeezelite players and video
sender.

Decisions (user, 2026-12-07):

- **Home Assistant keeps the old names.** The hub's HA identity stays `livingroom`: the 139 MQTT entities
  (`owl_dsp_livingroom_*`) and the voice satellites (`owl-dsp-livingroom`, `owl-dsp-livingroom-assistb`) do not change.
- **The Bedroom stream block (`bedso`) is dropped.** It has had no listeners since sleepy-owl took over the bedroom.

Checked before planning:

- Two Hey Mycroft engines use **13% of one Pi 5 core** (60 s of audio in 8 s, measured on parliament with the 0.14.1
  image). The engine on the media machine uses ~30% of one Ryzen core in total; the AECs run in PipeWire and are light.
- parliament already holds a hub backup (`/var/lib/owl-node/hub-backup.json`), paired with the house key.
- Nothing on the old hub is left out of the backup except `mqtt.json` (the MQTT password): the sound library is
  empty and there are no custom wake-word models.

## Where everything runs afterwards

| Machine | Blocks | Why |
|---|---|---|
| **parliament** (hub, PTP grandmaster) | `aec1`, `m2`, `assist1`, `vrep` (living room voice); `aecb`, `refgb`, `assistb`, `vrepb` (bedroom voice) | Voice assistants run on the hub only, and their listen input must come from an AEC on the hub |
| **livingroom** (node: agent, audio, dsp, video-enc; PTP backup) | `duck1`, `vol1`, `duckb`, `lim1`, `m1`, `m4`, `srclo`, `duckr` | They touch only the media machine's own devices (the speaker, the TV input, the two squeezelite sinks): the speaker chain keeps playing if the hub is down |
| **loud-owl** | `eqlo`, `limlo`, `vollo`, **`mlo`** (moved from the hub) | The meter sits next to what it measures, no stream to the hub for it |
| **sleepy-owl** | `duckt`, `volb` | Unchanged |

Streams that cross the network afterwards:

| From → to | What | Sender |
|---|---|---|
| livingroom → parliament | built-in mic (1 ch) and the AEC reference (`lim1` + `duckr`, 4 ch) | livingroom tx (multicast) |
| parliament → livingroom | living room replies (`vrep`, 2 ch) into `duckb` / `duckr` sidechains | parliament tx 1 (multicast) |
| parliament → sleepy-owl | bedroom replies (`vrepb`, 2 ch, latency 200 ms) | parliament **tx 2, its own**: a sender that also feeds a wired receiver stays multicast, which Wi-Fi loses |
| sleepy-owl → parliament | bedroom mic and reference (4 ch) | sleepy-owl tx (as today) |
| livingroom → loud-owl | `duckr` out into `eqlo` | livingroom tx (as today) |

## Phase 0: preparation (no downtime)

1. **Code: a hub's Home Assistant identity.** `install.sh --ha-name livingroom --ha-label "Living Room"` (node.yaml
   `ha: {name, label}`), used for the MQTT device and object ids, the base topic and the voice satellites' mDNS
   names and HA names, instead of the hostname. Tests; a release (0.14.2 or later, together with the stalled-AES67
   health work on `claude/pensive-jennings-920562` if that lands first, since it covers the hub → sleepy-owl reply
   path that stalled silently on 2026-12-05).
2. **Images.** Build the new arm64 image on parliament and amd64 for the media machine; update loud-owl, sleepy-owl
   and wiseowl to the same version.
3. **Streams on parliament** (still a plain node, harmless):
   `install.sh --tx 'Parliament|channels=8' --tx 'Parliament to Bedroom' --rx 'Parliament RX 1' --rx 'Parliament RX 2'`.
4. **Re-place the blocks on the old hub first.** Deploy the design with `host: livingroom` on `duck1`, `vol1`, `duckb`,
   `lim1`, `m1`, `m4`, `srclo`, `duckr`, with `mlo` on `loud-owl` and `bedso` and its wire `wb1` removed. On the old
   hub `livingroom` *is* the hub, so nothing moves today except `mlo`. After the switch the same design puts those
   blocks on the media machine with no further edit. Check the deploy and the living room assistant afterwards.
5. **Backups for rollback.** `GET :8362/api/dsp/backup` and Design ▾ → Export from the old hub, plus a tarball of
   the media machine's `/var/lib/owl-node` (kept on wiseowl).
6. **Note Home Assistant's side:** the pipeline each Wyoming satellite uses, and whether the HA add-on is installed
   (its `engine_url` points at the hub).

### What Phase 0 found (2026-12-07)

- **Backups** are in `~/owl-hub-backups/2026-12-07-before-move/` on wiseowl (mode 700, they hold the house key and
  the MQTT password): `hub-backup.json` (`GET :8362/api/dsp/backup`), `design.json` (the deployed design, 23 blocks,
  36 wires), and tarballs of the media machine's `/var/lib/owl-node` and `/opt/owl-node`.
- **Home Assistant's Wyoming entries:** "Owl DSP Living Room" (assist1, pipeline *Hermes Living Room*, area Living
  Room) and "Owl DSP Living Room Bedroom assistant" (assistb, pipeline *Hermes*, area Master Bedroom, wake word
  hey_mycroft). The other Wyoming entries (openwakeword ×2, faster-whisper, piper, chatterbox-turbo) do not involve
  the hub. `owl_router` talks to Ollama, not to the hub.
- **Add-on:** Owl Designer 0.14.1 is installed and started, `engine_url: 192.168.1.126` (step 12).
- **The dropped Bedroom stream** still has HA parts: `automation.master_bedroom_owl_stream` (on, last fired
  2026-11-29; it played `http://192.168.1.126:8370/bedroom.wav` on the Connect AUX-2, whose output is now
  unavailable) and `sensor.owl_dsp_living_room_bedroom_stream_listeners` (0). The automation will fail quietly once
  `bedso` is gone: turn it off, and take it and the sensor out of `build-audio.py`'s Grown-ups view (step 13).
- **Its player** `owl-squeezelite-bedroom.service` (Music Assistant's "Master Bedroom") now plays into its parking
  null sink `owl-bedroom-park` (autoconnect off), so it is silent rather than leaking into the living room. Stop and
  disable it, or give it a new destination, when tidying Home Assistant (step 13).
- **Done on 2026-12-07:** owl-node 0.14.1 with the `hub-ha-identity` branch (uncommitted) on the media machine,
  parliament, loud-owl and sleepy-owl (wiseowl: waiting for its sudo password); parliament's tx1 (8 ch), tx2, rx1,
  rx2; the re-placed design deployed on the old hub (22 blocks, 35 wires, every wire ok but `w2`, the announcement
  player, pending until it plays as before; health clean; both Wyoming satellites answer with their old names). The
  designer's draft got the same edits and keeps its undeployed `aec2` block and Loud-Owl volume of -21 dB.

## Phase 1: the switch (about 30–45 minutes)

During this phase both voice assistants are offline, and the living room speakers are silent between steps 7 and 9.
loud-owl and sleepy-owl keep playing their own parts.

7. **Demote the media machine:** `owl-node/install.sh --roles agent,audio,dsp,video-enc` (streams kept). Its
   registry, designer, MQTT bridge, MediaMTX and the hub-only blocks stop, its engine restarts as a node, its clock
   turns backup and it drops its own registry (all automatic since the fixes after the first attempt; check for the
   lines "node.yaml changed: recreating the containers", "its PTP grandmaster turns backup" and "dropping this
   machine's own registry", and `curl :8362/healthz` saying `"mode": "satellite"`).
8. **Make parliament the hub.** Copy `mqtt.json` and `dsp-mqtt.json` from the media machine straight to parliament
   over SSH (the password is never displayed), check that parliament's `hub-backup.json` holds the Phase 0 design, then
   `owl-node/install.sh --hub --restore-from /var/lib/owl-node/hub-backup.json --old-hub-stays --ha-name livingroom --ha-label "Living Room"`.
   It becomes grandmaster ("its PTP backup turns grandmaster"), restores the designs without renaming `livingroom`
   and re-pairs loud-owl, sleepy-owl and wiseowl with the house key.
9. **Pair the media machine with the new hub** (its pairing code, `install.sh --pairing-code` there). The design's
   `livingroom` blocks start on it, and the speakers come back.
10. **Clock.** parliament grandmaster; livingroom, loud-owl, sleepy-owl (system clock, Wi-Fi) and wiseowl following
    it; the media machine as backup.

### Phase 1 attempt (2026-12-07, 20:31–20:40): rolled back

Steps 7–9 ran (parliament hub and grandmaster, the backup restored, the four nodes paired), then were rolled back:
the media machine is the hub and grandmaster again with the Phase 0 design, and parliament is a plain node. The
living room speakers and both assistants were off for about 9 minutes. What it found:

1. **Blocker (resolved 2026-12-07, after the attempt): stream moves work on the hub only.** The living room players now play into their own null sinks on the media machine (`squeezelite-living-room`, `squeezelite-announce`, made by owlhouse's `media-machine/owl-squeezelite*.service`), and `w1`/`w2` are plain links from the sinks' monitors into `duck1`, deployed on the old hub with every wire ok; a -30 dBFS test tone ducked by an announcement tone measured -33.0 → -42.4 → recovering at `duck1`'s output. The design no longer has a move wire. What the attempt said: `w1` and `w2` *move* the squeezelite players' streams (Music
   Assistant's living room player and the announcements) into `duck1`. With `duck1` on the media machine as a node
   the engine refuses: "stream moves work on the hub only (satellites have no WirePlumber hook yet)", so living
   room music cannot reach the speakers. Before retrying, pick one: moves on satellites (a WirePlumber hook in the
   node's dsp role); squeezelite playing straight into a sink the node's share creates (like the bedroom player's
   `-o owl-bedroom-park`), wired without a move; or the players running on parliament and reaching the media
   machine over AES67.
2. **A role change did not restart the engine** (fixed: install.sh recreates the containers when node.yaml changes). Compose sees the same `dsp` service definition, so `owl-node-dsp-1`
   kept its old mode: after step 7 the media machine still ran the *hub* engine (MQTT bridge, voices, deployer)
   next to parliament's, and parliament's engine stayed a satellite, so `--restore-from` got a 404 on
   `/api/dsp/restore`. Worked around with `docker restart owl-node-dsp-1` on both. install.sh should recreate
   the containers when the roles change, and its restore should wait for the hub-mode engine.
3. **Restore renamed the old hub** (fixed: `--old-hub-stays`). `restore()` rewrites `pw:livingroom:*` to the new hub's name and drops
   `host: livingroom`, which is right when the old hub is gone but wrong here, where it stays on as a node. Worked
   around by restoring a copy of the bundle whose `hub` is `parliament` (no rename). A restore option that keeps
   the names is needed.
4. **`--hub` kept an existing PTP role** (fixed: the clock follows a hub role change; a demoted hub also drops its
   own registry). parliament already had `owl-ptp4l.service` as backup, and `--ptp`
   defaults to `keep`, so step 8 needs `--ptp grandmaster` (it was passed; the plan and the operations guide lack it).
5. **Not diagnosed:** while `w1` failed, the recompile also reported "no free AES67 receiver on the hub" and
   "parliament has no AES67 sender", and parliament's PipeWire showed its two senders but no receiver nodes. It may
   only follow from the failed compile; check it on a dry run before the next attempt.

Left in place for the next attempt (mode 600, they hold the house key or the MQTT password): parliament's
`/var/lib/owl-node/mqtt.json` and `dsp-mqtt.json`, `~/hub-restore-keep-names.json` on parliament, and
`~/hub-backup-livingroom-phase0.json` on parliament and on the media machine.

### Phase 1 done (2026-12-07, 21:02–21:06; fixes until 21:15)

parliament is the hub and PTP grandmaster; the media machine is the node `livingroom` (PTP backup) running the
speaker chain; loud-owl, sleepy-owl and wiseowl are paired with parliament. The living room speakers were silent
21:02:35–21:06. Checked: all 35 wires ok and health clean; music and announcement tones through the new hub measured
as before the move (-33.0 → -42.4 dBFS ducked); a -50 dBFS tone injected into `vrepb` arrived on sleepy-owl at the
expected level (-18 dB reply volume) over unicast; MQTT connected as `owl-dsp/livingroom` with the same 136 entities;
both Wyoming satellites answer on 192.168.1.241 with their old names and areas. Home Assistant is **not** connected
to them yet (both `disconnected`): step 11.

What this run needed:
- **A third hub receiver** (`--rx 'Parliament RX 3'`): the media machine's two senders and sleepy-owl's each need one;
  the stream table above counted one sender for the media machine.
- **A Wi-Fi-aware sender choice** (compiler): the bedroom replies were packed next to the living room's on
  parliament's 8-channel tx1, which stayed multicast, and sleepy-owl got 55 packets/s. Fixed in code and on parliament.
- **The primary assistant's area** (voice): it announced parliament's (empty) area instead of its block's
  "Living Room". Fixed in code and on parliament.
- **A stale design**: parliament still had the design from the first attempt in its state, and the restore's own
  deploy failed (it ran before the nodes reported their streams), so the old design stayed loaded until the restored
  one was deployed by hand. Worth a follow-up: a restore that cannot deploy should still load the restored design.
- The images on parliament and the media machine are built from the `hub-ha-identity` branch plus these uncommitted
  fixes, still tagged 0.14.1.

## Phase 2: Home Assistant and the house

11. **Voice satellites.** If HA has not followed them to 192.168.1.241 by itself (same names, re-announced over
    mDNS), change both Wyoming entries' host to 192.168.1.241 (ports 10700 and 10701). Check their pipelines and
    that both wake switches are on.
12. **MQTT.** Same device and entities: check they are available again. Set the Owl Designer add-on's
    `engine_url` to `192.168.1.241` (it holds a bare address today).
13. **owlhouse repo.** About a dozen scripts call the hub's API at 192.168.1.126 (`scripts/checks/*`,
    `scripts/ha/dashboards/build-audio.py` and `audio.json`, `scripts/ha/setup-*.py`,
    `scripts/audio/living-room-routes.py`, `.claude/launch.json`). Point the ones for the designer and engine
    (`:8361`, `:8362`, the voice ports) at parliament; addresses meant for the media machine itself stay.

### Phase 2 done (2026-12-07, 22:15–22:25)

- **Voice satellites.** HA had not followed the mDNS announcements: both entries stayed on 192.168.1.126 and the
  voices reported HA "disconnected". Both entries support HA's reconfigure flow, which keeps the entry, its device,
  entity IDs, area and pipeline: `POST /api/config/config_entries/flow {"handler": "wyoming", "entry_id": ...}`
  opens it (its form shows the current host as `suggested_value`), then `{"host": "192.168.1.241", "port": 10700}`
  (10701 for the bedroom). Both ended `reconfigure_successful`; within seconds both voices reported HA connected
  from 192.168.1.172 and were listening for the wake word. Pipelines unchanged (*Hermes Living Room*, *Hermes*),
  mute switches off.
- **Add-on.** `engine_url` set to `192.168.1.241` through the Supervisor API and the add-on restarted. Through its
  ingress, `/api/dsp/status` lists `livingroom` among the satellites, so it reaches parliament. All 136 Owl DSP MQTT
  entities available.
- **owlhouse.** Hub defaults moved to .241 in `scripts/checks/{designer.sh, dsp-blocks.py, ducking.py,
  ptt-voice.py, voice-diag.py, aec-erle.py, owl-node.sh, aes67.sh}` (aes67.sh also `HUB_IF=eth0`),
  `scripts/ha/setup-{mqtt,voice-satellite}.py`, `scripts/audio/living-room-routes.py` and `.claude/launch.json`.
  `media-machine/install-squeezelite-announce.sh` now reads `MEDIA_HOST` (it installs on the media machine, not the
  hub). `owl-node.sh` expects `parliament livingroom loud-owl sleepy-owl` (owlpi no longer runs owl-node), and
  reports a unicast receiver as WARN: the node's wire watcher counts only multicast, so sleepy-owl's RX read
  0 pkt/s while `/proc/net/snmp` on it showed 1000 datagrams/s and no errors. Left alone: `satellite/owl-node/`
  (the old 0.7.0 copy) and the dated docs.
- **Bedroom stream.** `automation.master_bedroom_owl_stream` turned off. `build-audio.py` drops the stream URL,
  the listeners sensor, the automation tile and `script.audio_bedroom_stream_on` (now in `RETIRED`, deleted from
  HA), and the bedroom playlist script no longer starts the stream. Applied: 27 entities referenced, none missing.
  The live dashboard matched the last generated `audio.json` before it was overwritten. Music Assistant's *Master
  Bedroom* player is still parked on its silent sink.
- **Checks.** Designer and owl-node health clean apart from that WARN; 35 wires ok; all nodes up.
- **Spoken tests (the user, 2026-12-07).** Bedroom (sleepy-owl): works. Living room: does not respond to the wake
  word (the voice reports listening, 0 detections). Left as is: the user plans to move the living room voice
  assistant onto parliament itself later.

### After the move: bedroom music, and Loud-Owl's mixed feed (2026-12-07, 22:35–22:50)

- **Bedroom music has a path again.** Music Assistant's *Master Bedroom* squeezelite (media machine) plays into its
  own null sink `squeezelite-bedroom` (the living room players' pattern; the `owl-bedroom-park` sink is gone), and
  wire `wbm1` takes its monitor into `duckt|in` on sleepy-owl, next to the TV, so replies duck it and the bedroom
  AEC's reference includes it. It travels on a sender of its own, *Living Room to Bedroom* (`tx4`), unicast to
  sleepy-owl's new `rx2`. A −50 dBFS tone into the sink read −54.5 dBFS at `duckt.out` and 12 dB less at `volb.out`
  (its gain was −12 dB: four presses of the dashboard's bedroom Quieter). sleepy-owl then took 2000 datagrams/s, no
  errors.
- **Loud-Owl had been getting the box speaker chain mixed in since Phase 1.** The media machine had two 2-channel
  senders for three stereo sources off the machine (mic, `lim1` out, `duckr` out), so the compiler's last resort put
  `owl-lim1-out` and `owl-duckr-out` on the same channels of *Living Room*, which also fed Loud-Owl RX 1: Loud-Owl
  played the box's music whatever its source router said. The compiler gave no warning. A third sender (`tx3`,
  *Living Room 3*) now carries `duckr` alone, which needs a fourth hub receiver (`rx4`, *Parliament RX 4*).
- **Streams added** by one line in each node's `/etc/owl-node/node.yaml` (backups `node.yaml.before-<id>`) and a
  restart of its audio, agent and dsp containers: a re-run of install.sh with `--tx`/`--rx` would rewrite every
  stream, video included. Each restart dropped that machine's audio for a few seconds; the hub re-made the links.
- **A stale patch removed:** *Living Room RX 2* still took sleepy-owl's sender from when the media machine was the
  hub (not in the hub's patch list); unpatched through the designer's `/api/patch`.

### The living room voice on parliament's Whisplay HAT+ (2026-12-08)

The user decided the media machine leaves the owl-designer setup entirely. As the first step, the living room voice
assistant now uses a PiSugar **Whisplay HAT+** on parliament: ES8389 codec (speaker and two mics), a 2.8″ ST7701P
480×640 DSI screen and GT911 touch.

- **Drivers:** PiSugar's `whisplay-plus` installer (github.com/PiSugar/whisplay-plus, cloned at
  `~/vendor/whisplay-plus` on parliament), run by the user, then a reboot. It builds two out-of-tree modules for the
  running kernel (`st7701p_pisugar`, `snd-soc-whisplay-soundcard`), so after a kernel upgrade it has to be run again.
  Its `/etc/asound.conf`, which made the HAT the raw ALSA default and bypassed PipeWire, was deleted.
- **In PipeWire** (the host's, which Owl uses on parliament): `alsa_output.platform-sound.stereo-fallback` and
  `alsa_input.platform-sound.stereo-fallback`. The codec's own `speaker` and `mic` controls are at 80 of 100, and
  WirePlumber set the sink to 40%. A −40 dBFS tone through the speaker came back on the mic about 43 dB above the
  background.
- **Design:** `wwm1` (Whisplay mic → `aec1|mic`) replaces `w8` (the box mic, whose stream to parliament RX 2 stopped);
  `wws1` (`vrep` → Whisplay speaker) and `wwr1` (`vrep` → `aec1|reference`) add the replies. `w7` and `wr5` stay in
  the reference while the box and Loud-Owl still play in the room. `duckb` no longer mixes the replies into the box
  speakers (`mix_sidechain` off), so they come only from the HAT; the music still ducks under them. Afterwards: mic
  −43.6 dBFS, clean −47.3 dBFS, listening for the wake word. Spoken test (the user): "Hey Mycroft" near parliament
  gets a reply from the HAT.
- **Boot race found on the reboot:** the primary satellite tried to resume wake mode three seconds before the design
  was restored, failed with "no microphone" and never retried, so the living room assistant stayed idle. It was put
  back with the `voice.wake_word` control; the code fix is a separate task.

## Checks

- The living room: "Hey Mycroft", a reply heard clean, and music ducked under it. Same for the bedroom.
- Squeezelite music plays in the living room and on Loud-Owl; an announcement ducks it.
- A test tone from parliament to sleepy-owl arrives whole (the Wi-Fi unicast path).
- The designer's health strip and events are clean; parliament's CPU and memory over a day.

## Rollback (keep for a week)

The media machine's state stays in place. `owl-node/install.sh --hub --ptp grandmaster` there, re-pair the nodes
(`--restore-from` its own backup), demote parliament (`--ptp backup`), and put HA's satellites back on 192.168.1.126.

## Not part of this move

- The media machine's video test pattern sender (`vtx1`, H.265) uses ~67% of a Ryzen core all the time; remove it
  if nothing watches it.
