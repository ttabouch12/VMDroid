#!/bin/bash
# Tailscale compile proof: link libtailscale.aar + TsProbe.java into the td copy of the one-app tree (on top of the WG proof).
set -e
export ANDROID_HOME=/opt/android-sdk
cd /root/vmdroid-one-td
mkdir -p app/libs app/src/main/java/com/vmdroid/tunnel
cp /root/tunnel-ts/android/libs/libtailscale.aar app/libs/
cp /root/tunnel-work/TsProbe.java app/src/main/java/com/vmdroid/tunnel/
printf '\ndependencies { implementation files("libs/libtailscale.aar") } // VMDROID-TUNNEL proof\n' >> app/build.gradle
# keep the gomobile bridge: Go calls these Java classes by name through JNI
printf '\n-keep class go.** { *; }\n-keep class libtailscale.** { *; }\n-keep class com.vmdroid.tunnel.** { *; }\n' >> app/proguard-rules.pro
date; ./gradlew --no-daemon -q assembleNonRoot_gameRelease 2>&1 | grep -v "^w:\|^Note:" | tail -40; date
ls -la app/build/outputs/apk/nonRoot_game/release/
A=app/build/outputs/apk/nonRoot_game/release/app-nonRoot_game-arm64-v8a-release-unsigned.apk
unzip -l $A | grep "\.so$" | grep -i "go\|wg"
cp $A /root/apks-td/ts-wg-proof-arm64-unsigned.apk
