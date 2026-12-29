#!/bin/bash
# The small Nyx's moves through whole turns, on the computer: film-exam.sh [goth|nyx [show]]
set -euo pipefail
cd "$(dirname "$0")/../.."
JAVA_HOME=${JAVA_HOME:-$(ls -d "$HOME"/.local/jdk/jdk-21* 2>/dev/null | head -1)}
MOVES=${NYX_MOVES:-$HOME/Desktop/Avatar-images/animation/devices/small}/${1:-goth}
OUT=$(mktemp -d)
trap 'rm -rf "$OUT"' EXIT
"$JAVA_HOME/bin/javac" -encoding UTF-8 -d "$OUT" ../nyx-phone/app/src/house/owl/nyx/face/{Moves,Lips}.java app/tests/FilmExam.java
python3 - "$MOVES" > "$OUT/moves.tsv" <<'P'
import json, os, sys
p = os.path.join(sys.argv[1], "moves.json")
m = json.load(open(p)) if os.path.exists(p) else {k: {"frames": n} for k, n in {"idle": 144, "listen": 96, "think-in": 44, "think": 144, "think-long": 144, "talk": 144, "idea": 55, "happy": 64}.items()}
for k, e in m.items():
    h = e.get("head") or [[], [], []]
    print(k, e["frames"], *(",".join(map(str, v)) for v in h), sep="\t")
    have = len(os.listdir(os.path.join(sys.argv[1], k))) if os.path.exists(p) else e["frames"]
    if have != e["frames"]: sys.exit(f"{k}: {have} of {e['frames']} frames")
P
"$JAVA_HOME/bin/java" -cp "$OUT" house.owl.nyx.personal.FilmExam "$OUT/moves.tsv" ${2:+show}
