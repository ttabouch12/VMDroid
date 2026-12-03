#!/bin/bash
# Build the VMDroid companion APK inside the server container (no Gradle, no Android Studio).
# Output: /root/vmdroid.apk   Signing key: /root/vmdroid.keystore (created once; keep it for updates)
set -euo pipefail
HERE=$(cd "$(dirname "$0")" && pwd)
SDK=/opt/android-sdk
export DEBIAN_FRONTEND=noninteractive
command -v javac >/dev/null || apt-get install -y -qq openjdk-21-jdk-headless >/dev/null
if [ ! -x "$SDK/build-tools/34.0.0/aapt2" ]; then
  mkdir -p "$SDK/cmdline-tools" && cd "$SDK/cmdline-tools"
  [ -d latest ] || { curl -fsSL -o ct.zip https://dl.google.com/android/repository/commandlinetools-linux-11076708_latest.zip && unzip -q ct.zip && mv cmdline-tools latest && rm ct.zip; }
  yes | "$SDK/cmdline-tools/latest/bin/sdkmanager" --licenses >/dev/null 2>&1 || true
  "$SDK/cmdline-tools/latest/bin/sdkmanager" "platforms;android-34" "build-tools;34.0.0" >/dev/null
fi
# reuse an existing key (earlier installs used /root/nav.keystore) so updates install over the old app
KS=/root/vmdroid.keystore; KSPASS=${VD_KEYSTORE_PASS:-vmdroid}
if [ -f /root/nav.keystore ] && [ ! -f "$KS" ]; then KS=/root/nav.keystore; KSPASS=navkeys; fi
[ -f "$KS" ] || keytool -genkeypair -keystore "$KS" -storepass "$KSPASS" -keypass "$KSPASS" -alias vmdroid \
  -keyalg RSA -keysize 2048 -validity 10000 -dname "CN=VMDroid" >/dev/null 2>&1
KS="$KS" KSPASS="$KSPASS" bash "$HERE/build.sh"
