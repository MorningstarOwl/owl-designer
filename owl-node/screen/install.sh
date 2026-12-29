#!/bin/bash
# The programs the Screen block shows, on the machine whose HDMI goes to the TV. Run it there, as the user whose desktop is on that
# screen (not root). Running it again updates it; the sign-in and the settings in ~/.config/owl-screen/env stay.
#   ./install.sh --name "Living room TV" --jellyfin http://nas:30013 [--sink media-machine]
#   ./install.sh --remove
set -euo pipefail
here="$(cd "$(dirname "$0")" && pwd)"
conf="$HOME/.config/owl-screen" units="$HOME/.config/systemd/user" venv="$HOME/.local/share/owl-screen/venv"
name="" url="" sink=screen remove=
while [ $# -gt 0 ]; do case "$1" in
    --name) name="$2"; shift 2 ;; --jellyfin) url="$2"; shift 2 ;; --sink) sink="$2"; shift 2 ;; --remove) remove=1; shift ;;
    *) sed -n 2,6p "$0"; exit 2 ;;
esac; done
[ "$(id -u)" != 0 ] || { echo "run this as the desktop's user, not as root"; exit 1; }
export XDG_RUNTIME_DIR="${XDG_RUNTIME_DIR:-/run/user/$(id -u)}"
if [ -n "$remove" ]; then
    systemctl --user stop owl-screen-jellyfin.service owl-screen-phone.service 'owl-screen-computer@*' 'owl-screen-stream@*' 'owl-screen-popup@*' 'owl-screen-relay@*' || true
    systemctl --user disable owl-screen-sound.service || true
    rm -f "$units"/owl-screen-{jellyfin,phone,sound,computer@,stream@,popup@,relay@}.service "$HOME/.local/bin"/owl-screen-{signin,computer,stream}
    rm -rf "$HOME/.local/share/owl-screen"
    systemctl --user daemon-reload
    echo "Removed. The sign-in and settings are still in $conf."; exit 0
fi
if [ -f "$conf/env" ]; then . "$conf/env"; name="${name:-$SCREEN_NAME}" url="${url:-$JELLYFIN_URL}" sink="$PULSE_SINK"; fi
[ -n "$name" ] && [ -n "$url" ] || { sed -n 2,6p "$0"; exit 2; }
[[ "$name" =~ ^[A-Za-z0-9\ ._\'-]{1,40}$ && "$url" =~ ^https?://[A-Za-z0-9.:/_-]+$ && "$sink" =~ ^[a-z0-9-]{1,30}$ ]] || { echo "odd name, address or sink"; exit 1; }
missing=(); command -v mpv >/dev/null || missing+=(mpv); python3 -c 'import gi, venv, ensurepip' 2>/dev/null || missing+=(python3-gi python3-venv)
[ ${#missing[@]} = 0 ] || { echo "First: sudo apt install --no-install-recommends ${missing[*]}"; exit 1; }

mkdir -p "$conf/jellyfin" "$units" "$HOME/.local/bin" "$HOME/.local/share/owl-screen"
chmod 700 "$conf" "$conf/jellyfin"
# its own packages at fixed versions and hashes; the system's only for PyGObject (how it says what it is playing)
[ -x "$venv/bin/python" ] || python3 -m venv --system-site-packages "$venv"
"$venv/bin/pip" install -q --disable-pip-version-check --ignore-installed --require-hashes --only-binary :all: --no-binary jellyfin-mpv-shim,jellyfin-apiclient-python,python-mpv,python-mpv-jsonipc -r "$here/requirements.txt"
printf 'SCREEN_NAME="%s"\nJELLYFIN_URL="%s"\nPULSE_SINK=%s\nWAYLAND_DISPLAY=wayland-0\n%s' "$name" "$url" "$sink" "${PHONE_PICTURE_DELAY_MS:+PHONE_PICTURE_DELAY_MS=$PHONE_PICTURE_DELAY_MS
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
install -m 644 "$here"/owl-screen-{jellyfin,phone,sound,computer@,stream@,popup@,relay@}.service "$units/"
install -m 644 "$here/phone.py" "$HOME/.local/share/owl-screen/"
install -m 755 "$here"/owl-screen-{signin,computer,stream} "$HOME/.local/bin/"
systemctl --user daemon-reload
systemctl --user enable --now --quiet owl-screen-sound.service
echo "Installed as \"$name\", sound into the sink \"$sink\"."
command -v moonlight-qt >/dev/null || echo "No Moonlight here: Computer blocks can't be shown until it is installed (https://moonlight-stream.org) and paired with them."
[ -r /etc/owl-node/cast.key ] || echo "No /etc/owl-node/cast.key that you can read: phones can't cast their screen here until there is one (see the Phone cast block)."
grep -qs AccessToken "$conf/jellyfin/users.json" || echo "Next: owl-screen-signin   (shows a code to type into the Jellyfin app)"
