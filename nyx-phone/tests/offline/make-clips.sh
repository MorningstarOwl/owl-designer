#!/bin/bash
# The offline test's clips: "Hey Nix, LINE" (Piper spells the wake word so it sounds right) for each line in
# lines.txt in 5 voices, through WiseOwl's Wyoming Piper (:10200), as 16 kHz mono WAVs in ~/models/nyx-phone/m8-clips.
# These 5 woke her in a screen: lessac medium/high, amy low, arctic awb and slt (hfc_female and LibriTTS-R didn't).
set -euo pipefail
HERE=$(cd "$(dirname "$0")" && pwd)
OUT=${1:-$HOME/models/nyx-phone/m8-clips}
mkdir -p "$OUT"
for v in "en_US-lessac-medium" "en_US-amy-low" "en_US-lessac-high" "en_US-arctic-medium" "en_US-arctic-medium slt"; do
    set -- $v
    name=$1${2:+-$2}
    j=0
    while IFS= read -r l; do
        python3 "$HERE/wy_tts.py" $v "Hey Nix, $l" "$OUT/$(printf '%s_%02d' "${name/medium-slt/slt}" $j).wav"
        j=$((j + 1))
    done < "$HERE/lines.txt"
done
ls "$OUT" | wc -l
