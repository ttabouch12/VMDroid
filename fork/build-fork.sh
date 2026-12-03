#!/bin/bash
# Build "VMDroid" (one app): Artemis' streaming client with the VMDroid companion built in. GPL-3.0, like Artemis.
# Runs inside the VMDroid container (or any Debian with JDK 17+, Android SDK, NDK 27):  bash fork/build-fork.sh
set -e
HERE=$(cd "$(dirname "$0")/.." && pwd)
ART_REPO=${ART_REPO:-https://github.com/ClassicOldSong/moonlight-android}
ART_REF=${ART_REF:-c5cf27f4dc822db0e863c4691e7a70c74bea977a}     # Artemis moonlight-noir, tested
SRC=${SRC:-/root/vmdroid-one}
OUT=${OUT:-/root/apks}
KS=${KS:-/root/vmdroid.keystore}; KSPASS=${KSPASS:-vmdroid}
export ANDROID_HOME=${ANDROID_HOME:-/opt/android-sdk}
SM=$(ls $ANDROID_HOME/cmdline-tools/*/bin/sdkmanager | head -1)
yes | $SM --licenses >/dev/null 2>&1 || true
$SM "platforms;android-36" "build-tools;36.0.0" "ndk;27.0.12077973" >/dev/null
rm -rf "$SRC"; git clone -q "$ART_REPO" "$SRC"; cd "$SRC"; git checkout -q "$ART_REF"; git submodule update -q --init --recursive
echo "sdk.dir=$ANDROID_HOME" > local.properties
python3 "$HERE/fork/apply.py" "$SRC" "$HERE/client"
./gradlew --no-daemon -q assembleNonRoot_gameRelease
BT=$(ls -d $ANDROID_HOME/build-tools/* | sort -V | tail -1)
for abi in arm64-v8a armeabi-v7a x86_64; do
  U=app/build/outputs/apk/nonRoot_game/release/app-nonRoot_game-$abi-release-unsigned.apk
  [ -f "$U" ] || continue
  $BT/zipalign -f 4 "$U" /tmp/vmd-aligned.apk
  $BT/apksigner sign --ks "$KS" --ks-pass "pass:$KSPASS" --out "$OUT/vmdroid-one-$abi.apk" /tmp/vmd-aligned.apk
  echo "built $OUT/vmdroid-one-$abi.apk"
done
