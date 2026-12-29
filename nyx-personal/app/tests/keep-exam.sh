#!/bin/bash
# What the history may keep, notes and private chat, with made-up private details. On the computer
cd "$(dirname "$0")/.." && J=$(ls -d ~/.local/jdk/jdk-21*|head -1) && T=$(mktemp -d) && trap 'rm -rf $T' EXIT
$J/bin/javac -encoding UTF-8 -sourcepath ../../nyx-phone/app/src:src -d $T src/house/owl/nyx/brain/MemoryWords.java src/house/owl/nyx/brain/Keep.java tests/KeepExam.java && $J/bin/java -cp $T KeepExam
