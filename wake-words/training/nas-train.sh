#!/usr/bin/env bash
# Train a microWakeWord model on the NAS (TrueNAS, Ryzen 7 2700X, RTX 5070 shared with the Owl Router and the house
# voice) as a one-shot TrueNAS custom app "wake-word-lab". Run from WiseOwl, which keeps the datasets on disk in
# ~/microwakeword-data (85 GB; WiseOwl itself has no RAM to spare for training next to Qwen4).
#
#   nas-train.sh stage     create the lab dataset and copy ~31 GB of training data, the tools and this recipe
#   nas-train.sh start     (re)create the app; it runs lab/run.sh and exits when the model is written
#   nas-train.sh status    app state and the last lines of the job log
#   nas-train.sh fetch     copy the model, manifest and test table to wake-words/<id>/ in this repo
#   nas-train.sh remove    delete the app (the lab dataset and its cache stay, so a re-run starts warm)
#
# The job uses the GPU only to synthesize samples (batch 25, ~1-2 GB; the card has ~2.9 GB to spare with the router
# and the house voice loaded); augmentation and training run on up to 14 CPU threads in at most 9 GB of RAM.
set -euo pipefail
cd "$(dirname "$0")"
NAS=${NAS:-truenas_admin@192.168.1.240}
DS=TheOwlsNest/Applications/wake-word-lab
DIR=/mnt/$DS
GPU=GPU-cb0919a5-cd8b-8754-3fcc-489a1e3b4e35   # the RTX 5070 (same id as nas/house-voice/deploy.sh in owlhouse)
SRC=${MWW_DATA:-$HOME/microwakeword-data}
WORD=${WORD:-hey_nyx}
APP=wake-word-lab

case "${1:-}" in
stage)
  ssh -o BatchMode=yes "$NAS" "bash -s" <<EOF
set -e
midclt call pool.dataset.query '[["id","=","$DS"]]' '{"select":["id"]}' | grep -q wake-word-lab \
  || midclt call pool.dataset.create '{"name":"$DS","share_type":"GENERIC"}' >/dev/null
midclt call -j filesystem.chown "{\"path\":\"$DIR\",\"uid\":\$(id -u),\"gid\":\$(id -g)}" >/dev/null 2>&1
mkdir -p $DIR/data $DIR/tools $DIR/recipe
EOF
  for d in negative_datasets audioset_16k fma_16k mit_rirs_16k; do
    rsync -a --info=progress2 "$SRC/training_datasets/$d" "$NAS:$DIR/data/"
  done
  rsync -a --info=progress2 "$SRC/tools/microWakeWord" "$SRC/tools/piper-sample-generator" "$NAS:$DIR/tools/"
  rsync -a lab/ "$NAS:$DIR/recipe/"
  ;;
start)
  rsync -a lab/ "$NAS:$DIR/recipe/"
  ssh -o BatchMode=yes "$NAS" "bash -s" <<EOF
set -e
midclt call app.query '[["name","=","$APP"]]' '{"select":["name"]}' | grep -q $APP && midclt call -j app.delete $APP >/dev/null 2>&1 || true
python3 - <<'PY' > /tmp/$APP.json
import json
compose = """services:
  lab:
    image: ghcr.io/astral-sh/uv:python3.12-bookworm
    entrypoint: ["bash", "/lab/recipe/run.sh"]
    volumes:
      - $DIR:/lab
    environment:
      WORD_CONFIG: /lab/recipe/$WORD.env
      NVIDIA_VISIBLE_DEVICES: $GPU
      NVIDIA_DRIVER_CAPABILITIES: compute,utility
    deploy:
      resources:
        limits:
          cpus: "14"
          memory: 9G
        reservations:
          devices:
            - driver: nvidia
              device_ids: ["$GPU"]
              capabilities: [gpu]
    restart: "no"
"""
print(json.dumps({"app_name": "$APP", "custom_app": True, "custom_compose_config_string": compose}))
PY
midclt call -j app.create "\$(cat /tmp/$APP.json)" >/dev/null 2>&1 && echo "$APP started"
EOF
  ;;
status)
  ssh -o BatchMode=yes "$NAS" "midclt call app.query '[[\"name\",\"=\",\"$APP\"]]' '{\"select\":[\"name\",\"state\"]}'; \
    tail -n 25 $DIR/logs/$WORD.log 2>/dev/null; nvidia-smi --query-gpu=memory.used,memory.total --format=csv,noheader"
  ;;
fetch)
  mkdir -p "../$WORD"
  scp -q "$NAS:$DIR/out/$WORD/$WORD.tflite" "$NAS:$DIR/out/$WORD/$WORD.json" "$NAS:$DIR/out/$WORD/$WORD.roc.txt" "../$WORD/"
  ls -la "../$WORD"
  ;;
remove)
  ssh -o BatchMode=yes "$NAS" "midclt call -j app.delete $APP >/dev/null 2>&1 && echo '$APP removed'"
  ;;
*)
  sed -n '2,14p' "$0"; exit 2 ;;
esac
