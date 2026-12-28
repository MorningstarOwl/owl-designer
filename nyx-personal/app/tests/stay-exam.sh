#!/bin/bash
# Kiosk mode for a phone that stays in one place, on a VIRTUAL phone that this app has (tools/stay setup), with a throwaway key:
# what runs and what doesn't, on and off, a break, the ways out, a crash, no Wi-Fi, a restart.
#   NYX_KEYDIR=DIR tests/stay-exam.sh [NAME...]     names: on off break leave move crash offline restart
set -uo pipefail
HERE=$(cd "$(dirname "$0")/.." && pwd)
export APP=house.owl.nyx.personal NYX_KEY_FILE=$NYX_KEYDIR/stay-tools.key
. "$HERE/../../nyx-phone/tests/virtual.sh"
export ANDROID_SERIAL=$SERIAL; unset ADB
stay() { "$HERE/../tools/stay" "$@"; }
top() { adb shell dumpsys activity activities | tr -d '\r' | grep -m1 -oE 'topResumedActivity.*' | grep -oE '[a-z.]+/[A-Za-z.$]+' | head -1; }
KIOSK=$APP/house.owl.nyx.HomeActivity LEAVE=$APP/.StayActivity
until_top() { local n=$((SECONDS + ${2:-15})); until [ "$(top)" = "$1" ]; do [ $SECONDS -lt $n ] || return 1; sleep 0.1; done; }
until_not() { local n=$((SECONDS + 15)); while [ "$(top)" = "$1" ]; do [ $SECONDS -lt $n ] || return 1; sleep 0.2; done; }
locked() { adb shell dumpsys activity activities | tr -d '\r' | grep -m1 -oE 'mLockTaskModeState=[A-Z]+' | cut -d= -f2; }
home() { adb shell cmd package resolve-activity --brief -a android.intent.action.MAIN -c android.intent.category.HOME | tr -d '\r' | tail -1; }
running() { adb shell dumpsys activity services $APP | grep -c 'ServiceRecord.*house.owl.nyx.NyxService'; }
listens() { adb shell cat /proc/net/tcp /proc/net/tcp6 | grep -ciE ':20B2 [0-9A-F:]+ 0A '; }
hers() { adb shell dumpsys alarm | sed -n "/pending alarms:/,/LazyAlarmStore stats/p" | grep -cE 'tag=.*(nyx.brain|\.BELL)'; }
tap() {     # taps what has this text on it
    local at; adb shell uiautomator dump /data/local/tmp/ui.xml >/dev/null 2>&1
    at=$(adb shell cat /data/local/tmp/ui.xml | python3 -c 'import re,sys
for n in re.findall(r"<node [^>]*>",sys.stdin.read()):
    if re.search(r"(text|content-desc)=\"(%s)"%sys.argv[1],n):
        a=list(map(int,re.search(r"bounds=\"\[(\d+),(\d+)\]\[(\d+),(\d+)\]",n).groups())); print((a[0]+a[2])//2,(a[1]+a[3])//2); break' "$1")
    [ -n "$at" ] && adb shell input tap $at || { echo "     nothing says \"$1\""; return 1; }
}
begin() { [ "$(top)" = $KIOSK ] || stay begin >/dev/null; until_top $KIOSK; until_up; adb forward tcp:8370 tcp:8370 >/dev/null; sleep 1; }

t_on() {
    begin; stay end >/dev/null; until_not $KIOSK; sleep 2; local s; s=$(date +%s%N); stay begin >/dev/null; until_top $KIOSK; s=$((($(date +%s%N) - s) / 1000000))
    yes "her screen within a second ($s ms)" test $s -lt 1000; until_up; sleep 1.5
    ok "locked" "$(locked)" LOCKED; ok "Home is hers" "$(home)" $KIOSK; ok "her service runs" "$(running)" 1
    ok "nothing about you is granted" "$(adb shell dumpsys package $APP | tr -d '\r' | grep -E '(CONTACTS|CALL_PHONE|PHONE_STATE|_SMS|_CALENDAR|_LOCATION): granted=true' | wc -l)" 0
    for x in Assistant HomeActivity DoorActivity DraftActivity CastActivity Rundown; do adb shell dumpsys package $APP | tr -d '\r' | sed -n '/disabledComponents/,/enabledComponents/p' | grep -q "personal.$x" || { echo "FAIL $x is still on"; FAILED=$((FAILED+1)); }; done
    ok "the tools want a signature" "$(curl -s -o /dev/null -w '%{http_code}' http://127.0.0.1:8370/admin/info) $(curl -s -o /dev/null -w '%{http_code}' -H "Authorization: Bearer $(cat "$NYX_KEY_FILE")" http://127.0.0.1:8370/admin/info)" "401 401"
    yes "and work with one" grep -q '"package": "house.owl.nyx.personal"' <<<"$("$NP/tools/nyx" info)"
}
t_off() {       # what somebody who carries the phone has: nothing of the kiosk
    begin; clear_all; stay end >/dev/null; until_not $KIOSK; sleep 3
    ok "it is off" "$(stay state | cut -d, -f1)" off; ok "not locked" "$(locked)" NONE; ok "Home isn't hers" "$(home | grep -c $APP)" 0
    ok "her service is gone" "$(running)" 0; ok "nothing listens" "$(listens)" 0; ok "none of her alarms" "$(hers)" 0
    ok "her screen can't be opened" "$(adb shell am start -n $KIOSK 2>&1 | grep -c 'does not exist')" 1
    ok "and it starts nothing by itself" "$(adb shell cmd package query-receivers --brief -a android.intent.action.BOOT_COMPLETED | grep -cE 'nyx.BootReceiver|Stay')" 0
    adb shell am start -n $APP/.StartActivity >/dev/null; sleep 2; ok "the phone's own app opens" "$(top | grep -c $APP/)" 1; begin
}
t_break() {
    begin; clear_all; hold_owl; yes "the way out is up" until_top $LEAVE
    timers "in 14" >/dev/null; tap "Take a break"; yes "out of the kiosk" until_not $LEAVE; sleep 1; ok "not locked" "$(locked)" NONE; ok "it says so" "$(stay state | grep -c 'on a break')" 1
    adb shell am start -a android.settings.SETTINGS >/dev/null; sleep 9; ok "and stays out" "$(top | cut -d/ -f1)" com.android.settings
    yes "her alarm rings in a break" until_log "built-in sound on" 12; yes "with her screen" until_top $KIOSK 5; ok "it's really playing" "$(sounding)" 1; clear_all
    sleep 1; middle; sleep 2; ok "a tap and she's back" "$(locked) $(stay state | grep -c 'on a break')" "LOCKED 0"
}
middle() { local wh; wh=$(adb shell wm size | grep -oE '[0-9]+x[0-9]+' | tail -1); adb shell input tap $((${wh%x*} / 2)) $((${wh#*x} / 2)); }   # the note about the break
hold_owl() {
    local wh w h; wh=$(adb shell wm size | grep -oE '[0-9]+x[0-9]+' | tail -1); w=${wh%x*} h=${wh#*x}
    adb shell input swipe $((w * 896 / 1000)) $((h * 820 / 1000)) $((w * 896 / 1000)) $((h * 820 / 1000)) 2400
}
t_leave() {     # the ways out, with an alarm set: never silently
    begin; clear_all; timers "alarm 06:30 31" >/dev/null; hold_owl; yes "holding the owl opens the way out" until_top $LEAVE
    timers "in 4" >/dev/null; yes "an alarm rings over that page" until_log "went off" 9; yes "on her own screen" until_top $KIOSK 5; ok "it's really playing" "$(sounding)" 1; timers hush >/dev/null; sleep 1
    hold_owl; until_top $LEAVE; tap "Stop using"; sleep 1; adb shell uiautomator dump /data/local/tmp/ui.xml >/dev/null 2>&1
    ok "it asks about the alarm" "$(adb shell cat /data/local/tmp/ui.xml | grep -coE '6:30 AM, on weekdays')" 1
    tap "Turn them off"; sleep 1; tap "Turn off and stop"; until_not $LEAVE; sleep 3
    ok "it is off" "$(stay state | cut -d, -f1)" off; ok "none of her alarms" "$(hers)" 0
    begin; ok "back on, the alarm is still there, turned off" "$(timers "" | python3 -c 'import json,sys; t=json.load(sys.stdin)["timers"]; print(json.dumps(t).count("\"minute\": 390"), sum(1 for i in t["items"] if not i.get("off")))')" "1 0"
}
t_move() {      # her alarms to the phone's own clock: hers go off only when that has them
    local clock n; clock=$(adb shell cmd package resolve-activity --brief -a android.intent.action.SET_ALARM | tr -d '\r' | tail -1 | cut -d/ -f1)
    begin; clear_all; timers "alarm 06:30 31" >/dev/null; timers "alarm 08:15 0" >/dev/null; adb shell "pm clear $clock; pm suspend $clock" >/dev/null
    hold_owl; until_top $LEAVE; tap "Stop using"; sleep 1; tap "Move them"; sleep 7; adb shell pm unsuspend $clock >/dev/null
    until_top $KIOSK; sleep 1; ok "the clock app doesn't take them: the kiosk stays" "$(stay state | cut -d, -f1) $(locked)" "on LOCKED"
    ok "and hers are on" "$(timers "" | python3 -c 'import json,sys; print(sum(1 for i in json.load(sys.stdin)["timers"]["items"] if not i.get("off")))')" 2; ok "with Android too" "$(hers)" 4
    hold_owl; until_top $LEAVE; tap "Stop using"; sleep 1; tap "Move them"; yes "the clock app opens" until_top $clock/com.android.deskclock.DeskClock 12; sleep 2
    ok "the kiosk is off" "$(stay state | cut -d, -f1) $(locked)" "off NONE"; ok "none of hers" "$(hers)" 0
    n=$(adb shell settings get system next_alarm_formatted | tr -d '\r' | grep -cE '(6:30|8:15)'); ok "the phone's clock has the next one" "$n" 1; begin
}
t_crash() {     # her process dies: back within 5 s
    begin; local s; s=$(date +%s%N); kill_her; sleep .3; until_top $KIOSK; until_up; s=$((($(date +%s%N) - s) / 1000000)); yes "back after a crash ($s ms)" test $s -lt 5000; sleep 1; ok "locked" "$(locked)" LOCKED
}
t_offline() {   # no Wi-Fi: the alarm doesn't care
    begin; clear_all; adb shell "svc wifi disable; svc data disable"; sleep 2; ok "no network" "$(adb shell ping -c1 -W1 10.0.2.2 2>&1 | grep -c ' 0% packet loss')" 0
    timers "in 3" >/dev/null; yes "rings without Wi-Fi" until_log "built-in sound on" 9; ok "it's really playing" "$(sounding)" 1; clear_all; adb shell "svc wifi enable; svc data enable"
}
t_restart() {   # a restart in the middle of a break too: she comes up by herself
    begin; local s=$SECONDS; adb reboot; sleep 4; adb wait-for-device; adb root >/dev/null; adb wait-for-device; adb forward tcp:8370 tcp:8370 >/dev/null; until_up 80; until_top $KIOSK 20; s=$((SECONDS - s))
    yes "up again after a restart ($s s)" test $s -lt 60; sleep 2; ok "locked" "$(locked)" LOCKED
}
[ "$(stay state | grep -c 'has the phone')" = 1 ] || { echo "the virtual phone isn't hers: tools/stay setup" >&2; exit 1; }
for t in ${*:-on off break leave move crash offline restart}; do echo "== $t"; t_$t; done
[ $FAILED = 0 ] && echo "all good" || { echo "$FAILED failed"; exit 1; }
