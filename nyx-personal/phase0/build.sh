#!/bin/bash
# Build the Phase 0 test app without Gradle, like nyx-phone/app/build.sh (same SDK and JDK).
#   nyx-personal/phase0/build.sh            -> nyx-personal/phase0/build/nyx-phase0.apk
#   nyx-personal/phase0/build.sh --install  ... then install it on the phone named in $ANDROID_SERIAL
# The wake word's front end, model and libraries come from nyx-phone (native/fetch.sh gets the libraries).
set -euo pipefail
cd "$(dirname "$0")"
SDK=${ANDROID_HOME:-$HOME/Android/Sdk}
BT=$SDK/build-tools/35.0.0
PLAT=$SDK/platforms/android-35/android.jar
JAVA_HOME=${JAVA_HOME:-$(ls -d "$HOME"/.local/jdk/jdk-21* 2>/dev/null | head -1)}
JAVA=$JAVA_HOME/bin/java
PHONE=../../nyx-phone/app
KEYDIR=$HOME/.config/nyx-personal
KS=$KEYDIR/phase0.jks
KSPASS=$KEYDIR/phase0.pass
OUT=build
for f in "$BT/aapt2" "$PLAT" "$JAVA" $PHONE/jni/arm64-v8a/{libnyxwake,libtensorflowlite_jni}.so; do
    [ -e "$f" ] || { echo "missing $f" >&2; exit 1; }
done
if [ ! -f "$KS" ]; then
    mkdir -p "$KEYDIR" && chmod 700 "$KEYDIR"
    (umask 077 && head -c 24 /dev/urandom | base64 | tr -d '/+=' > "$KSPASS")
    "$JAVA_HOME/bin/keytool" -genkeypair -keystore "$KS" -storepass:file "$KSPASS" -keypass:file "$KSPASS" \
        -alias phase0 -keyalg RSA -keysize 3072 -validity 36500 -dname "CN=Nyx Phase 0" >/dev/null 2>&1
    chmod 600 "$KS"
fi
rm -rf "$OUT" && mkdir -p "$OUT"/{gen,classes,dex,assets/wake,native/lib/arm64-v8a}
cp $PHONE/voice/wake/hey_nyx.{json,tflite} "$OUT/assets/wake/"
cp $PHONE/jni/arm64-v8a/{libnyxwake,libtensorflowlite_jni}.so "$OUT/native/lib/arm64-v8a/"
JARS=$(find $PHONE/jni/jars -name '*.jar' | sort | tr '\n' ':')
"$BT/aapt2" compile --dir res -o "$OUT/res.zip"
"$BT/aapt2" link -o "$OUT/unsigned.apk" -I "$PLAT" --manifest AndroidManifest.xml --java "$OUT/gen" -A "$OUT/assets" "$OUT/res.zip"
"$JAVA_HOME/bin/javac" -J-Xmx512m -source 17 -target 17 -Xlint:-options -encoding UTF-8 -classpath "$PLAT:$JARS" \
    -d "$OUT/classes" $(find src "$OUT/gen" -name '*.java') $PHONE/src/house/owl/nyx/voice/WakeFrontend.java
"$JAVA" -Xmx512m -cp "$BT/lib/d8.jar" com.android.tools.r8.D8 --release --min-api 34 --lib "$PLAT" \
    --output "$OUT/dex" $(find "$OUT/classes" -name '*.class') ${JARS//:/ }
(cd "$OUT/dex" && zip -q -X ../unsigned.apk classes.dex)
(cd "$OUT/native" && zip -q -X -r ../unsigned.apk lib)
"$BT/zipalign" -f -p 4 "$OUT/unsigned.apk" "$OUT/aligned.apk"
"$JAVA" -Xmx256m -jar "$BT/lib/apksigner.jar" sign --ks "$KS" --ks-pass "file:$KSPASS" --ks-key-alias phase0 \
    --out "$OUT/nyx-phase0.apk" "$OUT/aligned.apk"
echo "built $(pwd)/$OUT/nyx-phase0.apk ($(du -h "$OUT/nyx-phase0.apk" | cut -f1))"
if [ "${1:-}" = "--install" ]; then
    : "${ANDROID_SERIAL:?set ANDROID_SERIAL to the S25 Edge, so this never lands on the bedroom phone}"
    "$SDK/platform-tools/adb" install -r "$OUT/nyx-phase0.apk"
fi
