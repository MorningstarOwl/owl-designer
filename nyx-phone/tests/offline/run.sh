#!/bin/bash
# Phase 3 M8, the automated half: every clip injected as heard, with the phone's Wi-Fi off, reached over USB.
# Wi-Fi comes back on at the end (and by itself after 25 min whatever happens). Her voice plays at gain 0.4.
#   tests/offline/run.sh [OUT.jsonl]     then: tests/offline/stats.py OUT.jsonl
set -u
HERE=$(cd "$(dirname "$0")" && pwd)
N=$HERE/../../tools/nyx
ADB=${ADB:-$HOME/Android/Sdk/platform-tools/adb}
CLIPS=${CLIPS:-$HOME/models/nyx-phone/m8-clips}
OUT=${1:-offline-$(date +%F-%H%M).jsonl}
"$ADB" forward tcp:8370 tcp:8370 >/dev/null
export NYX_HOST=127.0.0.1
: > "$OUT"
trap '$N dev wifi on >/dev/null; $N voice tts "gain 1.0" >/dev/null; echo "wifi on, gain 1.0"' EXIT
$N voice parrot off >/dev/null
$N voice tts "gain 0.4" >/dev/null
$N dev wifi off 1500 >/dev/null
for i in $(seq 1 60); do
    on=$($N brain big | python3 -c "import sys,json; print(json.load(sys.stdin)['online'])")
    [ "$on" = False ] && break; sleep 0.5
done
echo "online=$on after Wi-Fi off"; [ "$on" = False ] || exit 1
sleep 3
clips=$(ls "$CLIPS"/*.wav | python3 -c "import sys,random; l=sys.stdin.read().split(); random.Random(8).shuffle(l); print(' '.join(l))")
python3 "$HERE/run.py" "$OUT" $clips
echo "done: $(wc -l < "$OUT") clips in $OUT"
