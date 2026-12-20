# Nyx Voice PE

Turns a Home Assistant Voice Preview Edition into a USB accessory for parliament's Nyx: her microphone, her
speaker, her volume knob and her status light. No Wi-Fi, no Home Assistant.

```
Voice PE (ESP32-S3, this firmware)                         parliament
  XMOS mics (AEC/NS/AGC) ── I2S 16 kHz ─► upsample ─► USB audio in  ─► PipeWire source "Nyx Voice PE"
  speaker / 3.5 mm ◄─ AIC3204 ◄─ I2S 48 kHz ◄──────── USB audio out ◄─ PipeWire sink   "Nyx Voice PE"
  dial, button, mute switch, jack ───────────────────► USB serial   ─► host/nyx-pe-bridge.py
  LED ring ◄──────────────────────────────────────────  USB serial   ◄─ (follows Nyx's state)
```

- **Audio:** USB Audio Class 2, 48 kHz, 16-bit, stereo each way. The mic channels are the XMOS outputs:
  ch0 = AEC+IC+NS+AGC (for speech), ch1 = AEC+IC+NS (x4 gain). Anything parliament plays through the Voice PE is
  the XMOS's echo-cancellation reference, so Nyx can be interrupted while she talks.
- **Clocks:** the XMOS is the I2S master. The firmware drains TinyUSB's speaker FIFO and fills its mic FIFO at the
  XMOS's sample clock, so the speaker's feedback endpoint and the mic's packet sizing track that clock: no drift
  clicks.
- **Control:** a CDC serial port with a line protocol (see the top of `firmware/main/ctrl.c`). The mute switch
  silences the mic stream in the firmware and shows two red LEDs.
- The XMOS keeps its stock firmware (1.3.1). The USB-C port stays on the ESP32 (the internal switch SW3 is untouched).

## Build

ESP-IDF v5.5.6 (on parliament in `~/esp/esp-idf-v5.5.6`):

```
. ~/esp/esp-idf-v5.5.6/export.sh
cd firmware && idf.py set-target esp32s3 && idf.py build
```

`tools/make_upsampler.py` regenerates `main/upsample_taps.h`.

## Flash

The first time, while the stock firmware runs, its USB serial/JTAG port is there:

```
idf.py -p /dev/serial/by-id/usb-Espressif_USB_JTAG_serial_debug_unit_*-if00 flash
```

After that the port is ours: `idf.py build && tools/flash.sh` sends `bootloader` (the firmware drops off the bus and
reboots into the ROM's download mode, as the Espressif USB serial/JTAG port) and flashes, hands-off, in ~7 s. If
the download port never shows, flash.sh power-cycles the USB port with `uhubctl` (installed on parliament) so the
installed firmware boots again; then hold the center button while plugging the USB cable in.

## Restore the stock firmware

A full image of the original flash (ESPHome, Wi-Fi settings, HA key) is in `~/voice-pe-backup/` on parliament:

```
esptool --chip esp32s3 -p <port> write_flash 0 ~/voice-pe-backup/voice-pe-0994d0-full.bin
```

## Host side

`host/nyx-pe-bridge.py` (stdlib only) runs as a systemd user service on parliament (`host/nyx-pe-bridge.service`):
the ring follows the living room satellite's state from the hub engine, the dial steps the PipeWire volume of
the sink named by `NYX_PE_SINK`, a button tap is push-to-talk.

How parliament uses it (since 2026-12-14): the Voice PE is Nyx's **microphone** (Owl wire `wwm1` → `aec1|mic`) and
her dial, button, mute switch and ring. She still **speaks through the Whisplay** (`wws1`), and the dial turns the
Whisplay: the Voice PE's own speaker tops out too quietly (her reply already peaks near 0 dBFS; the firmware's
volume range reaches +12 dB, past which it only clips). With no audio through the Voice PE the ring breathes
while she speaks. Owl's `aec1` (reference `vrep|out`) does the echo cancelling; the XMOS AEC has nothing to cancel.

Ring colours: listening, speaking, errors and boot use the base colour (`rgb <r> <g> <b>`, default Nyx violet
140/60/255 — the one that reads as blue-violet after the firmware's gamma). **Thinking and the volume arc use a
separate accent colour**, set by the new `accent <r> <g> <b>` serial command and by `NYX_PE_ACCENT` on the bridge
(default `255 20 147`, hot pink; set it empty to keep one colour everywhere). That is why the ring goes pink
while she is thinking and while you turn the dial, and stays violet while she listens or speaks.

Brightness: `bri <0-100>` is applied as a duty cycle *after* the 2.2 gamma, not before it. Multiply-before-gamma
double-dims and rounds dim values to zero — at the 8% night brightness every channel came out 0, which also cut
the LED power rail, so the ring looked dead whenever it mattered. If the ring ever looks dark, `dump` answers with
the 12 pixels actually being driven (`# px bri=8 mode=2 03000b ...`), which tells you whether it is the firmware,
the brightness or the strip. Idle is deliberately all-zero and unpowered.

`host/51-nyx-voice-pe.conf` (WirePlumber, `~/.config/wireplumber/wireplumber.conf.d/`) gives the Voice PE bigger
ALSA periods. **Restarting WirePlumber on parliament stalls on the AES67 nodes and leaves every ALSA node without
ports** (the living room voice goes deaf): restart `owl-node-audio-1` right after (`sudo docker restart
owl-node-audio-1`) and the links come back.
