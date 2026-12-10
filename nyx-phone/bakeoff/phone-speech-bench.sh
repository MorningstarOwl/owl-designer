#!/system/bin/sh
# Run on the phone (adb shell): TTS and STT speed with sherpa-onnx 2.x on the CPU.
#   sh phone-speech-bench.sh tts   -> speech/out/<voice>-<n>.wav, timings (first sentence = what she says first)
#   sh phone-speech-bench.sh stt   -> each STT model on the shipped clip and on clips made by the tts step
# sherpa-onnx 2.x has no built-in espeak phonemizer: only voices that ship a lexicon (Kokoro multi-lang) speak.
cd /data/local/tmp/nyx || exit 1
export LD_LIBRARY_PATH=/data/local/tmp/nyx/sherpa
B=/data/local/tmp/nyx/sherpa
S=/data/local/tmp/nyx/speech
T=${THREADS:-4}
mkdir -p $S/out
ms() { echo "$EPOCHREALTIME" | awk '{printf "%d", $1 * 1000}'; }
wav_s() { # duration of a 16-bit mono wav, from its size and sample rate
    sz=$(stat -c %s "$1" 2>/dev/null || echo 0)
    sr=$(od -An -tu4 -j24 -N4 "$1" 2>/dev/null | tr -d ' ')
    awk -v s="$sz" -v r="${sr:-24000}" 'BEGIN { printf "%.2f", (s - 44) / 2 / r }'
}
K10=$S/kokoro-int8-multi-lang-v1_0
K11=$S/kokoro-int8-multi-lang-v1_1
SENTENCES="Kitchen lights are off. You're welcome, gorgeous.
Your pasta timer is set for eight minutes, so don't wander off.
It's seventy two degrees and sunny, perfect weather to steal a nap.
I don't know that one yet, but my big brain does. Give me a second.
Set a timer for ten minutes.
Turn on the living room lights.
What's the weather like tomorrow?
Wake me up at six thirty."
say() { # name, file-tag, text, kokoro dir, sid
    t0=$(ms)
    $B/sherpa-onnx-offline-tts --num-threads=$T --kokoro-model=$4/model.int8.onnx --kokoro-voices=$4/voices.bin \
        --kokoro-tokens=$4/tokens.txt --kokoro-lexicon=$4/lexicon-us-en.txt --kokoro-lang=en --sid=$5 \
        --output-filename=$S/out/$1-$2.wav "$3" >/dev/null 2>&1
    t1=$(ms)
    a=$(wav_s $S/out/$1-$2.wav)
    echo "tts $1 #$2 synth_ms=$((t1 - t0)) audio_s=$a rtf=$(awk -v w=$((t1 - t0)) -v a=$a 'BEGIN { if (a > 0) printf "%.2f", w / 1000 / a; else print "fail" }')"
}
case $1 in
tts)
    # one line in each candidate voice, to listen to
    for v in "v10-heart 3" "v10-bella 2" "v10-nicole 6" "v10-sarah 9" "v10-sky 10"; do
        set -- $v; say $1 sample "Kitchen lights are off. You're welcome, gorgeous." $K10 $2
    done
    for v in "v11-maple 0" "v11-sol 1"; do
        set -- $v; say $1 sample "Kitchen lights are off. You're welcome, gorgeous." $K11 $2
    done
    # all the sentences in one voice: timings, and test clips for STT
    n=0
    echo "$SENTENCES" | while IFS= read -r line; do
        n=$((n + 1)); say v10-heart $n "$line" $K10 3
    done ;;
stt)
    P=$S/sherpa-onnx-nemo-parakeet-tdt-0.6b-v2-int8
    MB=$S/sherpa-onnx-moonshine-base-en-quantized-2026-02-27
    MT=$S/sherpa-onnx-moonshine-tiny-en-quantized-2026-02-27
    for w in $P/test_wavs/0.wav $S/out/v10-heart-[1-8].wav; do
        for m in parakeet moonshine-base moonshine-tiny; do
            case $m in
            parakeet) args="--encoder=$P/encoder.int8.onnx --decoder=$P/decoder.int8.onnx --joiner=$P/joiner.int8.onnx --tokens=$P/tokens.txt --model-type=nemo_transducer" ;;
            moonshine-base) args="--moonshine-encoder=$MB/encoder_model.ort --moonshine-merged-decoder=$MB/decoder_model_merged.ort --tokens=$MB/tokens.txt" ;;
            moonshine-tiny) args="--moonshine-encoder=$MT/encoder_model.ort --moonshine-merged-decoder=$MT/decoder_model_merged.ort --tokens=$MT/tokens.txt" ;;
            esac
            t0=$(ms)
            out=$($B/sherpa-onnx-offline --num-threads=$T $args $w 2>&1)
            t1=$(ms)
            text=$(echo "$out" | grep -o '"text": *"[^"]*"' | head -1 | sed 's/"text": *//')
            echo "stt $m $(basename $w) audio_s=$(wav_s $w) wall_ms=$((t1 - t0)) $text"
        done
    done ;;
esac
