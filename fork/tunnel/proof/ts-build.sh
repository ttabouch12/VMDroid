#!/bin/bash
# Tailscale proof: build libtailscale.aar from tailscale-android with its pinned Tailscale Go toolchain + gomobile.
# HOME is redirected so the toolchain, module cache and build cache all land in /root/tunnel-go.
set -e
export HOME=/root/tunnel-go ANDROID_HOME=/opt/android-sdk ANDROID_SDK_ROOT=/opt/android-sdk
mkdir -p $HOME; cd /root/tunnel-ts
[ -d .git ] || git clone -q --depth 1 https://github.com/tailscale/tailscale-android .
git log -1 --format='%H %cd'
command -v make zip unzip
date; make libtailscale GOMOBILE_TARGET=android/arm,android/arm64 2>&1 | tail -30; date
ls -la android/libs/; unzip -l android/libs/libtailscale.aar | tail -15
