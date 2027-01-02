# How Owl Designer works

A technical description of the whole system: the engine, the designer, the network audio, voice, pictures, security and the parts around
them. It describes the code of version 0.15.0 ([changelog](../owl-node/CHANGELOG.md)).

- To install and use it, read the [guide](guide/README.md).
- For the development history and measurements, see [architecture.md](architecture.md) and [lab-notes.md](lab-notes.md).
- Addresses such as `192.0.2.10` are examples. Replace them with your own.

## Contents

- [1. What it is](#1-what-it-is)
- [2. The system at a glance](#2-the-system-at-a-glance)
- [3. Machines, containers and files](#3-machines-containers-and-files)
- [4. Clock and network audio](#4-clock-and-network-audio)
- [5. Discovery and patching (NMOS)](#5-discovery-and-patching-nmos)
- [6. The design](#6-the-design)
- [7. Blocks](#7-blocks)
- [8. The compiler](#8-the-compiler)
- [9. The deployer](#9-the-deployer)
- [10. Nodes](#10-nodes)
- [11. Controls, panels, presets and MQTT](#11-controls-panels-presets-and-mqtt)
- [12. Voice](#12-voice)
- [13. Pictures, TVs and casting](#13-pictures-tvs-and-casting)
- [14. Tools in the designer](#14-tools-in-the-designer)
- [15. Security](#15-security)
- [16. Backup and recovery](#16-backup-and-recovery)
- [17. Health and monitoring](#17-health-and-monitoring)
- [18. The browser side](#18-the-browser-side)
- [19. The API](#19-the-api)
- [20. Home Assistant](#20-home-assistant)
- [21. Companion parts](#21-companion-parts)
- [22. Development, tests and releases](#22-development-tests-and-releases)
- [23. Settings by environment variable](#23-settings-by-environment-variable)

---

## 1. What it is

Owl Designer turns the Linux machines of a house into one audio and video routing system. Every machine's sound cards, microphones, app
streams and TVs appear on one canvas in the browser. You wire them together, with processing blocks in between, and press **Deploy**. The
system works out what each wire needs: a link inside one machine, or a synchronized network stream between two.

Five ideas explain most of the code:

1. **A wire is a wire.** Nobody picks a transport. The compiler decides, from where the two ends are.
2. **The design is the only truth.** It is one JSON document on the hub. Everything that runs is derived from it and can be rebuilt from it.
3. **Deploying is a transaction.** It shows its plan, checks its result, and goes back by itself if something is missing.
4. **Only touch what you made.** The deployer records every link and patch it creates. Links made by apps or by WirePlumber are left alone.
5. **The host keeps its own sound server.** Blocks are extra client processes of the PipeWire that the desktop already runs.

## 2. The system at a glance

```mermaid
flowchart LR
  subgraph HA["Home Assistant (optional)"]
    addon["Add-on: designer in the sidebar"]
    broker["MQTT broker"]
    assist["Assist pipelines"]
  end
  subgraph HUB["Hub"]
    controller["controller :8361"]
    dsp["dsp engine :8362"]
    agent["agent :8360"]
    audio["audio"]
    registry["NMOS registry :8010"]
    mtx["MediaMTX"]
  end
  subgraph NODE["Node (one or more)"]
    nagent["agent :8360"]
    naudio["audio"]
    ndsp["dsp executor :8362"]
    screen["TV programs"]
  end
  browser["Browser"] --> controller
  addon --> dsp
  controller --> dsp
  dsp <--> broker
  assist <--> dsp
  nagent --> registry
  agent --> registry
  dsp -- "share of the design" --> ndsp
  controller -- "IS-05 patch" --> nagent
  audio <-- "AES67 audio, PTP clock" --> naudio
  ndsp --> screen
```

| Part | What it is |
|---|---|
| **Hub** | One machine. It serves the designer, holds the design, compiles and deploys it, and runs the registry, the voice satellites and the camera relay. It is also a node: its own sound cards are in the designer |
| **Node** | Any other machine. It offers its devices, sends and receives network audio, and runs the blocks that are placed on it |
| **Home Assistant** | Optional. Shows the designer in its sidebar, gets an entity for every control, and runs the voice pipelines |

### Network ports

| Port | What | Where |
|---|---|---|
| 8360/tcp | NMOS node API, IS-05, status | every machine |
| 8361/tcp | designer, Network page, join line | hub |
| 8362/tcp | engine API, WebSocket, metrics | every machine with the `dsp` or `hub` role |
| 8010, 8011/tcp | NMOS registry and its query WebSocket | hub |
| 5004/udp on `239.69.x.x` | AES67 audio | every machine |
| PTP (Ethernet layer 2; optionally 319 and 320/udp) | clock | every wired machine |
| 9875/udp on `239.255.255.255` | SAP announcements | every machine |
| 10700/tcp and up | voice satellites, one port each | hub |
| 10710/tcp | Nyx phone block | hub |
| 10720/tcp | Nyx cast block, sound | machine with the block |
| 10730/tcp and 1900/udp | DLNA player block | machine with the block |
| 10740/tcp | a phone's screen | machine with a Screen |
| 10741/tcp | what a Screen shows, for the hub and other Screens | machine with a Screen |
| 8370/tcp and up | Stream out blocks | hub |
| 8889/tcp, 8189/udp | browser previews (WebRTC) | hub |
| 8890/udp | SRT into MediaMTX | hub |
| 5353/udp | mDNS | every machine |

## 3. Machines, containers and files

### One image, several roles

Everything in `owl-node/` is one container image. The command decides the role.

| Role | Runs on | What it does |
|---|---|---|
| `agent` | every machine | The NMOS node: registers the machine's senders and receivers (IS-04), accepts patches (IS-05), reports clock and packet status |
| `audio` | every machine with sound | Runs the AES67 senders and receivers as PipeWire client processes |
| `dsp` | hub and nodes | On the hub: inventory, compiler, deployer, controls, voice, MQTT. On a node: the executor of its share of the design |
| `controller` | hub | Serves the designer and the Network page, forwards the API to `dsp`, sends IS-05 patches |
| `video-enc`, `video-dec` | optional | The older H.265 and JPEG XS video endpoints, experimental |

Two other images run on the hub: `rhastie/nmos-cpp` (the registry) and `bluenviron/mediamtx` (previews and camera relay). Both are pinned by
digest.

The containers are started by Docker Compose, with profiles `audio`, `hub`, `dsp`, `video-enc` and `video-dec`. They use host networking,
because multicast, mDNS and clock-timed RTP do not survive NAT. Only the registry is bridged, which keeps its own mDNS responder off the
network. The containers run as the desktop user, not as root. Real-time priority comes from `ulimits` (`rtprio` 95, `nice` 40, no time limit).

The host's PipeWire socket directory `/run/user/<uid>` is mounted read-only at `/run/owl-host-user`. A process in the container is therefore an
ordinary client of the host's own PipeWire. If the host's PipeWire restarts, the containers find it again.

The image is Ubuntu 26.04 with PipeWire 1.6.2 for amd64 and arm64. It also holds the LADSPA plugins (swh, LSP, and the project's own
`owl_ducker`), two wake word engines, GStreamer with JPEG XS, and a *kit* for joining new machines.

### On the host, outside the containers

| Service | What it does |
|---|---|
| `owl-node.service` | Starts the containers at boot, once the desktop user's PipeWire socket exists |
| `owl-ptp4l.service` | `linuxptp`: disciplines the network card's hardware clock |
| `owl-node-ptpstat.service` | Reads the clock state every 2 s and writes `/run/owl-node/ptp.json` |
| `owl-node-netwatch.service` | Nodes only: brings a lost network back (section 17) |
| `owl-screen-*.service` | User services that show pictures on a TV (section 13) |

Nothing starts at boot unless the installer was told `--enable`.

### Files

| Path | What |
|---|---|
| `/etc/owl-node/node.yaml` | The machine's name, label, area, roles, network interfaces, senders and receivers. Written by `install.sh`, readable by hand |
| `/etc/owl-node/registry.json`, `mediamtx.yml` | Hub: settings of the two helper images |
| `/etc/owl-node/*.key`, `*.token` | Optional shared keys for phones (section 15) |
| `/opt/owl-node/` | `docker-compose.yml`, `docker-compose.devices.yml` and `.env` (image tag, MQTT address, options; mode 0600) |
| `/var/lib/owl-node/state.json` | The machine's active patches, so they survive a restart |
| `/var/lib/owl-node/hub.json` | Node: the hub it is paired with, and its key |
| `/var/lib/owl-node/node-secret`, `house-key`, `pairing-code` | Hub: what the nodes' keys are made from, and the one key older nodes shared. Every machine: its pairing code |
| `/var/lib/owl-node/dsp-design.json` | Hub: **the deployed design**. Beside it `dsp-design.prev.json`, `dsp-draft.json` and `dsp-history/` (the last 20) |
| `/var/lib/owl-node/dsp-state.json` | Hub: what the deployer owns: links, patches, channel allocation |
| `/var/lib/owl-node/dsp-nodes.json` | Hub: the list of nodes |
| `/var/lib/owl-node/dsp-share.json`, `hub-backup.json` | Node: its share of the design, and a copy of the hub's backup |
| `/var/lib/owl-node/dsp-voice*.json`, `mqtt.json`, `sounds/`, `wake-models/` | Hub: voice switches, broker settings, sound library, custom wake words |
| `/run/owl-node/` | Live status, and the generated PipeWire configurations |

Every state file is written to a temporary file, flushed to disk and renamed (`atomic_write`), with mode 0600. A power cut leaves the old file or
the new one, never half of one.

### The installer

`owl-node/install.sh` sets up one machine. `--hub` makes a hub; without it, a node. It finds the wired interface, a network card with a PTP hardware
clock and a suitable clock role. It looks for the image on the machine, then tries to pull the released one, then builds it from the checkout. Run
again, it keeps the machine's name, roles, senders, receivers and choices. `--dry-run` shows what it would write, and `--remove` undoes it.

## 4. Clock and network audio

### One clock

All network audio runs on one clock, kept by PTP (IEEE 1588) in the hardware of the network cards. There are three profiles:

| Profile | `priority1` | Used for |
|---|---|---|
| grandmaster | 100 | the hub |
| backup | 200 | nodes. Follows the hub, and takes over while the hub is gone |
| follower | 255, slave only | never leads |

PTP runs directly on Ethernet, domain 0. Dante and much AES67 gear expects PTP over UDP; `install.sh --ptp-udp` starts a second instance for
them on the same clock.

The `audio` role creates a PipeWire driver node, `PTP0-Driver`, that reads the card's clock (`/dev/ptpN`). Streams and blocks that touch the
network run on that driver, so they stay in step across machines. Without a hardware clock a machine falls back to its system clock: its devices
still work, but its network audio drifts.

### Senders and receivers

A machine has a fixed set of senders and receivers, listed in `node.yaml`. Each is a separate PipeWire process, visible on the host as an
ordinary audio device.

| Property | Value |
|---|---|
| Format | 24-bit linear, 48 kHz, 1 ms packets (AES67) |
| Channels | 1 to 8 per sender, by default 8 on a hub and 2 on a node. Eight is what fits one packet |
| Address | `239.69.<n>.<last octet of the machine's address>`, port 5004 |
| Priority mark | DSCP 34 for multicast, 0 for unicast to Wi-Fi |
| Default buffer | 3 ms sending, 6 ms receiving. A wire or a design can ask for 1 to 500 ms |
| Graph size | fixed at 128 frames (2.7 ms) |

A receiver's process exists only while the receiver is patched. Receivers correct small clock differences by adapting their playout rate.

**Wi-Fi.** Multicast works badly over Wi-Fi, so a sender whose only listener is a Wi-Fi node is switched to unicast and aimed at it. The stream
returns to multicast when that changes.

**Foreign gear.** Machines announce their streams with SAP and listen for others. A Dante device in AES67 mode appears in the Devices tree with a
port for each channel pair. Its stream is received with the description (SDP) it announced.

### Streams that are stuck

PipeWire can call a stream "running" although it has stopped processing. The `audio` role therefore samples `pw-top` every 5 s. An error count that
rises by 20 a second or more in three samples in a row marks the stream as *stalled*. After 30 s the role restarts that one process, at most once
every 10 minutes. `OWL_STALL_HEAL=0` leaves only the report.

## 5. Discovery and patching (NMOS)

The machines find and connect streams with two AMWA NMOS interfaces, so other NMOS equipment can take part.

- **IS-04 (v1.3), who is there.** Each agent registers its node, devices, senders and receivers with the hub's registry and sends a heartbeat every
  5 s. It registers again when the registry has forgotten it, and compares everything once a minute.
- **IS-05 (v1.1), what is connected.** A patch is a request to a receiver: "take this sender", with the sender's SDP. The agent writes it to
  `state.json`, and the `audio` role starts or restarts that receiver's process.

Identifiers are derived from the machine's and the stream's names, so they stay the same after a reinstall.

A node needs no registry address in its configuration. The hub gives it one when it is paired. The agent also serves `/x-owl/v1/status`: clock state,
packets a second, loss and level for every receiver. The packet numbers come from the agent's own socket, independent of PipeWire.

## 6. The design

A design is one JSON document:

```json
{
  "version": 2,
  "name": "Living room",
  "blocks": [
    {"id": "duck1", "type": "ducker", "label": "Announcement ducker", "host": "kitchen", "params": {"depth_db": 18}}
  ],
  "devices": {"pw:kitchen:alsa_output.usb-dac": {"label": "Kitchen speakers"}},
  "wires": [
    {"id": "w1", "from": "pw:kitchen:music-player|monitor", "to": "duck1|in"},
    {"id": "w2", "from": "duck1|out", "to": "pw:kitchen:alsa_output.usb-dac|in", "latency_ms": 20}
  ],
  "panels": [], "presets": [], "layout": {}, "canvas": {}
}
```

- **Blocks** have an id (`^[a-z][a-z0-9-]{0,30}$`), a type, parameters and a `host`. Without a `host` a block runs on the hub.
- **Devices** are not created, only referred to: `pw:<machine>:<PipeWire node>` for a sound device or app stream, `nmos:<machine>` for a video or foreign
  endpoint, `sap:…` for an announced stream.
- **Wires** join two ports, written `<block or device>|<port>`. A wire may carry a `latency_ms`, or `move` to take an app's stream away from its
  normal output.
- **Layout and canvas** are for the eye only and never change what runs.

The **draft** is the canvas's work in progress. It is saved on the hub, so a phone and a desktop see the same canvas. Only **Deploy** makes it the
running design. Version 2 added the picture wire of the Nyx cast block; older designs are converted when they are read.

## 7. Blocks

A block type is one YAML file in `owl-node/dsp/blocks/`. The canvas and the compiler know nothing about particular blocks, so a new type is a new
file. There are 25:

| Group | Types |
|---|---|
| Sources | App Input `appsink`, Computer `computer`, DLNA player `dlna`, Nyx cast `cast`, RTSP source `rtsp`, Sound player `sound` |
| Dynamics | Compressor `compressor`, Ducker `ducker`, Gain `gain`, Limiter `limiter` |
| EQ | Parametric EQ `eq`, DJ EQ `dj-eq` |
| Routing | Delay `delay`, Mixer 4x2 `mixer`, Router 4:1 `router` |
| Voice | AEC `aec`, Voice assistant `assist`, Nyx `nyx`, Nyx phone `nyx-phone` |
| Interface | Screen `screen`, Nyx face `face` |
| Metering, outputs, test, devices | Meter `meter`, Stream out `streamout`, Test Tone `tone`, XVF3800 mic array `xvf3800` |

The `engine` field says what a block becomes:

| Engine | Becomes | Runs on |
|---|---|---|
| `pipewire` | a `pipewire -c` process with a generated configuration | hub or node (the Sound player: hub) |
| `meter` | a passive tap | hub or node |
| `cast`, `dlna` | a listener that turns a network connection into an audio source | hub or node |
| `screen` | the process that decides what the TV shows | hub or node, one per machine |
| `voice` | a satellite inside the engine; its two wires are its configuration | hub |
| `phone` | a phone as microphone and speaker of a room, for one conversation at a time | hub |
| `rtsp`, `stream` | a camera's sound as a source; an HTTP WAV stream | hub |
| `computer` | nothing by itself; the Screen that shows it opens it | no process |
| `device` | settings of a device that is already there | where the device is |
| `client` | parameters that a program elsewhere asks for, such as the face | no process |

### Writing one

A file declares its ports, parameters (type, range, default, `live` or not), the PipeWire node behind each port, and a configuration. The
configuration can be written out as a template or, for a single plugin, be a short `plugin:` section from which the rest is generated. Templates have
a deliberately small language: `${p.gain_db}` for a parameter, `${lin:X}` for decibels to a factor, `${sel:A:B:C}` for a choice, `@each(N){…}` for
repetition. Text from a design is escaped before it goes into a configuration, so a label cannot inject one.

A `test:` section says what should come out for a tone put in, and the live tests check that.

### How parameters change

- **Live** parameters change while the sound plays. The engine keeps one long-running `pw-cli` open, so a change costs one line of text.
- All others restart that one block, which interrupts the sound through it for a moment.

## 8. The compiler

`dsp/compiler.py` is a pure function. It takes the design, the inventory of devices, the block types and the previous channel allocation, and returns
everything that must exist. It changes nothing itself, which makes it easy to test and lets **Deploy…** show a plan without side effects.

### What a wire becomes

| From → to | Becomes |
|---|---|
| same machine | a PipeWire link |
| node → hub | a link into that node's AES67 sender, a patch of a hub receiver, and a link from that receiver |
| hub → node | the same, the other way round |
| node → node | a sender on one, a receiver on the other, and links on both. The sound does not pass through the hub |
| announced stream → anywhere | a patch with the announced SDP, and a link |
| video sender → video receiver | a patch |
| camera picture → video receiver | a patch to the relay in MediaMTX |
| Computer, camera or Screen → Screen | nothing to link. The Screen's machine opens the source itself while it is shown |

### Sharing a sender

One sender of 8 channels carries four stereo sources side by side, as Dante does. Each distinct source gets its own channel pair once, however many
places it goes to, and the far end links only the channels it needs. The compiler prefers a slot that avoids mixing a Wi-Fi node with others, then the
one the source had last time, then a free one, then a sender the far end already receives. Keeping the last slot matters: a small edit does not
shuffle unrelated streams. Only when every channel is taken do two sources share one, which mixes them; the plan warns about it.

### Devices that are not there

A normal deploy refuses a wire to a missing device. **Deploy anyway** leaves that wire *pending*, and it is made within seconds of the device appearing.
After a restart every missing device is treated this way, so a house comes back piece by piece.

## 9. The deployer

`dsp/deploy.py` makes the world match the compiler's answer.

```mermaid
flowchart TD
  A["Compile"] --> B["Start, stop, restart block processes"]
  B --> C["Push each node its share"]
  C --> D["IS-05 patches, camera relay, latency"]
  D --> E["Wait until the nodes exist"]
  E --> F["Meter taps, links, stream moves"]
  F --> G{"Everything there?"}
  G -- yes --> H["Save state, previous design, history"]
  G -- no --> I["Undo, go back to the previous design"]
```

- **Plan.** Before anything happens, the dialog lists processes, links and patches to make or remove. It points out the dangerous cases: a deploy that
  replaces the whole design, removes controls that are in use, or changes what the voice assistant hears.
- **Idempotent.** Deploying the same design again touches nothing.
- **Rollback** deploys the previous design. Twice is a redo.
- **Stream moves** tell WirePlumber to take an app's stream off its normal output and into a block. They work on the hub only. If the design
  goes away, the stream falls back to its own output.

### Keeping it true

A loop compares the world with the design every 2 s:

| What it finds | What it does |
|---|---|
| a crashed block process | restarts it, with growing pauses |
| a missing link | makes it again |
| a pending device that has appeared | compiles again and wires it |
| a receiver that lost its patch | waits 15 s for the far end to restore it, then patches it again |
| a node whose share differs | pushes it again, every 5 s |
| a changed stream announcement, camera relay, Wi-Fi aim or latency | corrects it |

That is why a design survives a reboot of any machine, in any order.

Small changes do not need a full deploy. Live parameters take a fast path, and the running design's file is then written at most once a second.
Choosing a picture for a TV changes the running design and an open draft together, so the draft does not fall out of date.

## 10. Nodes

A node runs the same `dsp` role in another mode: it carries out orders and designs nothing.

- The hub cuts the compiled design into a **share** for each node: the blocks placed there, links, meter taps and control values.
- A share holds block types, labels and parameters. **It never holds a configuration or a command line.** The node makes those itself, from its own
  copy of the block files, after checking ids and values.
- The node saves its share and restores it after a restart, even while the hub is off.
- The hub asks each node for its status twice a second and for its device graph once a second. A digest over the share shows when the two sides
  differ.
- A node that does not know a block type says it needs the hub's version.

If the hub is off, streams between nodes keep playing and a backup node keeps the clock. What stops is whatever passes through or runs on the hub.

## 11. Controls, panels, presets and MQTT

Every parameter and meter of the running design is a **named control**. Its key is `<block id>.<parameter>` and never changes when a block is renamed.
Its readable name, such as `living_room_volume.gain_db`, follows the label; the old name keeps working until the next deploy.

There is one path for a change, whether it comes from the page, the API, MQTT or a preset. So they all show the same value.

- **Panels** are pages of faders, switches, buttons and meters for a phone. They are saved in the design.
- **Presets** store the values of chosen controls. Recalling one fades to them, in steps of 10 ms.
- **WebSocket** `/api/dsp/ws` sends the full list once, then every change, and meters four times a second.
- **MQTT** publishes one Home Assistant device for the hub, by discovery: a number, switch or select for each control, a sensor for each meter,
  a select and buttons for presets, buttons for the Sound players, the voice entities, what each TV shows, and a **Needs attention** sensor. Topics are
  under `owl-dsp/<hub>/`. Entities that leave the design are removed. A last will marks everything unavailable if the hub goes away.

## 12. Voice

Each **Voice assistant** or **Nyx** block is a Wyoming satellite: a small TCP server that Home Assistant connects to. Each has its own port, its own
device in Home Assistant and its own room. Speech recognition, the conversation and the spoken reply are done by the Assist pipeline you choose there.

```mermaid
flowchart LR
  mic["Room microphone"] --> aec["AEC block"]
  ref["What the speakers play"] -- reference --> aec
  aec -- "clean mic" --> sat["Voice block"]
  sat -- "wake word heard, then speech" --> ha["Home Assistant Assist"]
  ha -- "spoken reply" --> sat
  sat -- reply --> duck["Ducker sidechain or speaker"]
```

1. **Echo canceller.** WebRTC AEC3 removes from the microphone what the speakers play, so she hears you over the music. Everything the room plays has to
   be wired into its *reference*.
2. **Wake word.** Detected on the hub, by default. Nothing is sent to Home Assistant until it fires. Two engines are built in, openWakeWord and microWakeWord, and two
   words can be active at once. Custom models go in `wake-models/`. If the engine cannot load, Home Assistant's own wake word stage is used.
3. **The command.** A short cue plays, and the audio is sent to Home Assistant with the 0.3 s before the detection finished, so a word said at once
   is not cut off. Home Assistant decides when you have stopped; the limit is 12 s.
4. **Waiting.** If no answer has come after 3 s, a soft "still working" sound repeats every 4 s.
5. **The reply** plays into whatever the block's *reply* output is wired to: a ducker's sidechain dips the music.
6. **Timers.** Home Assistant keeps them, the satellite rings them, for at most 5 minutes. The wake word or a tap stops it.

**Push to talk** opens the microphone only for that one request. `voice.mic_live` shows at all times whether the microphone is open.

The satellite accepts one Home Assistant: the first address that connects. `--voice-allow` adds others. Writing to Home Assistant happens in a thread of its own, so
a slow connection cannot stop the microphone or the reply.

The **Nyx** block is a Voice assistant that also knows its room: an area, other names for it, and whether "all the lights" may mean the house. The hub
publishes these rooms over MQTT for the Owl Router (section 20).

## 13. Pictures, TVs and casting

### The Screen block

A **Screen** block decides what the TV on a machine's HDMI output shows. There is one per machine.

| Setting *Show* | What is on the TV |
|---|---|
| Automatic | the resting source. A cast takes over, the latest one wins, and the resting source returns when it ends |
| one source by name | only that |
| Nothing | the machine's desktop |

The programs that show pictures need the desktop, its graphics and its sound server. They therefore run on the host as user services, and
`owl-node/screen/install.sh` puts them there. The block's process only starts and stops them over D-Bus. It can touch a fixed list of services and four
templates with checked names, whatever a design says.

| Source | How the picture travels | Player |
|---|---|---|
| Computer | Sunshine on that computer, straight to the TV's machine | Moonlight |
| Jellyfin film | from the Jellyfin server | `jellyfin-mpv-shim` and `mpv` |
| A phone's screen | HEVC from the Nyx app, tcp/10740 | `phone.py` and `mpv` |
| Camera (RTSP block) | from the relay | `mpv` |
| Another Screen | whatever that one shows, except a Jellyfin film | as above |

A **pop-up camera** can appear in a corner for a set time, for example when a doorbell rings. The Screen's sound goes into a silent sink on the
machine, whose output is a port on the canvas. TV sound can therefore go through the same volume, ducking and limiter as everything else.

**The TV itself.** With `tv` and `tv_input` set, the hub asks Home Assistant to switch the TV on and to the right input when something is cast. A node reads
the TV's name and input number from the EDID data on the HDMI cable, so the designer can suggest both.

**The Video grid** on the Network page is a table of Screens and sources. A click changes the running design at once: it sets the resting source and
adds the wire if it is missing.

### Casting sound

| Block | Who uses it | Access |
|---|---|---|
| **Nyx cast** | the Nyx Android app: everything the phone plays, and its screen | a shared key |
| **DLNA player** | music apps such as Symfonium. They send an address; the machine fetches the music | none; DLNA has no passwords |

With Nyx cast, phone and machine each prove they hold the same 32-byte key, with random numbers and HMAC-SHA256. The key itself is never sent, and a
recorded greeting is useless later. The phone checks the machine before it sends anything. The sound and picture that follow are **not encrypted**. The
phone finds rooms by mDNS (`_owl-cast._tcp`), and the newest phone takes over from the one before.

### The older video endpoints

The roles `video-enc` and `video-dec` turn a capture device into H.265 over SRT or JPEG XS over RTP, and show it on another machine without a desktop.
They are experimental and separate from Screens. Their grid appears only when a machine has those roles.

## 14. Tools in the designer

| Tool | How it works | Limits |
|---|---|---|
| **Meters** | `pw-record` taps in banks of up to 64 channels, measured every 100 ms. They never touch the sound path. | |
| **Probe** | A tap on any port, sent to the browser as raw sound over WebSocket | hub's ports only; 4 at once |
| **Inject** | White noise, pink noise or a sine into any input, on any machine | 4 at once, 10 minutes each |
| **Sounds** | A library of WAV, FLAC, OGG and MP3 files for Sound player blocks | 25 MB a file, 500 MB in all |
| **Stream out** | Any signal as an endless WAV stream over HTTP | 8 listeners a block |
| **RTSP source** | The camera's sound becomes a source; the picture goes through MediaMTX | runs on the hub |

## 15. Security

### What is protected

**Pairing.** A node belongs to one hub. The hub holds a random secret that never leaves it. Every node gets a key of its own, calculated from that secret and a
random salt (HMAC-SHA256), and only the salt is stored on the hub. A node accepts its share, live controls, test signals and the hub's backup only with its key.
A node therefore cannot pose as the hub to another node. Nodes that were added by older versions all hold one and the same *house key*; the hub gives each a key of its own as soon as it has proved that it holds it. The hub asks a node to prove its key,
without showing it, all the time; a machine that cannot, at the address of a node that could, gets nothing and has to be added again with its pairing code.

**Joining.** There are two ways to add a machine:

- **The join line.** The designer shows a line to paste on the new machine. It contains a pass that works for one machine, for 30 minutes, and is kept
  in the hub's memory only. The machine fetches the hub's own installer and code, offers to install Docker if it is missing and the system's own package is new enough, and is paired at the end.

```mermaid
sequenceDiagram
  participant D as Designer
  participant H as Hub
  participant M as New machine
  D->>H: make a pass
  H-->>D: line with the pass
  M->>H: fetch the script
  M->>H: hello, name and address
  H-->>M: a name that is free
  M->>H: fetch the installer and code
  M->>M: Docker, image, install, TV
  M->>H: done, with its pairing code
  H->>M: pair, with a key of its own
```

- **By address.** You type the machine's address and the pairing code its installer showed.

**Web pages.** Every server checks each request first, the node's own API (8360) included: any page may read that one, as NMOS asks, but not change it. The name in the address bar must be an IP address, a local name or one you allowed, which defeats DNS
rebinding. Changes and WebSockets from a browser must come from the same site. Request bodies are limited to 8 MiB.

**Designs cannot run code.** Shares carry no configuration. Ids are checked, text is escaped, and a Screen can only start known services.

**Inside Home Assistant** the designer is behind Home Assistant's login, for administrators.

### What is not protected

**There is no login on the local network.** Anyone on it can use every port in [the list](#network-ports). On the hub (8361, 8362) that is enough to:

- change the design, play sounds and use the controls;
- listen to any point of the hub's sound with the probe, a room microphone included;
- read the saved design and watch a camera's preview. The camera's link, which holds its password, is not given out: the API puts a stand-in in its place, and the hub turns that back into the link when the design is saved or deployed;
- read the last words a voice assistant heard and answered (`GET /api/dsp/voice`);
- make a join line.

On a node (8360) it is enough to connect and disconnect its streams. Restoring a backup needs the hub's pairing code.

Also worth knowing:

- Audio streams, casts and the APIs are not encrypted. The join line is fetched over plain HTTP.
- Multicast audio can be received by any machine on the same network.
- The registry and the DLNA player accept anyone on the network.
- The Nyx phone block sends its key unencrypted when it connects, and its announce token to the address in the design, which anyone who can
  change the design can change. With the token they can make that phone speak. Nyx cast sends no key.

**So keep the hub on a network you trust**, not one you share with guests, never forward its ports to the internet, and use Home Assistant's sidebar or a VPN from outside. Give
cameras an account that can only watch.

### Keeping secrets out of the repository

Keys are made on the machine or copied there by you, and live in `/etc/owl-node`, `/var/lib/owl-node` and `/opt/owl-node/.env`. None belongs in git.
A design exported from the designer has no camera links in it. One exported by an older version may: check its RTSP blocks before you share it.

## 16. Backup and recovery

The hub packs the design, the previous one, the draft, the list of nodes, the voice switches and the MQTT settings into a bundle, and gives every paired
node a copy after each change. Left out are the MQTT password, the sound library and custom wake words.

`install.sh --hub --restore-from <node or file>` builds a new hub from such a copy. The nodes have to be added again, because the secret behind their keys never
leaves the hub, and the cameras' links typed again, for the same reason. The [operations chapter](guide/13-operations.md#if-the-hub-fails) has the steps.

## 17. Health and monitoring

`dsp/health.py` turns what the hub knows into one list of problems. The designer, Home Assistant's **Needs attention** sensor and
`GET /api/dsp/health` all show it.

| Kind | Means |
|---|---|
| `ptp` | a clock is not locked, or more than 0.1 ms off for 10 seconds |
| `loss` | a receiver lost packets in the last minute |
| `silent` | a patched receiver gets nothing, or a Meter with *Expect signal* is quiet |
| `stalled` | a stream is stuck (section 4) |
| `restart` | a block restarted in the last 10 minutes |
| `node` | a machine does not answer |
| `device` | a sound card that a wire needs has been missing for a minute |
| `design` | the design does not apply, or the registry is silent |

`GET /metrics` on port 8362 has the same facts for Prometheus.

**The network watchdog** on nodes checks whether the hub or the router answers. If neither does, it reconnects after 2 minutes, restarts networking after 5
and reboots after 15, at most twice in a row. A hub that is merely off is not a reason to act.

## 18. The browser side

The designer is plain JavaScript modules with React 18 and React Flow 11, both included in the repository. There is no build step.

| File in `owlnode/web/` | What |
|---|---|
| `designer/app.js` | state, modes, loading and saving |
| `designer/canvas.js`, and `cards.js`, `wires.js` beside the folder | the canvas, machine cards, wire routing and *Organize* |
| `designer/devices.js`, `designer/inspector.js`, `designer/menus.js`, `designer/panels.js` | the Devices tree, block settings, menus, phone pages |
| `designer/check.js` | *Check*: finds what is broken or left over |
| `designer/probe.js` | plays the probe's sound |
| `routing.html` | the Network page |

The page talks only to the hub's controller, which forwards `/api/dsp/*` and the WebSocket to the engine. In the Home Assistant add-on
that engine is on another machine.

## 19. The API

The designer uses nothing that is not in the API. The full list is at the top of `owl-node/owlnode/dsp/server.py`. The most useful calls, on port 8361 or
8362 of the hub:

| Call | What |
|---|---|
| `GET /api/dsp/status` | wires, processes, patches, meters, events |
| `GET /api/dsp/design`, `GET/PUT /api/dsp/draft` | the running design, the draft |
| `POST /api/dsp/plan`, `/deploy`, `/rollback` | try, apply, go back |
| `GET /api/dsp/controls`, `POST /api/dsp/controls/set` | read and set controls: `{"key": "vol1.gain_db", "value": -12, "fade_s": 2}` |
| `POST /api/dsp/presets/recall` | `{"preset": "night"}` |
| `GET /api/dsp/ws` | live values (WebSocket) |
| `POST /api/dsp/picture` | `{"screen": "screen1", "source": "pc1"}` |
| `GET /api/dsp/health`, `GET /metrics` | problems, Prometheus |
| `GET /api/dsp/backup`, `POST /api/dsp/restore` | the hub's backup |
| `GET /api/graph`, `POST /api/patch` | the NMOS view and a manual patch (port 8361) |

## 20. Home Assistant

- **The add-on** (`owl_designer/`) is the designer only. Its option `engine_url` points to the hub. No audio runs in Home Assistant.
- **Entities** come over MQTT (section 11).
- **Voice** uses the built-in Wyoming integration (section 12).
- **TVs and rooms.** With `OWL_HA_URL` and `OWL_HA_TOKEN` set on the hub, the designer offers Home Assistant's rooms in a list and can switch TVs on.
- **Owl Router** (`ha/owl_router/`) is an optional conversation agent. It learns which room a request came from and answers simple ones, such as "turn off the
  lights", by fixed rules, without a language model. Everything else goes to the agent you chose, with the room added. It never guesses: an unclear
  request is passed on.

## 21. Companion parts

These are in the same repository. None is needed for audio routing.

| Folder | What it is |
|---|---|
| `nyx-personal/` | Nyx, an Android assistant app. It casts to rooms, and can also lock a phone into kiosk mode as a bedside clock. `hermes/` holds plugins for the agent server it can use |
| `nyx-phone/` | The earlier kiosk app, whose classes the merged app still uses |
| `nyx/` | The room rules shared by the Owl Router and the hub |
| `owl-avatar/` | An animated face for a small touch screen. It follows the voice block over the WebSocket; a tap starts or cancels a request |
| `nyx-voice-pe/` | Firmware that makes a Home Assistant Voice PE a USB microphone, dial, button and light ring for a hub |
| `wake-words/` | The "Hey Nyx" microWakeWord model, with its training scripts |
| `owl-node/screen/` | The TV programs of section 13 |
| `aes67/` | The PTP profiles |

## 22. Development, tests and releases

- **Tests** are in `owl-node/tests/`: pure functions with made-up inventories, HTTP servers on local ports, the front end's modules, and live tests against a
  private PipeWire (`tests/with-pipewire.sh`). `tests/nmos-conformance.sh` runs the AMWA suite against the agent.
- **CI** runs them on every pull request. A merge to `main` publishes the engine as `:main` and the add-on; a tag `vX.Y.Z` publishes the engine release.
- **Versions.** Engine and add-on share one number, and a script checks that all places agree.

[CONTRIBUTING.md](../CONTRIBUTING.md) has the commands.

## 23. Settings by environment variable

Set them in `/opt/owl-node/.env`. Most have an `install.sh` option, which is the better way.

| Variable | What |
|---|---|
| `OWL_NODE_IMAGE` | the image to run |
| `OWL_RESTART` | `unless-stopped` starts the containers at boot |
| `OWL_PTP_DEV` | the clock device |
| `OWL_MQTT_URL` | the broker. **Contains a password** |
| `OWL_HA_URL`, `OWL_HA_TOKEN` | Home Assistant, for rooms and TVs. **The token is a secret**. Set them by hand in `.env`; `install.sh` keeps them on a re-run |
| `OWL_ALLOWED_HOSTS`, `OWL_ALLOWED_ORIGINS` | more names the designer may be opened by |
| `OWL_VOICE_ALLOW` | more addresses that may use the voice satellites |
| `OWL_STALL_HEAL` | `0`: report stuck streams, do not restart them |

The engine also reads `OWL_SAP`, and `OWL_VOICE_*` for the wake word threshold, cues, timers and the spoken timer line. They are described in
`dsp/voice.py`. They have to be added to the Compose file to reach the container.

---

Found a mistake? Issues and pull requests are welcome. Please report a security problem [privately](../CONTRIBUTING.md#security).
