#!/bin/bash
# The command wording, checked on the computer (no phone needed).
set -euo pipefail
cd "$(dirname "$0")"
JAVA_HOME=${JAVA_HOME:-$(ls -d "$HOME"/.local/jdk/jdk-21* 2>/dev/null | head -1)}
T=$(mktemp -d); trap 'rm -rf "$T"' EXIT
"$JAVA_HOME/bin/javac" -d "$T" src/house/owl/nyxprobe/Words.java tests/house/owl/nyxprobe/WordsTest.java
"$JAVA_HOME/bin/java" -cp "$T" house.owl.nyxprobe.WordsTest
