# Changelog

## 0.15.0
- Needs the hub (owl-node) 0.15.0. **Update the hub first, then the other machines.** It is the first release since 0.12.1; if you still run that
  or an older one, update: those let any machine or web page on your network change the house's audio (fixed in 0.14.0).
- **Add a machine with one line.** Devices → ＋ Add a machine… shows a line to paste there; it installs, joins and sets up its TV.
- **Pictures have wires.** Computers, cameras, phones and other TVs can be shown on any TV, on the canvas and in the Network tab.
- **Nyx and the phone** are blocks, with a room picked from Home Assistant's list.
- Every machine shows its build, and a machine that runs other code than the hub is named. The clock light is steady now.
- A camera's link, which holds its password, is no longer shown to other devices on the network.
- **Needs attention** now also says when an AES67 stream is stuck in PipeWire (`stalled`: it says "running" but sends
  nothing, like the bedroom's voice replies on 2026-12-05) and when a unicast stream to a Wi-Fi node gets nothing
  (`silent`). A stuck stream is restarted on its own after 30 s. The engine's changelog has the details.
  Update the hub and the Wi-Fi nodes for the receiving side.
- **A new guide.** [docs/guide](https://github.com/MorningstarOwl/owl-designer/blob/main/docs/guide/README.md) walks
  through the whole designer in 14 pages, from the concepts and installing to a first design, Run mode, Panels, the
  Network tab, Home Assistant, recipes, every block, running the house and troubleshooting. New screenshots of the
  machine cards, the Devices tree, Check and the Network tab; the add-on's documentation and the README follow them.
- The canvas tells the truth (the engine's changelog has the details):
  - Two wires with one id no longer slow the page down and draw on top of each other: the designer renames the second
    when it opens a design, and the engine refuses a repeat in a deploy.
  - Wires no longer leave an output westward through their own block or come into an input from the east.
  - A block placed on top of another is moved free when the designer opens the design.
  - A device that is not there now (an app stream that only exists while it plays) keeps its ports and its name,
    and its wires are drawn dashed: "idle: appears when it plays" for an app, "missing" for hardware.
  - **Check** (in the toolbar, and in Deploy…) lists ids used twice, unwired blocks, panel items without a control,
    left-over layout, blocks on top of each other and devices gone for 30 days, each with a Fix button.
  - A strip under the toolbar names any machine that is not answering, not paired, without PTP lock or on another
    version than the hub.
- The house by machine (the engine's changelog has the details):
  - The canvas is a column of cards, one per machine. A block sits in the card of the machine it runs on; dragging
    it into another card moves it there (Deploy… shows the change). Hub-only blocks and devices stay in their card.
    A card folds to its inputs and outputs, and an input fed by two or more wires is marked Σ.
  - The left panel is a Devices tree: each machine with its status, inputs and outputs. AES67 senders, receivers
    and NMOS node blocks stay off the canvas unless View ▾ "Show network transport" is on.
  - Devices keep their identity when PipeWire renames them (`.2`, `.38`), and a missing device that looks like a
    new one offers to move its wires there. Nodes send what identifies a device from this version on.
  - One-row toolbar: ＋ Block, View ▾, Design ▾ and events under 🔔.
  - The page's code is in ES modules under `web/designer/`; still no build step.
- History no longer drops the newest deploy when two land in one millisecond (a failed deploy and its rollback).
- The **Routing** tab is now **Network**. Patches the running design makes are labelled with their wires and locked
  ("managed by the design"): a click says what changing it would cut and offers to open the wire in the designer,
  which then shows it selected on the canvas.
  Receivers the design does not use can still be patched by hand. A machine without PTP lock is a red banner at the
  top; packet loss is per minute; the registry is no longer listed as a machine.

## 0.14.1
- Needs the hub (owl-node) 0.14.1; nodes can stay on 0.14.0.
- The voice assistant no longer cuts off long answers about 8 seconds in (Home Assistant dropped the satellite's link
  while a reply played). The engine's changelog has the details.

## 0.14.0
- Needs the hub (owl-node) 0.14.0. **Update the hub first, then the nodes**; the engine's changelog has the details of
  this security release.
- The designer refuses what other web pages send it (cross-site writes and WebSockets, DNS rebinding). Home Assistant's
  sidebar works as before; on the optional LAN port, open the designer by address or local name.
- **Nodes ▸ Add** asks for the node's pairing code (printed at the end of `install.sh` on that machine;
  `install.sh --pairing-code` shows it again), and the Nodes list says whether each node holds this hub's key.
- The voice assistant's inspector shows the Home Assistant address it answers, and can forget it while HA is offline.
- A node that comes back at another address (a new DHCP lease, cable to Wi-Fi) is followed there once it proves it
  holds this hub's key: no more adding it again by hand.
- Health (and the Home Assistant problem sensor) names a sound card a wire waits for that is missing on a machine that
  is up, such as a USB receiver left unplugged after a move.

## 0.13.0
- **Stream out block** (new group *Outputs*, hub only): whatever is wired into it is served from the hub as an endless
  WAV stream over HTTP, `http://<hub>:<port>/<name>.wav` (48 kHz, 16-bit, stereo; port 8370 by default). It is for
  players that are not owl-nodes and pull a URL: an ESPHome speaker such as the Home Assistant Connect AUX-2 or a
  Voice PE, a Home Assistant media player, VLC. Silence fills the stream when nothing plays, so a player told to play
  the URL keeps it open instead of going idle. `GET :<port>/status` reports listeners, buffer and underruns. The input
  is a PipeWire pipe-tunnel sink (`owl-<id>`) in the block's own process (`owlnode.dsp.stream_out`), drained all the
  time and paced by the wall clock, so a slow listener never holds up the graph. Players buffer what they pull (an
  ESPHome speaker about a second): for a room of its own, not for lip-sync or rooms that must play in step.
- Each Stream out block is also a Home Assistant sensor, `<label> listeners` (buffer and underruns in its
  attributes): an automation can re-play the stream on a player that still reports "playing" but stopped pulling it
  (a Wi-Fi drop).

## 0.12.1
- **The first live control after a start is no longer lost.** The long-lived `pw-cli` behind live controls starts on
  the first one, and PipeWire tells it about the graph's nodes only after it has started reading commands: a preset
  recalled right after a hub boot failed with "unknown global" while the design (and Home Assistant) showed it as
  applied, so the audio kept the old routing. Each node is now confirmed with `info` before its first `set-param` (once
  per node), and a node that never shows up goes to a one-shot `pw-cli`.
- The one-shot `pw-cli set-param` exits 0 even when it fails: its output decides now, and a failure counts as an error.
- A live control that does not fully reach PipeWire is logged as a hub event ("only N of M control(s) reached PipeWire").

## 0.12.0
The designer canvas, reworked. Nothing here changes what a design does in the room: boxes, notes, signal names and
where things sit are saved with the design (draft, deploy, history, export) under `canvas` and `layout`.
- **Wires are routed.** Every wire runs at right angles AROUND the blocks instead of in a curve through them; wires
  that share a channel get their own lanes, ordered so they cross as little as possible; the wires of one output share
  a trunk; a wire hops over one it crosses. Routes follow a block while it is dragged.
- **Organize** (top bar) tidies the canvas: signal flows left to right (sources left, outputs right), blocks are
  ordered and lined up so most wires run straight. The blocks of a box stay together and the box fits around them.
- **Boxes and notes.** A coloured, titled box behind a group of blocks (drag its title: everything in it moves along;
  "Box" with several blocks selected draws it around them), and sticky notes for what a design does not say by itself.
- **Signal names.** A wire can be shown as a name tag on both ports instead of a line (select the wire): for long runs
  and loops. Another input picks a named signal up from its block's panel, without a wire across the canvas. The wire
  itself is unchanged and deploys the same.
- **Device drawer.** Only what is wired sits on the canvas; every other device waits in the left panel's Devices list
  and is added with a click or by dragging it onto the canvas (block types can be dragged in too).
- **Undo / redo** (Ctrl+Z, Ctrl+Shift+Z, top bar) for every edit of the draft, up to 100 steps.
- **Signal trace.** Selecting a block or a wire lights up its whole path, upstream to the sources and downstream to
  every output, and dims the rest (it can be turned off).
- **Several blocks at once.** Shift+drag or Ctrl+click selects; drag one to move all; line up, spread out, box, or
  duplicate them from the bar that appears; Ctrl+C / Ctrl+V / Ctrl+D copy processing blocks with the wires between them.
- **Wire colours** by source or by machine (or plain); in Run mode the wire's state keeps the say.
- A dragged block snaps where a wire to its neighbour runs dead straight, or in line with another block (guide lines
  show it). Ctrl+F finds a block by name, type or machine. A minimap. A new block lands in a free spot in view.
- Fixed: moving blocks without changing the design (so also Organize) was forgotten on reload until the next deploy;
  and a draft started on the running design could come back as "an older draft" (it carried the previous deploy's stamp).
- Fixed: the page handed blocks back to the canvas without their measured size, so every refresh hid and re-measured
  all of them for a moment (clicks could fall through to the background).

## 0.11.3
- `install.sh` finds the PTP hardware clock on Debian 13 / Raspberry Pi OS trixie: newer ethtool reports it as
  "Hardware timestamp provider index", so a Raspberry Pi 5 node fell back to the system clock and its audio drifted.
  Engine only; the add-on itself is unchanged.
- Troubleshooting for DAC HATs on a node: the overlay, more ALSA headroom, and a receiver latency above the card's
  delay.

## 0.11.2
- Home Assistant: a voice reply (or what was heard) longer than 255 characters no longer turns the Reply / Heard
  sensor "unknown": the state is shortened with an ellipsis and the whole text is the sensor's `text` attribute.

## 0.11.1
- Voice satellite fixes (engine only; the add-on itself is unchanged): a Home Assistant that stops reading costs
  dropped audio instead of a deaf satellite (per-link writer, real shutdown of dead links); no periodic wake re-arm
  (it stacked Home Assistant wake runs); the wake word is detected on the speaker itself (openWakeWord in the image),
  only the command goes to Home Assistant.

## 0.11.0
- Designer: **🔊 Inject** next to the probe: drag it onto any input, on any machine, to play pink/white noise or a sine
  at a set level for a set time. **Sounds** in the Design panel: upload doorbells, chimes and alarms; a new **Sound
  player** block plays one when its Play button is pressed (inspector, Panels, Home Assistant). Needs owl-node 0.11.0.

## 0.10.0
- Designer: **Export** / **Import…** design files and a **History** of the last 20 deployed designs (Design panel)
  to open on the canvas (needs owl-node 0.10.0 on the hub).
- Engine (owl-node 0.10.0): faders and fades respond at once (one long-lived PipeWire control connection instead of a
  process per change; 10 ms fade steps); all meters run in one process; a **Needs attention** sensor in Home Assistant
  and Prometheus metrics at `:8362/metrics`.

## 0.9.0
- Designer: **Network latency** in the Design panel (how long receivers buffer streams between machines; one value
  keeps rooms in step) and a latency per wire in its inspector (needs owl-node 0.9.0 on the hub and the nodes).
- Engine (owl-node 0.9.0): every node keeps a backup of the hub; `install.sh --hub --restore-from <node>` brings the
  designs, panels, presets and nodes back on a replacement hub.

## 0.8.0
- Designer: AES67 streams that Dante devices (AES67 mode) and other AES67 gear announce on the network appear as
  sources, with each channel pair of a multichannel flow as its own output (needs the hub on owl-node 0.8.0).
- Engine (owl-node 0.8.0): one sender carries several sources side by side on separate channels (Dante-style flows);
  a hub's sender has 8 channels, so four stereo streams leave the hub over one stream; `install.sh --ptp-udp` serves the
  house clock to Dante gear.

## 0.7.3
- Routing page: video previews show whether they are live again (the add-on now asks the hub's engine, owl-node 0.7.3
  or later, instead of MediaMTX's API, which only listens on the hub itself).
- Engine (owl-node 0.7.3): different sources wired to different rooms get their own AES67 senders instead of being
  mixed into one; nodes stand by as the network clock when the hub is off; IS-05 activations can no longer deadlock;
  saved state survives power cuts.

## 0.7.2
- Documentation tab rewritten, with a picture and first steps.
- Designer: Panels pages fit phone screens (a row of page tabs made them wider than the screen); auto-placed blocks no
  longer land on top of each other; long block names are cut off instead of running over their badges.

## 0.7.1
- First add-on release: the designer and Routing page in the Home Assistant sidebar (Ingress), with the audio engine on
  another machine (`engine_url`). Optional LAN port 8361.
- Ships as a prebuilt image for amd64 and aarch64 (`ghcr.io/morningstarowl/owl-designer-addon:0.7.1`): Home Assistant
  pulls it and builds nothing.
