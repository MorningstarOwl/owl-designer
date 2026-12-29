#!/bin/bash
# Her face through whole turns: slow answers, announcements, being stopped. The SDK only to compile; no phone.
set -euo pipefail
cd "$(dirname "$0")/.."
JAVA_HOME=${JAVA_HOME:-$(ls -d "$HOME"/.local/jdk/jdk-21* 2>/dev/null | head -1)}
AJ=${ANDROID_HOME:-$HOME/Android/Sdk}/platforms/android-35/android.jar
OUT=$(mktemp -d)
trap 'rm -rf "$OUT"' EXIT
"$JAVA_HOME/bin/javac" -encoding UTF-8 -cp "$AJ" -d "$OUT" app/src/house/owl/nyx/voice/Sounding.java \
    app/src/house/owl/nyx/face/{Director,Avatar,Ambient,Moves,Lips}.java tests/FaceProbe.java tests/FaceMain.java
"$JAVA_HOME/bin/java" -cp "$OUT:$AJ" house.owl.nyx.voice.FaceMain "$@"
