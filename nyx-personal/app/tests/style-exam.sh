#!/bin/bash
# How she talks: what goes along with a request, and when no style does. On the computer
cd "$(dirname "$0")/.." && J=$(ls -d ~/.local/jdk/jdk-21*|head -1) && T=$(mktemp -d) && trap 'rm -rf $T' EXIT
$J/bin/javac -encoding UTF-8 -sourcepath ../../nyx-phone/app/src:src -d $T src/house/owl/nyx/brain/Style.java tests/StyleExam.java && $J/bin/java -cp $T StyleExam
