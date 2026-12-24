#!/bin/bash
# The rules' exams, on the computer (no phone needed): test.sh [file.tsv ...]
set -euo pipefail
cd "$(dirname "$0")"
JAVA_HOME=${JAVA_HOME:-$(ls -d "$HOME"/.local/jdk/jdk-21* 2>/dev/null | head -1)}
T=$(mktemp -d); trap 'rm -rf "$T"' EXIT
"$JAVA_HOME/bin/javac" -encoding UTF-8 -sourcepath ../../nyx-phone/app/src:src -d "$T" src/house/owl/nyx/brain/PhoneRules.java tests/house/owl/nyx/brain/Exam.java
# the third and fourth need the on-phone model too: tests/on-phone.py
[ $# -gt 0 ] || set -- tests/phase1.tsv tests/phase1-second.tsv
for f in "$@"; do echo "$f"; "$JAVA_HOME/bin/java" -cp "$T" house.owl.nyx.brain.Exam "$f"; done
