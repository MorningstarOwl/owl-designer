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
  apt-get update -qq && apt-get install -y -qq --no-install-recommends git libsndfile1 >/dev/null
  uv venv -q -p 3.12 /lab/venv
  # the versions of the house's March 2026 run (Nocturna era), torch from the CUDA 12.8 index for the RTX 5070
  VIRTUAL_ENV=/lab/venv uv pip install -q --index-url https://download.pytorch.org/whl/cu128 torch==2.9.1 torchaudio==2.9.1
  VIRTUAL_ENV=/lab/venv uv pip install -q tensorflow==2.20.0 keras==3.12.0 piper-tts==1.4.1 numpy==2.3.5 scipy==1.17.1 \
      soundfile audiomentations==0.43.1 mmap_ninja==0.8.2 pymicro-features==2.0.2 webrtcvad-wheels==2.0.14 \
      ai-edge-litert==2.1.2 pyyaml datasets==3.6.0 librosa==0.10.2.post1 \
      "git+https://github.com/whatsnowplaying/audio-metadata@d4ebb238e6a401bb1a5aaaac60c9e2b3cb30929f"
  VIRTUAL_ENV=/lab/venv uv pip install -q --no-deps -e /lab/tools/microWakeWord
  touch /lab/venv/.ok
fi
# datasets 4.x decodes audio with torchcodec (and FFmpeg); 3.6 uses soundfile, which microWakeWord's Clips needs
VIRTUAL_ENV=/lab/venv uv pip install -q datasets==3.6.0 librosa==0.10.2.post1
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
# 8 workers: each imports TensorFlow (~0.5 GB), and the app may use 9 GB; no GPU (the generator is done with it)
for set in positive near_miss; do
  CUDA_VISIBLE_DEVICES="" $PY /lab/recipe/augment.py --clips "$W/$set" --out "$W/features/$set" --data /lab/data --workers 8
done

# --- 2b. a smaller validation set ---
# The trainer loads the whole validation split into RAM as float32 (each clip 10 times, shifted by a frame) and holds
# it as a list, an array and a TensorFlow copy at once; with the dinner party ambient windows on top, the full sets
# broke the app's 9 GB at the first validation. Validate on shards 0-1 of each phrase (1,000 positive clips). The
# rest move to validation_unused/, beside the split: the trainer finds every **/*_mmap folder UNDER validation/.
VALIDATION_SHARDS=${VALIDATION_SHARDS:-2}
for set in positive near_miss; do
  V="$W/features/$set/validation"; U="$W/features/$set/validation_unused"; mkdir -p "$U"
  for d in "$V"/*_mmap.unused; do            # an earlier layout of this step
    [ -d "$d" ] || continue
    n=$(basename "$d" .unused); rm -rf "${d:?}/$n" "${U:?}/$n"; mv "$d" "$U/$n"
  done
  for d in "$V"/*_mmap; do
    [ -d "$d" ] || continue
    digit=${d%_mmap}; digit=${digit##*_}
    if [ "$digit" -ge "$VALIDATION_SHARDS" ]; then rm -rf "${U:?}/$(basename "$d")"; mv "$d" "$U/"; fi
  done
done
# ... and one ~2 h recording of the dinner party ambient set for validation (the trainer cuts it into overlapping
# float32 windows in RAM: ~0.8 GB, instead of ~3.6 GB for all 9 h). The final test uses the whole testing_ambient set.
rm -rf "${W:?}/ambient_eval/validation_ambient"
$PY /lab/recipe/trim_ambient.py --src /lab/data/negative_datasets/dinner_party_eval --dst "$W/ambient_eval" --hours 1.5

# --- 3. train ---
stamp "train ($TRAINING_STEPS steps)"
MODEL_DIR=${MODEL_DIR:-model}; BATCH_SIZE=${BATCH_SIZE:-16}
$PY /lab/recipe/make_config.py --work "$W" --data /lab/data --steps "$TRAINING_STEPS" --batch "$BATCH_SIZE" \
  --model-dir "$MODEL_DIR" > "$W/training_parameters.yaml"
if [ ! -f "$W/$MODEL_DIR/tflite_stream_state_internal_quant/stream_state_internal_quant.tflite" ]; then
  (cd "$W" && CUDA_VISIBLE_DEVICES="" $PY -m microwakeword.model_train_eval --training_config="$W/training_parameters.yaml" \
    --train 1 --restore_checkpoint 1 --test_tf_nonstreaming 0 --test_tflite_nonstreaming 0 \
    --test_tflite_nonstreaming_quantized 0 --test_tflite_streaming 0 --test_tflite_streaming_quantized 1 \
    --use_weights best_weights \
    mixednet --pointwise_filters "64,64,64,64" --repeat_in_block "1,1,1,1" \
    --mixconv_kernel_sizes '[5], [7,11], [9,15], [23]' --residual_connection "0,0,0,0" \
    --first_conv_filters 32 --first_conv_kernel_size 5 --stride 3) 2>&1 | tee "$LOG/$WORD_ID-$MODEL_DIR-train.log"
fi

# --- 4. export: the .tflite and its manifest (cutoff from the streaming test) ---
stamp "export"
$PY /lab/recipe/export.py --work "$W" --out "$OUT" --id "$WORD_ID" --label "$WORD_LABEL" --log "$LOG/$WORD_ID-$MODEL_DIR-train.log" --model-dir "$MODEL_DIR"
chown -R 950:950 /lab/out /lab/logs 2>/dev/null || true
chmod -R a+rX /lab/out /lab/logs
stamp "done: $OUT"
