#!/bin/bash
# Her other voices, against a made-up server with a throwaway certificate. On the computer
cd "$(dirname "$0")/.." && J=$(ls -d ~/.local/jdk/jdk-21*|head -1) && T=$(mktemp -d); trap 'kill $S 2>/dev/null; rm -rf $T' EXIT
openssl req -x509 -newkey ec -pkeyopt ec_paramgen_curve:prime256v1 -nodes -keyout $T/k -out $T/c -days 2 -subj "/CN=x" 2>/dev/null
PORT=$((20000 + RANDOM % 9000)); python3 tests/voice-server.py $PORT $T/c $T/k $T/log & S=$!; sleep 0.7
PIN=$(openssl x509 -in $T/c -outform DER | sha256sum | cut -c1-64)
$J/bin/javac -encoding UTF-8 -sourcepath ../../nyx-phone/app/src:src -d $T tests/VoiceExam.java && $J/bin/java -cp $T house.owl.nyx.brain.VoiceExam $PORT $PIN || exit 1
grep -q "secret" $T/log && { echo "X words went to another device"; exit 1; }; grep -q "seven fifty a.m. Fine." $T/log && echo "what was sent is right"
