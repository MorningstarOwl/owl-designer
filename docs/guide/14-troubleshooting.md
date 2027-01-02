# 14. Troubleshooting

[← Running the house](13-operations.md) · [Guide](README.md) · **Troubleshooting**

Start with what the designer already tells you: the **strip** under the toolbar, the **🔔 events**, **Check**, the
levels in **Run** mode and the **Network** tab. Most problems show up in one of them.

## Installing and adding machines

### A machine does not appear when I add it

**Add a machine → By its address** says what it found:

| Message | Meaning |
|---|---|
| *nothing listens on :8362* | owl-node is not running there, or was installed without the dsp role: re-run `owl-node/install.sh` on it. |
| *no answer* | A wrong address, the machine is off, or a firewall blocks port 8362. |
| *another hub* | You typed a hub's address. |
| *pairing code required* / *wrong pairing code* | Type the code `install.sh` printed on that machine; `owl-node/install.sh --pairing-code` there shows it again (`~/.local/share/owl-node/kit/install.sh` on a machine that joined with the line). |

### The page says "host … is not allowed here" or "cross-site request refused"

The designer and the APIs answer only requests that name the machine by its address or a local name (`.local`,
`.lan`, `.home.arpa`, `.internal`, a single-label name), and refuse what another web page sends them: a page on the
internet could otherwise drive your audio through your browser. Behind a reverse proxy or through Tailscale's names,
add the name: `owl-node/install.sh --hub --allowed-host owl.example.org`.

### The add-on page says it cannot reach the engine

Set `engine_url` in the add-on's configuration to the hub's address and restart the add-on; the add-on's log says
which address it tried. The hub must be installed with `install.sh --hub` and running.

### The strip says a node runs another version

Update the hub first (`git fetch --tags && git checkout v0.15.0`, the same `install.sh` command), then the node: paste a new
line from **＋ Add a machine…** there. A node of 0.14 or later cannot be paired by an older hub.

## No sound

### Nothing plays after a deploy

1. Switch to **Run** and follow the levels from the source to the speakers. The first port that reads silent (or has
   no number) is where it stops.
2. **The source**: an app's stream exists only while the app plays (*idle* in the Devices tree). Is it playing? Is it
   playing into the right place (an App Input's sink name)?
3. **The blocks**: each should say *running*. A Gain with *Mute* on, or at -60 dB, is silent.
4. **The speakers**: is the right output wired (a sound card has several: analog, HDMI, S/PDIF)? Is the amplifier on?
5. **🔊 Inject** pink noise into the speakers' input: if you hear it, the problem is upstream.
6. The **🔔 events** list any deploy step that failed.

### Wires between machines are silent

- In the **Network** tab, each machine should show **PTP locked** (or *grandmaster*). A machine on Wi-Fi or without a
  PTP hardware clock shows *system clock*; its audio drifts and can drop out.
- The receiver's row should show about 1000 packets per second. None at all: multicast is not getting through. Most
  home switches pass it; some mesh Wi-Fi systems and "smart" switches drop or flood it.
- Select the wire: its inspector shows its health on the network and, after Deploy…, what it compiles to.

### A Wi-Fi node crackles or gets only scraps of a stream

Its log says `receiver read overrun`: Wi-Fi delivers multicast at its slowest rate with no retries. The hub sends
unicast to a Wi-Fi node when that node is the stream's only receiver in the design (the node must run 0.14 or later);
a stream that wired rooms also use stays multicast, so give the Wi-Fi room its own. Set the wire's latency to 100-200
ms (select the wire).

### A node went quiet after a move or a reboot

The node fixes what it can by itself: `owl-node-netwatch` reconnects its network when neither the hub nor the router
answers (after 2 minutes; NetworkManager is restarted after 5 and the machine rebooted after 15, twice in a row at
most), and the hub finds it again at a new address once it proves it is the node you paired. Health lists what is
left: *does not answer* (still off the network: plug in a cable to reach it), or *… is missing* (a USB sound card or
receiver that is unplugged, or on a USB hub without power). On the node, `journalctl -b -1 -u NetworkManager` shows
why the network did not come up last boot, and `journalctl -u owl-node-netwatch` what the watchdog did.

### A device is marked missing

The hardware is unplugged, on a USB hub without power, or its machine is down. If you plugged it into another port
and PipeWire gave it a new name, the Devices tree shows **new name?** on the new one: click it to move the design's
wires there. A device not seen for 30 days is listed by **Check**.

## Sound quality

### A sound card is silent or crackles (DAC HATs)

An I2S DAC HAT on a Raspberry Pi without an ID EEPROM needs its overlay in `/boot/firmware/config.txt` (the maker's
documentation names it, e.g. `dtoverlay=hifiberry-dacplus-std`) and a reboot before it shows up as a sound card.

The network clock paces the node's audio in small 128-frame cycles; a sound card that under-runs at that pace
(crackles, a climbing ERR count in `pw-top`) needs more buffer. A WirePlumber rule in
`~/.config/wireplumber/wireplumber.conf.d/` does it:

```
monitor.alsa.rules = [
  { matches = [ { node.name = "~alsa_output.platform-.*" } ]
    actions = { update-props = { api.alsa.period-size = 1024, api.alsa.headroom = 1024 } } }
]
```

then `systemctl --user restart wireplumber` (the node re-makes its links). A bigger buffer delays the card, and a
receiver drops audio when the card's delay is longer than its own buffer: the node's audio log then repeats *Delay to
device (N) is higher than the target buffer size*. Raise the latency of the wire into that card (its inspector; 20 ms
is enough for 1024 frames of headroom), or the design's **Network latency**.

### A capture stick's audio sits on a DC offset (Easycap / MacroSilicon MS210x)

The MS210x "EasierCAP" sticks (USB `534d:0021`) deliver their audio on a fixed digital bias of about half of full
scale: the meter shows a loud, flat level, and wired straight to a speaker it costs half the DAC's headroom (clipping)
and thumps when the chain starts. The capture gain does not move it. Remove it where it enters, on that machine, with
a PipeWire filter that makes a clean source of its own (it needs neither owl-node nor the network):
`~/.config/pipewire/filter-chain.conf.d/<name>.conf` with a `libpipewire-module-filter-chain` of two `bq_highpass`
nodes (`"Freq" = 20.0 "Q" = 0.707`), `capture.props = { target.object = "<the stick's alsa_input node>"
node.dont-fallback = true node.dont-reconnect = true }` and `playback.props = { node.name = "<name>" media.class =
Audio/Source }`, then `systemctl --user enable filter-chain` and `systemctl --user restart filter-chain`. Wire the new
source in the designer instead of the stick. Keep `node.dont-fallback`: without it, unplugging the stick makes
WirePlumber feed the filter from the default source instead, usually the room mic, and the room hears itself
(feedback). These sticks record at about 13 bits with a floor near -74 dBFS: give them a strong line level, or hiss
follows.

### Rooms are out of step

- Every machine that plays must be **PTP locked** (Network tab). One on the system clock drifts.
- Every wire should use the same latency: leave the wires' own latency empty and set **Design ▾ → Network latency**.
- Receivers play out adaptively by default: clean, but not sample-aligned between rooms (one direction slips a 1 ms
  packet every ~11.5 s). Timestamp-locked playout (`ts_direct: true` in `node.yaml`) is experimental.
- A speaker fed by a **Stream out** (an ESPHome speaker) buffers about a second and is never in step with the others.

### Clipping or distortion

Follow the levels in Run mode: anything near 0 dBFS clips. Several wires into one input (Σ) add up; lower them with a
Gain or use a **Mixer** with a gain per input. A **Limiter** before each pair of speakers, ceiling -1 dB, keeps the
amplifier safe.

## Voice

### The wake word stops working

Open the **Voice assistant** block's inspector: **Voice assistant now** shows the link to Home Assistant, the wake word
and what the assistant heard last. If Home Assistant shows the satellite but the link stays *disconnected*, reload the
satellite's Wyoming entry in Home Assistant (**Settings → Devices & services → Wyoming → ⋮ → Reload**). Check that
**Wake word** is on (Panels or Home Assistant).

### The assistant hears the music, or wakes up by itself

The echo canceller removes only what is wired into its **reference**. Wire in everything the room's speakers play,
taken after the volume and the limiter, and the TV if it has its own speakers. **🎧 Probe** the AEC's **clean mic**: the
music should be faint or gone, your voice clear. Move the microphone away from the speakers and toward where people
talk. Set **Mic channels** to match the mic.

### The assistant does not answer

- **Last heard** in its inspector: empty means it heard nothing (mic, wake word); text means Home Assistant got the
  command.
- The reply plays into whatever its **reply** is wired to: a ducker's sidechain must reach speakers, with *Mix
  sidechain into output* on.
- A slow answer (a large language model loading) is announced by soft pulses until it starts.

## Cameras

### A camera's preview stays black

The browser cannot decode the camera's codec over WebRTC (usually H.265). Use the camera's H.264 substream for the
preview; the main stream still plays on video receivers. Previews stream from the hub directly, so they work on your
home network, not through Home Assistant's remote access.

## Still stuck?

Search the [issues](https://github.com/MorningstarOwl/owl-designer/issues) or open one with what the designer shows
(the strip, the events, the Network tab) and the engine's log (`docker logs owl-node-dsp-1` on the hub).
