#!/bin/bash
# Desk tests for alarm clock mode: no Android SDK or phone needed.
set -euo pipefail
cd "$(dirname "$0")/.."
JAVA_HOME=${JAVA_HOME:-$(ls -d "$HOME"/.local/jdk/jdk-21* 2>/dev/null | head -1)}
JAVAC=$JAVA_HOME/bin/javac
OUT=$(mktemp -d)
trap 'rm -rf "$OUT"' EXIT
"$JAVAC" -encoding UTF-8 -d "$OUT" \
    app/src/house/owl/nyx/face/ClockMode.java app/src/house/owl/nyx/face/ClockSchedule.java \
    app/src/house/owl/nyx/brain/AlarmTimes.java app/src/house/owl/nyx/brain/AlarmWords.java app/src/house/owl/nyx/brain/Move.java app/src/house/owl/nyx/brain/Rules.java app/src/house/owl/nyx/brain/Looks.java \
    tests/ClockMain.java
"$JAVA_HOME/bin/java" -cp "$OUT" ClockMain