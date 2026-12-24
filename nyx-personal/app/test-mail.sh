#!/bin/bash
# The email rules' exam: the text of mails, then the phrases (test.sh takes those files too)
set -euo pipefail
cd "$(dirname "$0")"
JAVA_HOME=${JAVA_HOME:-$(ls -d "$HOME"/.local/jdk/jdk-21* 2>/dev/null | head -1)}
T=$(mktemp -d); trap 'rm -rf "$T"' EXIT
"$JAVA_HOME/bin/javac" -encoding UTF-8 -sourcepath ../../nyx-phone/app/src:src -d "$T" tests/house/owl/nyx/brain/MailTextExam.java tests/house/owl/nyx/brain/WakeExam.java
"$JAVA_HOME/bin/java" -cp "$T" house.owl.nyx.brain.WakeExam
"$JAVA_HOME/bin/java" -cp "$T" house.owl.nyx.brain.MailTextExam
