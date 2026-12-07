<h1 align="center">Owl Designer</h1>

<p align="center">
  <b>A Q-SYS-style audio designer for your whole house</b>: every speaker, microphone, app and camera on every machine,
  on one canvas, wired by drag and drop. Built on PipeWire, AES67 and AMWA NMOS, made for Home Assistant.
</p>

<p align="center">
  <a href="https://github.com/MorningstarOwl/owl-designer/releases"><img alt="release" src="https://img.shields.io/github/v/release/MorningstarOwl/owl-designer?sort=semver"></a>
  <a href="LICENSE"><img alt="license: MIT" src="https://img.shields.io/badge/license-MIT-blue"></a>
  <a href="docs/guide/02-install.md#3-the-home-assistant-add-on-optional"><img alt="Home Assistant add-on" src="https://img.shields.io/badge/Home%20Assistant-add--on-41BDF5?logo=homeassistant&logoColor=white"></a>
  <img alt="amd64 | aarch64" src="https://img.shields.io/badge/arch-amd64%20%7C%20aarch64-lightgrey">
</p>

![Owl Designer: the Devices tree on the left, one card per machine on the canvas, wires between rooms](docs/images/designer-overview.png)

Owl Designer turns the Linux machines in your house into one audio system. Each machine runs **owl-node**: its sound
cards, USB microphones and app streams appear in the designer, each machine in its own card, next to processing
blocks: EQ, compressor, ducker, limiter, an **echo canceller**, a **Home Assistant voice satellite**, a doorbell,
**RTSP cameras**. Draw wires, press **Deploy…**, and the hub turns them into PipeWire links on each machine and AES67
network streams between machines, all on one clock.

**New here?** The **[guide](docs/guide/README.md)** walks you through it, from [the concepts](docs/guide/01-concepts.md)
and [installing](docs/guide/02-install.md) to [your first design](docs/guide/04-first-design.md) and a
[voice assistant in every room](docs/guide/10-home-assistant.md).

## Contents

[Features](#features) · [How it fits together](#how-it-fits-together) · [Requirements](#requirements) ·
[Quick start](#quick-start) · [The guide](#the-guide) · [Blocks](#blocks) · [Updating](#updating) ·
[Help](#help) · [Status](#status-and-roadmap)

## Features

- **The house by machine.** Each machine is a card on the canvas holding its devices and the blocks that run on it;
  the Devices tree lists every machine with its status, inputs and outputs. Drag a block into another machine's card
  to run it there. Wires between machines become AES67 streams and NMOS patches by themselves: you never pick a
  transport.
- **Safe deploys.** Deploy… shows every change before it is applied (processes, links, network patches), calls out a
  deploy that would replace the whole design or leave the voice assistant deaf, and a failed deploy rolls back by
  itself. History keeps the last 20 deploys; Rollback is one click.
- **Processing blocks**: parametric and DJ EQ, compressor, limiter, ducker, gain, delay, mixer, router, meter, test
  tone. They run on the hub or on any node, and their parameters change live. A block type is one YAML file.
- **A voice assistant in every room.** The WebRTC AEC3 echo canceller removes what the speakers and the TV play from
  the microphone, so the wake word works with the music on. The **Voice assistant** block is a Home Assistant Wyoming
  satellite with its wake word detected on the hub; replies duck the music. One block per room.
- **Home Assistant controls.** Every control, meter and preset is an entity over MQTT; a **Needs attention** sensor
  lists anything wrong in the house. The designer runs in Home Assistant's sidebar as an add-on.
- **Panels**: phone-friendly pages of faders, buttons and meters, with presets that fade.
- **🎧 Listen anywhere.** Drag the probe onto any port, block or wire and hear that point on the computer you are using.
- **🔊 Test signals.** Drag the injector onto any input on any machine to play pink noise, white noise or a sine into
  it, at a set level for a set time.
- **Sounds.** Upload doorbells, chimes and alarms; a **Sound player** block plays one into any room when triggered
  from a Panels button, Home Assistant or an automation.
- **A readable canvas.** Wires run at right angles around blocks; **Organize** lays everything out; boxes, notes and
  signal names structure a big design; selecting anything traces its signal path. **Check** finds what is broken or
  left over and fixes it. Undo, multi-select, copy and paste, find.
- **Streams for other players.** A **Stream out** block serves any signal as an HTTP WAV stream for ESPHome speakers
  and Home Assistant media players.
- **RTSP cameras.** Paste a camera link: its audio becomes a source you can wire anywhere, its video can be previewed
  and sent to any node's video receiver.
- **Dante and AES67 gear.** Streams that Dante devices (in AES67 mode) and other AES67 equipment announce appear as
  sources, each channel pair wireable on its own; the hub can serve them the house clock.
- **Watching over itself.** A status strip names any machine that is not answering, not paired, off the clock or on
  another version; the **Network** tab shows every stream's packets and loss; Prometheus metrics; every node keeps a
  backup of the hub, so a dead hub is replaced in minutes.

<table>
  <tr>
    <td width="50%"><img src="docs/images/hub-close-up.png" alt="The hub's card: devices, the ducker, a doorbell, and a Voice box with the echo canceller and the assistant"><br><sub><b>The hub's card:</b> music and announcements into a ducker; the room mic and the TV into the echo canceller; its clean mic into the voice assistant.</sub></td>
    <td width="50%"><img src="docs/images/run-kitchen.png" alt="Run mode: levels at every port and the stream to the kitchen at 1000 packets per second"><br><sub><b>Run mode:</b> every block running, the level at every port, the stream to the kitchen at 1000 packets a second.</sub></td>
  </tr>
  <tr>
    <td><img src="docs/images/deploy-plan.png" alt="The Deploy dialog listing seven changes"><br><sub><b>Deploy…</b> shows exactly what will change, and Check, before anything happens.</sub></td>
    <td><img src="docs/images/network.png" alt="The Network tab: machines with PTP state, receivers and senders, patches managed by the design"><br><sub><b>Network:</b> every machine's clock, every AES67 stream with its packets and loss, the patches the design owns.</sub></td>
  </tr>
</table>

## How it fits together

```mermaid
flowchart LR
  subgraph HA["Home Assistant"]
    addon["Owl Designer add-on<br/>(the designer in the sidebar)"]
    mqtt["MQTT broker<br/>(entities for every control)"]
    wyoming["Wyoming integration<br/>(voice satellites)"]
  end
  subgraph HUB["Hub: owl-node install.sh --hub"]
    designer["Designer :8361"]
    engine["Engine :8362<br/>PipeWire graph, blocks, voice"]
    registry["NMOS registry :8010"]
    mtx["MediaMTX<br/>(previews, camera relay)"]
  end
  subgraph NODES["Nodes: owl-node install.sh"]
    n1["Raspberry Pi 5<br/>speakers, mics, blocks"]
    n2["PC / laptop<br/>sound card, HDMI"]
  end
  cam["RTSP cameras"]
  addon -- "remote engine" --> engine
  engine -- "entities" --> mqtt
  wyoming -- "TCP 10700+" --> engine
  engine -- "AES67 audio + PTP" --- n1
  engine -- "AES67 audio + PTP" --- n2
  n1 & n2 -- "IS-04 registration" --> registry
  cam -- "RTSP" --> mtx
```

| | What it runs | Where |
|---|---|---|
| **Hub** | the designer (`http://<hub>:8361/`), the engine, the NMOS registry, the voice satellite, the media server | one Linux machine with sound hardware and some CPU |
| **Nodes** | AES67 audio, the machine's own devices in the designer, the blocks placed on it, optional video | every other Linux machine (a Pi 5 works) |
| **Home Assistant add-on** | the designer in Home Assistant's sidebar, behind its login; the engine stays on the hub | HA OS / Supervised, amd64 or aarch64 |

[Concepts](docs/guide/01-concepts.md) explains the pieces and the words (AES67, PTP, NMOS) in plain terms.

## Requirements

- **Linux with PipeWire** on every machine (a desktop install has it; in use on Ubuntu 26.04, Raspberry Pi OS 64-bit,
  Debian 12 and 13) and **Docker Engine with the compose plugin**.
- **A wired network** for music in step between rooms. A network card with a **PTP hardware clock** (most Intel
  i210/i225/i226, the Raspberry Pi 5's built-in port) keeps every machine on the same clock; without one a machine
  still shows its devices but its network audio drifts. A node on Wi-Fi works for a microphone or a voice assistant
  (`install.sh --wifi`).
- For the voice assistant: Home Assistant with an Assist pipeline and the **Wyoming** integration; for entities: an
  **MQTT broker** (the Mosquitto add-on).

The details, and how to check your network card: [Installing](docs/guide/02-install.md#before-you-start).

## Quick start

**1. The hub.** On the machine that will run the designer:

```bash
git clone https://github.com/MorningstarOwl/owl-designer.git && cd owl-designer
owl-node/install.sh --hub
```

Run it as your desktop user (it asks for sudo itself). It finds the wired interface and the PTP clock, pulls the
engine image (or builds it), asks whether to start at boot, and ends with the designer's address. `--dry-run` shows
every file it would write first.

**2. Every other machine.**

```bash
git clone https://github.com/MorningstarOwl/owl-designer.git && cd owl-designer
owl-node/install.sh
```

It ends with the machine's **pairing code**. In the designer, **Devices → ＋ Add a device…**, type the machine's address
and that code, and press **Add**: its inputs and outputs appear, and it gets a card on the canvas.

**3. Home Assistant (optional).** Add the repository `https://github.com/MorningstarOwl/owl-designer` under **Settings →
Add-ons → Add-on store → ⋮ → Repositories**, install **Owl Designer**, set `engine_url` to your hub's address, start
it and turn on **Show in sidebar**. For entities, give the hub your broker: `owl-node/install.sh --hub --mqtt
mqtt://user:password@<broker>:1883`.

**4. Your first design.**

1. Put a device on the canvas from the **Devices** tree (**＋**), and add blocks from **＋ Block**, dragged into the card
   of the machine they should run on.
2. Wire outputs (right side) to inputs (left side). Wires between machines need nothing else.
3. **Deploy…** shows what will change; **Apply**.
4. **Run** shows live levels everywhere; drag **🎧 Probe** onto anything to hear it.
5. **Panels** turn controls into pages for your phone.

The step-by-step version, from a test tone to music in two rooms with a fader on your phone:
[Your first design](docs/guide/04-first-design.md).

## The guide

| | |
|---|---|
| [Concepts](docs/guide/01-concepts.md) | Hub, nodes, devices, blocks, wires, the draft and the running design |
| [Installing](docs/guide/02-install.md) | Requirements, the hub, nodes, Wi-Fi nodes, the add-on, every `install.sh` option |
| [A tour of the designer](docs/guide/03-designer-tour.md) | The toolbar, the Devices tree, machine cards, the inspector, the menus |
| [Your first design](docs/guide/04-first-design.md) | A step-by-step walk-through |
| [Working on the canvas](docs/guide/05-canvas.md) | Wiring, moving blocks between machines, Organize, boxes, signal names, Check |
| [Deploying, history and files](docs/guide/06-deploy.md) | The Deploy dialog, Reset, Rollback, History, Export and Import, latency |
| [Run mode, the probe and the injector](docs/guide/07-run-mode.md) | Live levels, listening anywhere, test signals, health |
| [Panels and presets](docs/guide/08-panels.md) | Pages for phones, presets with fades |
| [The Network tab](docs/guide/09-network.md) | Clocks, streams, patches the design owns |
| [Home Assistant](docs/guide/10-home-assistant.md) | Entities, the voice satellite, echo cancellation, one assistant per room |
| [Recipes](docs/guide/11-recipes.md) | Multi-room music, a doorbell, TV sound, ESPHome speakers, cameras, Dante |
| [Block reference](docs/guide/12-blocks.md) | Every block, its ports and parameters |
| [Running the house](docs/guide/13-operations.md) | Updating, monitoring, backups, replacing the hub, ports, security |
| [Troubleshooting](docs/guide/14-troubleshooting.md) | When something is silent, crackles or does not appear |

## Blocks

| Group | Blocks |
|---|---|
| Sources | **App Input** (a named output apps play into) · **RTSP source** (a camera's audio and video) · **Sound player** (doorbells, chimes, alarms) |
| Dynamics | **Compressor** · **Ducker** · **Gain** · **Limiter** |
| EQ | **Parametric EQ** (shelves + 3 bands per channel) · **DJ EQ** (3 bands; the template for any LADSPA plugin) |
| Routing | **Delay** (lip-sync, speaker alignment) · **Mixer 4x2** · **Router 4:1** |
| Voice | **AEC** (WebRTC AEC3 echo canceller) · **Voice assistant** (a Home Assistant Wyoming satellite) |
| Metering | **Meter** (RMS and peak, in Run mode, Panels and Home Assistant) |
| Outputs | **Stream out** (an HTTP WAV stream for ESPHome speakers and media players) |
| Test | **Test Tone** |
| Devices | **XVF3800 mic array** (ReSpeaker USB array) |

Every parameter: [Block reference](docs/guide/12-blocks.md). Each block type is a YAML file in
[`owl-node/dsp/blocks/`](owl-node/dsp/blocks/); wrapping a LADSPA plugin is about 25 lines.

## Updating

`git pull`, then run the same `install.sh` command again: **the hub first, then the nodes** (a node of 0.14 or later
cannot be paired by an older hub). A re-run keeps the machine's settings; `--dry-run` shows the difference first. Home
Assistant offers add-on updates by itself. More: [Running the house](docs/guide/13-operations.md#updating).

## Help

- [Troubleshooting](docs/guide/14-troubleshooting.md): a machine that does not appear, silent wires between machines,
  crackling sound cards, a wake word that stops working.
- [If the hub fails](docs/guide/13-operations.md#if-the-hub-fails): what keeps playing, and replacing it from a node's
  backup.
- [Network ports](docs/guide/13-operations.md#network-ports) and [security](docs/guide/13-operations.md#security).

## Status and roadmap

Used every day in one house (a hub, a Raspberry Pi 5 node, a PC node and Home Assistant) and still young. Planned: a login for the designer and the APIs on the LAN (nodes already take orders only from their paired hub
and no web page can drive the APIs through a browser, but a device on the LAN can still change the design through the
hub's API; the Home Assistant sidebar is behind its login), casting from phones (AirPlay, Spotify Connect, DLNA,
Bluetooth; the plan: [docs/improvement-plan.md](docs/improvement-plan.md)), sample-aligned (timestamp-locked) playout
between rooms, a local-engine mode for powerful Home Assistant hosts, and a zero-config MQTT link from the add-on.
Issues and pull requests are welcome: see [CONTRIBUTING.md](CONTRIBUTING.md); how it is built:
[docs/architecture.md](docs/architecture.md).

## License

[MIT](LICENSE)
