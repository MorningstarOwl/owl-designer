#!/bin/bash
# Flash the Nyx Voice PE from parliament: asks a running Nyx firmware to reboot into the ROM's download mode, waits
# for the Espressif USB serial/JTAG port, then runs `idf.py flash` (build first with `idf.py build`).
#   tools/flash.sh            (from the firmware directory, with ESP-IDF's export.sh sourced)
set -euo pipefail
cd "$(dirname "$0")/.."
here=$(pwd)

# the ROM's download port: USB serial/JTAG (stock), or its USB-OTG one (303a:0009) on older Nyx firmware
jtag() { ls /dev/serial/by-id/usb-Espressif_USB_JTAG_serial_debug_unit_*-if00 /dev/serial/by-id/usb-Espressif_ESP32-S3_*-if00 2>/dev/null | head -1 || true; }

if [ -z "$(jtag)" ]; then
    nyx=$(ls /dev/serial/by-id/*Nyx_Voice_PE*-if03 2>/dev/null | head -1 || true)
    if [ -z "$nyx" ]; then
        echo "no Voice PE found (neither Nyx firmware nor the download port)" >&2
        exit 1
    fi
    echo "asking $nyx to reboot into download mode"
    python3 "$here/../host/nyx-pe-bridge.py" --port "$nyx" --send bootloader || true
    for _ in $(seq 1 40); do
        [ -n "$(jtag)" ] && break
        sleep 0.25
    done
fi
port=$(jtag)
if [ -z "$port" ]; then
    echo "the download port did not appear: hold the center button while plugging the Voice PE in, then run this again" >&2
    if command -v uhubctl >/dev/null; then
        echo "power-cycling the USB port so the Voice PE boots its installed firmware again" >&2
        sudo uhubctl -l 1 -p 1 -a cycle -d 3 >/dev/null
    fi
    exit 1
fi
echo "flashing through $port"
idf.py -p "$port" -b 921600 flash
