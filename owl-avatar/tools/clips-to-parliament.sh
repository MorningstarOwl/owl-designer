#!/bin/sh
# Puts the animated scenes' frames (art/clip_frames.py) on parliament, in ~/.local/share/owl-avatar/clips (outside
# ~/owl-avatar, which install.sh --to replaces), then restarts her so she finds them.
#
#   owl-avatar/tools/clips-to-parliament.sh [HOST]     default grace@192.168.1.241
#
# The frames come from ~/Desktop/Avatar-images/nyx-video/devices/parliament (CLIPS=DIR to use another). The manifest
# goes last, so a copy cut short leaves the old one (or none) and she never looks for frames that aren't there yet.
set -e
host=${1:-grace@192.168.1.241}
src=${CLIPS:-$HOME/Desktop/Avatar-images/nyx-video/devices/parliament}
[ -f "$src/manifest.json" ] || { echo "no $src/manifest.json: run art/clip_frames.py first"; exit 1; }
ssh "$host" 'mkdir -p ~/.local/share/owl-avatar/clips'
rsync -a --delete --exclude manifest.json "$src/" "$host:.local/share/owl-avatar/clips/"
rsync -a "$src/manifest.json" "$host:.local/share/owl-avatar/clips/manifest.json"
ssh "$host" 'du -sh ~/.local/share/owl-avatar/clips | cut -f1; sh ~/owl-avatar/install.sh --restart'
