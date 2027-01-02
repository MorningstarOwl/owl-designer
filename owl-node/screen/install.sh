#!/bin/bash
# The programs the Screen block shows, on the machine whose HDMI goes to the TV. Run it there, as the user whose desktop is on that
# screen (not root). Running it again updates it; the sign-in and the settings in ~/.config/owl-screen/env stay.
#   ./install.sh --name "Living room TV" [--jellyfin http://nas:30013] [--sink media-machine] [--get]
#   ./install.sh --remove
# --get installs what is missing (mpv, Moonlight, ...) with apt, after asking. The designer's "Add a machine" line does all of this by itself.
set -euo pipefail
here="$(cd "$(dirname "$0")" && pwd)"
conf="$HOME/.config/owl-screen" units="$HOME/.config/systemd/user" venv="$HOME/.local/share/owl-screen/venv"
name="" url="" sink=screen remove="" get="" wl="" state="${OWL_STATE:-/var/lib/owl-node}"
while [ $# -gt 0 ]; do case "$1" in
    --name) name="$2"; shift 2 ;; --jellyfin) url="$2"; shift 2 ;; --sink) sink="$2"; shift 2 ;; --remove) remove=1; shift ;; --get) get=1; shift ;;
    *) sed -n 2,7p "$0"; exit 2 ;;
esac; done
# what is set up here, for the node's status (owlnode/dsp/hdmi.py): the designer offers this TV when there is one
tell() { if [ -n "$1" ]; then printf '%s\n' "$1" | { tee "$state/screen.json" 2>/dev/null || sudo tee "$state/screen.json"; } >/dev/null
         else rm -f "$state/screen.json" 2>/dev/null || sudo rm -f "$state/screen.json"; fi; }
ask() { # the keyboard, also when this was started from `curl | bash`; without one: no
    local a; { : </dev/tty; } 2>/dev/null || return 1
    read -r -p "owl: $1 [Y/n] " a </dev/tty || return 1
    [[ "${a:-y}" =~ ^[Yy] ]]; }
[ "$(id -u)" != 0 ] || { echo "run this as the desktop's user, not as root"; exit 1; }
export XDG_RUNTIME_DIR="${XDG_RUNTIME_DIR:-/run/user/$(id -u)}"
if [ -n "$remove" ]; then
    systemctl --user stop owl-screen-jellyfin.service owl-screen-phone.service 'owl-screen-computer@*' 'owl-screen-stream@*' 'owl-screen-popup@*' 'owl-screen-relay@*' || true
    systemctl --user disable owl-screen-sound.service || true
    rm -f "$units"/owl-screen-{jellyfin,phone,sound,computer@,stream@,popup@,relay@}.service "$HOME/.local/bin"/owl-screen-{signin,computer,stream}
    rm -rf "$HOME/.local/share/owl-screen"
    systemctl --user daemon-reload
    [ ! -e "$state/screen.json" ] || tell ""
    echo "Removed. The sign-in and settings are still in $conf."; exit 0
fi
if [ -f "$conf/env" ]; then . "$conf/env"; name="${name:-$SCREEN_NAME}" url="${url:-$JELLYFIN_URL}" sink="$PULSE_SINK" wl="$WAYLAND_DISPLAY"; fi
[ -n "$name" ] || { sed -n 2,7p "$0"; exit 2; }
# the desktop that is on the screen now; kept from the last time when there is none at the moment
if [ -z "$wl" ]; then for w in "$XDG_RUNTIME_DIR"/wayland-*; do [ -S "$w" ] && { wl="${w##*/}"; break; }; done; fi
[[ "$name" =~ ^[A-Za-z0-9\ ._\'-]{1,40}$ && ( -z "$url" || "$url" =~ ^https?://[A-Za-z0-9.:/_-]+$ ) && "$sink" =~ ^[a-z0-9-]{1,30}$ ]] || { echo "odd name, address or sink"; exit 1; }
missing=(); command -v mpv >/dev/null || missing+=(mpv); python3 -c 'import gi' 2>/dev/null || missing+=(python3-gi)
[ -z "$url" ] || python3 -c 'import venv, ensurepip' 2>/dev/null || missing+=(python3-venv)
if [ ${#missing[@]} != 0 ]; then
    [ -n "$get" ] && ask "The TV needs ${missing[*]} from your system's own packages. Install?" || { echo "First: sudo apt install --no-install-recommends ${missing[*]}"; exit 1; }
    sudo apt-get update -qq || true
    sudo DEBIAN_FRONTEND=noninteractive apt-get install -y -q --no-install-recommends "${missing[@]}" >/dev/null || { echo "installing ${missing[*]} failed"; exit 1; }
fi

# Moonlight shows the computers. Debian has no package of it; its makers keep one for the Raspberry Pi, signed with the key next to this script.
list=/etc/apt/sources.list.d/moonlight-qt.list ring=/usr/share/keyrings/moonlight-game-streaming-moonlight-qt-archive-keyring.gpg
moonlight() {
    local from="your system's own packages" code
    if ! apt-cache policy moonlight-qt 2>/dev/null | grep -qE 'Candidate: *[0-9]'; then
        grep -qs "Raspberry Pi" /proc/device-tree/model || return 1
        code=$(. /etc/os-release; echo "${VERSION_CODENAME:-}"); [[ "$code" =~ ^[a-z]+$ ]] || return 1
        from="its makers' own package source (dl.cloudsmith.io)"
    fi
    ask "Showing computers on this TV needs Moonlight, from $from. Install?" || return 1
    if [ -n "${code:-}" ]; then
        sudo install -m 644 "$here/moonlight-qt.gpg" "$ring"
        echo "deb [signed-by=$ring] https://dl.cloudsmith.io/public/moonlight-game-streaming/moonlight-qt/deb/raspbian $code main" | sudo tee "$list" >/dev/null
        sudo apt-get update -qq || true
    fi
    sudo DEBIAN_FRONTEND=noninteractive apt-get install -y -q --no-install-recommends moonlight-qt >/dev/null && return
    [ -z "${code:-}" ] || sudo rm -f "$list" "$ring"            # nothing there for this system: leave no source behind that fails
    return 1
}
[ -z "$get" ] || command -v moonlight-qt >/dev/null || moonlight || true

mkdir -p "$conf/jellyfin" "$units" "$HOME/.local/bin" "$HOME/.local/share/owl-screen"
chmod 700 "$conf" "$conf/jellyfin"
if [ -n "$url" ]; then
    # its own packages at fixed versions and hashes; the system's only for PyGObject (how it says what it is playing)
    [ -x "$venv/bin/python" ] || python3 -m venv --system-site-packages "$venv"
    "$venv/bin/pip" install -q --disable-pip-version-check --ignore-installed --require-hashes --only-binary :all: --no-binary jellyfin-mpv-shim,jellyfin-apiclient-python,python-mpv,python-mpv-jsonipc -r "$here/requirements.txt"
fi
printf 'SCREEN_NAME="%s"\nJELLYFIN_URL="%s"\nPULSE_SINK=%s\nWAYLAND_DISPLAY=%s\n%s' "$name" "$url" "$sink" "${wl:-wayland-0}" "${PHONE_PICTURE_DELAY_MS:+PHONE_PICTURE_DELAY_MS=$PHONE_PICTURE_DELAY_MS
}" >"$conf/env"
# our settings over whatever the player wrote there itself (its id must stay, or Jellyfin sees a new device each time)
python3 - "$conf/jellyfin/conf.json" "$here/jellyfin.json" "$name" <<'PY'
import json, os, sys
f, ours, name = sys.argv[1:]
c = json.load(open(f)) if os.path.exists(f) else {}
c.update(json.load(open(ours)), player_name=name)
open(f + ".new", "w").write(json.dumps(c, indent=4)); os.replace(f + ".new", f)
PY
install -m 644 "$here/mpv.conf" "$conf/jellyfin/mpv.conf"
install -m 644 "$here"/owl-screen-{phone,sound,computer@,stream@,popup@,relay@}.service "$units/"
[ -z "$url" ] || install -m 644 "$here/owl-screen-jellyfin.service" "$units/"
install -m 644 "$here/phone.py" "$HOME/.local/share/owl-screen/"
install -m 755 "$here"/owl-screen-{signin,computer,stream} "$HOME/.local/bin/"
# the units keep to processors 2 and 3, away from the sound (a Raspberry Pi has four); a machine without those could not start them
[ "$(getconf _NPROCESSORS_ONLN)" -ge 4 ] || sed -i '/^CPUAffinity=/d' "$units"/owl-screen-{phone,jellyfin,computer@,stream@,popup@,relay@}.service 2>/dev/null || true
systemctl --user daemon-reload
systemctl --user enable --now --quiet owl-screen-sound.service
echo "Installed as \"$name\", sound into the sink \"$sink\"."
moon=false keys=false films=false
command -v moonlight-qt >/dev/null && moon=true || echo "No Moonlight here: Computer blocks can't be shown until it is installed (https://moonlight-stream.org) and paired with them."
[ -r /etc/owl-node/cast.key ] && keys=true || echo "No /etc/owl-node/cast.key that you can read: phones can't cast their screen here until there is one (see the Nyx cast block)."
if [ -n "$url" ]; then
    films=true
    grep -qs AccessToken "$conf/jellyfin/users.json" || echo "Next: owl-screen-signin   (shows a code to type into the Jellyfin app)"
fi
[ ! -d "$state" ] || tell "{\"sink\": \"$sink\", \"moonlight\": $moon, \"phones\": $keys, \"jellyfin\": $films}"
