# 1. Concepts

[Guide](README.md) · **Concepts** · [Installing →](02-install.md)

Owl Designer works like the audio consoles of a concert hall or a conference centre (Q-SYS, Dante): every input and
output in the building is on one screen, and you connect them by drawing wires. In a house, the "building" is a few
Linux machines on your network, and the console is a web page.

## The machines

**The hub** is one Linux machine with sound hardware and a little CPU to spare: a small PC, a NUC, a Raspberry Pi 5.
It runs everything that makes decisions:

- **the designer**, the web page you use (`http://<hub>:8361/`);
- **the engine**, which turns your design into a running audio graph (`:8362`);
- **the NMOS registry**, where every machine announces its network streams (`:8010`);
- a media server for camera video and browser previews;
- the **Home Assistant voice satellite** and the **MQTT bridge** to Home Assistant.

**Nodes** are every other machine: a Pi 5 behind the kitchen speakers, a PC with a sound card in the bedroom, a laptop
in the office. A node shows its sound devices to the hub, plays and records network audio, and runs the processing
blocks the hub gives it. A node takes orders only from the hub it was paired with.

Both run **owl-node**, installed by the same script (`owl-node/install.sh`, with `--hub` on the hub). It runs in
Docker next to the machine's own PipeWire; it never changes PipeWire's configuration.

**The Home Assistant add-on** (optional) puts the designer in Home Assistant's sidebar, behind Home Assistant's login.
It is only the web page: the audio stays on the hub, so a small Home Assistant host is fine.

## What is on the canvas

![The hub's card: devices on the left, processing blocks in the middle, a box around the voice blocks](../images/hub-close-up.png)

**A machine card** is a frame on the canvas for each machine. Everything inside a card runs on that machine. The hub's
card is marked *hub*.

**Devices** are what PipeWire on a machine offers: a sound card's outputs (*Living room speakers*), a USB
microphone (*Room mic*), an optical or HDMI capture (*TV optical in*), an app's stream (*Music*, a squeezelite
player). They are found by themselves; the **Devices** tree on the left lists them per machine, and you put the ones
you need on the canvas. You can give each a name; the system's own name stays in the inspector.

**Blocks** process sound: an EQ, a compressor, a ducker, an echo canceller, the voice assistant, a sound player, a
meter. Each block runs on one machine, the one whose card it sits in. The [block reference](12-blocks.md) lists them
all.

**Ports** are on the sides of devices and blocks: **inputs on the left, outputs on the right**. A port is stereo
unless it says otherwise.

**Wires** connect an output to an input. You never choose how a wire is carried:

| The wire runs… | It becomes |
|---|---|
| inside one machine | a PipeWire link on that machine |
| from one machine to another | an **AES67** network stream: the sending machine puts the audio on its network sender, the receiving machine's receiver is patched to it (**NMOS IS-05**), and the audio leaves the receiver into the block or speaker you wired |

Several wires may leave one output (the same music to three rooms). Several wires into one input **add up** (they
mix); the input is then marked **Σ**.

## The design

**A design** is everything on the canvas: blocks, wires, device names, where things sit, boxes and notes, plus the
[Panels](08-panels.md) pages and presets. It has a name (*Our house*).

**The draft** is the design you are editing. It is saved on the hub as you work, so closing the browser loses nothing,
and it changes nothing in the room.

**The running design** is what plays now. **Deploy…** compiles the draft and shows exactly what will change: block
processes started or stopped, PipeWire links made or removed, network patches set. **Apply** makes those changes; if
one fails, the hub puts the previous design back by itself. The toolbar says whether the draft and the running design
are the same (*deployed*) or how many changes wait (*4 changes*).

**Controls** are block parameters you can change while the design runs: a volume, a mute, a ducking depth, the
router's input. They appear on [Panels](08-panels.md) pages, as Home Assistant entities and in the inspector in Run
mode. A change there takes effect at once and stays in the running design; no deploy is needed.

## The network, in brief

You do not need to know these to use the designer, but they explain its messages.

- **AES67** is the standard for uncompressed audio over an IP network (48 kHz, 24-bit, 1 ms packets, multicast). Dante
  gear speaks it in "AES67 mode". Each machine has **senders** (streams it puts on the network) and **receivers**
  (streams it plays). The hub's default sender has 8 channels, so it can carry four different stereo sources at once;
  a node's is stereo.
- **PTP** (Precision Time Protocol) gives every machine the same clock, to a small fraction of a millisecond, so a receiver
  plays exactly as fast as the sender sends. It needs a wired network and, for real precision, a network card with a
  **PTP hardware clock**. The hub is the clock (the *grandmaster*); a node with a hardware clock stands by to take
  over when the hub is off.
- **Network latency** is how long a receiver buffers a stream before it plays it: 6 ms by default. One value for the
  whole house keeps rooms in step; raise it if a busy network makes audio drop out.
- **NMOS** (AMWA IS-04 and IS-05) is how machines announce their senders and receivers to the registry and how the
  hub patches a receiver to a sender.
- **SAP** is how AES67 devices announce their streams. The hub listens to it, so Dante and other AES67 gear appear on
  the canvas as sources.

## Pairing

A node joins a hub with the line the designer shows (**＋ Add a machine…**), which holds a **one-time pass**, or with the
**pairing code** that `install.sh` prints on the node. The hub then gives the node **a key of its own**; from then on the
node accepts its share of the design only from this hub, and its key opens no other node. (Nodes added by 0.14.1 or
earlier hold the hub's **house key**, all the same one; the hub gives it its own after an update.) A node that moves to a new address is followed there once it proves it holds the key.

## Glossary

| Term | Meaning |
|---|---|
| **Absent device** | A device the design uses that is not there now: an app's stream that exists only while it plays (*idle*), or hardware that is unplugged or on a machine that is down (*missing*). Its wires are dashed and wait for it. |
| **Box** | A coloured, titled frame behind a group of blocks, to keep a design readable. Changes nothing in the room. |
| **dsp role** | What lets a node run processing blocks. Nodes installed with `install.sh` have it. |
| **Grandmaster** | The machine whose clock everyone follows (PTP). Normally the hub. |
| **Hub-only block** | A block that always runs on the hub: the voice assistant, Sound player, Stream out, RTSP source. |
| **Live parameter** | A parameter that changes without a restart (marked *live* in the inspector). Others restart the block for a moment. |
| **Network transport** | A machine's AES67 senders and receivers and its NMOS node, as blocks. Hidden unless you turn on *Show network transport*: the hub handles them. |
| **Note** | A sticky note on the canvas. |
| **Panel** | A page of controls and meters for a phone or a wall tablet. |
| **Preset** | A saved set of control values (*Evening*, *Party*) that can be recalled with a fade. |
| **Probe** | 🎧 Listening to any point of the design on the computer you are using. |
| **Signal name** | A wire drawn as a name tag on both ends instead of a line. |
| **Tap** | A meter on a port, used by Run mode, Panels and Home Assistant. |

Next: [Installing →](02-install.md)
