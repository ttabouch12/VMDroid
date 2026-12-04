# VMDroid guide: install, configure, maintain

This guide takes you from an empty Proxmox host to Android apps streaming on your old tablet or phone, then covers
everyday use and keeping the server healthy. All screenshots were taken on a Samsung Galaxy Tab S2 (2048×1536,
Android 14) running the VMDroid app.

- [What's new](#whats-new)
- [1. What you need](#1-what-you-need)
- [2. Install the server](#2-install-the-server)
- [3. Set up a device](#3-set-up-a-device)
- [4. Using VMDroid](#4-using-vmdroid)
- [5. App instances and the app switcher](#5-app-instances-and-the-app-switcher)
- [6. Settings](#6-settings)
- [7. Away from home](#7-away-from-home)
- [8. Maintenance](#8-maintenance)
- [9. Troubleshooting](#9-troubleshooting)
- [10. Security notes](#10-security-notes)

---

## What's new

VMDroid started as a set of scripts around Waydroid, Sunshine and Moonlight. It is now one app on the device and a
small set of services on the server that make streamed Android feel installed. The main steps along the way:

| Area | Then | Now |
|---|---|---|
| Client | Two apps (Artemis + VMDroid companion), settings tapped through by automation | **One app** (`com.vmdroid.stream`): the Artemis streaming client with VMDroid built in; settings written directly |
| Pairing | PIN typed by hand, then automated taps | **Silent pairing** in the background; approved automatically on your home network or Tailscale |
| Screen size | One fixed resolution | **Fresh size and density per session**, shaped like the device's screen (16:9, 4:3, 20:9…), in its current orientation |
| Picture | Shrunk by system bars on some phones | **Edge to edge**, under the status bar and camera cutout |
| Launching | Desktop visible before the app | The app is **in front before the stream starts**; native-style splash with the app's icon |
| Navigation | Device keys only | Device keys forwarded; **gesture phones get the server's 3-button bar** |
| Exiting | System accessibility button, always on screen | **VMDroid's own floating button**, only while a stream is open |
| Apps | One Android, one copy of each app | **Instances**: Normal, Incognito (deleted on quit) and Separate (own data), several apps open at once, **switched without restarting the stream** |
| Installing apps | Only inside the server's Android | From the device: **pick an APK, copy an installed app, or a Play Store link/name** |
| Server tools | SSH | **Health, logs, restarts, a terminal** (server or Android shell), Sunshine's page and the server's Android settings, all inside the app |
| Resources | Fixed at install | **RAM, CPU cores and storage** changed from the app, limited to what the host has free |
| Quality | Artemis defaults (soft video) | Presets from **Ultra low** (6 Mbit/s) to **Maximum** (80 Mbit/s), plus **per-app quality** |
| Away from home | LAN only | **Tailscale**: found automatically, falls back to the home address as soon as you're back |
| Device hardware | None | **Battery, vibration, clipboard, microphone, rotation** and optional **notifications** |
| Power | Server always on | **Wake-on-LAN** from the app and the widget |
| Storage | "Storage full" in the Play Store | Fixed (`/dev/fuse` passed into the container) |

---

## 1. What you need

**Server**

- Proxmox VE 8 or 9 on a machine with an **Intel iGPU** (tested: i5-8250U, UHD 620). AMD may work but is untested;
  NVIDIA isn't supported by Waydroid.
- About **8 GB RAM, 6 cores and 50 GB disk** for the container (you can change these later from the app).
- A free HDMI port on the iGPU (used as a virtual screen, no cable needed). Without one, a headless display is used,
  which costs more CPU.
- Wired network is best. The tested server reached the full 1 Gbit/s from inside Android.

**Devices**

- Android 8 or newer for the VMDroid app (everything works).
- Android 5–7: stream with Artemis or Moonlight 12.x directly (no icons or key forwarding).
- 5 GHz Wi-Fi for the best picture. Measured on the Tab S2: 9–13 ms latency, 46 Mbit/s download over Wi-Fi.

---

## 2. Install the server

On the Proxmox host, as root:

```bash
apt install -y git
git clone https://github.com/ttabouch12/VMDroid && cd VMDroid
bash install.sh
```

The installer asks for:

| Question | Default | Notes |
|---|---|---|
| Container ID | 200 | |
| Storage | local-lvm | where the container disk goes |
| Network bridge | vmbr0 | |
| Cores / RAM / disk | 6 / 8192 MB / 48 GB | changeable later from the app |
| Android version | 13 | 13 is tested; 16 is experimental |
| Login | admin + a password | used by Sunshine; the app stores it on the server so devices never ask for it |

For a hands-free install, copy `vmdroid.conf.example` to `vmdroid.conf`, edit it, then run
`VD_PASS='your-password' bash install.sh --yes`.

The first run takes 20–40 minutes (Android image, Android SDK, the app builds). Running `install.sh` again repairs
or updates an existing install and keeps all data.

The installer also:

- passes `/dev/fuse`, `/dev/net/tun` and the GPU into the container;
- turns on **Wake-on-LAN** on the host's network port;
- builds the apps and serves them at `http://SERVER:47556/apk/…`;
- creates a **Proxmox API token** that may only change this container's RAM, cores and disk (for
  [Settings › Resources](#resources)).

**Optional: Tailscale.** To use VMDroid away from home, put the container on your tailnet once:

```bash
pct exec 200 -- tailscale up --hostname=vmdroid
```

Open the login link it prints and approve the machine.

---

## 3. Set up a device

1. On the device, open `http://SERVER-IP:47556/apk/vmdroid-one-arm64-v8a.apk` in the browser (use
   `vmdroid-one-armeabi-v7a.apk` on 32-bit devices) and install it. Allow installs from your browser when asked.
2. Open **VMDroid**. The guided setup has one **Continue** button per step:
   1. **Server**: found automatically on your network (and over Tailscale as `vmdroid`).
   2. **Accessibility**: turn on **VMDroid**. It forwards Back/Home/Recents and shows the stream menu button.
      On Android 13 and newer, if the switch is greyed out ("restricted setting"), open
      *Settings › Apps › VMDroid › ⋮ › Allow restricted settings* first.
   3. **Pair**: happens on its own. On your home network or Tailscale it is approved automatically; turn on
      *Ask before new devices pair* if you want to approve each device.
   4. **Quality**: pick a preset (you can change it any time).
3. Done. The app opens on **Home**.

---

## 4. Using VMDroid

The app has four tabs.

| Home | Apps |
|---|---|
| ![Home](guide/home.png) | ![Apps](guide/apps.png) |

**Home** shows the connection (address, ping, current quality), a button to open the server's whole Android, your
favourite apps and quick actions: **Quality**, **Speed test**, **Install app** and **Wake server**.

**Apps** lists every app on the server with its real icon. The list is cached, so it opens instantly and refreshes
quietly in the background (or with **Refresh list**).

- **Tap** an app to open it (you'll be asked which [instance](#5-app-instances-and-the-app-switcher)).
- **Long-press** to add a home-screen icon or give it its own quality (for example YouTube on *Sharp*).
- **Install an app on the server**: choose an APK file on this device, copy an app that is installed on this
  device, or paste a Play Store link or an app name.

Home-screen icons open their app straight away, with a native-looking splash showing the app's icon.

**While streaming**

| On the device | What happens |
|---|---|
| Back / Home / Recents (keys or gestures) | Act inside the server's Android. Gesture phones get the server's 3-button bar. |
| Long-press Back / Home / Recents | Act on the device itself |
| Floating ⋮ button | Opens the app switcher and the stream menu (see below). Drag it to either edge; long-press = server Recents |
| Rotate the device | The server's Android follows (phones lock the orientation for the session) |

![Streaming the server's Android on the tablet](guide/stream.png)

**Speed test** measures latency (10 pings) and download speed to the server, and says whether the connection is
good enough for the current preset.

![Speed test](guide/speed-test.png)

---

## 5. App instances and the app switcher

Every time you open an app, VMDroid asks how:

![Instance chooser](guide/instance-chooser.png)

| Instance | What it is | Data |
|---|---|---|
| **Normal** | The server's own Android with your Google account | kept |
| **Incognito** | A throwaway Android profile created for this session | **everything is deleted when you disconnect** |
| **Separate** | A second profile with its own apps and data, for example a second account | kept |
| **App only** (checkbox) | No way out to the Android desktop | |

Incognito and Separate are always *app only*: Home and Recents can't show the Android desktop, and if they do
(for example Back out of the last screen), the app comes back within a fraction of a second.

**Several apps at once.** Tap the floating ⋮ button while streaming:

| Open apps | Add an app |
|---|---|
| ![Switcher](guide/switcher.png) | ![Add an app](guide/switcher-add.png) |

- **Open apps** lists every app of this session with its instance badge. Tap one to switch: it comes back exactly
  where it was, and the stream doesn't restart.
- **+ Add app**: choose *Normal*, *Incognito* or *Separate*, then any app. It opens next to the others. The same app
  can run in all three instances at once (for example Chrome three times).
- **Stream menu**: the streaming client's own menu (disconnect, keyboard, statistics).

Limits come from Android itself: one copy of an app per instance, and one Incognito and one Separate profile, so at
most three copies of the same app.

---

## 6. Settings

| Settings | Advanced |
|---|---|
| ![Settings](guide/settings.png) | ![Advanced](guide/settings-advanced.png) |

**Stream quality**: presets apply instantly.

| Preset | Resolution | FPS | Bitrate | For |
|---|---|---|---|---|
| Ultra low | ½ of the screen | 60 | 6 Mbit/s | mobile data, weak Wi-Fi |
| Data saver | ¾ | 60 | 15 Mbit/s | mobile data |
| Smooth | ¾ | 60 | 30 Mbit/s | older devices (default on the Tab S2) |
| Sharp | full | 50 | 40 Mbit/s | reading, video |
| Native 60 | full | 60 | 40 Mbit/s | newer devices |
| Maximum | full | 60 | 80 Mbit/s | best picture on a strong network |

**Quality per app** gives single apps their own preset.

**This device**: switch each passthrough on or off: notifications, clipboard, battery, vibration, microphone (used
only while a server app records) and rotation.

**Server's Android** (applied on the server right away):

- **Display**: dark mode, text size, animations, stay awake
- **Sound**: media volume
- **Streaming**: video codec (HEVC or H.264), error correction (10/20/35 %)
- **Server**: navigation bar (automatic / always buttons / never), fresh start per device, ask before new devices pair
- <a name="resources"></a>**Resources**: **RAM**, **CPU cores** and **storage** of the server. The choices only go
  up to what the Proxmox host has free (RAM keeps 2 GB for the host, storage keeps 5 GB on the disk pool). Changes
  apply live, without a restart. Storage can only grow.

**Advanced**: server and Tailscale addresses, the Sunshine login (the password stays hidden; tap **Show** to reveal
it), find server, pair again, accessibility, permissions and run setup again.

---

## 7. Away from home

With Tailscale on the server (see [Install](#2-install-the-server)):

- A fresh install finds the server on your network **and** over Tailscale (`vmdroid` on your tailnet).
- When the home address doesn't answer, VMDroid uses the Tailscale address. While away it checks the home address
  every 20 seconds and switches back as soon as you're home. A network change (Wi-Fi ↔ mobile) reconnects within
  about a second.
- Use **Data saver** or **Ultra low** on mobile data.
- If your tailnet has access rules, allow TCP 47984, 47989, 47990, 48010, 47555–47557 and UDP 47998–48000.

Today the device needs the Tailscale app. A built-in tunnel (only VMDroid's traffic, no Tailscale app) has been
prototyped; see `fork/tunnel/PLAN.md`.

---

## 8. Maintenance

### The Server tab

| Health | Tools |
|---|---|
| ![Server health](guide/server.png) | ![Server tools](guide/server-tools.png) |

- **Health**: every service with a coloured dot, CPU / RAM / temperature, uptime, disk, Tailscale, the current
  screen size and linked devices.
- **Logs**: streaming, VMDroid and screen logs in sections, errors in red, with Copy.
- **Restart**: the streaming service, Android, or the whole server container.
- **Terminal**: run a command on the server (`bash`) or inside Android (`adb shell`), for example
  `uptime`, `df -h`, `waydroid status`, `pm list packages`.
- **Sunshine settings page** opens inside the app (it trusts only your server's own certificate).

### From the Proxmox host

```
vmdroid status             services, Android state, last device
vmdroid logs [service]     e.g. vmdroid logs navkeyd
vmdroid restart [service]  restart everything or one service
vmdroid install-apk X.apk  install an app into the server's Android
vmdroid setres W H [dpi]   force a screen size
vmdroid password USER PASS change the Sunshine login
vmdroid update [repo-dir]  push a newer VMDroid and re-run setup
vmdroid build-one          rebuild the one-app APKs
vmdroid backup [dir]       snapshot the container (vzdump)
vmdroid devices            last device and resize history
```

### Updating

```bash
cd VMDroid && git pull && bash install.sh      # or: vmdroid update
```

Then reinstall the app on each device from `http://SERVER:47556/apk/vmdroid-one-arm64-v8a.apk`. Some updates change
the accessibility service; if the floating button or key forwarding stops working, turn **VMDroid** on again in
*Settings › Accessibility*.

### Backups

`vmdroid backup /path` takes a snapshot of the whole container (Android data included). Restore with Proxmox's
usual `pct restore`. The **Separate** instance is part of it; Incognito never is.

### Resources

Change RAM, cores and storage in **Settings › Server's Android › Resources**. If that group doesn't show, the
resource token is missing (installs older than this guide). Create it once on the Proxmox host:

```bash
cd VMDroid && bash server/pve-token.sh 200
```

It makes a Proxmox user `vmdroid@pve` whose token may only read the host's free resources and change container 200.
Remove it any time with `pveum user delete vmdroid@pve`.

---

## 9. Troubleshooting

| Problem | Fix |
|---|---|
| "Storage full" in the Play Store | Re-run `install.sh` (passes `/dev/fuse` into the container) |
| Picture smaller than the screen / black bars | Update the app (edge-to-edge fix); pick a preset again so the size is recalculated |
| Stream shows a frozen frame after changing quality | Update the app; the old session is closed automatically now |
| Floating button missing | Turn on *Settings › Accessibility › VMDroid* (see restricted settings in [Set up](#3-set-up-a-device)) |
| The old system accessibility button stays on screen | *Settings › Accessibility › VMDroid*: turn off the **shortcut**, keep the service on |
| "PC not paired" | Settings › Advanced › **Pair again** |
| Can't reach the server away from home | Check Tailscale on the device; Server tab › Health shows the server's Tailscale state |
| Server asleep | Home › **Wake server** or the widget (same network only) |
| Banking or DRM apps refuse to run | Play Integrity fails in Waydroid; there is no fix |

---

## 10. Security notes

- Ports 47555–47557 (VMDroid) are meant for your LAN or VPN only. **Never forward them on your router.** Admin
  actions (terminal, restarts, resources) require the device's own token, given only to paired devices.
- Pairing is automatic only from private and Tailscale addresses; turn on *Ask before new devices pair* to approve
  each one.
- The Sunshine login and the Proxmox token are stored root-only inside the container (`/etc/vmdroid/`).
- The Proxmox token can change only this container's RAM, cores and disk, and read the host's totals.
