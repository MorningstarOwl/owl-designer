<h1 align="center">Owl Designer</h1>

<p align="center">
  <b>A Q-SYS-style audio and video designer for your whole house</b>: every speaker, microphone, app, camera and TV on
  every machine, on one canvas, wired by drag and drop. Built on PipeWire, AES67 and AMWA NMOS, made for Home Assistant.
</p>

<p align="center">
  <a href="https://github.com/MorningstarOwl/owl-designer/releases"><img alt="release" src="https://img.shields.io/github/v/release/MorningstarOwl/owl-designer?sort=semver"></a>
  <a href="LICENSE"><img alt="license: MIT" src="https://img.shields.io/badge/license-MIT-blue"></a>
  <a href="docs/guide/02-install.md#3-the-home-assistant-add-on-optional"><img alt="Home Assistant add-on" src="https://img.shields.io/badge/Home%20Assistant-add--on-41BDF5?logo=homeassistant&logoColor=white"></a>
  <img alt="amd64 | aarch64" src="https://img.shields.io/badge/arch-amd64%20%7C%20aarch64-lightgrey">
</p>

![Owl Designer: the Devices tree on the left, one card per machine on the canvas, wires between rooms](docs/images/designer-overview.png)

Owl Designer turns the Linux machines in your house into one audio and video system. Each machine runs **owl-node**: its
sound cards, USB microphones, app streams and TV appear in the designer, each machine in its own card, next to processing
blocks: EQ, compressor, ducker, limiter, an **echo canceller**, a **Home Assistant voice satellite**, a doorbell,
**RTSP cameras**, **casting from phones**. Draw wires, press **Deploy…**, and the hub turns them into PipeWire links on
each machine and AES67 network streams between machines, all on one clock.

**New here?** The **[guide](docs/guide/README.md)** walks you through it, from [the concepts](docs/guide/01-concepts.md)
and [installing](docs/guide/02-install.md) to [your first design](docs/guide/04-first-design.md) and a
[voice assistant in every room](docs/guide/10-home-assistant.md). **Want to know what happens inside?** Read
[How Owl Designer works](docs/how-it-works.md).

## Contents

[Features](#features) · [How it fits together](#how-it-fits-together) · [Requirements](#requirements) ·
[Quick start](#quick-start) · [The guide](#the-guide) · [Blocks](#blocks) · [Security](#security) ·
[Updating](#updating) · [Help](#help) · [What else is here](#what-else-is-in-this-repository) ·
[Status](#status-and-roadmap)

## Features

- **The house by machine.** Each machine is a card on the canvas holding its devices and the blocks that run on it;
  the Devices tree lists every machine with its status, inputs and outputs. Drag a block into another machine's card
  to run it there. Wires between machines become AES67 streams and NMOS patches by themselves: you never pick a
  transport.
- **Machines join by themselves.** The designer shows one line to paste on a new Linux machine. It installs owl-node and,
  if the machine has a TV on its HDMI, what the TV needs; then the machine appears on the canvas.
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
- **TVs.** A **Screen** block decides what a machine's TV shows: a computer's screen (through Sunshine and Moonlight), a
  camera, a Jellyfin film, a phone, or what another TV shows. The **Network** tab routes sources to TVs in a grid, a camera
  can pop up in a corner, and Home Assistant can switch the TV on.
- **Casting into a room.** A **DLNA player** block puts the room in the cast list of music apps; a **Nyx cast** block takes
  the sound and screen of a phone with the Nyx app. Both go through the room's own volume, ducking and limiter.
- **Streams for other players.** A **Stream out** block serves any signal as an HTTP WAV stream for ESPHome speakers
  and Home Assistant media players.
- **RTSP cameras.** Paste a camera link: its audio becomes a source you can wire anywhere, its video can be previewed
  and shown on a TV.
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
    n1["Raspberry Pi 5<br/>speakers, mics, TV, blocks"]
    n2["PC / laptop<br/>sound card, HDMI"]
  end
  cam["RTSP cameras"]
  phone["Phones and music apps"]
  addon -- "remote engine" --> engine
  engine -- "entities" --> mqtt
  wyoming -- "TCP 10700+" --> engine
  engine -- "AES67 audio + PTP" --- n1
  engine -- "AES67 audio + PTP" --- n2
  n1 & n2 -- "IS-04 registration" --> registry
  cam -- "RTSP" --> mtx
  phone -- "cast" --> n1
```

| | What it runs | Where |
|---|---|---|
| **Hub** | the designer (`http://<hub>:8361/`), the engine, the NMOS registry, the voice satellite, the media server | one Linux machine with sound hardware and some CPU |
| **Nodes** | AES67 audio, the machine's own devices in the designer, the blocks placed on it, what its TV shows | every other Linux machine (a Pi 5 works) |
| **Home Assistant add-on** | the designer in Home Assistant's sidebar, behind its login; the engine stays on the hub | HA OS / Supervised, amd64 or aarch64 |

[Concepts](docs/guide/01-concepts.md) explains the pieces and the words (AES67, PTP, NMOS) in plain terms.
[How Owl Designer works](docs/how-it-works.md) is the technical description: the design format, the compiler and deployer,
network audio, voice, pictures, security and the API.

## Requirements

- **Linux with PipeWire** on every machine (a desktop install has it; in use on Ubuntu 26.04, Raspberry Pi OS 64-bit,
  Debian 12 and 13) and **Docker Engine with the compose plugin**.
- **A wired network** for music in step between rooms. A network card with a **PTP hardware clock** (most Intel
  i210/i225/i226, the Raspberry Pi 5's built-in port) keeps every machine on the same clock; without one a machine
  still shows its devices but its network audio drifts. A node on Wi-Fi works for a microphone or a voice assistant
  (`install.sh --wifi`).
- For a TV: a machine with a desktop on the TV's HDMI, tested on a Raspberry Pi 5 with Raspberry Pi OS. For a computer's
  screen on it, [Sunshine](https://github.com/LizardByte/Sunshine) on that computer.
- For the voice assistant: Home Assistant with an Assist pipeline and the **Wyoming** integration; for entities: an
  **MQTT broker** (the Mosquitto add-on).

The details, and how to check your network card: [Installing](docs/guide/02-install.md#before-you-start).

## Quick start

**1. The hub.** On the machine that will run the designer, with [Docker](https://docs.docker.com/engine/install/) installed:

```bash
sudo apt-get install -y git
git clone -q -b v0.15.0 https://github.com/MorningstarOwl/owl-designer.git && cd owl-designer
owl-node/install.sh --hub
```

Run it as your desktop user (it asks for sudo itself). It finds the wired interface and the PTP clock, gets the engine
image, asks whether to start at boot, and ends with the designer's address. `--dry-run` shows every file it would write
first. `v0.15.0` is the newest release: its image is a download, and nothing is built on your machine.

**2. Every other machine.**

In the designer, **Devices → ＋ Add a machine…** shows one line to paste into a terminal there. It installs owl-node with
the hub's own version, and the machine joins by itself: its inputs and outputs appear, and it gets a card on the canvas.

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
| Sources | **App Input** (a named output apps play into) · **Computer** (a computer's screen, for a TV) · **DLNA player** (music apps cast to the room) · **Nyx cast** (a phone's sound and screen) · **RTSP source** (a camera's audio and video) · **Sound player** (doorbells, chimes, alarms) |
| Dynamics | **Compressor** · **Ducker** · **Gain** · **Limiter** |
| EQ | **Parametric EQ** (shelves + 3 bands per channel) · **DJ EQ** (3 bands; the template for any LADSPA plugin) |
| Routing | **Delay** (lip-sync, speaker alignment) · **Mixer 4x2** · **Router 4:1** |
| Voice | **AEC** (WebRTC AEC3 echo canceller) · **Voice assistant** (a Home Assistant Wyoming satellite) · **Nyx** (the same, and it knows its room) · **Nyx phone** (a phone as a room's microphone and speaker) |
| Interface | **Screen** (what the TV on a machine shows) · **Nyx face** (settings for the animated face in `owl-avatar/`) |
| Metering | **Meter** (RMS and peak, in Run mode, Panels and Home Assistant) |
| Outputs | **Stream out** (an HTTP WAV stream for ESPHome speakers and media players) |
| Test | **Test Tone** |
| Devices | **XVF3800 mic array** (ReSpeaker USB array) |

The parameters: [Block reference](docs/guide/12-blocks.md). Each block type is a YAML file in
[`owl-node/dsp/blocks/`](owl-node/dsp/blocks/); wrapping a LADSPA plugin is about 25 lines.

## Security

- **Nodes obey only their hub.** Every node is paired and has its own key. The hub sends it block types and settings, never
  code or command lines.
- **Web pages cannot drive the designer** through your browser, and in Home Assistant it is behind Home Assistant's login.
- **There is no login on the local network yet.** Anyone on it can change the design, listen to the hub's sound with the
  probe, a room microphone included, read the last words said to a voice assistant, watch a camera's preview, and connect or
  disconnect a node's streams ([every open port](docs/how-it-works.md#network-ports)). Camera links, which hold passwords, and keys stay on the hub.
  Use it on a network you trust, not one you share with guests, and never forward its ports to the internet.

More: [what is protected and what is not](docs/how-it-works.md#15-security). Please report a vulnerability
[privately](CONTRIBUTING.md#security).

## Updating

On the hub: `git fetch --tags && git checkout v0.15.0`, then the same `install.sh --hub` command again. **The hub first, then
the other machines**: paste a new line from **＋ Add a machine…** there, and it brings them up to the hub's version. A re-run keeps the machine's settings; `--dry-run` shows the difference first. Home
Assistant offers add-on updates by itself. More: [Running the house](docs/guide/13-operations.md#updating).

## Help

- [Troubleshooting](docs/guide/14-troubleshooting.md): a machine that does not appear, silent wires between machines,
  crackling sound cards, a wake word that stops working.
- [If the hub fails](docs/guide/13-operations.md#if-the-hub-fails): what keeps playing, and replacing it from a node's
  backup.
- [Network ports](docs/how-it-works.md#network-ports).

## What else is in this repository

None of this is needed for audio and video routing.

| Folder | What |
|---|---|
| [`nyx-personal/`](nyx-personal/README.md) | **Nyx**, an Android assistant that casts to rooms, and can turn a phone into a bedside clock |
| [`owl-avatar/`](owl-avatar/README.md) | An animated face for a small touch screen, following a voice assistant block |
| [`ha/owl_router/`](ha/owl_router/README.md) | A Home Assistant conversation agent that knows which room you are in |
| [`nyx-voice-pe/`](nyx-voice-pe/README.md) | Firmware that makes a Home Assistant Voice PE a USB microphone, dial and light ring |
| [`wake-words/`](wake-words/README.md) | The "Hey Nyx" wake word and how it was trained |

## Status and roadmap

Used every day in one house (a Raspberry Pi 5 as the hub, two more as nodes, and Home Assistant) and still young.

**Planned:**

- a login for the designer and the APIs on the local network;
- casting with AirPlay, Spotify Connect and Bluetooth (DLNA and the Nyx app work);
- sample-aligned playout between rooms;
- a local-engine mode for powerful Home Assistant hosts, and an MQTT link that needs no setup.

The older H.265 and JPEG XS video endpoints are experimental.

Issues and pull requests are welcome: see [CONTRIBUTING.md](CONTRIBUTING.md). How it works inside:
[docs/how-it-works.md](docs/how-it-works.md); how it came about: [docs/architecture.md](docs/architecture.md) and
[docs/lab-notes.md](docs/lab-notes.md).

## License

[MIT](LICENSE). Some parts come from others, and the wake word models are **not for commercial use**: [third-party software and
models](THIRD_PARTY_NOTICES.md).
