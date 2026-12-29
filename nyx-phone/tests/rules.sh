#!/bin/bash
# Run the routing rules (app/src/house/owl/nyx/brain/Rules.java) on WiseOwl's JDK over a test set and score them.
#   tests/rules.sh [SET.jsonl]     (default: tests/exit-set.jsonl). Lines left to the model show as LEFT.
set -euo pipefail
cd "$(dirname "$0")"
SET=${1:-exit-set.jsonl}
JH=${JAVA_HOME:-$(ls -d "$HOME"/.local/jdk/jdk-21* | head -1)}
OUT=$(mktemp -d "${TMPDIR:-/tmp}/nyx-rules.XXXX")
"$JH/bin/javac" -J-Xmx256m -d "$OUT" ../app/src/house/owl/nyx/brain/Move.java ../app/src/house/owl/nyx/brain/Rules.java ../app/src/house/owl/nyx/brain/Looks.java ../app/src/house/owl/nyx/brain/AlarmTimes.java ../app/src/house/owl/nyx/brain/AlarmWords.java RulesMain.java
python3 -c 'import json,sys; [print(json.loads(l)["say"]) for l in open(sys.argv[1]) if l.strip()]' "$SET" \
    | "$JH/bin/java" -Xmx128m -cp "$OUT" RulesMain > "$OUT/moves.jsonl"
python3 score.py "$SET" "$OUT/moves.jsonl"
rm -rf "$OUT"
