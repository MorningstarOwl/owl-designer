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
"pymicro-features 2.0.2 source (the microWakeWord front end)|https://files.pythonhosted.org/packages/39/46/328092b4df890385594cf3d3e6015da72d77f63c58d3057276ac2353e891/pymicro_features-2.0.2.tar.gz|0d0bed7843ec78b6ced82d1a2dcddeb4fe5df61b3af80a281d0868c8e279c727|src/pmf"
"LiteRT 1.4.2 (TensorFlow Lite runtime: the wake word model)|https://dl.google.com/android/maven2/com/google/ai/edge/litert/litert/1.4.2/litert-1.4.2.aar|9b02cdf9db0a698b341b59e75c54ab8221d6304577cc43830d01024caf1fca74|litert-aar"
"LiteRT API 1.4.2 (its Java interfaces)|https://dl.google.com/android/maven2/com/google/ai/edge/litert/litert-api/1.4.2/litert-api-1.4.2.aar|66c2ba8086bd5cbf89bec2bd81c3de6c1a852312829cd55bc30c9dd26ffa357c|litert-aar"
"Qwen3.5-2B Q4_0 (the everyday brain)|https://huggingface.co/unsloth/Qwen3.5-2B-GGUF/resolve/main/Qwen3.5-2B-Q4_0.gguf|cd70221bebaee0503e0f6717e174250cd7825aa88438b3aabec9ad55731d9bb1|qwen3.5-2b-q4_0"
"Moonshine Base, quantized (speech to text)|https://github.com/k2-fsa/sherpa-onnx/releases/download/asr-models/sherpa-onnx-moonshine-base-en-quantized-2026-02-27.tar.bz2|43232c1d13013d37317163baec3135bd771a186a4356f28c889bab453bb0e891|stt"
"Kokoro v1.0 fp32 (her voice; faster than the int8 pack on the phone)|https://github.com/k2-fsa/sherpa-onnx/releases/download/tts-models/kokoro-multi-lang-v1_0.tar.bz2|60703707bc05ccd48d60e1eb723f38b07d6e474795a0b6a588d7220400e0f7a4|tts"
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
    echo "nyx-phone/tools/nyx push $(item "${ITEMS[6]}") models/llm/qwen3.5-2b-q4_0.gguf"
    m=$(item "${ITEMS[7]}"); x=$STORE/x-stt; mb=$x/$(basename "$m" .tar.bz2)
    [ -d "$mb" ] || { mkdir -p "$x"; tar -xjf "$m" -C "$x"; }
    for f in encoder_model.ort decoder_model_merged.ort tokens.txt; do
        echo "nyx-phone/tools/nyx push $mb/$f models/stt/moonshine-base/$f"
    done
    # her voice: the stock pack, our voices.bin (Heart + Xiaoyi in slot 5, tools/voice-blends.py) and the grown
    # dictionary (tools/grow-lexicon.py)
    k=$(item "${ITEMS[8]}"); x=$STORE/x-tts; kd=$x/$(basename "$k" .tar.bz2)
    [ -f "$kd/model.onnx" ] || { mkdir -p "$x"; tar -xjf "$k" -C "$x"; }
    lab=$STORE/kokoro-lab
    [ -f "$lab/voices.bin" ] || "$HERE/../tools/voice-blends.py" >&2
    [ -f "$lab/lexicon-nyx.txt" ] || "$HERE/../tools/grow-lexicon.py" "$kd" "$lab/lexicon-nyx.txt" >&2
    echo "nyx-phone/tools/nyx push $kd/model.onnx models/tts/kokoro/model.fp32.onnx"
    for f in tokens.txt lexicon-us-en.txt; do echo "nyx-phone/tools/nyx push $kd/$f models/tts/kokoro/$f"; done
    for f in voices.bin lexicon-nyx.txt; do echo "nyx-phone/tools/nyx push $lab/$f models/tts/kokoro/$f"; done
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
    # the wake word's front end: pymicro-features' sources (TFLM microfrontend + kissfft) and native/wake/nyxwake.cc,
    # compiled one file at a time (tiny; fine on WiseOwl). libwakefeat.so is a command-line tool (tests only).
    x=$STORE/src/pmf/pymicro_features-2.0.2
    [ -d "$x" ] || tar xzf "$STORE/src/pmf/pymicro_features-2.0.2.tar.gz" -C "$STORE/src/pmf"
    CXX=$NDK/toolchains/llvm/prebuilt/linux-x86_64/bin/aarch64-linux-android33-clang++
    o=$STORE/obj-wake && rm -rf "$o" && mkdir -p "$o"
    F=$x/tensorflow/lite/experimental/microfrontend/lib
    for c in $F/{kiss_fft_int16,fft,fft_util,filterbank,filterbank_util,frontend,frontend_util,log_lut,log_scale}.cc \
             $F/{log_scale_util,noise_reduction,noise_reduction_util,pcan_gain_control,pcan_gain_control_util}.cc \
             $F/{window,window_util}.cc $x/kissfft/kiss_fft.cc $x/kissfft/tools/kiss_fftr.cc; do
        "$CXX" -O2 -fPIC -ffp-contract=off -DFIXED_POINT=16 -I"$x" -I"$x/kissfft" -c "$c" -o "$o/$(basename "$c" .cc).o"
    done
    "$CXX" -O2 -fPIC -ffp-contract=off -DFIXED_POINT=16 -I"$x" -c "$HERE/wake/nyxwake.cc" -o "$o/nyxwake.o"
    "$CXX" -O2 -fPIC -ffp-contract=off -DFIXED_POINT=16 -DWAKEFEAT_MAIN -I"$x" -c "$HERE/wake/nyxwake.cc" -o "$o/wakefeat.o"
    lib=$(ls "$o"/*.o | grep -v -e nyxwake.o -e wakefeat.o)
    "$CXX" -shared -static-libstdc++ -Wl,-z,max-page-size=16384 -o "$JNI/libnyxwake.so" "$o/nyxwake.o" $lib -llog
    "$CXX" -pie -static-libstdc++ -Wl,-z,max-page-size=16384 -o "$JNI/libwakefeat.so" "$o/wakefeat.o" $lib
    "$STRIP" --strip-unneeded "$JNI/libnyxwake.so" "$JNI/libwakefeat.so"
    # LiteRT (TensorFlow Lite) for the wake word model: the AARs' classes.jar go on javac's classpath and into the
    # dex (build.sh takes app/jni/jars/*.jar), the runtime library into the APK.
    mkdir -p "$APP/jni/jars"
    for a in litert litert-api; do
        unzip -o -q -j "$STORE/litert-aar/$a-1.4.2.aar" classes.jar -d "$STORE/litert-aar/$a"
        cp "$STORE/litert-aar/$a/classes.jar" "$APP/jni/jars/$a-1.4.2.jar"
    done
    unzip -o -q -j "$STORE/litert-aar/litert-1.4.2.aar" jni/arm64-v8a/libtensorflowlite_jni.so -d "$JNI"
    echo "app/jni/arm64-v8a: $(du -sh "$JNI" | cut -f1)"
    ;;
*) sed -n '2,9p' "$0" | sed 's/^# \{0,1\}//'; exit 2 ;;
esac
