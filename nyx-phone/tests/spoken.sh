#!/bin/bash
# How she reads numbers, dates, money and addresses, and where she cuts a reply: no phone needed.
set -euo pipefail
cd "$(dirname "$0")"
JAVA_HOME=${JAVA_HOME:-$(ls -d "$HOME"/.local/jdk/jdk-21* 2>/dev/null | head -1)}
OUT=$(mktemp -d); trap 'rm -rf "$OUT"' EXIT
"$JAVA_HOME/bin/javac" -encoding UTF-8 -sourcepath ../app/src -d "$OUT" SpokenMain.java
"$JAVA_HOME/bin/java" -cp "$OUT" SpokenMain spoken.tsv cuts.tsv sounds.tsv
