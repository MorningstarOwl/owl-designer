#!/bin/bash
# Fetch the prebuilt native pieces and models Nyx's voice loop uses, check their sha256, and put the libraries
# the app ships into app/jni/arm64-v8a/ (stripped; not in git). Models stay on WiseOwl's disk under
# ~/models/nyx-phone/ and go to the phone with `tools/nyx push` (see `fetch.sh models`).
#
#   native/fetch.sh            download what's missing, unpack, strip, copy the libraries into app/jni/arm64-v8a/
#   native/fetch.sh models     print the `tools/nyx push` lines for the models
#
# Everything lands on disk (never tmpfs /tmp: WiseOwl has little RAM to spare next to its resident model).
set -euo pipefail
HERE=$(cd "$(dirname "$0")" && pwd)
APP=$HERE/../app
STORE=${NYX_MODELS:-$HOME/models/nyx-phone}
NDK=${ANDROID_NDK:-$(ls -d "${ANDROID_HOME:-$HOME/Android/Sdk}"/ndk/* 2>/dev/null | sort -V | tail -1)}
STRIP=$NDK/toolchains/llvm/prebuilt/linux-x86_64/bin/llvm-strip
JNI=$APP/jni/arm64-v8a

# name | url | sha256 | where in $STORE
ITEMS=(
"llama.cpp b13132 (Snapdragon: CPU + Hexagon NPU)|https://github.com/ggml-org/llama.cpp/releases/download/b13132/llama-b13132-bin-android-arm64-snapdragon.tar.gz|023344fd27a2fd9bf3bdf3d30dcef5b6e89effeb1e8b0e4983257f83b853c3fd|llama.cpp-snapdragon"
"sherpa-onnx 2.0.4 Android JNI (VAD, STT, TTS)|https://github.com/k2-fsa/sherpa-onnx/releases/download/v2.0.4/sherpa-onnx-v2.0.4-android.tar.bz2|f173fd0253aba5a2258816a72dc2789e34f9a7ac27d29994e347adb9bdfe7305|sherpa-onnx-jni"
"Silero VAD v5|https://github.com/k2-fsa/sherpa-onnx/releases/download/asr-models/silero_vad_v5.onnx|6b99cbfd39246b6706f98ec13c7c50c6b299181f2474fa05cbc8046acc274396|stt"
"Qwen3.5-2B Q4_0 (the everyday brain)|https://huggingface.co/unsloth/Qwen3.5-2B-GGUF/resolve/main/Qwen3.5-2B-Q4_0.gguf|cd70221bebaee0503e0f6717e174250cd7825aa88438b3aabec9ad55731d9bb1|qwen3.5-2b-q4_0"
)

fetch() {  # url sha dir -> path
    local url=$1 sha=$2 dir=$STORE/$3 f
    f=$dir/$(basename "$url")
    mkdir -p "$dir"
    if [ ! -f "$f" ] || [ "$(sha256sum "$f" | cut -d' ' -f1)" != "$sha" ]; then
        echo "downloading $(basename "$f")" >&2
        curl -fL --retry 3 -o "$f.part" "$url"
        mv "$f.part" "$f"
    fi
    [ "$(sha256sum "$f" | cut -d' ' -f1)" = "$sha" ] || { echo "sha256 mismatch: $f" >&2; exit 1; }
    echo "$f"
}

case ${1:-libs} in
models)
    item() { fetch "$(cut -d'|' -f2 <<<"$1")" "$(cut -d'|' -f3 <<<"$1")" "$(cut -d'|' -f4 <<<"$1")"; }
    echo "nyx-phone/tools/nyx push $(item "${ITEMS[2]}") models/vad/silero_vad_v5.onnx"
    echo "nyx-phone/tools/nyx push $(item "${ITEMS[3]}") models/llm/qwen3.5-2b-q4_0.gguf"
    ;;
libs)
    [ -x "$STRIP" ] || { echo "no NDK llvm-strip at $STRIP" >&2; exit 1; }
    for it in "${ITEMS[@]}"; do
        IFS='|' read -r name url sha dir <<<"$it"
        echo "ok  $name: $(fetch "$url" "$sha" "$dir")"
    done
    # llama.cpp: llama-server and the libraries it needs. Its registry links every backend, so OpenCL and RPC ship
    # too (unused). The Hexagon DSP half (libggml-htp-v73.so, the 8 Gen 2's v73) is copied as is, not stripped.
    tgz=$STORE/llama.cpp-snapdragon/llama-b13132-bin-android-arm64-snapdragon.tar.gz
    x=$STORE/x-llama.cpp-snapdragon
    [ -d "$x/llama-b13132/lib" ] || { mkdir -p "$x" && tar xzf "$tgz" -C "$x"; }
    L=$x/llama-b13132
    mkdir -p "$JNI"
    for f in libllama-server-impl.so libllama-common.so libmtmd.so libllama.so libggml.so libggml-base.so \
             libggml-cpu.so libggml-hexagon.so libggml-opencl.so libggml-rpc.so; do
        "$STRIP" --strip-unneeded -o "$JNI/$f" "$L/lib/$f"
    done
    cp "$L/lib/libggml-htp-v73.so" "$JNI/"
    # Android only extracts lib*.so from an APK, and only lets an app execute what it extracted.
    "$STRIP" --strip-unneeded -o "$JNI/libllama-server.so" "$L/bin/llama-server"
    # sherpa-onnx: the JNI library and onnxruntime (the Java side is in app/src/com/k2fsa/sherpa/onnx)
    x=$STORE/x-sherpa-android
    [ -f "$x/jniLibs/arm64-v8a/libsherpa-onnx-jni.so" ] || { mkdir -p "$x" && tar xjf \
        "$STORE/sherpa-onnx-jni/sherpa-onnx-v2.0.4-android.tar.bz2" -C "$x"; }
    for f in libsherpa-onnx-jni.so libonnxruntime.so; do
        "$STRIP" --strip-unneeded -o "$JNI/$f" "$x/jniLibs/arm64-v8a/$f"
    done
    echo "app/jni/arm64-v8a: $(du -sh "$JNI" | cut -f1)"
    ;;
*) sed -n '2,9p' "$0" | sed 's/^# \{0,1\}//'; exit 2 ;;
esac
