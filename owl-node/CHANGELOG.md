# owl-node changelog

The engine (the `owl-node` image, `install.sh`, the designer pages). The Home Assistant add-on has its own:
[owl_designer/CHANGELOG.md](../owl_designer/CHANGELOG.md). Versions are shared: one `X.Y.Z` for both.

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
- **Voice: a thinking cue.** A slow conversation agent (an LLM loading cold took 13-15 s) left the room silent after
  the wake beep, so people said the wake word again, and that new run cancelled the answer still on its way. When the
  command is over and Home Assistant has sent no reply or error 3 s after the end of speech, the satellite now plays
  two soft equal-pitch pulses into the reply sink and repeats them every 4 s (at most 8 times) until the reply starts.
  `OWL_VOICE_THINK=0` turns it off; `OWL_VOICE_THINK_DELAY_S`, `_REPEAT_S`, `_VOLUME` and `_HZ` tune it.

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
- CI for the engine: lint, unit + live PipeWire tests, AMWA NMOS conformance (IS-04-01, IS-05-01, IS-05-02), and
  multi-arch images published to `ghcr.io/morningstarowl/owl-node`; `install.sh` pulls the released image instead of
  building it (`--build` to build anyway).
- The Home Assistant add-on is built from the controller's source (no duplicated folder, no committed archive); the
  designer page is split into `designer.html`, `designer.css` and `designer.js`.
- Thread subclasses no longer shadow `threading.Thread._stop` (they crashed on Python <= 3.12 when joined).
- Test signal injector: pink/white noise or a sine into any input, on any machine, at a set level and for a set time.
- Sound library on the hub (WAV/FLAC/Ogg/MP3) and a Sound player block with Play/Stop controls (Panels, HA buttons).
- `pw-dump` output with a trailing change document is read correctly.

## 0.10.0
- Live controls through one long-lived `pw-cli`, without the deployer lock: ~16 ms -> ~0.03 ms per change; 10 ms fades.
- Meter banks: all meter taps in one `pw-record` of up to 64 channels.
- Health issues (`/api/dsp/health`, an HA "Needs attention" sensor) and Prometheus metrics (`/metrics`).
- Deploy history (the last 20) and design export/import in the designer.

## 0.9.0
- Receiver playout latency from the designer (design-wide and per wire), applied on the nodes.
- The hub's backup kept on every node; `install.sh --hub --restore-from <node|file>` restores it on a new hub.

## 0.8.0
- Multichannel AES67 senders: several sources side by side on separate channels (a hub sender has 8 channels).
- SAP discovery of Dante (AES67 mode) and other AES67 streams as designer sources; `install.sh --ptp-udp`.

## 0.7.3
- Fixed: IS-05 activation deadlock; sources mixed into one sender; add-on previews; state files without fsync.
- `--ptp backup`: nodes take over as PTP grandmaster while the hub is down.

## 0.7.2 and earlier
See the git history and the add-on changelog.
