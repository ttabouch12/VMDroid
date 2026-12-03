#!/bin/bash
# VMDroid container setup. Runs INSIDE the Debian 13 LXC as root (install.sh calls it).
# Safe to re-run: every step checks what is already done.
set -euo pipefail
SRC=$(cd "$(dirname "$0")" && pwd)
. /etc/vmdroid.env
export DEBIAN_FRONTEND=noninteractive LANG=C.UTF-8 LC_ALL=C.UTF-8
export XDG_RUNTIME_DIR=/run/user/0 WAYLAND_DISPLAY=wayland-1 DBUS_SESSION_BUS_ADDRESS=unix:path=/run/user/0/bus
step(){ echo; echo "==> $*"; }

step "1/10 Packages (Sway, PipeWire, VA-API non-free for HEVC encode, adb)"
for f in /etc/apt/sources.list /etc/apt/sources.list.d/*.sources; do
  [ -f "$f" ] || continue
  sed -i -E '/deb.debian.org/ { /non-free( |$)/! s/(main( contrib)?)( non-free-firmware)?/main contrib non-free non-free-firmware/ }' "$f"
  sed -i -E 's/^(Components:.*main)( contrib)?( non-free-firmware)?$/\1 contrib non-free non-free-firmware/' "$f"
done
apt-get update -qq
apt-get install -y -qq locales curl ca-certificates gpg jq python3 python3-evdev python3-venv git lzip zip unzip \
  sway grim wayland-utils xwayland udev dbus-user-session dbus-x11 pipewire pipewire-pulse wireplumber pulseaudio-utils \
  intel-media-va-driver-non-free vainfo mesa-utils mesa-vulkan-drivers adb wl-clipboard python3-pip python3-pil >/dev/null
# Waydroid's clipboard bridge needs pyclip (not packaged in Debian)
python3 -c "import pyclip" 2>/dev/null || pip3 install -q --break-system-packages pyclip >/dev/null 2>&1 || true
sed -i 's/^# *en_US.UTF-8/en_US.UTF-8/' /etc/locale.gen; locale-gen >/dev/null 2>&1 || true
systemctl enable --now systemd-udevd >/dev/null 2>&1 || true

step "2/10 Waydroid"
if ! command -v waydroid >/dev/null; then
  curl -fsS https://repo.waydro.id | bash >/dev/null 2>&1 || curl -fsS https://repo.waydro.id | bash -s bookworm >/dev/null
  apt-get install -y -qq waydroid >/dev/null
fi
waydroid --version

step "3/10 Sunshine"
if ! command -v sunshine >/dev/null; then
  curl -fsSL -o /tmp/sunshine.deb "$VD_SUNSHINE_URL"
  apt-get install -y -qq /tmp/sunshine.deb >/dev/null
fi
sunshine --version 2>&1 | head -1 || true

step "4/10 VMDroid files"
install -m 755 "$SRC"/bin/navkeyd "$SRC"/bin/touchproxy "$SRC"/bin/vmdroid-setres "$SRC"/bin/gen-sunshine-apps "$SRC"/bin/vmdroid-lxc-extra /usr/local/bin/
# fake LED vibrator inside Android only, so vibrations can be forwarded to the streaming device
mkdir -p /etc/systemd/system/waydroid-container.service.d
printf '[Service]\nExecStartPre=/usr/local/bin/vmdroid-lxc-extra\n' > /etc/systemd/system/waydroid-container.service.d/vmdroid.conf
install -m 644 "$SRC"/systemd/*.service /etc/systemd/system/
mkdir -p /etc/libinput /root/.config/sway /root/.config/sunshine /var/lib/vmdroid /root/apks
install -m 644 "$SRC"/config/local-overrides.quirks /etc/libinput/local-overrides.quirks
OUT=$([ "$VD_BACKEND" = drm ] && echo "$VD_OUTPUT" || echo HEADLESS-1)
sed -e "s/@OUTPUT@/$OUT/g" -e "s/@MODE@/${VD_MODE}@60Hz/" "$SRC"/config/sway.config.in > /root/.config/sway/config
CAP=$([ "$VD_BACKEND" = drm ] && echo kms || echo wlr)
sed -e "s/@NAME@/$VD_NAME/" -e "s/@CAPTURE@/$CAP/" "$SRC"/config/sunshine.conf.in > /root/.config/sunshine/sunshine.conf
systemctl daemon-reload

step "5/10 Android image (Android ${VD_ANDROID:-13}, ${VD_GAPPS:-GAPPS}; first run downloads ~1 GB)"
if [ ! -f /var/lib/waydroid/waydroid.cfg ]; then
  case "${VD_ANDROID:-13}" in
    13)  waydroid init -s "${VD_GAPPS:-GAPPS}" 2>&1 | tail -3 ;;                       # official Waydroid OTA (LineageOS 20) — tested
    16)  waydroid init -f -c https://waydroid-atv.github.io/ota/a16-qpr2/system \
                          -v https://waydroid-atv.github.io/ota/a16-qpr2/vendor \
                          -r lineage -s "${VD_GAPPS:-GAPPS}" 2>&1 | tail -3 ;;          # WayDroid-ATV (LineageOS 23.2) — experimental
    ota) waydroid init -f -c "$VD_SYSTEM_OTA" -v "$VD_VENDOR_OTA" -r lineage -s "${VD_GAPPS:-GAPPS}" 2>&1 | tail -3 ;;
    custom)                                                                            # e.g. Android 14: system.img + vendor.img
      [ -f /etc/waydroid-extra/images/system.img ] || { echo "put system.img/vendor.img in /etc/waydroid-extra/images first"; exit 1; }
      waydroid init -f 2>&1 | tail -3 ;;
    *) echo "unknown VD_ANDROID=${VD_ANDROID}"; exit 1 ;;
  esac
fi
P=/var/lib/waydroid/waydroid_base.prop
# Custom props live in waydroid.cfg [properties] so `waydroid upgrade` keeps them; the upgrade also
# regenerates the LXC node list, which picks up /dev/fuse (Android shared storage).
python3 - "$SRC"/config/waydroid.props <<'PY'
import configparser, sys
p = "/var/lib/waydroid/waydroid.cfg"; c = configparser.ConfigParser(); c.optionxform = str; c.read(p)
if not c.has_section("properties"): c.add_section("properties")
for l in open(sys.argv[1]):
    l = l.strip()
    if l and not l.startswith("#") and "=" in l:
        k, v = l.split("=", 1); c["properties"][k] = v
c.write(open(p, "w"))
PY
waydroid upgrade -o >/dev/null 2>&1 || true
systemctl enable --now waydroid-container >/dev/null 2>&1

step "6/10 ARM app support (libhoudini)"
if [ "${VD_ANDROID:-13}" = 13 ] && ! grep -q libhoudini "$P"; then   # community 14/16 builds ship their own translation
  [ -d /opt/waydroid_script ] || git clone -q --depth 1 https://github.com/casualsnek/waydroid_script /opt/waydroid_script
  cd /opt/waydroid_script
  [ -d venv ] || { python3 -m venv venv && venv/bin/pip install -q -r requirements.txt; }
  venv/bin/python3 main.py install libhoudini 2>&1 | tail -2
  cd /
fi

step "7/10 Start the Android session"
systemctl enable --now session-dbus >/dev/null 2>&1
systemctl enable android-session navkeyd touchproxy sunshine-android >/dev/null 2>&1
systemctl restart android-session
for i in $(seq 1 90); do waydroid status 2>/dev/null | grep -q "Session:.*RUNNING" && break; sleep 2; done
sleep 8; waydroid status | head -3

step "8/10 Internal adb access (app launching + navigation keys)"
[ -f /root/.android/adbkey.pub ] || { adb start-server >/dev/null 2>&1; sleep 1; adb kill-server >/dev/null 2>&1 || true; }
KEY=$(cat /root/.android/adbkey.pub)
waydroid shell -- sh -c "mkdir -p /data/misc/adb; grep -qF '$KEY' /data/misc/adb/adb_keys 2>/dev/null || echo '$KEY' >> /data/misc/adb/adb_keys; chown 1000:2000 /data/misc/adb/adb_keys; chmod 640 /data/misc/adb/adb_keys"
IP=$(waydroid status | awk '/IP address/{print $3}')
adb connect "$IP:5555" >/dev/null 2>&1 || true; sleep 2; adb devices | tail -n +2
adb -s "$IP:5555" shell wm density 320 >/dev/null 2>&1 || true

step "9/10 Sunshine login, app list, services"
if [ -n "${VD_USER:-}" ] && [ -n "${VD_PASS:-}" ]; then
  sunshine --creds "$VD_USER" "$VD_PASS" >/dev/null 2>&1 || true
  # navkeyd confirms pairing PINs with it, so new devices never need to type it (root-only file)
  mkdir -p /etc/vmdroid; umask 077; printf '{"user": "%s", "pass": "%s"}\n' "$VD_USER" "$VD_PASS" > /etc/vmdroid/sunshine-login.json; umask 022
fi
/usr/local/bin/gen-sunshine-apps
systemctl restart sunshine-android navkeyd touchproxy
sleep 5
for s in android-session sunshine-android navkeyd touchproxy; do echo "  $s: $(systemctl is-active $s)"; done

step "10/10 Client downloads (Artemis, Aurora Store, VMDroid companion)"
cd /root/apks
for v in arm64-v8a:artemis.apk armeabi-v7a:artemis-armv7.apk x86_64:artemis-x86_64.apk; do
  abi=${v%%:*}; f=${v#*:}
  [ -s "$f" ] || curl -fsSL -o "$f" "${VD_ARTEMIS_BASE}/app-nonRoot_game-${abi}-pre-release.apk" || rm -f "$f"
done
if [ ! -s aurora.apk ]; then
  V=$(curl -fsSL https://f-droid.org/api/v1/packages/com.aurora.store | jq -r .suggestedVersionCode)
  curl -fsSL -o aurora.apk "https://f-droid.org/repo/com.aurora.store_${V}.apk" || rm -f aurora.apk
fi
[ -s aurora.apk ] && adb -s "$IP:5555" install -r aurora.apk 2>&1 | tail -1 || true
if [ "${VD_BUILD_CLIENT:-1}" = 1 ]; then
  bash "$SRC"/../client/build-in-ct.sh && cp /root/vmdroid.apk /root/apks/vmdroid.apk
  # VMDroid Hub: control panel inside the server's Android (same signing key as the companion)
  KS=/root/vmdroid.keystore; KP=${VD_KEYSTORE_PASS:-vmdroid}; [ -f "$KS" ] || { KS=/root/nav.keystore; KP=navkeys; }
  KS=$KS KSPASS=$KP bash "$SRC"/../hub/build.sh >/dev/null && adb -s "$IP:5555" install -r /root/apks/hub.apk 2>&1 | tail -1 \
    && adb -s "$IP:5555" shell cmd notification allow_listener com.vmdroid.hub/com.vmdroid.hub.NotifListener || true
elif [ ! -s vmdroid.apk ] && [ -n "${VD_CLIENT_URL:-}" ]; then curl -fsSL -o vmdroid.apk "$VD_CLIENT_URL"; fi
ls -la /root/apks
echo; echo "VMDroid server ready on $(hostname -I | awk '{print $1}')"
