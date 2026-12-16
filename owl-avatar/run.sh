#!/bin/sh
# Keeps the avatar running for as long as the desktop session (labwc) lives: started by the XDG autostart entry
# that install.sh writes. One copy at a time (a lock); a crash restarts it after 3 s. Settings: ~/.config/owl-avatar.env
# (OWL_AVATAR_NIGHT=22:00-07:00 and the others in owl_avatar/app.py). Log: ~/.cache/owl-avatar/avatar.log.
dir=$(cd "$(dirname "$0")" && pwd)
state="$HOME/.cache/owl-avatar"
mkdir -p "$state"
exec 9>"$state/lock"
flock -n 9 || exit 0
if [ -f "$HOME/.config/owl-avatar.env" ]; then
    set -a
    . "$HOME/.config/owl-avatar.env"
    set +a
fi
log="$state/avatar.log"
while pidof labwc >/dev/null; do
    if [ -f "$log" ] && [ "$(stat -c %s "$log")" -gt 1000000 ]; then
        mv -f "$log" "$log.1"
    fi
    (cd "$dir" && exec python3 -m owl_avatar 9>&-) >>"$log" 2>&1
    echo "$(date +%T) owl_avatar exited ($?); restarting in 3 s" >>"$log"
    sleep 3
done
