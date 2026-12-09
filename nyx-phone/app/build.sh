#!/bin/bash
# Build the Nyx APK without Gradle: aapt2, javac, d8, zipalign, apksigner. Small and light on memory
# (each Java tool capped at 512 MB), so it is safe on WiseOwl next to its resident model.
#
#   nyx-phone/app/build.sh            -> nyx-phone/app/build/nyx.apk
#   nyx-phone/app/build.sh --install  ... then `adb install -r -t` it
#
# Needs: Android SDK build-tools 35.0.0 and platform android-35 (ANDROID_HOME, default ~/Android/Sdk) and a
# JDK 17+ (JAVA_HOME, default ~/.local/jdk/jdk-21*). The signing key is made on first use in
# ~/.config/nyx-phone/ and never goes in the repository: keep it, since a device-owner app can only be
# updated with the key it was installed with.
set -euo pipefail
cd "$(dirname "$0")"

SDK=${ANDROID_HOME:-$HOME/Android/Sdk}
BT=$SDK/build-tools/35.0.0
PLAT=$SDK/platforms/android-35/android.jar
JAVA_HOME=${JAVA_HOME:-$(ls -d "$HOME"/.local/jdk/jdk-21* 2>/dev/null | head -1)}
JAVA=$JAVA_HOME/bin/java
KEYDIR=$HOME/.config/nyx-phone
KS=$KEYDIR/nyx-release.jks
KSPASS=$KEYDIR/keystore.pass
OUT=build

[ -x "$BT/aapt2" ] || { echo "missing build-tools 35.0.0 in $SDK" >&2; exit 1; }
[ -f "$PLAT" ] || { echo "missing platform android-35 in $SDK" >&2; exit 1; }
[ -x "$JAVA" ] || { echo "no JDK (set JAVA_HOME)" >&2; exit 1; }

if [ ! -f "$KS" ]; then
    mkdir -p "$KEYDIR" && chmod 700 "$KEYDIR"
    (umask 077 && head -c 24 /dev/urandom | base64 | tr -d '/+=' > "$KSPASS")
    "$JAVA_HOME/bin/keytool" -genkeypair -keystore "$KS" -storepass:file "$KSPASS" -keypass:file "$KSPASS" \
        -alias nyx -keyalg RSA -keysize 3072 -validity 36500 -dname "CN=Nyx, O=Owl House" >/dev/null
    chmod 600 "$KS"
    echo "made a signing key in $KS (back it up)"
fi

rm -rf "$OUT"
mkdir -p "$OUT/gen" "$OUT/classes" "$OUT/dex"

"$BT/aapt2" compile --dir res -o "$OUT/res.zip"
"$BT/aapt2" link -o "$OUT/base.apk" -I "$PLAT" --manifest AndroidManifest.xml --java "$OUT/gen" "$OUT/res.zip"

"$JAVA_HOME/bin/javac" -J-Xmx512m -source 17 -target 17 -Xlint:-options -encoding UTF-8 \
    -classpath "$PLAT" -d "$OUT/classes" $(find src "$OUT/gen" -name '*.java')

"$JAVA" -Xmx512m -cp "$BT/lib/d8.jar" com.android.tools.r8.D8 --release --min-api 33 --lib "$PLAT" \
    --output "$OUT/dex" $(find "$OUT/classes" -name '*.class')

cp "$OUT/base.apk" "$OUT/unsigned.apk"
(cd "$OUT/dex" && zip -q -X ../unsigned.apk classes.dex)
"$BT/zipalign" -f -p 4 "$OUT/unsigned.apk" "$OUT/aligned.apk"
"$JAVA" -Xmx256m -jar "$BT/lib/apksigner.jar" sign --ks "$KS" --ks-pass "file:$KSPASS" --ks-key-alias nyx \
    --out "$OUT/nyx.apk" "$OUT/aligned.apk"
echo "built $(pwd)/$OUT/nyx.apk ($(du -h "$OUT/nyx.apk" | cut -f1))"

if [ "${1:-}" = "--install" ]; then
    "${ADB:-$SDK/platform-tools/adb}" install -r -t "$OUT/nyx.apk"
fi
