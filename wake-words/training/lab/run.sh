#!/usr/bin/env bash
# The microWakeWord training job, run inside the NAS container (see ../nas-train.sh) with the lab dataset at /lab:
#   /lab/recipe          this directory
#   /lab/tools           microWakeWord (TaterTotterson fork @ 8598880) and piper-sample-generator 3.1.0 (@ ded9350)
#                        with models/en_US-libritts_r-medium.pt (904 LibriTTS-R speakers)
#   /lab/data            negative_datasets/{speech,dinner_party,no_speech,dinner_party_eval}, audioset_16k, fma_16k,
#                        mit_rirs_16k: the standard microWakeWord sets (non-commercial use only, see README)
#   /lab/work/<word>     generated clips, features, the trained model    /lab/out/<word>  the deliverable
# Every step is skipped when its output exists, so a stopped job resumes. GPU only for sample generation.
set -euo pipefail
WORD_CONFIG=${WORD_CONFIG:-/lab/recipe/hey_nyx.env}
# shellcheck source=hey_nyx.env
source "$WORD_CONFIG"
W=/lab/work/$WORD_ID; OUT=/lab/out/$WORD_ID; LOG=/lab/logs; mkdir -p "$W" "$OUT" "$LOG"
exec > >(tee -a "$LOG/$WORD_ID.log") 2>&1
stamp() { echo "=== $(date -u +%FT%TZ) $*"; }
stamp "start $WORD_ID ($WORD_LABEL) on $(nproc) CPUs"

# --- environment (cached in /lab/venv) ---
export UV_CACHE_DIR=/lab/cache/uv PIP_CACHE_DIR=/lab/cache/pip HF_HOME=/lab/cache/hf
if [ ! -f /lab/venv/.ok ]; then
  stamp "venv"
  apt-get update -qq && apt-get install -y -qq --no-install-recommends espeak-ng libsndfile1 >/dev/null || true
  uv venv -q -p 3.12 /lab/venv
  VIRTUAL_ENV=/lab/venv uv pip install -q --index-url https://download.pytorch.org/whl/cu128 torch==2.8.0 torchaudio==2.8.0
  VIRTUAL_ENV=/lab/venv uv pip install -q "tensorflow-cpu==2.20.0" "piper-tts==1.3.0" "numpy<2.3" scipy soundfile \
      "audiomentations==0.40.0" mmap_ninja pymicro-features webrtcvad-wheels ai-edge-litert pyyaml datasets \
      "git+https://github.com/whatsnowplaying/audio-metadata@d4ebb238e6a401bb1a5aaaac60c9e2b3cb30929f"
  VIRTUAL_ENV=/lab/venv uv pip install -q --no-deps -e /lab/tools/microWakeWord
  touch /lab/venv/.ok
fi
PY=/lab/venv/bin/python
GEN=/lab/tools/piper-sample-generator/generate_samples.py
GENMODEL=/lab/tools/piper-sample-generator/models/en_US-libritts_r-medium.pt
$PY -c "import torch; print('torch', torch.__version__, 'cuda', torch.cuda.is_available())"

gen() {  # gen <text> <count> <outdir>: varied speed/noise/speaker mixes; batch kept small for the shared GPU
  [ -f "$3/.ok" ] && return
  mkdir -p "$3"
  PYTORCH_CUDA_ALLOC_CONF=expandable_segments:True $PY "$GEN" "$1" --model "$GENMODEL" --max-samples "$2" \
    --batch-size 25 --slerp-weights 0.3 0.5 0.7 --length-scales 0.8 0.9 1.0 1.1 1.25 \
    --noise-scales 0.6 0.75 0.9 1.0 --noise-scale-ws 0.6 0.8 1.0 --output-dir "$3"
  touch "$3/.ok"
}

# --- 1. synthetic samples ---
stamp "generate positives"
per=$(( POSITIVE_SAMPLES / ${#POSITIVES[@]} ))
for i in "${!POSITIVES[@]}"; do gen "${POSITIVES[$i]}" "$per" "$W/positive/$i"; done
stamp "generate near-miss negatives"
for i in "${!NEGATIVES[@]}"; do gen "${NEGATIVES[$i]}" "$NEGATIVE_SAMPLES_EACH" "$W/near_miss/$i"; done

# --- 2. augmentation -> spectrogram features (RaggedMmap) ---
stamp "augment"
$PY /lab/recipe/augment.py --clips "$W/positive" --out "$W/features/positive" --data /lab/data
$PY /lab/recipe/augment.py --clips "$W/near_miss" --out "$W/features/near_miss" --data /lab/data

# --- 3. train ---
stamp "train ($TRAINING_STEPS steps)"
$PY /lab/recipe/make_config.py --work "$W" --data /lab/data --steps "$TRAINING_STEPS" > "$W/training_parameters.yaml"
if [ ! -f "$W/model/tflite_stream_state_internal_quant/stream_state_internal_quant.tflite" ]; then
  (cd "$W" && $PY -m microwakeword.model_train_eval --training_config="$W/training_parameters.yaml" \
    --train 1 --restore_checkpoint 1 --test_tf_nonstreaming 0 --test_tflite_nonstreaming 0 \
    --test_tflite_nonstreaming_quantized 0 --test_tflite_streaming 0 --test_tflite_streaming_quantized 1 \
    --use_weights best_weights \
    mixednet --pointwise_filters "64,64,64,64" --repeat_in_block "1,1,1,1" \
    --mixconv_kernel_sizes '[5], [7,11], [9,15], [23]' --residual_connection "0,0,0,0" \
    --first_conv_filters 32 --first_conv_kernel_size 5 --stride 3) 2>&1 | tee "$LOG/$WORD_ID-train.log"
fi

# --- 4. export: the .tflite and its manifest (cutoff from the streaming test) ---
stamp "export"
$PY /lab/recipe/export.py --work "$W" --out "$OUT" --id "$WORD_ID" --label "$WORD_LABEL" --log "$LOG/$WORD_ID-train.log"
chown -R 950:950 /lab/out /lab/logs 2>/dev/null || true
chmod -R a+rX /lab/out /lab/logs
stamp "done: $OUT"
