#!/bin/sh
# Installs Nyx, the living room assistant's avatar, on the machine with the screen (parliament): an XDG autostart
# entry for the desktop session that runs run.sh, which keeps the app up full screen. No root needed.
#
#   install.sh                  on parliament, from this folder (~/owl-avatar)
#   install.sh --to HOST        from a desktop machine: copy this folder to HOST:~/owl-avatar, then install there;
#                               the first time, also Home Assistant's address and token from Hermes (~/.hermes/.env,
#                               HASS_URL and HASS_TOKEN) into HOST:~/.config/owl-avatar.env, for the weather
#   install.sh --restart        restart the running avatar (after new art or code)
#   install.sh --stop           stop it (until the next login or --restart)
#   install.sh --uninstall      stop it and remove the autostart entry
#
# Night dimming of the panel's backlight needs the Whisplay overlay's pwm_backlight option and a udev rule; see
# README.md ("Night").
set -e
here=$(cd "$(dirname "$0")" && pwd)
autostart="$HOME/.config/autostart/owl-avatar.desktop"
envfile="$HOME/.config/owl-avatar.env"

stop() {
    pkill -f "$here/run.sh" 2>/dev/null || true
    pkill -xf "python3 -m owl_avatar" 2>/dev/null || true
    for _ in 1 2 3 4 5 6 7 8 9 10; do          # run.sh holds a lock: wait until the old copy is gone
        pgrep -f "$here/run.sh" >/dev/null || pgrep -xf "python3 -m owl_avatar" >/dev/null || return 0
        sleep 0.5
    done
    pkill -9 -f "$here/run.sh" 2>/dev/null || true
    pkill -9 -xf "python3 -m owl_avatar" 2>/dev/null || true
}

start() {
    # the desktop session's Wayland display, when this runs over SSH
    export XDG_RUNTIME_DIR="${XDG_RUNTIME_DIR:-/run/user/$(id -u)}"
    export WAYLAND_DISPLAY="${WAYLAND_DISPLAY:-wayland-0}"
    if ! pidof labwc >/dev/null; then
        echo "no desktop session (labwc) running: the avatar starts at the next login"
        return
    fi
    setsid "$here/run.sh" </dev/null >/dev/null 2>&1 &
    echo "started (log: ~/.cache/owl-avatar/avatar.log)"
}

case "$1" in
--to)
    [ -n "$2" ] || { echo "usage: $0 --to HOST"; exit 2; }
    # slowed down (kB/s; LIMIT=0 = not): at full speed a copy to the hub makes the sound clock jump
    rsync -a --bwlimit="${LIMIT:-5000}" --delete --exclude __pycache__ --exclude '*.pyc' --exclude art/source --exclude art/frames-preview.png "$here/" "$2:owl-avatar/"
    hermes="$HOME/.hermes/.env"
    if [ -f "$hermes" ] && ! ssh "$2" "grep -q '^OWL_AVATAR_HA_TOKEN=' ~/.config/owl-avatar.env 2>/dev/null"; then
        # the token goes over SSH's stdin (never on a command line) into a file only its owner may read
        sed -n 's/^HASS_URL=/OWL_AVATAR_HA_URL=/p; s/^HASS_TOKEN=/OWL_AVATAR_HA_TOKEN=/p' "$hermes" |
            ssh "$2" 'mkdir -p ~/.config && umask 077 && touch ~/.config/owl-avatar.env &&
                      chmod 600 ~/.config/owl-avatar.env && { echo "# Home Assistant, for the weather (from Hermes)"; cat; } >>~/.config/owl-avatar.env'
        echo "Home Assistant settings copied from $hermes"
    fi
    exec ssh "$2" 'sh ~/owl-avatar/install.sh'
    ;;
--stop)
    stop; echo "stopped"; exit 0 ;;
--restart)
    stop; start; exit 0 ;;
--uninstall)
    stop; rm -f "$autostart"; echo "removed $autostart (settings in $envfile kept)"; exit 0 ;;
"") ;;
*)
    echo "unknown option $1"; exit 2 ;;
esac

if ! python3 -c "import pygame" 2>/dev/null; then
    echo "pygame is missing: sudo apt install python3-pygame"; exit 1
fi
chmod +x "$here/run.sh"
mkdir -p "$(dirname "$autostart")"
cat >"$autostart" <<EOF
[Desktop Entry]
Type=Application
Name=Owl avatar (Nyx)
Comment=The living room voice assistant's face on the Whisplay screen
Exec=$here/run.sh
X-GNOME-Autostart-enabled=true
NoDisplay=true
EOF
echo "autostart: $autostart"
if [ ! -f "$envfile" ]; then
    (umask 077; touch "$envfile")
    cat >>"$envfile" <<'EOF'
# Owl avatar settings (read by ~/owl-avatar/run.sh at start; install.sh --restart applies a change)
# night hours (local time; "off" disables the night mode)
OWL_AVATAR_NIGHT=22:00-07:00
# the engine and which voice assistant (empty = the primary, the living room's)
OWL_AVATAR_ENGINE=127.0.0.1:8362
OWL_AVATAR_SATELLITE=
# the id of this screen's block in the design: with it, the hub decides which Nyx the face belongs to (and which alarm
# block rings, and which entity carries her mood) instead of the two settings above
OWL_AVATAR_BLOCK=
# backlight levels (0..1), used only when the panel has a backlight we may write
OWL_AVATAR_DAY_BRIGHTNESS=1.0
OWL_AVATAR_NIGHT_BRIGHTNESS=0.04
# idle scenes: 1 plays scenes whose pictures aren't drawn yet, with today's frames standing in
OWL_AVATAR_PLACEHOLDERS=0
# the ribbon at the top (0 hides it); the clock, 12h or 24h
OWL_AVATAR_RIBBON=1
OWL_AVATAR_CLOCK=12h
# the weather (empty: weather.openweathermap) and "hot" from this temperature (empty: 28 °C / 82 °F)
OWL_AVATAR_WEATHER=
OWL_AVATAR_HOT=
# her mood, later: a Home Assistant entity whose state is a word such as "cozy"
OWL_AVATAR_MOOD_ENTITY=
EOF
    echo "settings: $envfile"
fi
chmod 600 "$envfile"
stop
start
