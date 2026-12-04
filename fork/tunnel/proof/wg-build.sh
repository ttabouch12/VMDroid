#!/bin/bash
# WireGuard compile proof: copy of the already-applied one-app tree + com.wireguard.android:tunnel + WgProbe.java
set -e
export ANDROID_HOME=/opt/android-sdk
SRC=/root/vmdroid-one-td; OUT=/root/apks-td; mkdir -p $OUT
rm -rf $SRC; cp -a /root/vmdroid-one $SRC; cd $SRC
mkdir -p app/src/main/java/com/vmdroid/tunnel
cp /root/tunnel-work/WgProbe.java app/src/main/java/com/vmdroid/tunnel/
printf '\ndependencies { implementation "com.wireguard.android:tunnel:1.0.20260102" } // VMDROID-TUNNEL proof\n' >> app/build.gradle
date; ./gradlew --no-daemon -q assembleNonRoot_gameRelease 2>&1 | grep -v "^w:" | tail -40; date
ls -la app/build/outputs/apk/nonRoot_game/release/ || true
for f in app/build/outputs/apk/nonRoot_game/release/*arm64*unsigned.apk; do cp "$f" $OUT/wg-proof-arm64-unsigned.apk; unzip -l "$f" | grep -i "wg\|wireguard" ; done
