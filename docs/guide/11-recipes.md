# 11. Recipes

[← Home Assistant](10-home-assistant.md) · [Guide](README.md) · **Recipes** · [Block reference →](12-blocks.md)

Complete designs for common jobs. Each lists what to add and how to wire it; the [block reference](12-blocks.md) has
every parameter.

## Multi-room music

**The same music everywhere, each room with its own volume.**

```
Music ──► Ducker ──┬─► Gain "Living room volume" ─► Limiter ─► Living room speakers     (hub)
                   ├─► Gain "Kitchen volume" ──► EQ ─► Kitchen speakers                  (kitchen)
                   └─► Gain "Bedroom volume" ─► Bedroom speakers                         (bedroom)
```

- Put each room's volume (and EQ, limiter) **in that room's card**: the hub sends the music once, as one stream, and
  each node does its own processing.
- All rooms play in step: the same clock (PTP) and the same buffer (**Design ▾ → Network latency**).
- A Panels page with a fader per room, and a preset (*Evening*) that turns them all down with a fade
  ([Panels](08-panels.md)).

**Different music in different rooms.** Wire each source into its rooms. The hub's sender has 8 channels: up to four
different stereo signals can leave the hub at once (Deploy… shows *channels 1-2*, *3-4*, …). A **Router 4:1** in a
room's card, with its *Selected input* on a Panels page, lets the room pick one of four sources.

## A doorbell that dips the music

1. **Design ▾ → Sounds → Upload…** a sound (WAV, FLAC, Ogg Vorbis or Opus, MP3; up to 25 MB each, 500 MB in all).
   They are kept on the hub; ▶ plays one in the browser.
2. Add a **Sound player** (*Sources*; it runs on the hub), choose the sound, set its **Volume**.
3. Wire its **out** into the music's **Ducker** *sidechain* (with *Mix sidechain into output* on): the music dips
   while the bell rings, and the bell plays over it in every room the ducker feeds. Or wire it straight into a speaker.
4. Deploy. Ring it with the **Play** button in the inspector (Run mode), on a Panels page, from Home Assistant
   (`button.owl_dsp_<hub>_<block id>_play`), or from the API (`POST :8362/api/dsp/controls/set {"key": "<block>.play"}`).

The sound is also a select entity in Home Assistant, so an automation can choose which sound, then press Play. Tick
**Loop until stopped** for an alarm: it repeats until **Stop**. Sounds are not part of the hub's backup: keep your
originals.

## Announcements over the music

Text-to-speech or an intercom from Home Assistant plays on a media player; give it one that lands in the design:

- Run a second player for announcements (a squeezelite instance named *Announcements*, for example) on the hub, and
  wire its stream into the ducker's **sidechain**. Its sound plays over the music and dips it.
- Or an **App Input** block named `announce` wired into the sidechain, for any app that can choose an output.

Set the ducker's **Ducking depth** (12-20 dB), **Hold** (how long the dip stays after the voice stops) and **Release**
(how fast the music comes back) to taste.

## The TV's sound in another room

1. Plug a USB optical (or HDMI audio) receiver into the machine next to the TV; it appears under that machine's
   **Inputs** (*TV optical in*).
2. Wire it to the other room's volume and speakers, like any source.
3. If the picture and sound are out of step in the TV room itself, add a **Delay** before its speakers; the delay is
   live, so adjust it while you watch someone talk.

The same capture can also be the echo canceller's reference, so the voice assistant ignores the TV
([Home Assistant](10-home-assistant.md#wire-it)).

## ESPHome speakers and Home Assistant media players

Speakers that are not owl-nodes (an ESPHome speaker such as the Home Assistant Connect AUX-2 or a Voice PE, a media
player in Home Assistant, VLC) can pull a URL. A **Stream out** block (*Outputs*, on the hub) serves whatever is wired
into it as an endless WAV stream:

1. Add **Stream out**, set its **Stream name** (`kitchen`), and wire the room's signal into it. Each Stream out needs its
   own **HTTP port** (8370, 8371, …).
2. Deploy, then tell the player to play `http://<hub>:8370/kitchen.wav` (in Home Assistant: `media_player.play_media`
   with that URL, content type `music`).
3. Silence fills the stream when nothing plays, so the player keeps it open.

Players buffer what they pull (an ESPHome speaker about a second), so this is for a room of its own, not for rooms
that must play in step or for lip-sync. Each Stream out is a *listeners* sensor in Home Assistant: an automation can
re-play the URL when a player still says *playing* but stopped pulling (a Wi-Fi drop).

## Cameras

Add an **RTSP source** block and paste the camera's link (`rtsp://user:password@camera:554/stream`, or `rtsps://…`).
UniFi Protect: turn on RTSP for the camera and copy its `rtsps://…:7441/…` or `rtsp://…:7447/…` link.

- Its **audio** is a source like any other: meter it, process it, play it in another room, listen with the probe.
- Its **video** is pulled from the camera once by the hub and can be wired to any node's video receiver; **▶ Preview**
  in the inspector plays it in the browser (browsers generally need H.264 for that; H.265 cameras still play on
  receivers).
- The link is a secret, so use a camera account that can only watch. The designer hides it and it never becomes an
  entity, but anyone on your network can read it from the hub's API, and exported designs contain it
  ([Security](13-operations.md#security)).
- Self-signed `rtsps` certificates are pinned on Deploy (deploy again after the camera's certificate changes).

## Dante and other AES67 gear

The hub listens for SAP announcements, which is how AES67 devices advertise their streams. Every stream it hears
that is not an owl-node appears in the Devices tree as an **AES67 stream** source (*announced (SAP)*): L16 or L24,
44.1, 48 or 96 kHz. Wire it into any input on any machine: Deploy… patches an AES67 receiver there with the stream's
own description. A stream with more than two channels (a Dante flow, a stagebox) also offers **channels 1-2, 3-4, …**
as separate outputs, so one pair can go to the kitchen and another to the deck. If the device re-announces with new
settings, the design follows within a few seconds; a stream that stops being announced stays wired, greyed, until it
returns.

For **Dante**:

- In Dante Controller, turn on **AES67 mode** for the device and create a **multicast flow** of the channels you want
  (Dante announces only multicast AES67 flows).
- Dante gear follows PTP over **UDP**, while owl-nodes use Ethernet-level PTP. Give the hub both:
  `owl-node/install.sh --hub --ptp-udp` (a second, server-only PTP instance on the same clock; the hub's PTP hardware
  clock must be on its media interface, not behind a bridge). Then the Dante device and the owl-nodes share one clock.
- The other direction already works: owl-node senders are announced over SAP, so they appear in Dante Controller as
  AES67 flows you can subscribe Dante receivers to.

`OWL_SAP=off` in the hub's environment turns discovery off; `GET :8362/api/dsp/sap` lists what it hears.

## Lip-sync and speaker alignment

A **Delay** block (up to 5 s, per channel, live) in front of a speaker:

- **Lip-sync**: delay the sound until it matches the picture; adjust it while watching someone talk.
- **Speakers at different distances** (a soundbar and a rear pair): sound travels about 1 ms per 34 cm, so delay the
  nearer speakers by the difference in distance.

## Checking a room end to end

1. **🔊 Inject** pink noise at -30 dBFS into the start of the room's chain.
2. In **Run**, follow the levels along the chain to the speakers, and across the network wire (its packet rate).
3. **🎧 Probe** the last point on the hub to hear it; in the room, the speakers should play the noise.
4. Stop the injector (or let it time out).

Next: [Block reference →](12-blocks.md)
