#!/bin/bash
# Builds the stand-in for the merged app, with a throwaway key of its own (never Nyx's): build/heir.apk
set -euo pipefail
cd "$(dirname "$0")"
SDK=${ANDROID_HOME:-$HOME/Android/Sdk}; BT=$SDK/build-tools/35.0.0; PLAT=$SDK/platforms/android-35/android.jar
JAVA_HOME=${JAVA_HOME:-$(ls -d "$HOME"/.local/jdk/jdk-21* | head -1)}
rm -rf build/classes build/dex build/gen; mkdir -p build/classes build/dex
"$BT/aapt2" compile --dir res -o build/res.zip
"$BT/aapt2" link -o build/u.apk -I "$PLAT" --manifest AndroidManifest.xml --java build/gen build/res.zip
"$JAVA_HOME/bin/javac" -source 17 -target 17 -Xlint:-options -classpath "$PLAT" -d build/classes $(find src build/gen -name '*.java')
"$JAVA_HOME/bin/java" -cp "$BT/lib/d8.jar" com.android.tools.r8.D8 --min-api 33 --lib "$PLAT" --output build/dex $(find build/classes -name '*.class')
(cd build/dex && zip -q ../u.apk classes.dex)
"$BT/zipalign" -f 4 build/u.apk build/a.apk
[ -f build/k.jks ] || "$JAVA_HOME/bin/keytool" -genkeypair -keystore build/k.jks -storepass heirheir -keypass heirheir -alias k -keyalg RSA -validity 100 -dname CN=heir >/dev/null 2>&1
"$JAVA_HOME/bin/java" -jar "$BT/lib/apksigner.jar" sign --ks build/k.jks --ks-pass pass:heirheir --out build/heir.apk build/a.apk
echo "built $(pwd)/build/heir.apk"
