#!/bin/bash
# Prices, keys, models and sources, on the computer
cd "$(dirname "$0")/.." && J=$(ls -d ~/.local/jdk/jdk-21*|head -1) && T=$(mktemp -d) && trap 'rm -rf $T' EXIT
$J/bin/javac -encoding UTF-8 -sourcepath ../../nyx-phone/app/src:src -d $T src/house/owl/nyx/brain/CloudWords.java src/house/owl/nyx/brain/ModelList.java src/house/owl/nyx/brain/HermesWords.java tests/BrainsExam.java && $J/bin/java -cp $T BrainsExam
