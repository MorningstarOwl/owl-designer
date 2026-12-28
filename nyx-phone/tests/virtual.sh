# Sourced by the tests that need a phone: they only ever talk to a VIRTUAL one (SERIAL, default emulator-5580), never
# to the S23+. The app on it is built with throwaway keys (NYX_KEYDIR=DIR app/build.sh), its network is off, and it's
# started with -no-audio, so nothing here reaches the house or makes a sound.
SERIAL=${SERIAL:-emulator-5580}
# APP=house.owl.nyx.personal tests the kiosk in the merged app instead; NYX_KEY_FILE is then its key (nyx-personal/tools/stay key)
APP=${APP:-house.owl.nyx}
case $SERIAL in emulator-*) ;; *) echo "only a virtual phone: $SERIAL isn't one" >&2; exit 1 ;; esac
[ -n "${NYX_KEYDIR:-}" ] || { echo "set NYX_KEYDIR to the throwaway keys' folder" >&2; exit 1; }
[ "$(readlink -f "$NYX_KEYDIR")" != "$(readlink -f "$HOME/.config/nyx-phone")" ] || { echo "those are her real keys" >&2; exit 1; }
export NYX_HOST=127.0.0.1 NYX_TOKEN_FILE=$NYX_KEYDIR/api.token
NP=$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)
adb() { "${ANDROID_HOME:-$HOME/Android/Sdk}/platform-tools/adb" -s "$SERIAL" "$@"; }
adb root >/dev/null; adb wait-for-device; adb forward tcp:8370 tcp:8370 >/dev/null
timers() { "$NP/tools/nyx" brain timers "$1" 2>/dev/null; }
items() { timers "" | python3 -c 'import json,sys; print(len(json.load(sys.stdin)["timers"]["items"]))'; }
log() { adb logcat -d -v epoch -s NyxTimers NyxBell Nyx NyxHeir; }
has() { log | grep -qE "$1"; }
until_log() { local n=$((SECONDS + $2)); until has "$1"; do [ $SECONDS -lt $n ] || return 1; sleep 0.3; done; }
until_up() { local n=$((SECONDS + ${1:-40})); until [ "$(curl -s -m 2 http://127.0.0.1:8370/health | grep -c '"device_owner":')" = 1 ]; do [ $SECONDS -lt $n ] || return 1; adb forward tcp:8370 tcp:8370 >/dev/null 2>&1; sleep 0.5; done; }
sounding() { adb shell dumpsys audio | grep -c 'state:started.*USAGE_ALARM' ; }
kill_her() { adb shell "for p in \$(pidof $APP); do kill -9 \$p; done"; }
hold_down() { adb shell "end=\$((\$(date +%s)+$1)); while [ \$(date +%s) -lt \$end ]; do for p in \$(pidof $APP); do kill -9 \$p; done; sleep 0.1; done" & }
FAILED=0
ok() { if [ "$2" = "$3" ]; then echo "ok   $1"; else echo "FAIL $1: got '$2', wanted '$3'"; FAILED=$((FAILED+1)); fi; }
yes() { if "${@:2}"; then echo "ok   $1"; else echo "FAIL $1"; FAILED=$((FAILED+1)); fi; }
clear_all() { [ -n "${KEEP:-}" ] && log | sed "/beginning of/d" >>"$KEEP"; timers hush >/dev/null; for i in $(timers "" | python3 -c 'import json,sys; print(*[i["id"] for i in json.load(sys.stdin)["timers"]["items"]])'); do timers "remove $i" >/dev/null; done; adb logcat -c; }
tap_bell() { local wh; wh=$(adb shell wm size | grep -oE '[0-9]+x[0-9]+' | tail -1); adb shell input tap $((${wh%x*} * $1 / 4)) $((${wh#*x} * 3 / 4)); }  # 1 Snooze, 3 Stop
