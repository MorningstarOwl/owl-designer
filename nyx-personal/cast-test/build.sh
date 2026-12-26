#!/bin/bash
# Build the casting test app without Gradle, like phase0/build.sh (same SDK, JDK and test signing key).
#   nyx-personal/cast-test/build.sh            -> nyx-personal/cast-test/build/cast-test.apk
#   nyx-personal/cast-test/build.sh --install  ... then install it on the phone named in $ANDROID_SERIAL
set -euo pipefail
cd "$(dirname "$0")"
SDK=${ANDROID_HOME:-$HOME/Android/Sdk}
BT=$SDK/build-tools/35.0.0
PLAT=$SDK/platforms/android-35/android.jar
JAVA_HOME=${JAVA_HOME:-$(ls -d "$HOME"/.local/jdk/jdk-21* 2>/dev/null | head -1)}
JAVA=$JAVA_HOME/bin/java
KS=$HOME/.config/nyx-personal/phase0.jks
KSPASS=$HOME/.config/nyx-personal/phase0.pass
OUT=build
for f in "$BT/aapt2" "$PLAT" "$JAVA" "$KS" "$KSPASS"; do [ -e "$f" ] || { echo "missing $f" >&2; exit 1; }; done
rm -rf "$OUT" && mkdir -p "$OUT"/{gen,classes,dex}
"$BT/aapt2" compile --dir res -o "$OUT/res.zip"
"$BT/aapt2" link -o "$OUT/unsigned.apk" -I "$PLAT" --manifest AndroidManifest.xml --java "$OUT/gen" "$OUT/res.zip"
"$JAVA_HOME/bin/javac" -J-Xmx512m -source 17 -target 17 -Xlint:-options -encoding UTF-8 -classpath "$PLAT" \
    -d "$OUT/classes" $(find src "$OUT/gen" -name '*.java')
"$JAVA" -Xmx512m -cp "$BT/lib/d8.jar" com.android.tools.r8.D8 --release --min-api 34 --lib "$PLAT" \
    --output "$OUT/dex" $(find "$OUT/classes" -name '*.class')
(cd "$OUT/dex" && zip -q -X ../unsigned.apk classes.dex)
"$BT/zipalign" -f -p 4 "$OUT/unsigned.apk" "$OUT/aligned.apk"
"$JAVA" -Xmx256m -jar "$BT/lib/apksigner.jar" sign --ks "$KS" --ks-pass "file:$KSPASS" --ks-key-alias phase0 \
    --out "$OUT/cast-test.apk" "$OUT/aligned.apk"
echo "built $(pwd)/$OUT/cast-test.apk ($(du -h "$OUT/cast-test.apk" | cut -f1))"
if [ "${1:-}" = "--install" ]; then
    : "${ANDROID_SERIAL:?set ANDROID_SERIAL to the S25 Edge, so this never lands on Kiosk Nyx}"
    "$SDK/platform-tools/adb" install -r "$OUT/cast-test.apk"
fi
