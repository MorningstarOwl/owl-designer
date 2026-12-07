# 4. Your first design

[← A tour of the designer](03-designer-tour.md) · [Guide](README.md) · **Your first design** · [Working on the canvas →](05-canvas.md)

This walk-through builds a small design in four steps: a test tone on one speaker, the same sound in a second room,
real music instead of the tone, and a volume fader on your phone. It assumes the hub and at least one node are
installed and added ([Installing](02-install.md)). The names (*Living Room*, *Kitchen*) are the demo house's: use your
own machines.

> **Keep the volume low.** Turn your amplifier or speakers down before the first deploy. The test tone is quiet
> (-30 dBFS), but a gain set too high is not.

## Step 1: a tone on the hub's speakers

1. Open the designer in **Design** mode. The canvas shows the hub's card (*Living Room*, tagged *hub*) and one card per
   node.
2. **Put the speakers on the canvas.** In the **Devices** tree, under the hub's **Outputs**, find your sound card
   (*Built-in Audio Analog Stereo*, a USB DAC, an HDMI output) and press **＋**. It lands in the hub's card. Rename it
   with **✎** in the Devices tree, or in its inspector: *Living room speakers*.
3. **Add a source.** Press **＋ Block**, type `tone`, and drag **Test Tone** into the hub's card, to the left of the
   speakers.
4. **Add a volume control.** **＋ Block → Gain**, dragged between the two. In its inspector, set **Label** to *Living
   room volume* and **Gain (dB)** to *-20*.
5. **Wire them.** Drag from the tone's **out** port (the dot on its right edge) to the gain's **in** port (the dot on
   its left edge), then from the gain's **out** to the speakers' **in**. A wire you drag to a wrong place is not made;
   to delete one, select it and press Delete.
6. **Deploy.** The status chip now says *N changes*. Press **Deploy…**: the dialog lists what will happen (*Start block
   processes: tone1, gain1*, *Make PipeWire links: …*). Press **Apply**. You hear a quiet 997 Hz tone.

If you hear nothing, switch to **Run**: every port shows its level, so you can see where the sound stops. The tone's
**out** should read about -30, the gain's **out** about -50, and the speakers' **in** the same.

7. **Change it while it plays.** In **Run** mode, select the gain and move **Gain (dB)**: the volume follows at once
   (the parameter is marked *live*) and the running design keeps the new value: no deploy needed. In **Design** mode
   the same slider edits the draft instead, and you would deploy to hear it.

## Step 2: the same sound in another room

8. **Put the node's speakers on the canvas.** In the Devices tree, under the node (*Kitchen*) → **Outputs**, press
   **＋** next to its sound card. It lands in the Kitchen card. Rename it *Kitchen speakers*.
9. **Add a volume control that runs on the node.** **＋ Block → Gain**, and drag it **into the Kitchen card**. Its tag
   says *gain @ kitchen*: it runs on that machine. Label it *Kitchen volume*, gain *-20*.
10. **Wire across machines.** Drag from the tone's **out** (in the hub's card) to *Kitchen volume*'s **in**, and from
    *Kitchen volume*'s **out** to *Kitchen speakers*. Nothing else is needed: the hub works out the network stream.
11. **Deploy…** shows the new parts: a PipeWire link from the tone into the hub's AES67 sender (*channels 1-2*), an
    **IS-05 patch** of the Kitchen's receiver to the hub's sender, and the block started on the Kitchen. **Apply**.

The two rooms now play the same tone, in step: both machines follow the hub's PTP clock, and both receivers buffer
the same 6 ms. Select the wire between the cards: the inspector shows its health on the network (*1000 pkt/s · lost
0*) and its latency.

## Step 3: real music

A source is anything that plays on a machine: a sound card input, a USB microphone, or an app. For an app such as
squeezelite, Music Assistant's player, MPD or a browser, there are two ways in:

- **Its own stream.** While an app plays, its stream appears in the Devices tree under the machine's **Inputs** (♪).
  Put it on the canvas and wire it like a device. When it stops playing, it shows as *idle* and its wires wait for it.
  By default the block gets a copy and the app keeps playing where it did; select the wire and tick **Move the stream
  into this block** to take it off its own output.
- **An App Input block** (*Sources*). It is a named output that apps play into. Set its **Sink name** to `music`, deploy,
  and point the app at it (`squeezelite -o music`, or pick *music* as the output in the app's settings). It is always
  there, playing silence when the app is quiet.

12. Add the music source either way, and wire its output into both **Living room volume** and **Kitchen volume**.
13. Select the **Test Tone** and press Delete (or **Delete block** in the inspector).
14. **Deploy… → Apply.** Play something.

Worth adding before you leave it on: a **Limiter** (*Dynamics*) between each volume and its speakers, with **Ceiling**
at -1 dB. It keeps a sudden loud source or a slip of the fader from clipping the amplifier.

## Step 4: a fader on your phone

15. Switch to **Panels** and press **＋ New page**. Name it *Volume*.
16. Press **Edit page**. On the right, **Controls of the deployed design** lists every control: press **＋** next to
    *Living room volume · Gain (dB)* and *Kitchen volume · Gain (dB)* (or drag them onto the page).
17. Press **⚙** on an item to change its label (*Living room*), widget, size and range (say -40 to 0). Press **Done**.
18. Open `http://<hub>:8361/` on your phone and choose **Panels**. The faders move the volume live; Home Assistant has
    the same controls as entities if MQTT is set up ([Home Assistant](10-home-assistant.md)).

Finally, give the design a name: **Design ▾ → Design name**. Every deploy is kept in **Design ▾ → History**.

## Where to go from here

- [Working on the canvas](05-canvas.md): moving blocks between machines, Organize, boxes and signal names.
- [Home Assistant](10-home-assistant.md): a voice assistant that hears you over the music.
- [Recipes](11-recipes.md): a doorbell that dips the music, the TV's sound in another room, ESPHome speakers.

Next: [Working on the canvas →](05-canvas.md)
