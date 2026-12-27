#!/bin/bash
# The house: what she may touch, which things you meant (HouseExam), and the way there (HouseWireExam). On the computer
cd "$(dirname "$0")/.." && J=$(ls -d ~/.local/jdk/jdk-21*|head -1) && T=$(mktemp -d) && trap 'rm -rf $T' EXIT
$J/bin/javac -encoding UTF-8 -sourcepath ../../nyx-phone/app/src:src -d $T src/house/owl/nyx/brain/HouseWords.java src/house/owl/nyx/brain/HouseWire.java tests/HouseExam.java tests/HouseWireExam.java && $J/bin/java -cp $T HouseExam || exit 1
$J/bin/keytool -genkeypair -keystore $T/k.p12 -storetype PKCS12 -storepass changeit -alias a -keyalg EC -dname CN=localhost -ext san=dns:localhost >/dev/null 2>&1
$J/bin/java -Djdk.tls.trustNameService=false -cp $T HouseWireExam $T/k.p12
