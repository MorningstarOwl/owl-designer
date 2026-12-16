# Owl Designer

A Q-SYS-style designer for the audio of your whole house: every speaker, microphone, app and camera of every machine
running **owl-node**, on one canvas, wired by drag and drop, with processing blocks, an echo canceller and a Home
Assistant voice satellite.

![Owl Designer: the Devices tree, one card per machine, wires between rooms](https://raw.githubusercontent.com/MorningstarOwl/owl-designer/main/docs/images/designer-overview.png)

## How it is split

Audio processing needs a machine with real sound hardware and some CPU; many Home Assistant hosts are neither. So:

- **This add-on** runs the designer and the Network page, here in the sidebar (Home Assistant signs you in).
- **The engine (the hub)** runs on a Linux machine you choose: `owl-node/install.sh --hub` from
  [the repository](https://github.com/MorningstarOwl/owl-designer). It holds the audio graph, the processing blocks,
  the NMOS registry and the voice satellite.
- **Nodes** are your other machines (`owl-node/install.sh`); add them in the designer with **Devices → ＋ Add a
  device…**, by address and pairing code.

New to it? The [guide](https://github.com/MorningstarOwl/owl-designer/blob/main/docs/guide/README.md) starts with
[the concepts](https://github.com/MorningstarOwl/owl-designer/blob/main/docs/guide/01-concepts.md) and
[installing](https://github.com/MorningstarOwl/owl-designer/blob/main/docs/guide/02-install.md).

## Configuration

| Option | |
|---|---|
| `engine_url` | Your hub, e.g. `192.0.2.10` (port 8362 is assumed) or `http://192.0.2.10:8362`. Required. |
| `registry_url` | Optional. The NMOS registry for the Network page; empty = the hub on port 8010. |

**Network:** port 8361 is off by default. Give it a port to open the designer on your network without Home
Assistant's login.

## First steps

1. Set `engine_url`, start the add-on, enable **Show in sidebar**, open **Owl Designer**.
2. **Devices → ＋ Add a device…**: type each node's address and the pairing code `install.sh` printed on it. Its inputs
   and outputs appear in the Devices tree, and it gets a card on the canvas.
3. Put devices on the canvas (**＋** in the Devices tree), add blocks with **＋ Block** (drag one into the card of the
   machine it should run on), and wire outputs to inputs. Press **Deploy…**: it shows every change first and rolls
   back on failure. **Organize** tidies the canvas, **Check** finds what is broken or left over, Ctrl+Z undoes.
4. **Run** shows live levels; drag **🎧 Probe** onto any port to hear it in your browser, **🔊 Inject** to play a test
   signal into an input. **Panels** make phone pages of controls.

Step by step: [Your first design](https://github.com/MorningstarOwl/owl-designer/blob/main/docs/guide/04-first-design.md).

## With Home Assistant

- **Entities:** the hub publishes every control, meter and preset over MQTT (the Mosquitto add-on), plus a **Needs
  attention** sensor. Give the hub the broker once: `install.sh --hub --mqtt mqtt://user:password@<broker>:1883`.
- **Voice:** the hub is a Wyoming satellite. Home Assistant discovers it; choose the Assist pipeline on the device and
  turn on its wake word. In the designer, wire the echo canceller's *clean mic* into the **Voice assistant** block, and
  its *reply* into a ducker's sidechain. One block per room.

More: [Home Assistant](https://github.com/MorningstarOwl/owl-designer/blob/main/docs/guide/10-home-assistant.md).

## Troubleshooting

- **"Cannot reach the engine"** on the page: `engine_url` is wrong or the hub is not running; the add-on's log says
  which address it tried.
- **Video previews** stream from the hub directly (WebRTC), so they work on your home network, not through Home
  Assistant's remote access; browsers generally need H.264 for them.

More: [Troubleshooting](https://github.com/MorningstarOwl/owl-designer/blob/main/docs/guide/14-troubleshooting.md).
