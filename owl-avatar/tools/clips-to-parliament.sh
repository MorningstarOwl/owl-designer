#!/bin/sh
# Puts her filmed pictures on parliament, in ~/.local/share/owl-avatar/clips (outside ~/owl-avatar, which install.sh --to
# replaces), then restarts her so she finds them: the animated scenes (art/clip_frames.py; the gothic ones by
# art/living_frames.py), and in moves/ her conversation moves (art/living_frames.py).
#
#   owl-avatar/tools/clips-to-parliament.sh [HOST]     default grace@192.168.1.241
#
# The frames come from ~/Desktop/Avatar-images/nyx-video/devices/parliament (CLIPS=DIR to use another) and
# ~/Desktop/Avatar-images/animation/devices/parliament (MOVES=DIR). The manifests go last, so a copy cut short leaves the
# old ones (or none) and she never looks for frames that aren't there yet.
set -e
# kB/s. At full speed this copy made the sound clock of both rooms jump: the hub is that clock. LIMIT=0 = no limit.
limit=${LIMIT:-5000}
host=${1:-grace@192.168.1.241}
src=${CLIPS:-$HOME/Desktop/Avatar-images/nyx-video/devices/parliament}
moves=${MOVES:-$HOME/Desktop/Avatar-images/animation/devices/parliament}
[ -f "$src/manifest.json" ] || { echo "no $src/manifest.json: run art/clip_frames.py first"; exit 1; }
[ -f "$moves/manifest.json" ] || { echo "no $moves/manifest.json: run art/living_frames.py first"; exit 1; }
to=.local/share/owl-avatar/clips
ssh "$host" "mkdir -p ~/$to/moves"
rsync -a --bwlimit="$limit" --delete --exclude /manifest.json --exclude /moves "$src/" "$host:$to/"
rsync -a --bwlimit="$limit" --delete --exclude /manifest.json "$moves/" "$host:$to/moves/"
rsync -a "$moves/manifest.json" "$host:$to/moves/manifest.json"
rsync -a "$src/manifest.json" "$host:$to/manifest.json"
ssh "$host" "du -sh ~/$to | cut -f1; sh ~/owl-avatar/install.sh --restart"
