#!/bin/bash
# Compile + sign the companion app with the plain SDK tools. Needs: JDK 17+, build-tools 34, platform 34.
set -euo pipefail
export PATH=/usr/lib/jvm/java-21-openjdk-amd64/bin:$PATH
SDK=${ANDROID_HOME:-/opt/android-sdk}; BT=$SDK/build-tools/34.0.0; JAR=$SDK/platforms/android-34/android.jar
KS=${KS:-/root/vmdroid.keystore}; KSPASS=${KSPASS:-vmdroid}; OUTAPK=${OUTAPK:-/root/apks/hub.apk}
cd "$(dirname "$0")"; rm -rf out; mkdir -p out/classes
$BT/aapt2 compile --dir res -o out/res.zip
$BT/aapt2 link -o out/base.apk -I "$JAR" --manifest AndroidManifest.xml out/res.zip --java out/gen
javac -source 11 -target 11 -nowarn -Xlint:-options -cp "$JAR" -d out/classes $(find src out/gen -name '*.java')
(cd out/classes && jar cf ../classes.jar .)
$BT/d8 --min-api 26 --lib "$JAR" --output out out/classes.jar
cd out && cp base.apk u.apk && zip -q u.apk classes.dex && $BT/zipalign -f 4 u.apk a.apk
$BT/apksigner sign --ks "$KS" --ks-pass "pass:$KSPASS" --out "$OUTAPK" a.apk
ls -l "$OUTAPK"
