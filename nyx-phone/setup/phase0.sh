#!/bin/bash
# Phase 0 on a freshly reset phone: install Nyx, make her the device owner, switch off what competes for the
# microphone or the screen, and set charging for life on the charger. Idempotent: run it again any time.
#
#   nyx-phone/setup/phase0.sh            # do it
#   nyx-phone/setup/phase0.sh --check    # only report
#
# Before it: the phone is reset, set up with NO Google or Samsung account, on Wi-Fi, USB debugging on and this
# computer allowed. Device ownership needs a phone with no accounts; Android refuses otherwise.
# Undo: `adb shell dpm remove-active-admin house.owl.nyx/.NyxAdminReceiver` (works because the app is
# testOnly), and `adb shell pm enable <pkg>` for anything disabled below (the list is in the log it writes).
set -uo pipefail
cd "$(dirname "$0")"
SDK=${ANDROID_HOME:-$HOME/Android/Sdk}
A=${ADB:-$SDK/platform-tools/adb}
APK=../app/build/nyx.apk
PKG=house.owl.nyx
ADMIN=$PKG/.NyxAdminReceiver
CHECK=${1:-}
LOG=$HOME/.cache/nyx-phone/phase0-$(date +%Y%m%d-%H%M%S).log
mkdir -p "$(dirname "$LOG")"

sh_() { "$A" shell "$@" 2>&1 | tr -d '\r'; }
say() { echo "$*" | tee -a "$LOG"; }

"$A" get-state >/dev/null 2>&1 || { echo "no phone on adb" >&2; exit 1; }
say "phone: $(sh_ getprop ro.product.model) $(sh_ getprop ro.build.display.id), patch $(sh_ getprop ro.build.version.security_patch)"

# Apps that hold the microphone or the wake-word DSP, pop up over the kiosk, or just aren't needed.
# Disabled for user 0 only (reversible with `pm enable`); missing ones are skipped.
DEBLOAT=(
    com.samsung.android.bixby.agent com.samsung.android.bixby.wakeup com.samsung.android.bixbyvision.framework
    com.samsung.android.visionintelligence com.samsung.systemui.bixby2 com.samsung.android.bixby.ondevice.enus
    com.google.android.googlequicksearchbox com.google.android.apps.bard com.google.android.as.oss
    com.samsung.android.app.spage com.samsung.android.arzone com.samsung.android.aremoji
    com.samsung.android.game.gamehome com.samsung.android.tvplus com.samsung.android.app.tips
    com.samsung.android.mdx com.samsung.android.smartswitchassistant com.samsung.android.kidsinstaller
    com.samsung.android.voc com.samsung.android.dynamiclock com.samsung.android.da.daagent
    com.facebook.appmanager com.facebook.services com.facebook.system com.microsoft.skydrive
    com.netflix.partner.activation com.samsung.android.app.reminder com.samsung.android.forest
)

if [ "$CHECK" != "--check" ]; then
    accounts=$(sh_ dumpsys account | grep -c "Account {")
    if ! sh_ dpm list-owners 2>/dev/null | grep -q "$PKG"; then
        [ "$accounts" -eq 0 ] || { say "the phone has $accounts account(s): remove them (or reset) first"; exit 1; }
    fi

    [ -f "$APK" ] || ../app/build.sh
    say "installing $APK"; "$A" install -r -t "$APK" 2>&1 | tee -a "$LOG"

    if sh_ dpm list-owners | grep -q "$PKG"; then
        say "already the device owner"
    else
        say "making Nyx the device owner"; sh_ dpm set-device-owner "$ADMIN" | tee -a "$LOG"
    fi

    for p in "${DEBLOAT[@]}"; do
        if sh_ pm list packages "$p" | grep -qx "package:$p"; then
            r=$(sh_ pm disable-user --user 0 "$p")
            say "disable $p: ${r:-?}"
        fi
    done

    # Charging for life on the charger: no fast charging (less heat). Battery protection is set in the UI
    # (Settings > Battery > Battery protection: On, Maximum, 80%); this only reports it. The raw setting's numbers
# changed meaning between One UI versions, so the UI is the reliable way.
    sh_ settings put system adaptive_fast_charging 0
    sh_ settings put system super_fast_charging 0
    sh_ settings put system wireless_fast_charging 0
    # Keep Nyx out of Doze and app standby; let child processes live (Android 14+ developer option).
    sh_ dumpsys deviceidle whitelist +$PKG >/dev/null
    sh_ settings put global settings_enable_monitor_phantom_procs false
    # Quiet: no notification sounds or vibration for the system; Nyx makes her own sounds later.
    sh_ settings put system notification_sound '' >/dev/null
    sh_ cmd appops set $PKG RUN_ANY_IN_BACKGROUND allow

    sh_ am broadcast -n $PKG/.DevReceiver -a $PKG.DEV --es cmd apply >/dev/null
    sh_ am start -n $PKG/.HomeActivity >/dev/null
fi

# Report
say "--- state"
say "owners: $(sh_ dpm list-owners | tr '\n' ' ')"
say "accounts: $(sh_ dumpsys account | grep -c 'Account {')"
say "battery protection: protect_battery=$(sh_ settings get global protect_battery) threshold=$(sh_ settings get global battery_protection_threshold)% (set it in Settings > Battery > Battery protection > Maximum, 80%)"
say "fast charging: adaptive=$(sh_ settings get system adaptive_fast_charging) super=$(sh_ settings get system super_fast_charging)"
say "doze whitelist: $(sh_ dumpsys deviceidle whitelist | grep -c $PKG)"
say "disabled: $(sh_ pm list packages -d | grep -cE "$(IFS='|'; echo "${DEBLOAT[*]}")") of ${#DEBLOAT[@]} listed"
ip=$(sh_ ip -4 addr show wlan0 | awk '/inet /{sub("/.*","",$2); print $2}')
say "wifi ip: ${ip:-none}"
if [ -n "$ip" ]; then
    say "health: $(curl -s -m 3 "http://$ip:8370/health" || echo unreachable)"
fi
say "log: $LOG"
