#!/bin/bash
# The kiosk's signed requests and what it may ask of the house: no phone needed.
set -euo pipefail
cd "$(dirname "$0")/.."
JAVA_HOME=${JAVA_HOME:-$(ls -d "$HOME"/.local/jdk/jdk-21* 2>/dev/null | head -1)}
OUT=$(mktemp -d); trap 'rm -rf "$OUT"' EXIT
want=$(python3 -c 'import hmac,hashlib; print(hmac.new(b"0123456789abcdef"*2, ("GET\n/admin/info\n1800000000\naaaabbbbccccdddd\n"+hashlib.sha256(b"").hexdigest()).encode(), "sha256").hexdigest())')
"$JAVA_HOME/bin/javac" -encoding UTF-8 -sourcepath src -d "$OUT" src/house/owl/nyx/brain/{Signed,StayGate}.java tests/SignedExam.java
"$JAVA_HOME/bin/java" -cp "$OUT" SignedExam "$want"
