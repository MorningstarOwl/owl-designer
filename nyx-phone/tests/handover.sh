#!/bin/bash
# Handing the phone to another app and back (Owner.handOver), on a virtual phone, with tests/heir standing in for the
# merged app under another package name and another key. NYX_KEYDIR=DIR tests/handover.sh [ROUNDS, default 3]
set -uo pipefail
. "$(dirname "$0")/virtual.sh"
NYX=house.owl.nyx/.NyxAdminReceiver HEIR=house.owl.nyx.heir/.Admin
owner() { adb shell dpm list-owners | tr -d '\r' | grep -oE 'admin=[^,]+' | cut -d= -f2; }
until_owner() { local n=$((SECONDS + 15)); until [ "$(owner)" = "$1" ]; do [ $SECONDS -lt $n ] || return 1; sleep 0.3; done; }
until_top() { local n=$((SECONDS + 15)); until adb shell dumpsys activity activities | grep -q "topResumedActivity.*$1"; do [ $SECONDS -lt $n ] || return 1; sleep 0.3; done; }
hidden() { adb shell pm list packages | tr -d '\r' | grep -qx "package:$1" && echo no || echo yes; }
until_hidden() { local n=$((SECONDS + 30)); until [ "$(hidden "$1")" = yes ]; do [ $SECONDS -lt $n ] || return 1; sleep 0.3; done; }
dev() { adb shell "am broadcast -n $1 -a house.owl.nyx.DEV $2" | tr -d '\r' | grep -oE 'data="[^"]*"' | cut -d'"' -f2; }
her_alarms() { adb shell dumpsys alarm | sed -n "/pending alarms:/,/LazyAlarmStore stats/p" | grep -cE 'tag=.*house.owl.nyx(/.brain|.BELL)'; }
locked() { adb shell dumpsys activity activities | tr -d '\r' | grep -oE 'mLockTaskModeState=[A-Z]+' | cut -d= -f2; }
home() { adb shell cmd package resolve-activity --brief -a android.intent.action.MAIN -c android.intent.category.HOME | tr -d '\r' | tail -1; }

until_up || { echo "she isn't up on $SERIAL" >&2; exit 1; }
ok "she has the phone to begin with" "$(owner)" $NYX
adb uninstall house.owl.nyx.heir >/dev/null 2>&1; adb install "$NP/tests/heir/build/heir.apk" >/dev/null || exit 1
clear_all; timers "alarm 06:30 31" >/dev/null; timers "alarm 08:15 0" >/dev/null
LIST=$(timers "" | python3 -c 'import json,sys; print([(i["minute"],i["days"],i["at"]) for i in json.load(sys.stdin)["timers"]["items"]])')
ok "refused while the other app is no administrator" "$(dev house.owl.nyx/.DevReceiver "--es cmd handover --es to $HEIR")" "$HEIR isn't a device administrator yet"
ok "and she still has it" "$(owner)" $NYX

for r in $(seq "${1:-3}"); do
    echo "== round $r"; s=$SECONDS
    # what the kiosk hid, only its owner shows again: here the virtual phone's root does; on a real one, install it again
    adb shell pm unhide house.owl.nyx.heir >/dev/null 2>&1; dev house.owl.nyx.heir/.Cmd "--es cmd ready" >/dev/null; adb shell dpm set-active-admin $HEIR >/dev/null
    ok "handed over" "$(dev house.owl.nyx/.DevReceiver "--es cmd handover --es to $HEIR")" ok
    yes "the other app owns the phone" until_owner $HEIR
    yes "its screen is up" until_top heir; sleep 1; ok "and locked" "$(locked)" LOCKED
    yes "Kiosk Nyx is hidden" until_hidden house.owl.nyx
    ok "Home is the other app" "$(home)" house.owl.nyx.heir/.Home
    ok "none of her alarms can ring" "$(her_alarms)" 0
    yes "her data is still there" adb shell test -s /data/data/house.owl.nyx/files/timers.json
    ok "shown again" "$(dev house.owl.nyx.heir/.Cmd "--es cmd unhide")" "shown: true"
    ok "and ready to have the phone" "$(dev house.owl.nyx/.DevReceiver "--es cmd ready")" ok
    adb shell dpm set-active-admin $NYX >/dev/null
    ok "handed back" "$(dev house.owl.nyx.heir/.Cmd "--es cmd back")" ok
    yes "she owns the phone" until_owner $NYX
    yes "her face is up" until_top HomeActivity; until_up; sleep 1; ok "and locked" "$(locked)" LOCKED
    yes "the other app is hidden" until_hidden house.owl.nyx.heir
    ok "Home is hers" "$(home)" house.owl.nyx/.HomeActivity
    ok "the same alarms" "$(timers "" | python3 -c 'import json,sys; print([(i["minute"],i["days"],i["at"]) for i in json.load(sys.stdin)["timers"]["items"]])')" "$LIST"
    ok "set with Android again (hers and the bell's)" "$(her_alarms)" 4
    echo "     $((SECONDS - s)) s"
done
adb logcat -c; timers "in 3" >/dev/null; yes "and an alarm rings" until_log "built-in sound on" 10; clear_all
[ $FAILED = 0 ] && echo "all good" || { echo "$FAILED failed"; exit 1; }
