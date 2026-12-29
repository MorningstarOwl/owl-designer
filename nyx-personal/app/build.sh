#!/bin/bash
# Build the personal Nyx without Gradle, like nyx-phone/app/build.sh (same SDK and JDK).
#   nyx-personal/app/build.sh            -> nyx-personal/app/build/nyx-personal.apk
#   nyx-personal/app/build.sh --install  ... then install it on the phone named in $ANDROID_SERIAL
#   nyx-personal/app/build.sh --models   push her voice and the small model to that phone (about 1.6 GB, once)
# Her voice, face and number parsing are nyx-phone's: javac takes only the classes this app uses. So is the kiosk for a phone that stays
# in one place (personal/Stay.java), with this app's own Site.java in place of the one that has the bedroom's addresses and keys.
set -euo pipefail
cd "$(dirname "$0")"
SDK=${ANDROID_HOME:-$HOME/Android/Sdk}
BT=$SDK/build-tools/35.0.0
PLAT=$SDK/platforms/android-35/android.jar
JAVA_HOME=${JAVA_HOME:-$(ls -d "$HOME"/.local/jdk/jdk-21* 2>/dev/null | head -1)}
JAVA=$JAVA_HOME/bin/java
ADB=$SDK/platform-tools/adb
PHONE=../../nyx-phone/app
STORE=$HOME/models/nyx-phone
KEYDIR=${NYX_KEYDIR:-$HOME/.config/nyx-personal}   # a test build for a virtual phone brings its own throwaway key
KS=$KEYDIR/nyx-personal.jks
KSPASS=$KEYDIR/nyx-personal.pass
OUT=build
phone() { : "${ANDROID_SERIAL:?set ANDROID_SERIAL to the S25 Edge, so this never lands on the bedroom phone}"; }

if [ "${1:-}" = "--models" ]; then
    phone
    to=/sdcard/Android/data/house.owl.nyx.personal/files/models/tts/kokoro
    k=$STORE/x-tts/kokoro-multi-lang-v1_0
    # the app makes this folder when it is opened: one made by adb can't be read by the app
    "$ADB" shell am start -n house.owl.nyx.personal/.SetupActivity >/dev/null
    for _ in 1 2 3 4 5 6; do "$ADB" shell "[ -d $to ]" && break; sleep 1; done
    "$ADB" push --sync "$k/model.onnx" "$to/model.fp32.onnx"
    "$ADB" push --sync "$k/tokens.txt" "$k/lexicon-us-en.txt" "$STORE/kokoro-lab/voices.bin" "$STORE/kokoro-lab/lexicon-nyx.txt" "$to/"
    "$ADB" push --sync "$STORE/qwen3.5-2b-q4_0/Qwen3.5-2B-Q4_0.gguf" "${to%/tts/kokoro}/llm/qwen3.5-2b-q4_0.gguf"
    exit
fi

LIBS=(libsherpa-onnx-jni libonnxruntime libllama-server libllama-server-impl libllama-common libmtmd libllama libggml libggml-base
    libggml-cpu libggml-hexagon libggml-opencl libggml-rpc libnyxwake libtensorflowlite_jni)
# the NPU half: v79 is the S25 Edge's Snapdragon 8 Elite, v73 the S23+'s 8 Gen 2
HTP=($STORE/x-llama.cpp-snapdragon/llama-b13132/lib/libggml-htp-v{73,79}.so)
for f in "$BT/aapt2" "$PLAT" "$JAVA" "${LIBS[@]/#/$PHONE/jni/arm64-v8a/}"; do
    [ -e "$f" ] || [ -e "$f.so" ] || { echo "missing $f (nyx-phone/native/fetch.sh gets the libraries)" >&2; exit 1; }
done
if [ ! -f "$KS" ]; then
    mkdir -p "$KEYDIR" && chmod 700 "$KEYDIR"
    (umask 077 && head -c 24 /dev/urandom | base64 | tr -d '/+=' > "$KSPASS")
    "$JAVA_HOME/bin/keytool" -genkeypair -keystore "$KS" -storepass:file "$KSPASS" -keypass:file "$KSPASS" \
        -alias nyx -keyalg RSA -keysize 3072 -validity 36500 -dname "CN=Nyx personal" >/dev/null 2>&1
    chmod 600 "$KS"
    echo "made a signing key in $KS (back it up: updates need it)"
fi
rm -rf "$OUT" && mkdir -p "$OUT"/{gen,classes,dex,assets/voice/wake,assets/avatar,native/lib/arm64-v8a}
cp -r brain faces "$OUT/assets/"
# her moves, about 60 MB of frames that art/moves.py leaves outside git; without them she is her still pictures
MOVES=${NYX_MOVES:-$HOME/Desktop/Avatar-images/animation/devices/small}
for look in nyx goth; do
    if [ -f "$MOVES/$look/moves.json" ]; then cp -r "$MOVES/$look" "$OUT/assets/faces/$look/moves"; else echo "no moves for $look in $MOVES: still pictures only" >&2; fi
done
cp -r $PHONE/fonts "$OUT/assets/"                                  # the bedside clock's digits, and their licence
cp $PHONE/voice/wake/hey_nyx.{json,tflite} "$OUT/assets/voice/wake/"
gzip -9nc "$STORE/kokoro-lab/lexicon-nyx.txt" > "$OUT/assets/voice/lexicon-nyx.z"        # for phones that download her voice; aapt2 would unpack a .gz
cp "${HTP[@]}" "$OUT/native/lib/arm64-v8a/"
for l in "${LIBS[@]}"; do cp "$PHONE/jni/arm64-v8a/$l.so" "$OUT/native/lib/arm64-v8a/"; done
JARS=$(find $PHONE/jni/jars -name '*.jar' | sort | tr '\n' ':')        # the wake word's TensorFlow Lite
# the kiosk's: her scenes in stills, its prompt, tools and lines (in a folder of their own: "brain" is the phone's), and its pictures
AV=../../owl-avatar/owl_avatar/assets
cp "$AV/manifest.json" "$AV"/fx-*.png "$OUT/assets/avatar/"
for d in $PHONE/art-full/full-* $PHONE/art-full/settings; do mkdir "$OUT/assets/avatar/$(basename "$d")" && cp "$d"/* "$OUT/assets/avatar/$(basename "$d")/"; done
python3 $PHONE/../tools/export-avatar.py "$OUT/assets/avatar/avatar.json"
cp -r $PHONE/brain "$OUT/assets/kiosk"
cp $PHONE/voice/persona.txt "$OUT/assets/voice/"
mkdir -p "$OUT/res/drawable-nodpi" "$OUT/res/xml"
cp $PHONE/res/drawable-nodpi/ic_nyx_*.png "$OUT/res/drawable-nodpi/"
cp $PHONE/res/xml/device_admin.xml "$OUT/res/xml/"
"$BT/aapt2" compile --dir res -o "$OUT/res.zip"
"$BT/aapt2" compile --dir "$OUT/res" -o "$OUT/kiosk-res.zip"
"$BT/aapt2" link -o "$OUT/unsigned.apk" -I "$PLAT" --manifest AndroidManifest.xml --java "$OUT/gen" --extra-packages house.owl.nyx -A "$OUT/assets" "$OUT/res.zip" "$OUT/kiosk-res.zip"
"$JAVA_HOME/bin/javac" -J-Xmx512m -source 17 -target 17 -Xlint:-options -encoding UTF-8 -classpath "$PLAT:$JARS" \
    -sourcepath "$PHONE/src" -d "$OUT/classes" $(find src "$OUT/gen" -name '*.java') \
    $(find $PHONE/src/house/owl/nyx -maxdepth 1 -name '*.java' ! -name Site.java) $PHONE/src/house/owl/nyx/brain/Bell.java
"$JAVA" -Xmx512m -cp "$BT/lib/d8.jar" com.android.tools.r8.D8 --release --min-api 34 --lib "$PLAT" \
    --output "$OUT/dex" $(find "$OUT/classes" -name '*.class') $(tr ':' ' ' <<<"$JARS")
(cd "$OUT/dex" && zip -q -X ../unsigned.apk classes.dex)
(cd "$OUT/native" && zip -q -X -r ../unsigned.apk lib)
"$BT/zipalign" -f -p 4 "$OUT/unsigned.apk" "$OUT/aligned.apk"
"$JAVA" -Xmx256m -jar "$BT/lib/apksigner.jar" sign --ks "$KS" --ks-pass "file:$KSPASS" --ks-key-alias nyx \
    --out "$OUT/nyx-personal.apk" "$OUT/aligned.apk"
echo "built $(pwd)/$OUT/nyx-personal.apk ($(du -h "$OUT/nyx-personal.apk" | cut -f1))"
if [ "${1:-}" = "--install" ]; then
    phone
    "$ADB" install -r "$OUT/nyx-personal.apk"
fi
