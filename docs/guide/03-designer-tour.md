# 3. A tour of the designer

[← Installing](02-install.md) · [Guide](README.md) · **A tour of the designer** · [Your first design →](04-first-design.md)

Open `http://<hub>:8361/` (or **Owl Designer** in Home Assistant's sidebar). The page has four parts: the toolbar at
the top, the **Devices** tree on the left, the canvas in the middle and the **inspector** on the right, which opens
when you select something.

![The designer with a design of four machines](../images/designer-overview.png)

## The toolbar

![The toolbar, with four undeployed changes and one thing for Check to fix](../images/toolbar-changes.png)

From left to right:

| | |
|---|---|
| **Design · Run · Panels · Network** | The four modes. **Design** edits the draft. **Run** shows the running design with live meters; wires and blocks are locked, live parameters can be changed ([Run mode](07-run-mode.md)). **Panels** are pages of controls ([Panels](08-panels.md)). **Network** shows every machine's streams and clock ([The Network tab](09-network.md)). |
| **＋ Block** | A searchable list of every block type, by group. Click one to add it in the middle of the view, or drag it into a machine's card. ＋ Box and ＋ Note at the bottom add a box or a note. |
| **↶ ↷** | Undo and redo (Ctrl+Z, Ctrl+Shift+Z), up to 100 steps. |
| **Organize** | Tidies the canvas: each card is laid out with sources on the left and outputs on the right, wires run straight where they can, the blocks of a box stay together. It moves things only; Ctrl+Z puts them back. |
| **🎧 Probe** | Drag it onto a port, a block or a wire to hear that point on this computer ([the probe](07-run-mode.md#the-probe)). |
| **🔊 Inject** | Drag it onto an input to play pink noise, white noise or a sine into it ([the injector](07-run-mode.md#the-injector)). |
| **View ▾** | How the canvas looks (below). |
| **Design ▾** | The design's name, network latency, Export, Import…, History and Sounds (below). |
| **Status chip** | *Our house · deployed*: the canvas is exactly what runs. *Our house · 4 changes*: the draft differs; hover it to list the changes. *nothing deployed* on a fresh hub. Its dot is green while the page is connected to the hub. |
| **🔔** | Recent events: deploys, what was sent to each node, the voice assistant connecting. The count is what you have not seen. |
| **Reset** | Throw the draft away and show what runs. Asks first and lists what you would lose. |
| **Rollback** | Deploy the design that ran before the current one. |
| **Check** | Lists what is broken or left over in the draft, each with a Fix button. *Check (1)* in amber when it found something ([Check](05-canvas.md#check)). |
| **Deploy…** | Compile the draft and show what would change, then **Apply** ([Deploying](06-deploy.md)). |

A **strip under the toolbar** appears when a machine needs a look: *not answering*, *not paired*, *no PTP (system
clock)*, or a different owl-node version than the hub. In the screenshots it names the Office laptop, which is on
Wi-Fi.

## The Devices tree

<img src="../images/devices-panel.png" alt="The Devices tree: four machines with their status, inputs and outputs" width="262" align="right">

Every machine the hub knows, the hub first:

- A **dot** (green: fine; amber: needs a look; red: not answering), the machine's name, and **hub** on the hub.
- **Chips**: its Home Assistant area, its clock (*PTP GM* for the grandmaster, *PTP 84 ns* for a node's offset from
  it, *no PTP* on the system clock) and its owl-node version.
- **Inputs** and **Outputs**: microphones, line inputs and app streams (♪); sound card outputs. Greyed ones are not
  on the canvas yet: **＋**, or dragging one onto the canvas, puts it in the machine's card. Click one that is on the
  canvas to find and select it.
- **✎** renames a device (the name is saved with the design; the system's name stays in its tooltip and inspector).
  **◉** hides one you will never use (a USB mic's headphone jack); **View ▾ → Show hidden devices** shows them again.
- **idle** marks an app stream that is not playing now, **missing** hardware that is not there. **new name?** appears
  when a missing device looks like one that just appeared (PipeWire renamed it, or you plugged it into another
  port): click it to move the design's wires to the new one.
- **N blocks run here** frames those blocks on the canvas.
- **⋯** (nodes only): **Show network transport** (puts the machine's AES67 senders, receivers and NMOS node on the
  canvas, for wiring by hand) and **Remove from this hub**.
- **▾** folds a machine's entry.

**＋ Add a machine…** at the top adds one: it shows a line to paste on that machine ([Installing](02-install.md#2-every-other-machine)).

A machine found in the NMOS registry but not added yet is listed with **Add it with its pairing code**.

<br clear="right">

## The canvas

The canvas is a column of **machine cards**, one per machine. A card holds the machine's devices and the blocks that
run on it, laid out left to right: inputs, processing, outputs. Wires between cards are the network streams.

![The hub's card up close: devices, the ducker, the doorbell, and a Voice box around the echo canceller and the assistant](../images/hub-close-up.png)

- **Devices** have a coloured tag with their machine's name (*livingroom*) and their kind (*ALSA input*,
  *Squeezelite*).
- **Blocks** have an orange tag with their type (*ducker*, *aec*); on a node, also the machine (*gain @ kitchen*). A
  line under the title sums up their parameters.
- **Ports**: inputs on the left edge, outputs on the right. **Σ** marks an input that several wires feed.
- **Wires** are coloured by their source (View ▾ changes that) and run at right angles around the blocks. Selecting
  anything lights up its whole signal path, upstream and downstream.
- A card's **▾** folds it to just its inputs and outputs, with a count of the blocks it hides.
- A dashed device or wire is **absent**: an app stream that is not playing now (*idle: appears when it plays*) or
  hardware that is unplugged or on a machine that is down (*missing*). Wires to it wait and are made when it comes
  back.

Scroll to zoom, drag the background to pan, and use the **＋ − ⛶** buttons at the bottom left (⛶ fits everything in
view). Keyboard shortcuts are in [Working on the canvas](05-canvas.md#keyboard-and-mouse).

## The inspector

<img src="../images/inspector-ducker.png" alt="The inspector of the Announcement ducker: label, Runs on, live parameters, Listen buttons" width="300" align="right">

Select a block, a device, a wire, a box or a note and the inspector opens on the right. For a **block**:

- its type and a sentence on what it does;
- **Label**, the name shown on the canvas, in Panels and in Home Assistant;
- **Runs on**, the machine (or, for a hub-only block, a note that it stays on the hub);
- a **Σ** note when several wires feed an input;
- its **parameters**: a slider and a box per number, a checkbox per switch. In **Design** mode a change edits the
  draft, like any other edit. In **Run** mode, a parameter marked **live** changes the running block at once, without
  interrupting the sound, and the running design keeps the value;
- **Advanced**: the block's id, its control keys (for the API and Home Assistant) and its PipeWire nodes;
- **Delete block**;
- **🎧 Listen on this computer**: one button per port, the [probe](07-run-mode.md#the-probe) without dragging.

<br clear="right">

<img src="../images/inspector-device.png" alt="A device's inspector: its name on the canvas, the system's name, Hide when not wired, its machine and ports" width="300" align="right">

A **device** shows its name on the canvas, the name the system gives it, **Hide when not wired**, its machine and kind,
and its ports. A **wire** shows where it runs from and to, its latency, its health on the network, what it compiles
to and **Show as a signal name** ([Working on the canvas](05-canvas.md#signal-names)). The **Voice assistant** block
adds what the assistant is doing right now ([Home Assistant](10-home-assistant.md#the-voice-assistant)).

<br clear="right">

## The menus

<table>
  <tr>
    <td width="50%" valign="top"><img src="../images/view-menu.png" alt="View menu"><br>
      <b>View ▾</b>: colour wires by source, by machine, or plain; <b>trace</b> the signal path of what is selected;
      <b>snap</b> blocks into line while dragging; a <b>minimap</b>; <b>show network transport</b> of every machine;
      <b>show hidden devices</b>; fold or unfold every machine card. These are saved in this browser only.</td>
    <td width="50%" valign="top"><img src="../images/design-menu.png" alt="Design menu with History and Sounds open"><br>
      <b>Design ▾</b>: the design's <b>name</b>; <b>network latency</b> for every stream between machines;
      <b>Export</b> and <b>Import…</b> a design file; <b>History</b> of the last 20 deploys, each with <b>Open</b>;
      <b>Sounds</b>, the library of doorbells, chimes and alarms for Sound player blocks
      (<a href="06-deploy.md">Deploying, history and files</a>).</td>
  </tr>
</table>

<p><img src="../images/events.png" alt="The events list: deploys, shares pushed to nodes, the voice assistant connecting" width="430"></p>

**🔔 Events**: each deploy with what it changed, what each node received (*share pushed to kitchen: 2 block
processes, 3 links, 2 taps*), the voice assistant connecting, and failures. Newest first.

Next: [Your first design →](04-first-design.md)
