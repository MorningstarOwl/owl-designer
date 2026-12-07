# 5. Working on the canvas

[← Your first design](04-first-design.md) · [Guide](README.md) · **Working on the canvas** · [Deploying →](06-deploy.md)

Everything on this page happens in **Design** mode and changes only the draft. Nothing reaches the room until you
[deploy](06-deploy.md).

## Adding devices and blocks

**Devices** come from the Devices tree: press **＋** next to one, or drag it onto the canvas. It always lands in its
own machine's card.

<img src="../images/block-popover.png" alt="＋ Block: a search box and the block types by group" width="300" align="right">

**Blocks** come from **＋ Block**: type part of a name (*gain*, *duck*, *AEC*, *voice*) and either drag the block into
the card of the machine it should run on, or click it to add it in the middle of the view (in the card under the
middle, or the hub's). A new block gets an id (`gain1`, `eq2`) and its default parameters; set a **Label** in the
inspector right away, because the label is what Panels and Home Assistant show.

Some blocks run only on the hub (Voice assistant, Sound player, Stream out, RTSP source): they always go to the hub's
card. A machine installed without the dsp role cannot run blocks either; its blocks go to the hub, with a message.

<br clear="right">

## Wiring

Drag from an **output** (a dot on the right edge of a block or device) to an **input** (a dot on the left edge). If
a wire does not fit (audio into a video input), it is not made.

- **One output, several wires**: the same signal goes to each (music to three rooms).
- **Several wires into one input**: they are added together, and the input is marked **Σ** (the inspector says how many
  wires come in). Watch the level: two loud sources added can clip.
- **Across machines**: nothing to set. Each wire that leaves a machine takes a pair of channels in that machine's
  sender (or shares one, when the same output goes to several machines). Select the wire to see its latency, its
  health and, after Deploy…, what it compiles to.
- **Delete** a wire: select it and press Delete or Backspace, or **Delete wire** in the inspector.

![The wire inspector: from, to, latency, health on the network](../images/inspector-wire.png)

The wire inspector also has **🎧 Listen to this wire**, and for an app's stream wired into a block, **Move the stream
into this block**: ticked, the app plays only through the block (its own output goes quiet); unticked, the block gets
a copy and the app keeps playing where it does, which is what an echo canceller's reference needs.

## Moving a block to another machine

Drag a block into another machine's card. The card lights up blue when it can take the block; drop it, and the block
runs there after the next deploy. Its wires stay: the ones that now cross machines become network streams. **Runs on**
in the inspector does the same from a list.

![Dragging the Kitchen EQ into the Bedroom card: the card is highlighted](../images/drag-move.png)

A card that cannot take a block turns red and says why, and the block goes back where it was:

![Dropping the voice assistant into the Kitchen card: "Living room assistant runs only on the hub"](../images/drag-refused.png)

Why move a block? To do the work where the sound is: an EQ for the kitchen's speakers belongs on the kitchen's machine,
so the hub sends one stream to the kitchen and the kitchen does the rest. Devices cannot move: a sound card belongs to
its machine.

## Selecting, copying and undoing

- **Click** selects one thing; **Shift+drag** on the background selects everything in a rectangle; **Ctrl+click** adds
  to the selection.
- With several blocks selected, a bar appears at the top of the canvas: line up left edges, right edges, tops or
  bottoms; spread out evenly across or down; **Box** draws a box around them; **Duplicate** copies them.
- **Ctrl+C / Ctrl+V** copy and paste processing blocks with the wires between them; **Ctrl+D** duplicates. Pasted
  blocks get new ids.
- **Ctrl+Z** undoes, **Ctrl+Shift+Z** (or Ctrl+Y) redoes, up to 100 steps. Undo covers everything in the draft,
  including Organize and Check's fixes.
- **Ctrl+F** finds a block by name, type or machine; Enter jumps to the next match, Escape closes it.

## Organize

**Organize** lays out every card: sources on the left, processing in the middle, outputs on the right, wires as
straight as they can be, the blocks of a box kept together. It only moves things; the design is the same and Ctrl+Z
puts the old layout back. Press it after adding a few blocks, or when a design has become a tangle.

A dragged block **snaps** in line with its neighbours (guide lines show it) unless **View ▾ → Snap** is off.

## Boxes and notes

A **box** is a coloured, titled frame behind a group of blocks: *Voice*, *Kitchen chain*, *Testing*. Add one with
**＋ Block → ＋ Box** (around the selected blocks, if any) or **Box** in the selection bar. Drag its title to move it
with everything in it; drag an edge to resize it; select it to change its title and colour. A box changes nothing in
the room.

A **note** (**＋ Block → ＋ Note**) is a sticky note for whoever reads the design next: *Office is on Wi-Fi: no PTP*.

## Signal names

A long wire, or one that loops back, can make a design hard to read. Select it and tick **Show as a signal name (no
line)**: the wire is drawn as a name tag on both ports instead. It deploys exactly the same.

Other inputs can pick the same signal up: select a block, and its inspector's **Signals** section lists the named
signals; choose one for an input, and a new wire is made from that signal's source, also drawn as a tag.

## Folding cards

A card's **▾** folds it to its inputs and outputs, with a count of the blocks it hides (*2 blocks folded*). Use it to
look at one machine at a time. **View ▾ → Fold all machines / Unfold all** does every card.

![The Kitchen and Bedroom cards folded next to the hub's](../images/folded.png)

## Absent and renamed devices

A device the design uses but that is not there now is drawn dashed, keeps its ports and its name, and its wires wait:

- an app's stream exists only while the app plays: it is **idle** and comes back when the app plays;
- a sound card or USB device that is unplugged, or on a machine that is down, is **missing**. Health and Home
  Assistant say so if a machine that is up misses one.

PipeWire sometimes gives a device a new name (a `.2` at the end, another USB port). The design follows a renamed
device by itself when it can; when it is not sure, the Devices tree shows **new name?** on the new device and its
inspector offers **It is the same device**: the design's wires, place and name move to it.

## Network transport

Each machine's AES67 senders and receivers and its NMOS node are blocks too, but the hub uses them for you, so they
stay off the canvas. Turn them on for one machine (its **⋯** menu in the Devices tree) or for all (**View ▾ → Show
network transport**) to wire one by hand: a receiver that a Dante device or another system sends to, or to see which
sender a wire uses.

## Check

**Check** lists what is broken or left over in the draft. The button shows a count in amber when it finds something,
and Deploy… shows the same list.

![Check: one thing to fix, with its Fix button](../images/check.png)

| Check finds | Fix |
|---|---|
| Two wires, or two blocks, with the same id (an imported or hand-edited design) | *Rename the second* |
| A processing block with no wires: it does nothing | *Remove it* (and its panel items) |
| A panel item whose control is not in the design any more | *Remove it* |
| Layout left over for things that are no longer in the design or the house | *Forget them* |
| A block that sits on top of another | *Move it free* |
| A device not seen for 30 days | *Forget it*, or *Remove it and its wires* |

Every fix changes the draft only; Ctrl+Z undoes it, and Deploy… puts it in the room.

## Keyboard and mouse

| | |
|---|---|
| Scroll | Zoom |
| Drag the background | Pan |
| Shift+drag the background | Select in a rectangle |
| Ctrl+click | Add to the selection |
| Delete, Backspace | Delete what is selected |
| Ctrl+Z, Ctrl+Shift+Z, Ctrl+Y | Undo, redo |
| Ctrl+C, Ctrl+V, Ctrl+D | Copy, paste, duplicate blocks with their wires |
| Ctrl+F | Find a block |
| ⛶ (bottom left) | Fit everything in view |

On a Mac, Cmd works in place of Ctrl.

Next: [Deploying, history and files →](06-deploy.md)
