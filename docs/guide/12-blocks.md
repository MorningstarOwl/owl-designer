# 12. Block reference

[← Recipes](11-recipes.md) · [Guide](README.md) · **Block reference** · [Running the house →](13-operations.md)

Every block in the **＋ Block** list, by group. **live** parameters change while the sound plays, from the
inspector in Run mode, Panels or Home Assistant; changing any other restarts the block for a moment. Ports are stereo
unless they say otherwise.

| Group | Blocks |
|---|---|
| Sources | [App Input](#app-input) · [Computer](#computer) · [DLNA player](#dlna-player) · [Nyx cast](#nyx-cast) · [RTSP source](#rtsp-source) · [Sound player](#sound-player) |
| Dynamics | [Compressor](#compressor) · [Ducker](#ducker) · [Gain](#gain) · [Limiter](#limiter) |
| EQ | [DJ EQ](#dj-eq) · [Parametric EQ](#parametric-eq) |
| Routing | [Delay](#delay) · [Mixer 4x2](#mixer-4x2) · [Router 4:1](#router-41) |
| Voice | [AEC](#aec) · [Nyx](#nyx) · [Nyx phone](#nyx-phone) · [Voice assistant](#voice-assistant) |
| Metering | [Meter](#meter) |
| Outputs | [Stream out](#stream-out) |
| Interface | [Nyx face](#nyx-face) · [Screen](#screen) |
| Test | [Test Tone](#test-tone) |
| Devices | [XVF3800 mic array](#xvf3800-mic-array) |

## Sources

### App Input

A named sink for an app to play into (squeezelite -o NAME); its monitor is the output. (`appsink`)

A fixed place for an app to play into, always present (silence when the app is quiet). Point the app at the sink name: `squeezelite -o music`, or choose it in the app's output settings. An app's own stream also appears by itself in the Devices tree while it plays; App Input is for apps that should always land in the same place.

- Inputs: none
- Outputs: **out** (channels set by *Channels*)

| Parameter | Range | Default | |
|---|---|---|---|
| Sink name (apps play into it) | text | empty | Empty = owl-<block id> |
| Channels | 1 to 2 | `2` |  |

### Computer

The screen of a computer that runs [Sunshine](https://github.com/LizardByte/Sunshine), as a source for [Screen](#screen) blocks. Nothing runs for it on the hub,
and the computer needs no owl-node. Each TV's machine has to be paired with it once, in Moonlight on that machine. (`computer` · hub's card)

- Inputs: none
- Outputs: picture. Its sound comes out of the Screen block

| Parameter | Range | Default | |
|---|---|---|---|
| Address | name or IPv4 address | empty | |
| App | text | `Desktop` | As Sunshine lists it. Desktop = the whole screen |
| Picture lines | 720 · 1080 · 1440 · 2160 | `1080` | 2160 = 4K |
| Pictures a second | 30 · 60 | `60` | |
| Data rate (Mb/s) | 1 to 100 | `20` | |

### DLNA player

Puts the room in the cast list of music apps such as Symfonium. The app sends the address of the music, and this machine fetches and plays it. Wire
`out` in beside the room's music, before the ducker. The app's volume comes on top of the room's own. Anything on the network may play here: DLNA has
no passwords. (`dlna` · runs on the hub or a node)

| Parameter | Range | Default | |
|---|---|---|---|
| Name in the apps | up to 40 characters | the block's label | |
| Port | 1024 to 65535 | `10730` | TCP. Apps find it by themselves, over udp/1900: open both in a host firewall if there is one. |

### Nyx cast

Receives what the Nyx app on a phone casts to this room, sound and picture. Put it on the machine with the speakers and the TV. The phone must hold
the same key as `/etc/owl-node/cast.key` on this machine. (`cast` · runs on the hub or a node)

- Outputs: sound, 2 ch: what other apps play on the phone. Wire it in beside the room's music, before the ducker. Picture, into the *Nyx cast* input
  of the [Screen](#screen) on the same machine: that wire lets phones put their screen on that TV. Without it, only the sound comes.
- The [Network page](09-network.md#video) shows each one, where it goes and whether anything arrives.

| Parameter | Range | Default | |
|---|---|---|---|
| Name on the phone | up to 40 characters | the block's label | |
| Port | 1024 to 65535 | `10720` | TCP. The phone finds it by itself. |

### RTSP source

A network camera or any RTSP stream. Its audio is a source you can wire anywhere; its video can be previewed and routed to video receivers. (`rtsp` · runs on the hub)

Paste the camera's link; its audio and video become outputs. The link is a secret: once saved it stays on the hub, and the designer shows only the camera's address ([Security](13-operations.md#security)). Video is relayed by the hub and can go to a node's video receiver; **▶ Preview** in the inspector plays it in the browser. Runs on the hub. See [Cameras](11-recipes.md#cameras).

- Inputs: none
- Outputs: **audio** (stereo), **video** (video)

| Parameter | Range | Default | |
|---|---|---|---|
| RTSP URL | text | empty | rtsp://user:password@camera-ip:554/stream, or rtsps:// (self-signed certificates are fine: the hub pins the certificate's fingerprint on Deploy; redeploy after the camera's certificate changes). UniFi Protect: enable RTSP for the camera and paste its rtsps:// (7441) or rtsp:// (7447) link. |
| Audio | on / off | on |  |
| Video | on / off | on |  |
| Latency (ms) | 50 to 2000 | `200` | Jitter buffer for the audio pull and SRT latency for the video relay |
| Video codec | auto · h264 · h265 | `auto` | auto = what the camera sends (read from MediaMTX) |

### Sound player

Plays a library sound when triggered (doorbell, chime, alarm): Play / Stop in Panels, Home Assistant and the API. (`sound` · runs on the hub)

Plays a sound from **Design ▾ → Sounds** when triggered: **Play** and **Stop** in the inspector (Run mode), Panels, Home Assistant and the API. Wire it into a ducker's sidechain to dip the music while it plays. Runs on the hub. See [the doorbell recipe](11-recipes.md#a-doorbell-that-dips-the-music).

- Inputs: none
- Outputs: **out** (stereo)

| Parameter | Range | Default | |
|---|---|---|---|
| Sound · live | a sound from the library | empty | Upload sounds in Design ▾ > Sounds |
| Volume (dB) · live | -60 to 12 | `-6` |  |
| Loop until stopped (alarms) · live | on / off | off |  |

## Dynamics

### Compressor

Stereo compressor (SC4): threshold, ratio, knee, attack/release, makeup. All live. (`compressor`)

Evens out loud and quiet passages (late-night listening, a TV with loud ads). Start with ratio 3-4, threshold where the meter usually sits, and add makeup gain to bring the level back.

- Inputs: **in** (stereo)
- Outputs: **out** (stereo)

| Parameter | Range | Default | |
|---|---|---|---|
| Threshold (dB) · live | -30 to 0 dB | `-20` |  |
| Ratio (1:n) · live | 1 to 20 | `4` |  |
| Knee (dB) · live | 1 to 10 dB | `3` |  |
| Attack (ms) · live | 1.5 to 400 ms | `30` |  |
| Release (ms) · live | 2 to 800 ms | `200` |  |
| Makeup gain (dB) · live | 0 to 24 dB | `0` |  |
| Detector · live | RMS · Peak | `RMS` |  |

### Ducker

Dips the program by a fixed depth while the sidechain has signal (announcements over music). Live. (`ducker`)

Lowers the **program** (music) by a fixed depth while the **sidechain** (announcements, the doorbell, the assistant's replies) has signal, and with *Mix sidechain into output* plays the sidechain over it: one block for "announcement over music". Depth 12-20 dB is usual.

- Inputs: **program** (stereo), **sidechain** (stereo)
- Outputs: **out** (stereo)

| Parameter | Range | Default | |
|---|---|---|---|
| Ducking depth (dB) · live | 0 to 60 dB | `12` |  |
| Threshold (dB) · live | -60 to 0 dB | `-40` |  |
| Attack (ms) · live | 1 to 5000 ms | `50` |  |
| Hold (ms) · live | 0 to 10000 ms | `300` |  |
| Release (ms) · live | 10 to 10000 ms | `800` |  |
| Mix sidechain into output · live | on / off | on |  |

### Gain

Gain and mute, with live control. (`gain`)

A volume and a mute. Put one per room, and its *Gain (dB)* on a Panels page.

- Inputs: **in** (channels set by *Channels*)
- Outputs: **out** (channels set by *Channels*)

| Parameter | Range | Default | |
|---|---|---|---|
| Gain (dB) · live | -60 to 20 | `0` |  |
| Mute · live | on / off | off |  |
| Channels | 1 to 2 | `2` |  |

### Limiter

Stereo brick-wall limiter with lookahead. Input gain, ceiling and release, all live. (`limiter`)

A ceiling the signal never crosses: put one right before each pair of speakers, ceiling -1 dB, so a loud source or a slip of the fader cannot clip the amplifier.

- Inputs: **in** (stereo)
- Outputs: **out** (stereo)

| Parameter | Range | Default | |
|---|---|---|---|
| Input gain (dB) · live | -20 to 20 dB | `0` |  |
| Ceiling (dB) · live | -20 to 0 dB | `-1` |  |
| Release (s) · live | 0.01 to 2 s | `0.1` |  |

## EQ

### DJ EQ

Three-band EQ (lo/mid/hi), live. The template for wrapping any LADSPA plugin. (`dj-eq`)

Three broad bands, quick to use from a Panels page. It is also the smallest example of wrapping a LADSPA plugin as a block.

- Inputs: **in** (stereo)
- Outputs: **out** (stereo)

| Parameter | Range | Default | |
|---|---|---|---|
| Lo (dB) · live | -24 to 6 dB | `0` |  |
| Mid (dB) · live | -24 to 6 dB | `0` |  |
| Hi (dB) · live | -24 to 6 dB | `0` |  |

### Parametric EQ

Low shelf + 3 parametric bands + high shelf, per channel. All live. (`eq`)

Shape a room's sound: a low shelf for bass, three bands for problem frequencies, a high shelf for treble. Cut rather than boost where you can.

- Inputs: **in** (channels set by *Channels*)
- Outputs: **out** (channels set by *Channels*)

| Parameter | Range | Default | |
|---|---|---|---|
| Low shelf gain (dB) · live | -24 to 12 dB | `0` |  |
| Low shelf freq (Hz) · live | 20 to 1000 Hz | `120` |  |
| Band 1 gain (dB) · live | -24 to 12 dB | `0` |  |
| Band 1 freq (Hz) · live | 20 to 20000 Hz | `250` |  |
| Band 1 width (oct) · live | 0.1 to 4 | `1` |  |
| Band 2 gain (dB) · live | -24 to 12 dB | `0` |  |
| Band 2 freq (Hz) · live | 20 to 20000 Hz | `1000` |  |
| Band 2 width (oct) · live | 0.1 to 4 | `1` |  |
| Band 3 gain (dB) · live | -24 to 12 dB | `0` |  |
| Band 3 freq (Hz) · live | 20 to 20000 Hz | `4000` |  |
| Band 3 width (oct) · live | 0.1 to 4 | `1` |  |
| High shelf gain (dB) · live | -24 to 12 dB | `0` |  |
| High shelf freq (Hz) · live | 1000 to 20000 Hz | `8000` |  |
| Channels | 1 to 2 | `2` |  |

## Routing

### Delay

Per-channel delay up to 5 s, time live (lip-sync, speaker alignment). (`delay`)

Lip-sync and speaker alignment: about 1 ms per 34 cm of distance. Live, so adjust it while you listen.

- Inputs: **in** (channels set by *Channels*)
- Outputs: **out** (channels set by *Channels*)

| Parameter | Range | Default | |
|---|---|---|---|
| Delay (ms) · live | 0 to 5000 ms | `0` |  |
| Channels | 1 to 2 | `2` |  |

### Mixer 4x2

Four stereo inputs to one stereo output, with a live gain per input. (`mixer`)

Four stereo inputs to one output, each with its own gain on a Panels page (music, TV, announcements, a microphone). Several wires into one input also mix, but without a gain each.

- Inputs: **in 1** (stereo), **in 2** (stereo), **in 3** (stereo), **in 4** (stereo)
- Outputs: **out** (stereo)

| Parameter | Range | Default | |
|---|---|---|---|
| In 1 gain (dB) · live | -60 to 20 | `0` |  |
| In 2 gain (dB) · live | -60 to 20 | `0` |  |
| In 3 gain (dB) · live | -60 to 20 | `0` |  |
| In 4 gain (dB) · live | -60 to 20 | `0` |  |

### Router 4:1

Selects one of four stereo inputs (live). (`router`)

Picks one of four stereo inputs: a source selector for a room, on a Panels page or from Home Assistant.

- Inputs: **in 1** (stereo), **in 2** (stereo), **in 3** (stereo), **in 4** (stereo)
- Outputs: **out** (stereo)

| Parameter | Range | Default | |
|---|---|---|---|
| Selected input · live | 1 · 2 · 3 · 4 | `1` |  |

## Voice

### AEC

Echo canceller. MIC = the voice to keep (the room mic). REFERENCE = the sound to remove (what the speakers and the TV play). CLEAN MIC = the mic with that sound taken out: wire it to the Voice assistant. (`aec`)

Removes from the microphone what the speakers and the TV play, so the voice assistant hears people over the music. **mic**: the room microphone. **reference**: what the room's speakers play (after the limiter) and the TV; several wires add up. **clean mic**: to the voice assistant. Set *Mic channels* to the mic's. See [the voice assistant](10-home-assistant.md#the-voice-assistant).

- Inputs: **mic (voice to keep)** (channels set by *Mic channels*), **reference (sound to remove)** (stereo)
- Outputs: **clean mic** (channels set by *Mic channels*), **reference pass-through** (stereo)

| Parameter | Range | Default | |
|---|---|---|---|
| AEC3 (echo cancellation) | on / off | on |  |
| Noise suppression | on / off | on |  |
| Gain control (AGC) | on / off | off |  |
| High-pass filter | on / off | on |  |
| Transient suppression | on / off | off |  |
| Reference delay (ms) | 0 to 500 | `0` | Extra delay on the reference before the canceller (buffer.play_delay). AEC3 estimates the rest itself. |
| Mic channels | 1 to 2 | `1` | Match the mic wired into 'mic': 1 for a USB mic like the onn, 2 for a stereo or array capture. Deploy warns when they differ. |

### Nyx

A [Voice assistant](#voice-assistant) that knows its room. Wire it the same way: *listen* is its microphone (the AEC's clean mic), *reply* is its speaker
(a ducker's sidechain). One per room, each with its own port. (`nyx` · runs on the hub)

*Room* puts its device in that Home Assistant area, so "the lights" means the lights of the room you are in. *Other names* and *How far she may reach*
are for the [Owl Router](../../ha/owl_router/README.md), a conversation agent for Home Assistant that gets them from the hub; without it they do nothing.
The Deploy dialog warns when a Nyx has no room, when two are in the same room, and when one name means two rooms.

- Inputs: **listen (clean mic)** (mono)
- Outputs: **reply (spoken answers)** (mono)

| Parameter | Range | Default | |
|---|---|---|---|
| Wyoming port | 1024 to 65535 | `10700` | The TCP port Home Assistant's Wyoming integration connects to. Give each other room's Nyx or Voice assistant its own (10701, 10702, ...). |
| Room | a Home Assistant area | empty | A list when the hub has a Home Assistant token ([Rooms and TVs](10-home-assistant.md#rooms-and-tvs)), else a text field. |
| Other names for this room | text | empty | Comma-separated: `bedroom, our room`. "Here" and "in here" work without it. |
| How far she may reach | room · house | `room` | room = "all the lights" said here means this room's. house = it reaches every light in the house. |

### Nyx phone

A phone that runs the [Nyx app](../../nyx-personal/README.md) in kiosk mode, as part of the design. The app listens and speaks on the phone itself,
so it needs no wires here. With the phone's address set, the inspector shows whether the phone answers, and with its announce token **Say it** makes it
speak a sentence. (`nyx-phone` · runs on the hub)

The two ports are for carrying a conversation's sound through the hub instead: *mic* into the room's AEC, and the reply of the room's Nyx into *speaker*.
The app does not use them today, so *mic* stays silent. [How that link works](../../nyx-phone/docs/audio-link.md).

- Inputs: **speaker (what she says on the phone)** (stereo)
- Outputs: **mic (the phone's microphone)** (stereo)

| Parameter | Range | Default | |
|---|---|---|---|
| Port | 1024 to 65535 | `10710` | For the sound link: the TCP port the phone connects to. Give each phone its own. |
| Key file | path | `/etc/owl-node/phone.key` | For the sound link, on the hub: one line of 32 hex characters (`openssl rand -hex 16`), readable only by the user the engine runs as. The phone needs the same key. It crosses the network unencrypted. |
| Latency (ms) | 20 to 500 | `80` | Reserved; it changes nothing yet. |
| Phone address | host:port | empty | The phone's own API, port 8370 by default. Empty = no announcements. |
| Announce token file | path | `/etc/owl-node/phone-announce.token` | On the hub: the phone's announce token, readable only by the same user. It can make the phone speak and nothing else. |

### Voice assistant

Home Assistant voice satellite (wake word chosen in HA). Wire what it should hear into "listen" (the AEC's clean mic) and "reply" to where answers play (the ducker's sidechain). (`assist` · runs on the hub)

A Home Assistant Wyoming voice satellite: *listen* is its microphone (the AEC's clean mic), *reply* is its speaker (a ducker's sidechain). One per room, each with its own port. Runs on the hub. See [Home Assistant](10-home-assistant.md#the-voice-assistant).

- Inputs: **listen (clean mic)** (mono)
- Outputs: **reply (spoken answers)** (mono)

| Parameter | Range | Default | |
|---|---|---|---|
| Wyoming port | 1024 to 65535 | `10700` | The TCP port Home Assistant's Wyoming integration connects to. 10700 is the hub's original assistant; give each other room's assistant its own (10701, 10702, ...) and add it in HA by the hub's address and this port, or from Discovered. |
| Area | text | empty | The Home Assistant area this assistant's device lands in (e.g. Master Bedroom). Empty = the hub's own area. |

## Metering

### Meter

RMS and peak of what is wired into it (shown in Run mode and in the health check). (`meter`)

A named level meter on any signal, for Run mode, Panels and Home Assistant (a sensor in dBFS). With *Expect signal* on, the health check reports it when it goes silent: a meter after the music chain tells you when the music stopped somewhere.

- Inputs: **in** (stereo)
- Outputs: none

| Parameter | Range | Default | |
|---|---|---|---|
| Expect signal | on / off | on | The health check FAILs when this meter is silent |

## Outputs

### Stream out

Serves its input as an endless WAV stream over HTTP (http://<hub>:<port>/<path>.wav) for players that pull a URL: an ESPHome speaker such as the Connect AUX-2, a Home Assistant media player. (`streamout` · runs on the hub)

Serves its input as an endless WAV stream (48 kHz, 16-bit, stereo) at `http://<hub>:<port>/<name>.wav`, for players that pull a URL: ESPHome speakers, Home Assistant media players, VLC. Players buffer about a second: not for rooms in step. Runs on the hub. See [the recipe](11-recipes.md#esphome-speakers-and-home-assistant-media-players).

- Inputs: **in** (stereo)
- Outputs: none

| Parameter | Range | Default | |
|---|---|---|---|
| Stream name | text | empty | The URL is http://<hub>:<port>/<name>.wav. Empty = the block id. Letters, digits, - and _ only. |
| HTTP port | 1024 to 65535 | `8370` | Each Stream out block needs its own port. Players reach the hub on it: open it in a host firewall if there is one. |
| Buffer (ms) | 20 to 1000 | `80` | Audio held back before a listener gets it after a gap. Raise it if the source stutters; the player adds its own buffer on top. |

## Interface

### Nyx face

Settings for the animated face in [`owl-avatar/`](../../owl-avatar/README.md), a program on a machine with a small screen. The block has no sound and no
wires. Put this block's id in the program's `OWL_AVATAR_BLOCK` setting: it then gets these settings from the hub when it starts, so restart it after a
change. It reports every 30 seconds, and the inspector shows whether it is there. (`face`)

- Inputs: none
- Outputs: none

| Parameter | Range | Default | |
|---|---|---|---|
| Nyx it follows | block id | empty | The [Nyx](#nyx) or [Voice assistant](#voice-assistant) whose state, timers and alarm the face shows, like `assist1`. Empty = the hub's original assistant, with a warning. |
| Alarm block | block id | `alarm1` | The [Sound player](#sound-player) the alarm rings with. |
| Mood entity | entity id | empty | Optional: a Home Assistant entity whose state colours her mood. |

### Screen

Decides what the TV on this machine's HDMI shows. On **Automatic**, the resting picture is there until somebody casts to this TV: a film from the
Jellyfin app, or a phone's whole screen from Phone Nyx. The latest one takes over, and the resting picture comes back a few seconds after it ends. The programs are installed on the machine first:
[owl-node/screen](../../owl-node/screen/README.md). (`screen` · runs on the hub or a node · one per machine)

- Inputs: source 1 to source 6 (picture). One [Computer](#computer), camera (the picture of an RTSP block) or other Screen each; what is wired here becomes a choice under *Show* and *When nothing plays*,
  by its name. The picture goes straight from the source to this machine, and only while it is shown. Nyx cast: the picture of this machine's
  [Nyx cast](#nyx-cast) block, which lets phones take this TV over.
- Outputs: picture, for another Screen: that TV then shows what this one shows (not a Jellyfin film). Sound, 2 ch: the sound of what is on the TV. A phone's sound is the exception: it comes from the room's [Nyx cast](#nyx-cast) block,
  which goes on when the phone is locked.

| Parameter | Range | Default | |
|---|---|---|---|
| Show | Automatic · the wired sources · Jellyfin · Phone · Nothing | `Automatic` | One source by name = that one only. The Jellyfin app finds the TV on Jellyfin or Automatic, Phone Nyx on Phone or Automatic |
| When nothing plays | the wired sources · Nothing | source 1 | What Automatic rests on. Nothing = the machine's own desktop |
| Phones may cast their screen here | on · off | on | Works while a Nyx cast block is wired in. Off: this TV is not in Phone Nyx's list on Automatic |
| Jellyfin may cast films here | on · off | on | Off: this TV is not in the Jellyfin app's list on Automatic |
| Pop-up camera | the wired cameras · Nothing | `Nothing` | Appears in a corner over whatever is on, without sound, when *Show the pop-up* is pressed: a button in Home Assistant, so a doorbell's automation can press it |
| Pop-up stays | 3 to 300 s | 20 | |
| TV in Home Assistant | entity id | empty | Like `media_player.living_room_tv`. With it, casting here or choosing a source turns the TV on and picks its input |
| TV input | name | empty | The input this machine is on, as the TV's source list in Home Assistant calls it |
| Turn the TV on when something is cast here | on · off | on | |
| Sound sink | name | `screen` | The null sink the installer was given with `--sink` |

## Test

### Test Tone

Sine generator, frequency and level live. Output only. (`tone`)

A sine at a set frequency and level, for a first test or for finding a speaker. For a test signal into any input without wiring, use **🔊 Inject** instead.

- Inputs: none
- Outputs: **out** (channels set by *Channels*)

| Parameter | Range | Default | |
|---|---|---|---|
| Frequency (Hz) · live | 20 to 20000 | `997` |  |
| Level (dBFS) · live | -80 to 0 | `-30` |  |
| On · live | on / off | on |  |
| Channels | 1 to 2 | `2` |  |

## Devices

### XVF3800 mic array

ReSpeaker XVF3800 USB 4-mic array (beamforming, NS, optional on-chip AEC). Its capture appears here when it is plugged in. (`xvf3800`)

The ReSpeaker XVF3800 USB 4-mic array: beamforming and noise suppression on the array. Appears when plugged in. Set *Firmware mode* and *Channels* to what the array's firmware provides; wire its capture into an AEC's mic.

- Inputs: none
- Outputs: **capture** (channels set by *Channels*)

| Parameter | Range | Default | |
|---|---|---|---|
| Firmware mode | 48k-2ch · 16k-6ch | `48k-2ch` | What the array's USB descriptor says; sets the channel count |
| Channels | 1 to 6 | `2` | 2 for 48k-2ch, 6 for 16k-6ch (set to match the mode) |
| On-chip AEC | on / off | off | XMOS AEC on the array (xvf_host AEC_ENABLE). Off = the PipeWire AEC3 block cancels; on = A/B against it |
| On-chip noise suppression | on / off | on |  |
| Capture gain (dB) | -20 to 30 | `0` | USB mixer capture gain (amixer) |

## Adding a block type

Each block type is one YAML file in [`owl-node/dsp/blocks/`](../../owl-node/dsp/blocks/): its ports, its parameters
(with ranges, defaults and which are live) and a PipeWire filter-chain or module configuration. Wrapping a LADSPA
plugin is about 25 lines: copy `dj-eq.yaml`. The engine loads the types at start, and the designer lists them.

Next: [Running the house →](13-operations.md)
