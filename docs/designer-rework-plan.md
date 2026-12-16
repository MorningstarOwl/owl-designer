# Owl Designer: canvas review and a device-first rework

Review of the designer as it runs in the house (owl-designer 0.14.1, hub engine 0.14.1, three nodes on 0.14.0),
2026-12-06. Read-only: the design, inventory and status came from the engine API, and the canvas was inspected in a
browser on the hub's own designer page (the page and code the Home Assistant add-on serves through ingress). Nothing
was changed on the hub.

Two parts: what is wrong today (some of it bugs that make the canvas show things that are not true), and a plan to
rebuild the designer around **devices**: one card per machine, holding what it hears, what it plays and the
processing that serves it.

Where it fits in [the roadmap](improvement-plan.md): part A is bug fixes for the next 0.14.x; parts B–D take over the
designer items of roadmap Phase 2 and the "split designer.js when the designer is next reworked" item of Phase 7.

## The house design today

"Living room": 24 processing blocks, 36 wires, 4 machines (the hub *Living Room*, *Loud-Owl*, *Sleepy-Owl*,
*WiseOwl*), 3 panel pages, 8 presets. On the canvas: 34 blocks spread over about **5,100 × 1,120 px**, one long
left-to-right chain. At the minimum zoom (0.2) Fit view cannot show it all in a 1,100 px window: the left column is cut off.

## A. The canvas shows things that are not true

These are the "floating wires". Each one has a cause in the code and a fix that does not need the rework.

### A1. Two wires share the id `wbv4`, and the page leaks a copy of one every few seconds

The deployed design has two different wires with the id `wbv4`: *Bedroom assistant → Bedroom reply volume* and
*Bedroom reference boost → Bedroom AEC · reference*. The compiler accepts it (it rejects duplicate **block** ids,
`compiler.py:145`, but not wire ids). In the page:

- **A DOM leak.** React reconciles edges by id; with two equal keys it keeps adding elements. The canvas had **123**
  wire elements for 36 wires when it opened, **478** a few minutes later and **769** after about six. Each status poll
  (every 1–3 s) adds more. A designer left open in the Home Assistant sidebar gets slower the longer it is open.
- **One wire drawn in the wrong place.** Routes are keyed by wire id (`routesOf`, `designer.js:340`), so both `wbv4`s
  get one path: the assistant's reply wire is drawn on top of the reference-boost wire. The reply volume's input looks
  unwired.
- Deleting either deletes both (wires are removed by id), and `status.wires[id]` can describe only one of them.

It most likely came from editing the design outside the canvas (the canvas's own `newId` never repeats one).

**Fix:** the engine rejects duplicate wire ids in plan, deploy and draft (`duplicate wire id wbv4`); the designer
renames a repeated id when it opens a design and says so. The live design needs the second `wbv4` renamed (a deploy).

### A2. The wire router bends wires back through their own block

`wires.js` routes each wire with A*, then `nudge()` spreads parallel runs into lanes. `nudge` may move the run right
next to a port, and when a cluster of runs has no common free corridor (`L > R`) it falls back to their **mean**
position. The run can then land on the wrong side of its port: the wire leaves an output heading **west**, back across
its own block, or enters an input from the **east**, underneath the block. Wires are drawn below blocks, so what you
see is a port that looks unconnected and a wire that ends in mid-air.

Replayed offline with the canvas's measured geometry (scratch harness; it becomes a fixture in A2's tests):

| | drawable wires routed wrongly |
|---|---|
| as shipped | 9 of 34: `w23`, `w21` (Loud-Owl limiter → speakers, meter) leave westward through *Loud-Owl limiter* and *Loud-Owl volume*; `wv3` (Voice reply volume → Reply ducker (Loud-Owl) · sidechain) and `wr4` (Reply ducker → Loud-Owl EQ) enter from the east; `wr5` crosses the EQ; 4 through *Bedroom reference boost* (A3) |
| with `nudge` disabled | 4 of 34: only the 4 of A3 |

**Fix:** a run adjacent to a port never moves past it (the first vertical run stays right of its output, the last
stays left of its input), and a cluster without a common corridor is split, not averaged. Tests: the live geometry as
a fixture in `tests/wires.test.js`, and three invariants asserted for every case (leaves eastward, enters eastward,
crosses no block unless boxed in).

### A3. Blocks sit on top of each other

*Bedroom reference boost* (`refgb`, x 982) overlaps *Bedroom volume* (x 832–1052) by 70 × 76 px and touches *Bedroom
AEC*. It was placed without a measured position, probably by the same out-of-canvas edit as A1. The router has no
room left there, so 4 bedroom wires (`wbt3`, `wbv1`, `wbv2`, `wbv4`) are drawn through blocks.

**Fix:** on load, a block whose layout overlaps another is moved free (the `free()` rule auto-placed blocks already
follow). Organize fixes the current layout.

### A4. Absent devices are drawn without ports, so their wires vanish

Two app streams exist only while they play: *Announcements* (`SqueezeLiteAnnounce`) and the master-bedroom
squeezelite (`SqueezeLiteBedroom`). While they are quiet the designer draws a grey placeholder with **no ports**
(`designer.js:538–540`), so wires `w2` (→ Announcement ducker · sidechain) and `wb1` (→ Bedroom stream) are not drawn
at all. The placeholder also ignores the design's own names and shows the system name `SqueezeLiteAnnounce` instead of
"Announcements (Living Room Announce)".

**Fix:** remember each device's ports and label when it is seen (in `design.devices`); draw an absent device with those
ports and its own name; draw its wires dashed. Say **"idle: appears when it plays"** for an app stream and **"missing"**
for hardware.

### A5. Device ids are not stable

Block ids are `pw:<host>:<node.name>`, and PipeWire adds a numeric suffix to `node.name` in some cases. WiseOwl's three
devices are now `…hdmi-stereo.8`, `…analog-stereo.39` and `…analog-stereo.38`, while the layout remembers the same
hardware without suffixes. WiseOwl is not in the design, so nothing broke. A wire or a name on any of them would have
turned into a "not present" ghost next to a new, unwired copy.

**Fix (needed before devices organize the canvas):** match a device by stable properties (card, profile, port, USB
serial or bus path) and treat the node name as an alias. Offer "this looks like *X*, which was here before" when a
device comes back under a new name.

### A6. Leftovers nobody can see to clean up

- **9 layout entries** point at things that no longer exist: owlpi's node and its AES67 nodes, its `eqpi` and `mpi`
  blocks, WiseOwl's devices under their old names, the old living-room USB mic.
- **Meter `m3` "owlpi loop level"** is on the canvas with nothing wired into it.
- **3 panel items** read controls that are gone: `mpi.level` on *Living room* and *Signals*, `eqpi.out.level` on
  *Signals*. The Living room page shows "control mpi.level is not in the deployed design".
- The design's notes (`meta.note`, `meta.satellite`) still describe owlpi, `w12` and the N2 test patch.

**Fix:** a **Check design** list (a button, and a section of Deploy…): duplicate ids, unwired processing blocks,
panel items without a control, layout for things that are gone, overlapping blocks, devices not seen for 30 days. Each
item gets a Fix button. This overlaps roadmap Phase 2's "deploy warns about panel items it orphans".

### A7. Machine trouble is not on the canvas

The Routing page shows **Sleepy-Owl: PTP FAULTY**. Design and Run do not show it anywhere: a machine's PTP state is
drawn only on its NMOS node block, and that block is not on the canvas because nothing is wired to it. Pairing and
reachability live in the Nodes list, far down the left panel.

**Fix now:** a status strip under the toolbar that names any machine that is not answering, unpaired, without PTP lock
or on another version. **Fix in the rework:** each machine card's header carries its status (part C).

## B. Why the canvas is hard to read

1. **One machine is many unrelated blocks.** Sleepy-Owl is an NMOS node block (senders and receivers), "AES67 TX:
   Sleepy-Owl", "AES67 RX Sleepy-Owl RX 1 <- owl-livingroom" and four sound devices, plus the blocks that run on it. Nothing groups them. The machine is a small grey word in each block's header.
2. **Most of the Devices list is plumbing.** 10 of its 14 entries are NMOS node blocks or AES67 TX/RX nodes, which the
   compiler manages by itself ("a wire is a wire", `docs/architecture.md`). Offering them for hand wiring competes with
   that.
3. **The layout is ordered by block kind, not by place.** `autoPlace` puts sources left, processing in the middle,
   hub outputs right and satellites far right. The Loud-Owl chain sits at x 3,300–4,850 while its source (TV optical
   in) is at x 0; the living-room speaker is at x 4,850 though its limiter is at 1,676. The voice reply feeds duckers
   upstream, so `wv2` runs 4,300 px back across the canvas.
4. **Two places patch the network.** The Routing tab's matrix shows the IS-05 patches the compiler made for designer
   wires and lets you change them. *Living Room RX 2 ← Sleepy-Owl* there carries wires `wbv1` and `wbv2` (the bedroom
   mic and the bedroom AEC's reference); unpatching it breaks both with no warning. It also lists the registry container as a node.
5. **The left panel is one long scroll of unrelated things:** design name, network latency, export/import, history,
   the sounds library, the node pairing form, the 18-type palette with full descriptions, canvas options, help, the
   devices drawer, a satellites summary, events. To add a block you scroll past the nodes. At 1,100 px the toolbar
   wraps to two rows and the canvas is about 540 px wide with the inspector open.
6. **Names change from place to place.** The hub is "livingroom", "Living Room" and "livingroom (hub)"; placeholders
   and the drawer show system names ("Built-in Audio Stereo"); the inspector's title is the type and an opaque id
   ("Ducker · duckr"); Loud-Owl's whole program arrives over a hub sender labelled "Living Room TV".
7. **Mixes are invisible.** Two wires into one input are summed by PipeWire (*Loud-Owl source · in3* takes the TV and
   the ducker). The canvas draws two arrows into one dot and says nothing.

## C. The proposal: a device-first designer

### Machine cards

The canvas becomes a column of **cards, one per machine** (Living Room, Loud-Owl, Sleepy-Owl, WiseOwl), plus one for
announced network streams and cameras when there are any. A card has:

- **Header:** machine name and room, status (answering, paired, PTP state with offset, version, stream loss), and a
  ⋯ menu (rename, room, show network transport, update, remove).
- **Inputs on the left:** its microphones, line and S/PDIF inputs, app streams (squeezelite), video receivers, each
  with a small live level.
- **Processing in the middle:** the blocks that belong to this machine (see grouping below), laid out left to right
  by `organize`, which runs **per card**.
- **Outputs on the right:** speakers, HDMI, Stream out, video senders.

Cards stack vertically and can be collapsed to header + inputs + outputs, so the whole house fits on one screen.
A card is as wide as its own longest chain (five blocks for Living Room), not the whole house in one row.

**Not on the canvas:** NMOS node blocks and audio AES67 TX/RX nodes. A wire between machines is drawn card to card,
and its inspector says what carries it ("Sleepy-Owl TX ch 1 → Living Room RX 2 · 6 ms · 1,001 pkt/s"). A card's
"Show network transport" brings those nodes back for the rare hand-wired case. Video senders and receivers, which
today live only on NMOS node blocks, become ordinary inputs and outputs of their card.

### Which card a block sits in (decision 1)

**Decided 2026-12-06: where it runs.** A card holds exactly the blocks that run on that machine, so a block's card *is*
its *Runs on*: dragging a block into another card changes where it runs (a real design change that Deploy… shows),
and hub-only blocks (voice, RTSP, Stream out) cannot leave the hub's card. No `canvas.group` and no membership
inference are needed. The options as they were weighed:


- **Recommended: the machine it serves.** A block sits in the card of the speaker or microphone it works for; where
  it runs is a chip on the block ("runs on Living Room"). The bedroom chain reads as one piece in Sleepy-Owl's card even
  though its AEC and assistant run on the hub.
- **Alternative: where it runs.** Simple and exact, but 18 of the 24 blocks land in the hub's card, and the bedroom
  voice loop crosses between cards three times (mic → AEC, volume → reference boost, reply → TV ducker).

For the recommended rule, "Organize by device" suggests a card for every block, and dragging a block into another card
overrides it. The suggestion follows **main inputs only**; a port marked `side: true` in its block YAML (sidechain,
reference) is not followed:

1. Downstream: if the block reaches at least one output device and they are all on one machine, that card.
2. Else the card of what feeds its main inputs (a device counts as its machine), if they all agree. A meter goes
   where the block it measures is.
3. Else the machine it runs on.

On today's design this puts the announcement ducker, both volumes, the limiter, the AEC and the assistant in Living
Room; the Loud-Owl source and reply ducker in Loud-Owl; the bedroom AEC, assistant, reply volume and reference boost in
Sleepy-Owl. *Bedroom stream* lands in Living Room (its source is a hub app stream), and the user moves it if they think
of it as the bedroom's. Membership is stored as `design.canvas.group` and is layout only, so it is not a change for
Deploy.

### Wires between cards (decision 2)

**Decided 2026-12-06: lines.** Wires between cards are drawn as routed lines, like every other wire. With grouping by
where it runs, the bedroom voice loop crosses between the hub and Sleepy-Owl three times, so the router (A2) and the
card placement have to keep those lines short and readable. Signal names stay available per wire, by choice. The
option as it was weighed:


**Recommended: tags.** A wire between cards, and a wire into a side input from far away, is drawn as a tag at both ends
("from Living Room · TV optical in", "to Loud-Owl · Loud-Owl source in1"). Clicking a tag highlights the whole path and
offers to jump to the other end. This is today's *signal name*, applied automatically; a wire can still be set to "draw
as a line". In today's design 6 wires cross between cards, all between Living Room and Loud-Owl (the TV and the
ducked music into Loud-Owl source, Loud-Owl's output into the living-room AEC's reference, the voice reply into
Loud-Owl's reply ducker); no line is longer than one card.

### The rest of the screen

- **Left panel → Devices tree:** machines with their status, their inputs and outputs (rename and hide inline, unused
  ones dimmed with "add to canvas"), and **＋ Add a device…** (a dialog for address and pairing code instead of a
  permanent form). Clicking an item frames it on the canvas.
- **＋ Block** opens a searchable palette by category. A block dropped into a card belongs to it, and runs there when
  it can.
- **Toolbar:** one row from 1,024 px up. Mode tabs (Design · Run · Panels · Network), ＋ Block, undo/redo, Organize ▾,
  Probe, Inject, View ▾ (wire colours, trace, snap, minimap), a **Design ▾** menu (name, network latency, export,
  import, history, sounds), Reset, Rollback, Deploy…. The three status chips become one.
- **Inspector:** label, runs on, parameters. Ids, stable control keys and PipeWire node names move under *Advanced*.
- **Mixes:** an input with two or more wires shows a Σ, and its inspector says the signals are summed.
- **Network tab (today's Routing):** every patch made by the design is labelled with its wire ("wire wbv1: Bedroom
  mic → Bedroom AEC") and locked ("managed by the design"). Hand patching stays for receivers the design does not use
  (decision 3). The registry container is not listed; loss is per minute, not since start (roadmap Phase 2).

### Guided setup

The bedroom voice chain was built by hand: 9 wires, a duplicate id and an overlapping block. Two things make manual
setup easier without hiding it:

- **Add a device** walks through pairing → name and room → which of its inputs and outputs to use. Each one has a live
  meter, so you can tell which microphone is which.
- **Starter chains** that drop ordinary, editable blocks into a card: *speaker zone* (volume → limiter → speaker,
  meter) and *voice room* (mic → AEC with the zone's output as reference → voice assistant → reply volume → ducker
  sidechain). They are YAML files next to the block types (`dsp/templates/`).

## D. Phases

Each phase ends in a release. Part A can start at once and does not wait for the rest.

**Phase A: the canvas tells the truth (0.14.x)**
1. Duplicate wire ids: engine validation and de-duplication on open (A1). Then rename the live duplicate (deploy).
2. Router: port-adjacent runs stay on their side; no-corridor clusters split; the live geometry as a test fixture (A2).
3. Overlapping blocks moved free on load (A3).
4. Absent devices keep their ports and name; dashed pending wires; idle vs missing (A4).
5. Check design, in Deploy… and as a button (A6).
6. Machine status strip (A7).

**Phase B: devices in the data and the sidebar (0.15)**
1. Stable device identity (A5), with the "came back under a new name" prompt.
2. A machines view model in the page: inventory blocks by host, NMOS node, Nodes book and satellite status merged.
3. Left panel → Devices tree and Add-a-device dialog; ＋ Block popover; Design ▾ and View ▾ menus; events in a
   notification drawer.
4. NMOS node blocks and audio transport nodes off the canvas and the drawer; video ports moved to the machine; the
   "show network transport" toggle. A design that wires one of them directly keeps it visible.
5. Inspector: *Advanced* section.

**Phase C: the device-grouped canvas (0.16)**
1. Machine cards as React Flow parent nodes; a block's card is its *Runs on*; dragging a block between cards changes
   where it runs (hub-only blocks stay on the hub).
2. `organize` per card; cards stacked; collapse.
3. Cross-card wires as routed lines; cards placed so those lines stay short (the bedroom voice loop crosses three
   times); signal names optional per wire.
4. First open of an older design is laid out by card once, into the draft (layout only; boxes and notes kept).
5. Σ on summed inputs.

**Phase D: network page and guided setup (0.17)**
1. Routing → Network, with owned patches labelled and locked. Merge the 0.14.2 health branch first: it changes
   `routing.html`.
2. Add-a-device walkthrough and starter chains.
3. Transport hops in the wire inspector.

**Alongside C: code structure.** `designer.js` is 1,743 lines in one file. Split it into native ES modules (canvas,
cards, inspector, panels, devices, probe, api) loaded with an import map, which keeps the "no build step" property.

### Tests

- `tests/wires.test.js`: the live-geometry fixture, plus the three routing invariants asserted for every case.
- Engine: duplicate wire ids rejected by plan, deploy and draft; device identity across renamed nodes.
- A headless browser check on a fixture design: after 30 s the number of wire elements equals the number of wires; no
  path enters an input from the east; no two blocks overlap; every wire whose endpoints exist is drawn.

## Status (2026-12-06, 14:15)

- **Live design cleanup:** deployed at 10:42. Checked again at 13:39: nothing has changed since. 37 wires are ok, and
  2 (`w2`, `wb1`) wait for app streams that are idle. Every block process is running.
- **Phases A, B, C and the module split:** done, in [PR #6](https://github.com/MorningstarOwl/owl-designer/pull/6)
  (`claude/designer-machine-cards-70161c`). The PR also carries 0.13.0–0.14.1, because `main` is still at 0.12.1. CI
  passes. Not merged. It also has the deploy history fix and the add-on changelog for Phases B and C.
- **Phase D:**
  - D1 is done: the Network tab, with owned patches locked and "Open in the designer". It is
    [PR #7](https://github.com/MorningstarOwl/owl-designer/pull/7) (`claude/designer-network-tab-87a2c7`), stacked
    on PR #6.
  - The 0.14.2 health branch D1 was to follow is `claude/pensive-jennings-920562`. It is not pushed and not in PR #6.
    A trial merge onto the Network tab branch conflicts only in the two changelogs.
  - D2 (Add-a-device walkthrough, starter chains) and D3 (transport hops in the wire inspector) are not started.
- **Tests:** the wire fixture test, `test_wire_ids.py` and `test_device_identity.py` exist. The headless browser
  check is not automated: each session ran it by hand.
- **Fixed afterwards:** the Network page now gives WiseOwl's system clock the same warning as the machine strip
  (PR #7). Deploy history no longer drops a new entry (PR #6, `9914b90`); that bug was there since 0.10.0.
- **Open:**
  - Left from PR #6:
    - A plain click on a block writes its position into the draft.
    - Folding a card doesn't pull up the cards below it.
    - `api/dsp/nodes` is polled twice.
    - `designer/app.js` is about 1,190 lines.
    - The wire from the Loud-Owl reply ducker runs back about 650 px.
  - Left from Phase A:
    - A panel Fix changes only the draft's panels until the next deploy.
    - The overlap Fix moves the later block in the design, not necessarily the one dragged.

## Decisions (2026-12-06)

1. **Card grouping: where it runs.** A block's card is its *Runs on*.
2. **Wires between cards: lines**, routed like every other wire; signal names stay optional per wire.
3. **Network tab: keep hand patching** for receivers the design does not use; patches the design owns are labelled
   and locked.
4. **The live design** is cleaned up now, before Phase A ships: a deployed design that still repeats a wire id must
   never meet an engine that refuses one. Renaming the second `wbv4`, removing meter `m3`, dropping the three dead
   panel items and moving `refgb` off *Bedroom volume*, each checked in the deploy plan first.

## Not covered

- The page was reviewed on the hub's own designer page (:8361), not inside Home Assistant's frame. The add-on serves
  the same code through ingress; ingress-specific behaviour (paths, the WebSocket through the proxy) was not checked.
- The phone layout was not reviewed.
- Run mode was looked at only for wires and badges, not for meter accuracy.
