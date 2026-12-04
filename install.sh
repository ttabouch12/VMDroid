#!/bin/bash
# VMDroid installer — run as root on the Proxmox VE host.
#   bash install.sh                 (asks a few questions)
#   VD_USER=admin VD_PASS=secret bash install.sh --yes     (hands-free)
# Settings can also live in ./vmdroid.conf (see vmdroid.conf.example).
set -euo pipefail
HERE=$(cd "$(dirname "$0")" && pwd)
[ -f "$HERE/vmdroid.conf" ] && . "$HERE/vmdroid.conf"
YES=0; [ "${1:-}" = "--yes" ] && YES=1

: "${CTID:=$(pvesh get /cluster/nextid 2>/dev/null || echo 200)}"
: "${CT_HOSTNAME:=android}"
: "${CT_STORAGE:=local-lvm}"
: "${CT_BRIDGE:=vmbr0}"
: "${CT_CORES:=$(( $(nproc) > 2 ? $(nproc) - 2 : $(nproc) ))}"
: "${CT_MEMORY:=8192}"
: "${CT_DISK:=48}"
: "${CT_NET:=ip=dhcp}"
: "${VD_NAME:=Android-Server}"
: "${VD_MODE:=1536x2048}"           # initial display; each device then resizes it on connect
: "${VD_GAPPS:=GAPPS}"              # GAPPS (Play Store) or VANILLA
: "${VD_ANDROID:=13}"               # 13 (official, tested) | 16 (WayDroid-ATV, experimental) | ota | custom
: "${VD_BUILD_CLIENT:=1}"
: "${VD_SUNSHINE_URL:=https://github.com/LizardByte/Sunshine/releases/download/v2025.924.154138/sunshine-debian-trixie-amd64.deb}"
: "${VD_ARTEMIS_BASE:=https://github.com/ClassicOldSong/moonlight-android/releases/download/v20.3.0-experimental.9}"

say(){ echo -e "\n\033[1;36m==> $*\033[0m"; }
die(){ echo -e "\033[1;31mERROR: $*\033[0m" >&2; exit 1; }
ask(){ local v=$1 q=$2 d=${!1:-}; if [ $YES = 0 ]; then read -rp "$q [${d}]: " a; [ -n "$a" ] && printf -v "$v" '%s' "$a"; fi; }

command -v pct >/dev/null || die "run this on a Proxmox VE host"
say "VMDroid installer"
ask CTID "Container ID"; ask CT_STORAGE "Storage for the container disk"; ask CT_BRIDGE "Network bridge"
ask VD_ANDROID "Android version: 13 = official/tested, 16 = experimental"
if [ -z "${VD_USER:-}" ]; then ask VD_USER "Sunshine/VMDroid username (devices log in with this)"; fi
if [ -z "${VD_PASS:-}" ] && [ $YES = 0 ]; then read -rsp "Password: " VD_PASS; echo; fi
[ -n "${VD_USER:-}" ] && [ -n "${VD_PASS:-}" ] || die "VD_USER and VD_PASS are required"
pct status "$CTID" >/dev/null 2>&1 && EXISTS=1 || EXISTS=0

say "1/7 GPU check"
REND=/dev/dri/renderD128
[ -e $REND ] || die "no /dev/dri/renderD128 — an Intel (or AMD) GPU with drivers is required"
DRV=$(basename "$(readlink -f /sys/class/drm/renderD128/device/driver)")
echo "GPU driver: $DRV"
[ "$DRV" = i915 ] || [ "$DRV" = xe ] || echo "warning: tested on Intel i915 only (found $DRV)"

say "2/7 Host kernel modules (binder for Android, uinput for touch)"
modprobe binder_linux devices="binder,hwbinder,vndbinder"
modprobe uinput
echo binder_linux > /etc/modules-load.d/vmdroid.conf; echo uinput >> /etc/modules-load.d/vmdroid.conf
echo 'options binder_linux devices=binder,hwbinder,vndbinder' > /etc/modprobe.d/vmdroid-binder.conf

say "3/7 Package sources"
if ! pvesubscription get 2>/dev/null | grep -q "status: active"; then
  for f in /etc/apt/sources.list.d/pve-enterprise.sources /etc/apt/sources.list.d/ceph.sources /etc/apt/sources.list.d/pve-enterprise.list; do
    [ -f "$f" ] && mv "$f" "$f.disabled" && echo "disabled $f (no subscription)"
  done
  CODENAME=$(. /etc/os-release; echo "$VERSION_CODENAME")
  [ -f /etc/apt/sources.list.d/proxmox.sources ] || cat > /etc/apt/sources.list.d/proxmox.sources <<EOF
Types: deb
URIs: http://download.proxmox.com/debian/pve
Suites: $CODENAME
Components: pve-no-subscription
Signed-By: /usr/share/keyrings/proxmox-archive-keyring.gpg
EOF
fi

say "4/7 Virtual display (lets Sunshine capture frames zero-copy)"
VD_BACKEND=headless; VD_OUTPUT=""; VD_CARD=""
if [ -f /etc/vmdroid-output ]; then                       # re-run: keep the port chosen last time
  n=$(cat /etc/vmdroid-output); VD_OUTPUT=${n#*-}; VD_CARD=/dev/dri/${n%%-*}; VD_BACKEND=drm
else
  for c in /sys/class/drm/card*-HDMI-A-*; do              # first HDMI port with nothing plugged in
    [ -e "$c/status" ] && [ "$(cat "$c/status")" = disconnected ] || continue
    n=$(basename "$c"); VD_OUTPUT=${n#*-}; VD_CARD=/dev/dri/${n%%-*}; VD_BACKEND=drm
    echo "$n" > /etc/vmdroid-output; break
  done
fi
if [ $VD_BACKEND = drm ]; then
  echo "using unused port $VD_OUTPUT on $VD_CARD as a virtual screen (no cable needed)"
  cat > /etc/systemd/system/vmdroid-virtual-display.service <<EOF
[Unit]
Description=VMDroid: force $VD_OUTPUT on as a virtual display
Before=pve-guests.service
After=systemd-modules-load.service
[Service]
Type=oneshot
ExecStart=/bin/sh -c 'for i in \$(seq 1 30); do [ -e /sys/class/drm/$(basename $VD_CARD)-$VD_OUTPUT/status ] && break; sleep 1; done; echo on-digital > /sys/class/drm/$(basename $VD_CARD)-$VD_OUTPUT/status'
RemainAfterExit=yes
[Install]
WantedBy=multi-user.target
EOF
  systemctl daemon-reload; systemctl enable --now vmdroid-virtual-display.service >/dev/null
else
  echo "no free HDMI port found — falling back to a headless display (works, but uses more CPU)"
fi

say "5/7 Container $CTID"
if [ $EXISTS = 0 ]; then
  pveam update >/dev/null
  TPL=$(pveam available --section system | awk '/debian-13-standard_.*_amd64/{print $2}' | sort -V | tail -1)
  [ -f "/var/lib/vz/template/cache/$TPL" ] || pveam download local "$TPL"
  pct create "$CTID" "local:vztmpl/$TPL" --hostname "$CT_HOSTNAME" --cores "$CT_CORES" --memory "$CT_MEMORY" --swap 1024 \
    --rootfs "$CT_STORAGE:$CT_DISK" --net0 "name=eth0,bridge=$CT_BRIDGE,$CT_NET" \
    --unprivileged 0 --features nesting=1,keyctl=1 --onboot 1 --ostype debian
  CONF=/etc/pve/lxc/$CTID.conf
  {
    echo "lxc.apparmor.profile: unconfined"
    echo "lxc.cap.drop:"
    echo "lxc.cgroup2.devices.allow: a"
    echo "lxc.mount.auto: proc:rw sys:rw cgroup:rw"
    echo "lxc.mount.entry: /dev/dri dev/dri none bind,optional,create=dir"
    echo "lxc.mount.entry: /dev/uinput dev/uinput none bind,optional,create=file"
    echo "lxc.mount.entry: /dev/input dev/input none bind,optional,create=dir"
    echo "lxc.mount.entry: /dev/loop-control dev/loop-control none bind,optional,create=file"
    for i in 0 1 2 3 4 5 6 7; do echo "lxc.mount.entry: /dev/loop$i dev/loop$i none bind,optional,create=file"; done
  } >> "$CONF"
else
  echo "container $CTID exists — updating it in place"
fi
# Android's shared storage (/storage/emulated, the Play Store's "free space") is a FUSE mount: without /dev/fuse it stays unmountable
CONF=/etc/pve/lxc/$CTID.conf
if ! grep -q 'dev/fuse' "$CONF"; then
  echo "lxc.mount.entry: /dev/fuse dev/fuse none bind,create=file 0 0" >> "$CONF"
  pct status "$CTID" | grep -q running && pct reboot "$CTID"
fi
mkdir -p /dev/input
pct status "$CTID" | grep -q running || pct start "$CTID"
for i in $(seq 1 60); do pct exec "$CTID" -- getent hosts deb.debian.org >/dev/null 2>&1 && break; sleep 2; done

say "6/7 Install VMDroid inside the container (takes a while the first time)"
tar -C "$HERE" -czf /tmp/vmdroid-src.tgz server client hub fork
pct push "$CTID" /tmp/vmdroid-src.tgz /tmp/vmdroid-src.tgz
pct exec "$CTID" -- bash -c "mkdir -p /opt/vmdroid && tar -C /opt/vmdroid -xzf /tmp/vmdroid-src.tgz"
cat > /tmp/vmdroid.env <<EOF
VD_NAME="$VD_NAME"
VD_MODE=$VD_MODE
VD_BACKEND=$VD_BACKEND
VD_OUTPUT=$VD_OUTPUT
VD_CARD=$VD_CARD
VD_GAPPS=$VD_GAPPS
VD_ANDROID=$VD_ANDROID
VD_SYSTEM_OTA=${VD_SYSTEM_OTA:-}
VD_VENDOR_OTA=${VD_VENDOR_OTA:-}
VD_BUILD_CLIENT=$VD_BUILD_CLIENT
VD_SUNSHINE_URL=$VD_SUNSHINE_URL
VD_ARTEMIS_BASE=$VD_ARTEMIS_BASE
VD_HOST_MAC=$(ip -br link show "$(ip route show default | awk '{print $5; exit}')" 2>/dev/null | awk '{print $3}')
EOF
pct push "$CTID" /tmp/vmdroid.env /etc/vmdroid.env
pct exec "$CTID" -- env VD_USER="$VD_USER" VD_PASS="$VD_PASS" bash /opt/vmdroid/server/ct-setup.sh
bash "$(dirname "$0")/server/pve-token.sh" "$CTID" || echo "warning: resource token not set (Settings > Resources stays hidden)"

say "7/7 Management command"
install -m 755 "$HERE/vmdroid" /usr/local/bin/vmdroid
echo "CTID=$CTID" > /etc/vmdroid-host.conf
IP=$(pct exec "$CTID" -- hostname -I | awk '{print $1}')
cat <<EOF

  ✅ VMDroid is ready.

  On every phone/tablet:
    1. Open  http://$IP:47556/apk/vmdroid.apk  and install VMDroid
    2. Open VMDroid → Find automatically → enter "$VD_USER" + password
    3. Install Artemis, enable the accessibility service, tap "Pair automatically"
    4. Pick the apps you want on the home screen

  Manage the server with:  vmdroid status | logs | restart | install-apk FILE | shell | help
  Sunshine web UI:         https://$IP:47990
EOF
