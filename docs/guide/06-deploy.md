# 6. Deploying, history and files

[← Working on the canvas](05-canvas.md) · [Guide](README.md) · **Deploying** · [Run mode →](07-run-mode.md)

## Draft and running design

What you edit is the **draft**. It is saved on the hub as you work (so it survives a closed browser, and it is in the
hub's backup), and it changes nothing in the room. The **running design** is what plays. The status chip in the
toolbar compares the two:

| Chip | Meaning |
|---|---|
| *Our house · deployed* (green) | The canvas shows exactly what runs. |
| *Our house · 4 changes* (amber) | The draft differs. Hover the chip to list the differences. |
| *nothing deployed* | A fresh hub. |

Live controls are the exception: a change from [Panels](08-panels.md), Home Assistant or the inspector in Run mode
takes effect at once and is kept in the running design and the draft, so it never shows as a change.

## Deploy…

**Deploy…** compiles the draft into a plan and shows it before anything happens:

<img src="../images/deploy-plan.png" alt="The Deploy dialog: 7 changes, the voice assistant's ears and mouth, a Check item, the processes, links and patches" width="660">

From the top:

1. **The title**: *Deploy: 7 changes*, or *Replace "Our house" with "Test bench"* in red when the draft is a different
   design, not an edit of the running one (another name, or most of its blocks gone). Read that one twice: everything
   of the running design that the new one lacks stops.
2. **What goes away**: blocks the deploy removes, with the Home Assistant entities and panel controls that go with them.
3. **Voice assistant**: what it will hear and where its replies will play, in red when a deploy would leave it deaf or
   mute (its *listen* wire removed, its *reply* going nowhere).
4. **Check design**: the same list as the Check button, with its Fix buttons. A fix re-makes the plan.
5. **Absent devices**: when wires lead to devices that are not there now (an app that is not playing, a node that is
   down), the dialog says so and offers **Deploy anyway**: those wires stay pending and are made within 5 seconds of
   the device appearing.
6. **Warnings**: for example a mic with 2 channels wired into an AEC set to 1, or sources sharing a sender's channels
   because it has too few.
7. **The changes**, by kind: block processes to start, restart (parameters changed) or stop; PipeWire links to make or
   remove; network patches (IS-05) to set or disconnect; meters to start or stop; app streams to move into blocks or
   release; then what stays unchanged.
8. **Wires**: what each wire compiles to, for instance:
   - `PipeWire link owl-vol1-out -> owl-eq1-in`: a link on the hub;
   - `PipeWire link owl-volk-out -> owl-eqk-in (kitchen)`: a link on a node;
   - `PipeWire link owl-duck1-out -> aes67-tx-livingroom (hub AES67 sender Living Room, channels 1-2)`, then
     `IS-05 patch Kitchen RX 1 (kitchen) <- Living Room (livingroom)`: a wire between machines;
   - `meter tap on owl-lim1-out`: a meter.

**Apply** makes the changes. The hub stops what goes, starts what is new, sends each node its share (the blocks it
runs, its links and its meters), sets the network patches, and checks the result. If any step fails, it puts the
previous design back by itself and the 🔔 events say what failed. A block whose parameters did not change keeps
running without a gap.

If the dialog says **The design does not compile**, it lists why (a wire into a receiver that already has another
source, a camera without a link, a voice assistant wired to a mic on another machine): fix those first.

## Reset and Rollback

- **Reset** throws the draft away and shows the running design. It asks first and lists the changes you would lose.
- **Rollback** deploys the design that ran before the current one: the quickest way back from a deploy you regret.

## History

**Design ▾ → History** lists the last 20 deployed designs with their date and name (*rollback* marks a rollback).
**Open** puts one on the canvas as the draft; nothing changes in the room until you deploy it, and Deploy… shows
exactly what it would change compared with what runs now.

## Export and Import

**Design ▾ → Export** downloads the draft as a JSON file: blocks, wires, device names, layout, boxes, notes, panels
and presets. **Import…** opens such a file on the canvas as the draft. Use them to keep a copy of a design you like, to
try something risky, or to move a design to a new hub. If the imported design has another name than the running one,
a red bar says that deploying it replaces the whole room design.

Sounds are not in the file (they are on the hub, in **Design ▾ → Sounds**), and neither are camera links: the hub they
came from fills them in again, on another hub you paste each one once more. Device names refer to machines by name, so
a design imported on another hub finds its devices only if the machines and their sound cards are the same; Check lists
what it cannot find.

## Network latency

**Design ▾ → Network latency (ms)** sets how long every receiver buffers the streams the design uses: empty means each
node's default (6 ms). One value for the whole house keeps rooms in step. Raise it if audio drops out on a busy network
or a slow node; lower is rarely worth it. A wire's inspector can set its own latency for one stream, for example
100-200 ms for a node on Wi-Fi; wires that share a stream share its latency.

## When someone else deploys

The designer is a shared page: Home Assistant's sidebar, a laptop and a phone may all have it open.

- If the running design changes while you edit (a deploy or rollback in another browser), a bar says so. **Show the
  running design** drops your draft; **Keep my draft** keeps it, and deploying it would replace what runs now.
- If you come back to a draft started before the last deploy, the canvas shows the running design and a bar offers
  **Open the old draft** or **Discard it**.
- If the draft has another name than the running design, a red bar reminds you that deploying it replaces the whole
  room design.

Next: [Run mode, the probe and the injector →](07-run-mode.md)
