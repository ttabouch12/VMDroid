# VMDroid

[![Support me on Ko-fi](https://img.shields.io/badge/Support%20me-Ko--fi-FF5E5B?logo=ko-fi&logoColor=white&style=for-the-badge)](https://ko-fi.com/ttabouch12)

**Give old tablets and phones a second life.** VMDroid runs Android apps on a home server (Proxmox) and streams
them to any Android device on your network, so they feel installed there. The old device only decodes video and
sends touches; the server does the work. A 2016 tablet with a beautiful AMOLED screen can run today's apps smoothly
at its native resolution.

| Tablet (Galaxy Tab S2) | Tablet app drawer | VMDroid companion | Same server as a phone | Phone app drawer |
|---|---|---|---|---|
| ![tablet home](docs/screenshots/tablet-home.png) | ![tablet apps](docs/screenshots/tablet-apps.png) | ![companion](docs/screenshots/companion.png) | ![phone home](docs/screenshots/phone-home.png) | ![phone apps](docs/screenshots/phone-apps.png) |

*Screenshots are from the server. The same Android resizes itself for each device that connects: 1152×1536 for the tablet, 1080×2340 for a phone.*

**New here? Read the [step-by-step guide](docs/GUIDE.md)**: install, configure and maintain, with screenshots,
plus [what's new](docs/GUIDE.md#whats-new).

## What you get

- **App icons on the device's own home screen** that open straight into that app on the server
- **Native feel**: real multi-touch, the device's Back / Home / Recents keys work inside the streamed Android,
  and an accessibility button takes you back to the device
- **Any screen**: the server's Android resizes to each device's resolution and density when it connects
- **One Android for all your devices**: same apps and data everywhere; the device you pick up takes over the stream
- **Hardware all the way**: the server's Intel iGPU renders Android and encodes HEVC; the device decodes in hardware
- **One-command server install** on Proxmox, plus a `vmdroid` command to manage it
- **Aurora Store** preinstalled for installing apps without a Google account (Play Store also included)
- **The device's hardware in the server's Android**: battery level, vibration, clipboard both ways, microphone
  (only while an app records) and notifications mirrored to the device, even when the stream is closed
- **VMDroid Hub** inside the server's Android: per-device feature switches and text size, live ping, Wi-Fi,
  battery, server CPU / RAM / temperature, approving new devices, and Light / Dark / AMOLED themes
- **Guided setup**: one Continue button, quality presets applied to Artemis automatically, pairing without passwords
- **Automatic app icons**: apps you install on the server show up in Artemis with their real icons, and each device
  offers a one-tap "add icon" for them; icons of removed apps are disabled
- **Home-screen widget** with server status, "Open Android" and Wake-on-LAN
- **Away from home over Tailscale**: the same icons work on mobile data

## How it works

```
 old tablet / phone                         Proxmox host ── privileged LXC (Debian 13)
 ┌────────────────────────┐                ┌──────────────────────────────────────────────┐
 │ VMDroid (companion)    │──UDP / HTTP───▶│ navkeyd     keys, app launch, icons, hand-off │
 │  icons · keys · exit   │◀═══TCP link═══▶│             battery, vibration, clipboard,     │
 │  pairing · hand-off    │                │             notifications, mic, profiles       │
 │  battery · vibration   │                │ Waydroid    Android 13 (LineageOS 20 + GApps) │
 │  clipboard · mic       │                │   └ VMDroid Hub app (settings, stats)          │
 │  notifications         │                │ Sway        on a forced-on HDMI port (KMS)     │
 │ Artemis (Moonlight)    │◀══HEVC 60 fps══│ Sunshine    KMS capture → VA-API HEVC          │
 │  hw decode · touch     │═══touch ══════▶│ touchproxy  clean multitouch → Sway → Android │
 └────────────────────────┘                └──────────────────────────────────────────────┘
```

1. **Waydroid** runs a full Android in a container on the server, rendered by the Intel iGPU through Mesa.
2. **Sway** shows Android fullscreen on an unused HDMI port that is switched on in software (no cable, no dummy plug).
   This gives a real display with real 60 Hz timing.
3. **Sunshine** captures that display straight from GPU memory (zero-copy KMS capture) and encodes HEVC with Quick Sync.
4. **Artemis** (a Moonlight fork) on the device decodes it in hardware and sends multi-touch back.
5. **VMDroid** on the device adds what streaming apps don't have: home-screen icons per app, forwarding of the
   navigation keys, an exit button, automatic pairing and device hand-off. On the server, `navkeyd` launches apps
   inside Android, `touchproxy` cleans up the virtual touchscreen, and `vmdroid-setres` resizes Android for
   each device.
6. **The device link** (TCP 47557) is a small always-on connection between the companion and `navkeyd`:
   - **Battery**: the device's level and charging state are applied with `dumpsys battery set`.
   - **Vibration**: Android gets a fake LED-class vibrator (inside its own namespace only). Its vibrator HAL writes
     the duration there, and `navkeyd` forwards it to the device.
   - **Clipboard**: Waydroid's clipboard bridge syncs Android with the Wayland clipboard; `navkeyd` relays that to the device.
   - **Microphone**: a PipeWire pipe source is Android's default mic. The device only records while that source is in use.
   - **Notifications**: the Hub app's notification listener posts them to `navkeyd`, which sends them to every linked device.
   - **Per-device profiles**: each device's last stream size and text size are reapplied whenever its stream appears.

   Ports 47555–47557 have no login. Keep them on your LAN or VPN and never forward them on your router.

## Tested setup and performance

**Server**: mini PC with Intel Core i5-8250U (4 cores / 8 threads, 15 W), Intel UHD 620, 16 GB RAM,
Proxmox VE 9.3.1 (kernel 7.0.14). The container gets 6 cores, 8 GB RAM and 48 GB of disk. Android 13
(Waydroid 1.6.3, LineageOS 20 + GApps), Sunshine 2025.924.

**Client**: Samsung Galaxy Tab S2 9.7 (SM-T813, Snapdragon 652, 2048×1536 Super AMOLED) running LineageOS 21
(Android 14), on 5 GHz Wi-Fi (866 Mbps link).

Measured on that setup:

| | |
|---|---|
| Server Android rendering | 60 fps while scrolling, 0 janky frames, frame time ≤ 11 ms |
| Capture + encode on the server | ≈ 12–15 ms (HEVC, VA-API) |
| Network (5 GHz LAN) | 5–7 ms, 0 % frames lost |
| Hardware decode on the tablet | ≈ 9–10 ms |
| Frames shown on the tablet at 1152×1536 | 59–60 fps, < 1 % repeated |
| Frames shown on the tablet at native 2048×1536 | ≈ 51 fps (the Snapdragon 652 decoder is the limit) |
| Touch rate reaching Android | ≈ 90 events/s |
| Sunshine CPU use while streaming | ≈ 10–20 % of one core |

### The good

- It feels like a local app: smooth 60 fps scrolling, touch responds immediately, and the keys work as expected.
- The old device stays cool and its battery lasts, because it only decodes video.
- Every device gets current apps and a current Android, whatever it runs itself.
- Adding a device takes a couple of minutes.

### The bad

- **One stream at a time.** Picking up another device ends the stream on the first one.
- **Play Integrity / DRM**: banking apps and some streaming apps refuse to run in Waydroid.
- **ARM-only apps** run through libhoudini translation; most work, some games don't.
- **No camera or other sensors** from the device yet (battery, vibration, clipboard, mic and rotation work).
- **Old SoCs** can't always decode the full native resolution at 60 fps; use 0.75× there (see the table above).
- **Away from home** needs the Tailscale app on the device for now (a built-in tunnel is prototyped).
- **Hardware**: built and tested on an Intel iGPU. AMD may work but is untested; NVIDIA isn't supported by Waydroid.

## Install the server (Proxmox)

You need Proxmox VE 8 or 9 with an Intel iGPU, plus about 50 GB of disk and 8 GB of RAM to give the container.
A free HDMI port on the iGPU is used as the virtual screen. Without one, the installer falls back to a headless
display, which uses more CPU.

On the Proxmox host, as root:

```bash
apt install -y git
git clone https://github.com/ttabouch12/VMDroid && cd VMDroid
bash install.sh
```

The installer asks for a container ID, storage, network bridge, Android version and a login. To run it with no
questions:

```bash
cp vmdroid.conf.example vmdroid.conf     # edit the values
VD_PASS='choose-a-password' bash install.sh --yes
```

The first run takes 20–40 minutes, mostly downloading the Android image (~1 GB) and the Android SDK used to build
the companion app. Running `install.sh` again updates or repairs an existing install and keeps its data.

### Choosing the Android version

| `VD_ANDROID` | Image | Status |
|---|---|---|
| `13` (default) | Official Waydroid image, LineageOS 20 | **Tested.** Everything in this README was measured on it. |
| `16` | [WayDroid-ATV](https://github.com/WayDroid-ATV/waydroid-builds), LineageOS 23.2 | Experimental. Its maintainer notes weaker support for ARM-only apps. |
| `ota` | Your own OTA: set `VD_SYSTEM_OTA` and `VD_VENDOR_OTA` | Advanced |
| `custom` | Put `system.img` and `vendor.img` in `/etc/waydroid-extra/images` (for example the WayDroid-ATV Android 14 builds) | Advanced |

## Set up a device (Android)

| Device runs | What works |
|---|---|
| **Android 8 or newer** | Everything: VMDroid companion and Artemis |
| **Android 5.0 to 7.1** | Streaming with Artemis or [Moonlight](https://github.com/moonlight-stream/moonlight-android) 12.x. Pair from the app and open the "Android" entry. No per-app icons or key forwarding. |
| **Android 4.1 to 4.4** | Older Moonlight releases (12.0.x) can still stream the "Android" entry |

On Android 8 or newer, install VMDroid (step 1 below), open it and keep tapping **Continue**. It finds the
server, installs Artemis, asks you to turn on its accessibility service, pairs, sets Artemis up with a quality
preset and adds app icons. The steps below are the same thing done by hand.

**Pairing without passwords**: the first device pairs on its own. Every later device asks for approval, and you
tap **Allow** on a device that is already set up or in **VMDroid Hub**. The server keeps the Sunshine login itself
(enter it once in the Hub, or it is stored by the installer).

**Quality presets** (VMDroid › Stream quality, applied to Artemis for you):

| Preset | Resolution | FPS | Bitrate |
|---|---|---|---|
| Smooth | ¾ of the screen | 60 | 30 Mbit/s |
| Sharp | full | 50 | 40 Mbit/s |
| Native 60 | full | 60 | 40 Mbit/s |
| Maximum | full | 60 | 80 Mbit/s |
| Data saver | ¾ of the screen | 60 | 15 Mbit/s |

Artemis' default bitrate (about 17 Mbit/s) makes video look soft; any preset fixes that. Automation apps can
apply one with `am start -a com.vmdroid.nav.LAUNCH -n com.vmdroid.nav/.Launch --es preset sharp`.

On Android 8 or newer, by hand:

1. Open `http://<server-ip>:47556/apk/vmdroid.apk` in the browser and install **VMDroid**. Allow installing from
   unknown sources when asked.
2. Open VMDroid, tap **Find automatically**, enter the login you chose during the server install, then **Save**.
3. Tap **Install / update Artemis from the server**. The right build for the device's CPU is picked for you.
4. Tap **Open Accessibility settings** and enable **VMDroid keys and exit button**.
5. Tap **Pair automatically**. VMDroid adds the server in Artemis, reads the PIN and confirms it with your login.
6. In **Artemis › Settings**, set:
   - **Resolution**: Custom, using the value VMDroid shows (native, or 0.75× on older devices)
   - **Frame pacing**: Balanced, with **LFR** on
   - **Codec**: HEVC
   - **Auto Invert Resolution**: off
7. Back in VMDroid, tap **Choose server apps to add…** and pick the apps you want on the home screen.
   Add **VMDroid Hub** too: it is where you switch features on or off per device.
8. Tap **Allow microphone + notifications** so the server's apps can use the mic and you get their notifications.

On phones, set the Artemis resolution to **Native (Portrait)**. A landscape resolution (Artemis' 720p/1080p
defaults) turns the server's Android landscape too.

**Clipboard from the device to the server**: Android only lets the app in front read the clipboard, so text you
copy on the device is sent when you tap a VMDroid icon (or open VMDroid). Copying inside the server goes to the
device right away.

### Daily use

| On the device | What happens |
|---|---|
| Tap a VMDroid icon | That app opens on the server and appears on this device. If another device was streaming, this one takes over. |
| Back / Home / Recents | Act inside the server's Android |
| Long-press Back / Home / Recents | Act on the device itself |
| Floating ⋮ button (only while streaming) | App switcher: open apps, + Add app (Normal / Incognito / Separate), Stream menu |

### Away from home (Tailscale)

The installer can put the server on your tailnet (`tailscale up --hostname=vmdroid` inside the container; the
container gets `/dev/net/tun`). Then:

1. Open the login link printed by `tailscale up` once and approve the machine.
2. In VMDroid › Advanced, put the server's Tailscale IP (100.x.y.z) in **Away-from-home address**. VMDroid uses the
   home address when it answers and the Tailscale one otherwise.
3. In Artemis, add the same server once by its Tailscale IP (Add PC). Artemis recognises it as the same server.
4. If your tailnet uses access rules, allow TCP 47984, 47989, 47990, 48010, 47555–47557 and UDP 47998–48000.
5. Use the **Data saver** preset (15 Mbit/s) on mobile data.

### Phones and portrait

Artemis locks the stream to landscape unless **Auto Orientation** is on, and with **Auto Invert Resolution** on it
turns a portrait resolution back into a landscape one. The quality presets set both correctly (Auto Orientation on
for phones, Auto Invert off). Start a stream holding the phone upright.

### Wake-on-LAN

The installer enables Wake-on-LAN on the host's network port. If the server does not answer, VMDroid sends a magic
packet and waits for it; the widget and Advanced › Wake also send one. It only works on the same network (or through
a device on it); a container cannot be woken this way, only the Proxmox host.

### One app (beta): VMDroid with Artemis built in

`fork/` turns Artemis into "VMDroid": the streaming client and the companion in a single app (`com.vmdroid.stream`).
Quality presets are then written straight into the client's settings (instant, no tapping through screens), each
server app can have its own preset (for example YouTube on **Sharp**, everything else on **Smooth**), and there is
nothing else to install. Build it on the server with `vmdroid build-one` (downloads the Android NDK once, about
3 GB, then about 3 minutes per build) and install `vmdroid-one-arm64-v8a.apk` from
`http://SERVER:47556/apk/vmdroid-one-arm64-v8a.apk`. The merged app is GPL-3.0 like Artemis; `fork/apply.py`
shows every change made to Artemis' files (each marked `VMDROID-HOOK`).

## Manage the server

```
vmdroid status             services, Android state, last device
vmdroid logs [service]     for example: vmdroid logs navkeyd
vmdroid restart            restart Android and the streaming services
vmdroid install-apk X.apk  install an app into the server's Android
vmdroid setres 1080 2340   force a screen size (and optionally a density)
vmdroid password USER PASS change the device login
vmdroid update [repo-dir]  push a newer VMDroid and re-run setup
vmdroid backup [dir]       snapshot the container
vmdroid help
```

## What made it smooth

These are the problems we hit while tuning, in case you build something similar:

- **CPU copy in screen capture.** A headless compositor with `wlr` capture copied every frame through the CPU and
  managed about 20 fps while dragging. Forcing an unused HDMI port on and capturing with `kms` made it zero-copy.
  Sunshine's CPU use dropped from about 60 % to about 14 %.
- **Touches also arriving as mouse drags.** Sunshine's virtual touchscreen also reports a mouse button, so wlroots
  delivered every touch twice, once as a touch and once as a mouse drag. That caused short, reversed and ignored
  flings. `touchproxy` takes the device over and re-sends pure multi-touch.
- **Home and Recents only in one window.** Waydroid's `app launch` opens each app in its own window, which breaks
  Android's own Home and Recents. Starting apps with `am start` over the internal adb link keeps everything in one
  Android window.
- **Frame pacing on old SoCs.** Artemis *Balanced* pacing with *LFR* gave 59 fps on the Tab S2. *Smoothest video*
  and *lowest latency* dropped frames while the finger was on the screen.
- **Flings.** `debug.velocitytracker.strategy=lsq2` gives steadier fling speed from streamed touch.
- **"Storage full" in the Play Store.** Android's shared storage is a FUSE mount. Without `/dev/fuse` passed into
  the container it stays unmountable and every store reports no free space. The installer now passes it in and
  keeps the custom Android properties in `waydroid.cfg`, so `waydroid upgrade` no longer wipes them.

### Encoder notes (Intel UHD 620)

Sunshine's VAAPI path on Intel already uses the best mode this GPU offers: HEVC, VBR with a one-frame buffer and
the low-power encoder. There are no presets, B-frames or look-ahead to tune, so picture quality comes from bitrate:
Artemis' default (about 17 Mbit/s) is what makes video look soft. Use 30–40 Mbit/s on the LAN. 4:4:4 and AV1 are
not possible on this GPU. The full research behind this is in [docs/research.md](docs/research.md).

## Roadmap

- One app as the default install (the build works; it needs end-to-end testing on more devices first)
- Device camera and other sensors in the server's Android
- Rotation that follows the device (experimental switch in the Hub)
- Interactive installer menus (like Pi-hole's) for Android version, disk, RAM and CPU
- Applying the recommended Artemis settings automatically
- Companion features (icons, keys) on Android 5–7

## Repository layout

```
install.sh              host installer: container, kernel modules, virtual display, runs ct-setup
vmdroid                 host management command
vmdroid.conf.example    settings for a hands-free install
server/ct-setup.sh      container setup (safe to re-run)
server/bin/             navkeyd, touchproxy, vmdroid-setres, gen-sunshine-apps, vmdroid-lxc-extra
server/systemd/         services
server/config/          Sway / Sunshine templates, Waydroid properties, libinput quirk
client/                 companion app source (built with the plain SDK tools, no Gradle)
hub/                    VMDroid Hub, the control app inside the server's Android
fork/                   builds the one-app version (Artemis + VMDroid), GPL-3.0
docs/research.md        research behind the fork, encoder settings and features
```

## Credits

VMDroid ties together a lot of excellent open-source work:

- [Waydroid](https://waydro.id): Android in a Linux container
- [LineageOS](https://lineageos.org): the Android build Waydroid runs
- [Sunshine](https://github.com/LizardByte/Sunshine) by LizardByte: the streaming host
- [Moonlight](https://github.com/moonlight-stream/moonlight-android): the streaming protocol and client
- [Artemis](https://github.com/ClassicOldSong/moonlight-android) by ClassicOldSong: the Moonlight fork used on the
  devices, including the LFR low-latency mode. ClassicOldSong also wrote [Apollo](https://github.com/ClassicOldSong/Apollo).
- [Sway](https://swaywm.org) / [wlroots](https://gitlab.freedesktop.org/wlroots/wlroots): the compositor
- [waydroid_script](https://github.com/casualsnek/waydroid_script) by casualsnek: libhoudini ARM translation
- [WayDroid-ATV builds](https://github.com/WayDroid-ATV/waydroid-builds): the newer Android images offered as options
- [Aurora Store](https://gitlab.com/AuroraOSS/AuroraStore): Play Store client without a Google account
- [PipeWire](https://pipewire.org), [Mesa](https://mesa3d.org), Intel's media driver,
  [python-evdev](https://github.com/gvalkov/python-evdev) and [Proxmox VE](https://www.proxmox.com)
- [scrcpy](https://github.com/Genymobile/scrcpy): the inspiration for the virtual-display idea

VMDroid's own code (the scripts, the server services and the companion app) is MIT-licensed.
Artemis, Moonlight, Sunshine and Waydroid keep their own licenses. The installer downloads them from their own
projects and doesn't bundle them.

## ☕ Support

This project is free and always will be. If it saved you time, or gave an old device a second life,
you can buy me a coffee. It's completely optional: stars, bug reports and pull requests help just as much.

<p>
  <a href="https://ko-fi.com/ttabouch12"><img src="https://ko-fi.com/img/githubbutton_sm.svg" alt="Support me on Ko-fi" height="36"></a>
  <a href="https://github.com/ttabouch12/simbridge/blob/main/docs/donate.md#binance"><img src="https://raw.githubusercontent.com/ttabouch12/simbridge/main/docs/images/donate/binance.svg" alt="Support me on Binance" height="36"></a>
  <a href="https://github.com/ttabouch12/simbridge/blob/main/docs/donate.md#monero"><img src="https://raw.githubusercontent.com/ttabouch12/simbridge/main/docs/images/donate/monero.svg" alt="Support me with Monero" height="36"></a>
</p>
