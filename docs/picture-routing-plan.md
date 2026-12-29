# Picture routing: any source to any screen

Status, 2026-12-26: steps 1, 5 and 6 built and running; step 2 prepared, waiting for the HDMI adapter; step 3 built, waiting for the cameras'
links; step 4 needs Sunshine on each computer. Goal, in the user's words: Owl Designer is "a whole home comprehensive AV routing solution"; the
Media Machine is always an option, and so are phones and other devices with Owl nodes.

## The idea
Pictures get wires in the designer, as sound has them now. A source block has a picture output, a Screen block has picture inputs, and a wire
between them makes that source a choice on that TV. A TV shows one of its sources at a time.

    Media Machine ─────┬──> Living room TV ──> sound into the living room's chain
    Front door camera ─┤
                       └──> Bedroom TV ──────> sound into the bedroom's chain
    (phones and Jellyfin cast to either TV without a wire, because the person picks the room on the phone)

## What exists
| Piece | Today | In this plan |
|---|---|---|
| Canvas | knows picture ports; refuses to join sound to picture | reused as it is |
| RTSP source block | a camera's picture output; the hub fetches it once and serves it | reused; may be wired to a Screen |
| Screen block (before step 1) | fixed list: Media Machine, Jellyfin, Phone | the list comes from the wires, plus the two that cast |
| Media Machine's stream (before step 1) | Sunshine there, Moonlight on Loud-Owl, address in a script | an address in a block; Sunshine untouched |
| Older video senders and receivers (SRT, JPEG XS, Network page) | need the display to themselves, so not usable beside a desktop | left alone |

## Design
- **Screen block.** Picture inputs `in1` to `in6`, one wire each. *Show* lists Automatic, the wired sources by name, Jellyfin, Phone and Nothing.
  *When nothing plays* lists the wired sources and Nothing. Settings are stored by input, so renaming a source breaks nothing. Two switches say
  whether phones and Jellyfin may cast here. Home Assistant's select gets the same names.
- **The Screen has a sound output**: the sound of whatever it shows. It replaces wiring the `media-machine` null sink by hand, and the room's volume,
  ducking and limiter apply as before. A phone's sound keeps its own path (Phone cast), which works with the phone locked.
- **Computer block (new).** A computer that runs Sunshine: address, resolution, frame rate. It runs nothing itself, and a computer needs no Owl node
  for it. It sits on the hub's card, like a camera.
- **One stream per screen.** Each TV's own node opens the source, and only while it shows it. A Pi 5 decodes HEVC in hardware and H.264 up to
  1080p in software, one picture at a time.
- **Safety.** The engine's container can start three named programs on the TV's machine, and four kinds of viewer (computer, camera, pop-up,
  a phone another screen shows) with an address that is checked against a strict pattern, and still nothing else.
- **Existing designs** keep working: a Screen with no picture wires and "Media Machine" chosen behaves as it does today.

## Steps
Each ends with something usable and can be undone by going back to the previous image and design.

1. **Wires for the living room.** *(done 2026-12-26)* Picture inputs and sound output on the Screen, the Computer block, the names in Home Assistant. *Done when* the
   living room does exactly what it does now, with the Media Machine as a visible wire, and nothing on the Media Machine has changed.
2. **The bedroom TV.** *(programs and design in place, set to Nothing)* Needs the HDMI adapter. A Screen on Sleepy-Owl with phones, Jellyfin and the Media Machine. *Done when* each room shows
   something different at the same time. Sleepy-Owl has to be paired once, which adds one entry to Sunshine's list on the Media Machine: **ask
   first**.
3. **Cameras.** *(built and tested with a made-up camera)* The three the house has, on either TV. The user pastes each camera's link into the block;
   it is a secret and stays on the hub. The doorbell became a pop-up: a corner of the TV for 20 seconds, over whatever is on, when an automation
   in Home Assistant presses the Screen's *Show the pop-up*. Off until somebody picks a camera for it.
4. **Other computers.** *(the Computer block takes them already)* WiseOwl and TheMothership as sources. Each needs Sunshine installed: **ask first**, per machine.
5. **The same picture in several rooms.** *(done 2026-12-26, tested without a display in the bedroom)* A Screen also gets a picture output, to wire into another Screen. The second node opens the same computer or
   camera itself; a phone's picture is passed on by the first node. Jellyfin is left out: two players would drift apart.
   A phone's sound does not come along: wire its Phone cast block into the second room as well.
6. **Less to do by hand.** *(done 2026-12-26; turning on a TV that is really off is not tried yet)* Turn the TV on and pick the right input when something is cast (Home Assistant can already do both for the living room
   TV), and let Nyx do it by voice: "put the Media Machine on the bedroom TV".

An Owl node's own screen as a source fits after step 4. A PC with a video encoder can do it with Sunshine. A Pi 5 has no hardware H.264 encoder, so it
would cost processor time that the sound needs: not on a node that plays a room's sound.

## Risks
- **Two TVs on the Media Machine at once** is not proven. Sunshine's manual describes several clients at the same time; people report mixed results.
  First test of step 2. If it fails, the last TV to ask gets it. Two different things from one computer is not possible either way: both see its one
  desktop.
- **Protected apps** (Netflix and the like) stay black when a phone casts. They have to run on the TV itself or on the Media Machine.
- **Sound skips on Loud-Owl** come from its sound server having no real-time priority. That fix should go in before more video work there.
- **Old drafts.** A canvas draft saved before 2026-12-26 lacks the new blocks, and deploying it would remove them. Step 1 brought the
  draft up to date.
- The picture is not encrypted on the home network (phones, cameras after the hub).

## To decide
| Question | Suggested |
|---|---|
| Does sound follow the picture into the room? | Yes, as the Screen's sound output; rewire it for exceptions |
| Should casting turn the TV on and switch its input? | Yes, with a switch per Screen |
| Which computers besides the Media Machine? | TheMothership first: games and Blender |
| Should the doorbell interrupt a film? | Off to begin with |
