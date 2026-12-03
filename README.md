# VMDroid

Run Android apps on a Proxmox server and use them on any phone or tablet as if they were installed there.
The server does the heavy work (rendering, apps, storage); the device only decodes a video stream and sends touch.

- **Per-app home-screen icons** that open straight into the app on the server
- **Native feel**: real multi-touch, device Back / Home / Recents forwarded to the server, accessibility button to leave
- **Any device**: the server's Android screen resizes to each device's resolution and density on connect
- **One Android, many devices**: one device at a time with automatic hand-off, same apps and data everywhere
- **Hardware all the way**: Intel iGPU renders Android and encodes HEVC, zero-copy capture from a virtual display
- **Hands-free setup**: one script on the Proxmox host builds everything

```
 tablet / phone                         Proxmox host ── privileged LXC (Debian 13)
 ┌──────────────────────┐               ┌─────────────────────────────────────────────┐
 │ VMDroid (companion)  │──UDP/HTTP────▶│ navkeyd   keys, app launch, icons, hand-off  │
 │  icons, keys, exit,  │               │ Waydroid  Android 13 (LineageOS 20 + GApps)  │
 │  pairing, hand-off   │               │ Sway      on a forced-on HDMI port (KMS)      │
 │ Artemis (Moonlight)  │◀═HEVC/60fps═══│ Sunshine  kms capture → VA-API HEVC           │
 │  hw decode, touch    │══touch═══════▶│ touchproxy  clean multitouch → Sway → Android│
 └──────────────────────┘               └─────────────────────────────────────────────┘
```

## Requirements

- Proxmox VE 8/9 with an **Intel iGPU** (tested: i5-8250U / UHD 620, Proxmox 9.3, kernel 7.0)
- A free HDMI port on the iGPU is used as a virtual screen (no cable). Without one it falls back to a headless display (more CPU).
- ~50 GB disk, 8 GB RAM for the container
- Clients: Android 8+ (Artemis needs Android 8+, multitouch works best on 10+)

## Install the server

On the Proxmox host as root:

```bash
git clone https://github.com/<you>/vmdroid && cd vmdroid
bash install.sh                      # asks for container ID, storage, login
# or hands-free:
cp vmdroid.conf.example vmdroid.conf && nano vmdroid.conf
VD_PASS='your-password' bash install.sh --yes
```

The first run downloads the Android image (~1 GB) and the Android SDK to build the companion app, so it takes a while.
Re-running `install.sh` (or `vmdroid update`) repairs/updates an existing install without losing data.

## Add a device

1. On the device open `http://<server-ip>:47556/apk/vmdroid.apk` and install **VMDroid**
2. Open VMDroid → **Find automatically** → enter the login you chose → **Save**
3. **Install Artemis** (downloaded from your server; the right build for the device's CPU is picked)
4. **Enable the accessibility service** "VMDroid keys and exit button"
5. **Pair automatically** — VMDroid adds the server in Artemis, reads the PIN and confirms it with your login
6. In Artemis › Settings: resolution = the value VMDroid shows (native, or 0.75× on older devices), Frame pacing **Balanced**, **LFR on**, codec **HEVC**, Auto-Invert **off**
7. **Choose server apps to add…** → pick the apps you want on the home screen

### Using it

| Device action | Effect |
|---|---|
| Tap a VMDroid icon | Opens that app on the server and shows it (another device's stream is handed off) |
| Back / Home / Recents | Go to the server's Android while streaming |
| Long-press Back / Home / Recents | Act on the device itself |
| Accessibility button | Leave the stream (session keeps running, re-entry is instant) |

## Manage the server

```
vmdroid status            services, Android state, active device
vmdroid logs [service]    e.g. vmdroid logs navkeyd
vmdroid restart           restart Android + streaming
vmdroid install-apk X.apk install an APK into the server's Android (Aurora Store is preinstalled)
vmdroid setres 1080 2340  force a screen size
vmdroid password U P      change the login
vmdroid update [repo]     push a newer version and re-run setup
vmdroid backup [dir]      snapshot the container
vmdroid help
```

## Tuning notes (what made it smooth)

- **Zero-copy capture**: `capture = kms` on a forced-on HDMI connector. Headless + `wlr` capture copied every frame through the CPU (~20 fps while dragging).
- **Touch proxy**: Sunshine's virtual touchscreen also advertises `BTN_LEFT`, so wlroots turned every touch into a mouse drag too (short / reversed / ignored flings). `touchproxy` grabs it and re-emits pure multitouch.
- **Single Android window**: apps are started with `am start` over adb inside the full UI, so Android's own Home/Recents work (Waydroid's `app launch` opens separate windows).
- **Client pacing**: on older SoCs use Artemis *Balanced* + *LFR*; Snapdragon 652 at native 1536×2048 dropped to ~51 fps, at 1152×1536 it holds 59–60.
- `debug.velocitytracker.strategy=lsq2` for steadier flings.

## Layout

```
install.sh              host installer (LXC, modules, virtual display, runs ct-setup)
vmdroid                 host management CLI
server/ct-setup.sh      container setup (idempotent)
server/bin/             navkeyd, touchproxy, vmdroid-setres, gen-sunshine-apps
server/systemd/         services
server/config/          sway / sunshine templates, waydroid props, libinput quirk
client/                 companion app source (plain SDK build, no Gradle)
```

## Known limits

- One active device at a time (others are handed off).
- Apps that need Play Integrity / DRM (banking, some streaming apps) won't run in Waydroid.
- ARM-only apps run through libhoudini translation; most work, some games don't.
