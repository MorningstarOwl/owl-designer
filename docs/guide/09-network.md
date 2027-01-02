# 9. The Network tab

[← Panels and presets](08-panels.md) · [Guide](README.md) · **The Network tab** · [Home Assistant →](10-home-assistant.md)

The **Network** tab shows the house from the network's side: every machine and its clock, every AES67 sender
and receiver with what it plays, and what each TV shows. It is where you look when a wire between machines is silent. (It is also served on
its own at `http://<hub>:8361/routing`.)

![The Network tab: four machines with their PTP state, the audio grid with two receivers managed by the design](../images/network.png)

## Machines

A card per machine: its name, address and owl-node version, and its clock:

| Chip | Meaning |
|---|---|
| *PTP grandmaster* | This machine is the clock (normally the hub). |
| *PTP locked · 12 µs* | Following the grandmaster, 0.012 ms off. Small swings are normal. |
| *sound clock off · 4.8 ms* | More than 0.1 ms off for several seconds: rooms can play out of step. |
| *PTP unlocked* | It has lost the clock: its streams drift, click or drop out. A red banner at the top of the page names it. |
| *no PTP (system clock)* | On Wi-Fi or without a PTP hardware clock: fine for a mic, not for music in step. |

## Audio

A grid: **receivers** down the side (grouped by machine), **senders** across the top. A dot where a row and a column
meet means that receiver plays that sender. Each receiver row shows its packet rate, its losses over the last minute
and its level (*1000 pkt/s · lost 0 in 6 s · -23/-23 dBFS*).

**Patches the design owns** are locked (striped, with a 🔒): the receiver carries wires of the running design, listed
under it (*w13 Announcement ducker · out → Kitchen volume · in*). Clicking one explains what it carries and what
changing it would cut, and offers **Open in the designer**, which selects that wire on the canvas. The engine also puts
such a patch back within 15 seconds if something else changes it, so change the wire in the designer instead.

<img src="../images/network-lock.png" alt="Bedroom RX 1 is managed by the design: the wire it carries, Open in the designer" width="536">

**Receivers the design does not use** can be patched by hand: click a cell to patch that receiver to that sender,
click again to disconnect. That is useful for a quick test, or for a stream from equipment that is not on the canvas;
for anything you want to keep, wire it in the designer so it is part of the design.

## Video

What each TV shows. Every **Screen** block is a row, named after the machine whose HDMI it is; every source of a picture is a
column: computers, cameras, and another TV whose picture it can follow. **Click a source to put it on that TV**, at once and
without a deploy; click it again for nothing. If the TV has a Home Assistant entity in its block, it is also turned on.

- The choice is what the TV *rests* on. A phone or a Jellyfin film still takes over while it casts, and your choice comes
  back afterwards; the dot is dashed meanwhile.
- A missing wire is added to the running design, and kept when you switch away. An unfinished design on the canvas gets the
  same change and stays current.
- The line under a TV says whether HDMI is plugged in, what is on, and why a picture does not arrive (the computer does not
  answer, its viewer keeps stopping). An orange dot means that something is wrong, or that the machine runs an older
  owl-node that does not say. Green does not promise a picture: nobody looks at the TV itself.
- A greyed-out cell says why when you point at it: no address yet, or two TVs that would follow each other.
- **Nyx cast** blocks are columns too. Their dot is not what the TV rests on, but whether phones may take it from the Nyx app: a green ring = they
  may, a full green dot = one is casting now. Click to allow it or stop it. A phone sends its picture straight to the TV's machine, so a card only goes
  to the TV of its own machine.

**Casts from Nyx**, under the grid, lists those cards: which TV the picture goes to, which speakers the sound goes to, and whether anything arrives.

The sound of a source comes out of the Screen block and follows its wires.

**Other video streams** appears below when a node has video senders or receivers (H.265 or H.264 over SRT, JPEG XS over RTP):
the same grid as for audio, with **▶** to preview a sender in the browser. It is experimental, and such a receiver needs its
display to itself: no desktop, and no Screen block.

## When the engine does not answer

If the hub's engine stops answering, the page says so and keeps showing what it last knew, marked as such; the locks
shown are from then.

Next: [Home Assistant →](10-home-assistant.md)
