# 7. Run mode, the probe and the injector

[← Deploying](06-deploy.md) · [Guide](README.md) · **Run mode** · [Panels and presets →](08-panels.md)

## Run mode

**Run** shows the running design, not the draft, with what is happening in it right now. Blocks and wires cannot be
moved or changed; live parameters can.

![Run mode: each block running, levels at every port, packets per second on the stream to the kitchen](../images/run-kitchen.png)

- **Levels at every port**: the number next to a port is its level in dBFS, updated four times a second. -20 is a
  healthy music level, -60 is near silence, 0 is clipping. Follow the numbers along a chain to see where a sound stops
  or gets too loud.
- **Block state**: *running* (with a restart count if it has restarted), *down* when its process is not running;
  *plugged in* / *not plugged in* for a device block such as the XVF3800; *pulling* for a camera; *serving* for a
  Stream out.
- **Wires** take the colour of their state, and a wire between machines shows its packet rate (*1000 pkt/s* is a
  healthy AES67 stream: one packet per millisecond). Select it for packet loss and its level on the network.
- **Live parameters**: select a block and move a parameter marked *live*; the sound changes at once and the running
  design keeps it.

The same meters feed [Panels](08-panels.md) and Home Assistant. A **Meter** block puts a named meter on any signal,
and with **Expect signal** on, the hub's health check reports it when it goes silent.

## The probe

**🎧 Probe** lets you hear any point of the design on the computer or phone you are using, like a sound engineer's
headphones on a console.

![The probe playing the ducker's output](../images/probe.png)

- **Drag** 🎧 from the toolbar onto a port, a block (its first output) or a wire. A label follows the pointer and names
  what you would hear. Or select a block or wire and press one of the **🎧 Listen on this computer** buttons in the
  inspector.
- The probe panel at the bottom left shows what plays, its level, a volume slider for your headphones and the delay.
  **Stop** ends it. Drag 🎧 onto another port to move it.
- An output plays what leaves it; an input plays what arrives at it (for a speaker, the speaker's monitor).
- The probe only copies the audio: the path itself is untouched, so you can listen to a live room without anyone
  noticing.

<img src="../images/probe-panel.png" alt="The probe panel: what plays, its level, a volume slider" width="352">

Limits: the probe hears points **on the hub** (a block or device on a node says so; listen to the hub's side of the
wire instead). It plays in the browser a little behind the room (the panel shows by how much). Keep it quiet near
the room's own microphone,
or the assistant will hear your laptop.

## The injector

**🔊 Inject** is the probe's opposite: it plays a test signal **into** any input, on any machine, so you can check a
path end to end without a source of your own.

<img src="../images/inject-drag.png" alt="Dragging the injector onto the Kitchen volume's input" width="630">

1. Drag 🔊 onto an input (the left side of a block or a speaker), a block (its first input) or a wire (its
   destination).
2. In the panel, choose **pink noise**, **white noise** or a **sine** (with its frequency), a **level** (RMS, in dBFS)
   and **for** how long.
3. Press **Start**. The panel counts down and says on which machine it plays. Move the level while it plays; **Stop**
   ends it early.

<img src="../images/inject-panel.png" alt="The injector playing pink noise into the Kitchen volume for 30 seconds" width="352">

The signal is **added** to whatever already plays into that input, and goes wherever that input leads: **start low**
(-30 dBFS or less). It stops by itself when the time is up (at most 10 minutes), even if you close the page.

Combine the two: inject pink noise at the start of a chain, then follow it with the Run-mode levels, or with the
probe, to find where it disappears.

## Health

The hub checks the house all the time and reports what needs a look in several places:

- the **strip** under the toolbar (machines not answering, not paired, without PTP lock, on another version);
- the [Network tab](09-network.md) (PTP, packets, loss per receiver);
- Home Assistant's **Needs attention** sensor and `GET :8362/api/dsp/health`, which list every issue: a node whose
  PTP is not locked, packet loss on a receiver in the last minute, a patched receiver that gets no packets, a block
  that restarted in the last 10 minutes, a node that does not answer, a missing sound card a wire waits for, a Meter
  that should have signal and has none, a design that does not apply ([Running the house](13-operations.md#monitoring)).

![The whole house in Run mode: the strip names the Office (on Wi-Fi, no PTP), the Devices tree shows each machine's clock and version](../images/run-mode.png)

Next: [Panels and presets →](08-panels.md)
