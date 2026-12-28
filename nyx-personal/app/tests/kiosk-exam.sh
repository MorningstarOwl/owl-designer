#!/bin/bash
# The bedside clock: how dim it is and when, and what is said to it. On the computer
cd "$(dirname "$0")/.." && J=$(ls -d ~/.local/jdk/jdk-21*|head -1) && T=$(mktemp -d) && trap 'rm -rf $T' EXIT
./test.sh tests/kiosk.tsv
$J/bin/javac -encoding UTF-8 -cp ~/Android/Sdk/platforms/android-35/android.jar -sourcepath ../../nyx-phone/app/src:src -d $T tests/KioskExam.java && $J/bin/java -cp $T KioskExam
