#!/bin/bash
# The alarm on a virtual phone (tests/virtual.sh): on time, when she crashes, when she can't come back, torn files.
#   NYX_KEYDIR=DIR tests/bell.sh [NAME...]     names: ontime sound crash down stop snooze hush repeat doze torn restart
set -uo pipefail
. "$(dirname "$0")/virtual.sh"
F=/data/data/house.owl.nyx/files

t_ontime() {      # ten alarms 2 s apart, each within a second, and Android knows the next one
    clear_all
    timers "in 600" >/dev/null
    yes "Android shows it as the next alarm" test -n "$(adb shell settings get system next_alarm_formatted | tr -d '\r' | grep -v null)"
    clear_all
    for i in 1 2 3 4 5 6 7 8 9 10; do timers "in $((4 + 2 * i))" >/dev/null; done
    sleep 27
    log | python3 -c '
import re,sys
due={};late=[]
for l in sys.stdin:
    t=float(l.split()[0]) if re.match(r"\s*\d+\.\d+",l) else 0
    m=re.search(r"alarm (\d+) at (\d+)",l)
    if m: due[m[1]]=int(m[2])/1000
    m=re.search(r"alarm (\d+) went off",l)
    if m and m[1] in due: late.append(t-due.pop(m[1]))
print("ok  " if len(late)==10 and max(late)<1 else "FAIL", "%d of 10 rang, the latest %.0f ms after its time" % (len(late), 1000*max(late or [9])))
sys.exit(not(len(late)==10 and max(late)<1))' || FAILED=$((FAILED+1))
    clear_all
}
t_sound() {       # no sound file, and a broken one: the built-in sound, at once
    clear_all; adb shell rm -f $F/alarm.mp3; timers "in 2" >/dev/null
    yes "built-in sound without a file" until_log "built-in sound on" 8; ok "it's really playing" "$(sounding)" 1
    clear_all; ok "quiet after Stop" "$(sounding)" 0
    adb shell "echo broken > $F/alarm.mp3; chown \$(stat -c %u:%g $F) $F/alarm.mp3; restorecon $F/alarm.mp3"; timers "in 2" >/dev/null
    yes "built-in sound when the file is broken" until_log "built-in sound on" 8; ok "it's really playing" "$(sounding)" 1
    clear_all; adb shell rm -f $F/alarm.mp3
}
t_crash() {       # she crashes while it rings: she's back by herself, and it's still one alarm
    clear_all; timers "in 2" >/dev/null; until_log "built-in sound on" 8; sleep 1; adb logcat -c; local s=$SECONDS; kill_her
    yes "she rings again after a crash" until_log "NyxTimers.*built-in sound on" 40; echo "     back after $((SECONDS - s)) s"
    sleep 12; ok "one sound, not two" "$(sounding)" 1
    until_up; clear_all; sleep 1; ok "nothing left over" "$(items)" 0; ok "quiet" "$(sounding)" 0
}
t_down() {        # she can't come back at all: the bell rings, then she returns and takes over
    clear_all; timers "in 3" >/dev/null; local s=$SECONDS; hold_down 34
    yes "the bell rings for her" until_log "bell on" 45; echo "     $((SECONDS - s - 3)) s after the alarm's time"
    yes "with its own screen" test "$(adb shell dumpsys activity activities | grep -c 'topResumedActivity.*Bell.Screen')" -ge 1
    ok "it's really playing" "$(sounding)" 1; wait
    yes "she takes over once she's back" until_log "bell off" 45; sleep 1; ok "one sound, not two" "$(sounding)" 1
    sleep 13; ok "and she keeps ringing" "$(sounding) $(timers "" | grep -c "\"ringing\": true")" "1 1"
    until_up; clear_all; sleep 1; ok "quiet after Stop" "$(sounding)" 0
}
t_stop() {        # Stop on the bell while she's down: it stays stopped when she's back
    clear_all; timers "in 3" >/dev/null; hold_down 36; until_log "bell on" 45; sleep 1.5; tap_bell 3
    yes "Stop on the bell" until_log "NyxBell.*stopped" 5; sleep 1; ok "quiet" "$(sounding)" 0; wait
    until_up; sleep 9; ok "still quiet once she's back" "$(sounding)" 0; ok "and off her list" "$(items)" 0
}
t_snooze() {      # Snooze on the bell while she's down: she keeps it
    clear_all; timers "in 3" >/dev/null; hold_down 36; until_log "bell on" 45; sleep 1.5; tap_bell 1
    yes "Snooze on the bell" until_log "NyxBell.*snoozed" 5; sleep 1; ok "quiet" "$(sounding)" 0; wait; until_up; sleep 7
    ok "she has it, in 7 to 9 minutes" "$(timers "" | python3 -c 'import json,sys,time
i=[x for x in json.load(sys.stdin)["timers"]["items"] if x["snooze"]]
print(len(i)==1 and 400 < i[0]["at"]/1000-time.time() < 545)')" True
    clear_all
}
t_torn() {        # the list is torn in half: she comes up with the one before
    clear_all; timers "in 3000" >/dev/null; timers "in 4000" >/dev/null
    adb shell "echo -n '{\"items\":[{\"id\"' > $F/timers.json"; kill_her; sleep 2; until_up
    yes "a torn list still has the first alarm" test "$(items)" -ge 1; clear_all
}
t_restart() {     # a restart: her alarms are set again, and one that comes soon after still rings
    clear_all; timers "in 4000" >/dev/null; timers "in 75" >/dev/null; local s=$SECONDS; adb reboot; sleep 5; adb wait-for-device; adb root >/dev/null; adb wait-for-device; until_up 90
    echo "     up again after $((SECONDS - s)) s"
    yes "Android has the next alarm again" test -n "$(adb shell settings get system next_alarm_formatted | tr -d '\r' | grep -v null)"
    yes "the one after the restart rings" until_log "NyxTimers.*built-in sound on" 80; ok "it's really playing" "$(sounding)" 1
    clear_all
}
t_hush() {        # "stop" to her in the first seconds after she's back, while the bell still rings
    clear_all; timers "in 3" >/dev/null; hold_down 26; yes "the bell rings" until_log "bell on" 45; wait; until_up; timers hush >/dev/null; sleep 2
    ok "quiet" "$(sounding)" 0; sleep 8; ok "and stays quiet" "$(sounding)" 0; ok "off her list" "$(items)" 0
}
t_repeat() {      # a repeating alarm stopped at the bell: on to tomorrow, and quiet once she's back
    clear_all; local sec; sec=$(adb shell date +%S | tr -d '\r'); [ $((10#$sec)) -lt 50 ] || sleep 12
    timers "alarm $(adb shell "date -d @\$((\$(date +%s)+60)) +%H:%M" | tr -d '\r') 127" >/dev/null
    sleep $((57 - 10#$(adb shell date +%S | tr -d '\r'))); hold_down 40; until_log "bell on" 45; sleep 1.5; tap_bell 3
    yes "Stop on the bell" until_log "NyxBell.*stopped" 5; wait; until_up; sleep 8; ok "quiet once she's back" "$(sounding)" 0
    ok "set for tomorrow" "$(timers "" | python3 -c 'import json,sys,time
i=json.load(sys.stdin)["timers"]["items"]; print(len(i)==1 and 23.8*3600 < i[0]["at"]/1000-time.time() < 24.2*3600)')" True
    clear_all
}
t_doze() {        # screen off, on battery, Android's deepest sleep: still on time, hers and the bell's
    clear_all; adb shell "dumpsys battery unplug; input keyevent 223; sleep 1; dumpsys deviceidle force-idle" >/dev/null
    ok "asleep" "$(adb shell dumpsys deviceidle get deep | tr -d '\r')" IDLE
    timers "in 5" >/dev/null      # after it: with an alarm this near, Android would not go that deep
    yes "rings in deep sleep" until_log "went off" 14; yes "with sound" until_log "built-in sound on" 5; clear_all
    adb shell dumpsys deviceidle force-idle >/dev/null; timers "in 3" >/dev/null; hold_down 30; yes "so does the bell" until_log "bell on" 40
    adb shell "dumpsys deviceidle unforce; dumpsys battery reset; input keyevent 224" >/dev/null; wait; until_up; sleep 7; clear_all
}
until_up || { echo "she isn't up on $SERIAL" >&2; exit 1; }
clear_all; sleep 2; ok "quiet to begin with" "$(sounding)" 0
[ -n "${KEEP_LOG:-}" ] && trap "log > $KEEP_LOG" EXIT
for t in ${*:-ontime sound crash down stop snooze hush repeat doze torn restart}; do echo "== $t"; t_$t; done
[ $FAILED = 0 ] && echo "all good" || { echo "$FAILED failed"; exit 1; }
