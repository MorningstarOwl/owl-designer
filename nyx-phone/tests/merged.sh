#!/bin/bash
# The bedroom kiosk hands the phone to the merged app (nyx-personal) and back, with its alarms, as step 5 will on the S23+:
# by nyx-personal/tools/stay, on a VIRTUAL phone where the bedroom kiosk is the owner and both apps are installed.
#   NYX_KEYDIR=the bedroom app's throwaway keys STAY_KEYDIR=the merged app's  tests/merged.sh [ROUNDS, default 3]
set -uo pipefail
. "$(dirname "$0")/virtual.sh"
export ANDROID_SERIAL=$SERIAL; unset ADB
OLD=house.owl.nyx NEW=house.owl.nyx.personal
stay() { NYX_KEYDIR=$STAY_KEYDIR "$NP/../nyx-personal/tools/stay" "$@"; }
owner() { adb shell dpm list-owners | tr -d '\r' | grep -oE 'admin=[^/,]+' | cut -d= -f2; }
until_is() { local n=$((SECONDS + $1)); until [ "$($2)" = "$3" ]; do [ $SECONDS -lt $n ] || return 1; sleep 0.3; done; }
top() { adb shell dumpsys activity activities | tr -d '\r' | grep -m1 -oE 'topResumedActivity.*' | grep -oE '[a-z.]+/[A-Za-z.$]+' | head -1; }
locked() { adb shell dumpsys activity activities | tr -d '\r' | grep -oE 'mLockTaskModeState=[A-Z]+' | cut -d= -f2; }
home() { adb shell cmd package resolve-activity --brief -a android.intent.action.MAIN -c android.intent.category.HOME | tr -d '\r' | tail -1; }
hidden() { adb shell pm list packages | tr -d '\r' | grep -qx "package:$1" && echo no || echo yes; }
old_hidden() { hidden $OLD; }
new_there() { hidden $NEW; }
count() { adb shell dumpsys alarm | sed -n "/pending alarms:/,/LazyAlarmStore stats/p" | grep -E 'tag=.*(nyx.brain|\.BELL)' | grep -cE "tag=[^ ]*:?$1/|cmp=$1/|[ :]$1/"; }
list() { timers "" | python3 -c 'import json,sys; print([(i["minute"],i["days"],i["at"]) for i in json.load(sys.stdin)["timers"]["items"]])'; }
answers() { local n=$((SECONDS + 20)); until "$@" list 2>/dev/null | grep -q '^\['; do [ $SECONDS -lt $n ] || return 1; sleep 0.5; done; }    # the port is the other app's until that is hidden
as_new() { NYX_KEY_FILE=$STAY_KEYDIR/stay-tools.key "$@"; }
until_up || exit 1
ok "the bedroom kiosk has the phone" "$(owner)" $OLD
clear_all; timers "alarm 06:30 31" >/dev/null; timers "alarm 08:15 0" >/dev/null; LIST=$(list)
for r in $(seq "${1:-3}"); do
    echo "== round $r"; s=$SECONDS
    adb shell pm unhide $NEW >/dev/null 2>&1        # on the S23+ installing it does that
    ok "handed over" "$(stay from-kiosk 2>&1 | head -1)" "It has the phone, with the kiosk's alarms. Look at them on the phone."
    ok "the merged app owns the phone" "$(owner)" $NEW
    yes "its kiosk is up" until_is 15 top $NEW/house.owl.nyx.HomeActivity; stay key >/dev/null
    yes "the bedroom kiosk is hidden" until_is 30 old_hidden yes; until_up; ok "locked" "$(locked)" LOCKED; ok "Home is its" "$(home)" $NEW/house.owl.nyx.HomeActivity
    answers as_new
    ok "the same alarms" "$(as_new list)" "$LIST"
    [ "$r" = 1 ] && { adb logcat -c; NYX_KEY_FILE=$STAY_KEYDIR/stay-tools.key timers "in 3" >/dev/null; yes "one rings there" until_log "built-in sound on" 10; NYX_KEY_FILE=$STAY_KEYDIR/stay-tools.key timers hush >/dev/null; }
    ok "handed back" "$(stay to-kiosk 2>&1 | head -1)" "The bedroom kiosk has the phone again, with the alarms as they are now."
    ok "the bedroom kiosk owns the phone" "$(owner)" $OLD
    yes "her face is up" until_is 15 top $OLD/.HomeActivity; until_up; yes "the merged app is hidden" until_is 30 new_there yes; ok "locked" "$(locked)" LOCKED; ok "Home is hers" "$(home)" $OLD/.HomeActivity
    answers; ok "the same alarms" "$(list)" "$LIST"; echo "     $((SECONDS - s)) s"
done
adb logcat -c; timers "in 3" >/dev/null; yes "and an alarm rings" until_log "built-in sound on" 10; clear_all
[ $FAILED = 0 ] && echo "all good" || { echo "$FAILED failed"; exit 1; }
