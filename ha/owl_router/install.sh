#!/usr/bin/env bash
# Deploy Owl Router v2 (the room layer) to Home Assistant.
#
#   ha/owl_router/install.sh                 deploy, then restart HA core (~1 min)
#   ha/owl_router/install.sh --no-restart    deploy only (HA picks it up on its next restart)
#   ha/owl_router/install.sh --check         show what would change; write nothing
#   ha/owl_router/install.sh --rollback      restore the last backup and restart
#
# The room rules are NOT copied from this directory: `room.py` here is a symlink to ../../nyx/room.py, and the deploy
# copies that file, so there is exactly one copy of the rules in the house.
#
# Backups live in /config/owl_router.bak-<stamp> — deliberately outside custom_components/, where a stray copy with a
# manifest.json would be loaded as a second integration with the same domain.
set -euo pipefail

HA="${HA:-root@192.168.1.172}"
DEST=/config/custom_components/owl_router
HERE=$(cd "$(dirname "$0")" && pwd)
REPO=$(cd "$HERE/../.." && pwd)
STAMP=$(date -u +%Y%m%dT%H%M%SZ)
FILES=(__init__.py config_flow.py const.py conversation.py manifest.json services.yaml)

say() { printf '%s\n' "$*"; }
die() { printf 'install: %s\n' "$*" >&2; exit 1; }

ssh -o BatchMode=yes -o ConnectTimeout=8 "$HA" true 2>/dev/null || die "cannot ssh to $HA"

case "${1:-}" in
  --check)
    tmp=$(mktemp -d); trap 'rm -rf "$tmp"' EXIT
    for f in "${FILES[@]}" room.py; do
      scp -q "$HA:$DEST/$f" "$tmp/$f" 2>/dev/null || : > "$tmp/$f"
    done
    rc=0
    for f in "${FILES[@]}"; do diff -u "$tmp/$f" "$HERE/$f" || rc=1; done
    diff -u "$tmp/room.py" "$REPO/nyx/room.py" || rc=1
    [ "$rc" -eq 0 ] && say "up to date: $HA:$DEST" || say "(differences above)"
    ;;
  --rollback)
    b=$(ssh "$HA" 'ls -d /config/owl_router.bak-* 2>/dev/null | sort | tail -1') || die "no backup found"
    [ -n "$b" ] || die "no backup found"
    say "restoring $b"
    ssh "$HA" "rm -rf $DEST && cp -a $b $DEST"
    ssh "$HA" "ha core restart" || die "restored, but the restart failed"
    ;;
  *)
    ssh "$HA" "mkdir -p /config/owl_router.bak-$STAMP && cp -a $DEST/. /config/owl_router.bak-$STAMP/"
    for f in "${FILES[@]}"; do scp -q "$HERE/$f" "$HA:$DEST/$f"; done
    scp -q "$REPO/nyx/room.py" "$HA:$DEST/room.py"
    say "deployed to $HA:$DEST (backup: /config/owl_router.bak-$STAMP)"
    if [ "${1:-}" != "--no-restart" ]; then
      say "restarting Home Assistant core (this takes about a minute)…"
      ssh "$HA" "ha core restart"
    fi
    ;;
esac
