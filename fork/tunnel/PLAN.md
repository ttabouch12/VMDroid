# In-app tunnel for the one-app build ("Away from home" without the Tailscale app)

Status: feasibility study + compile proof, 2026-12-04. Nothing deployed or installed.
Proof files: `fork/tunnel/proof/` (scripts and the two probe classes that compiled into a copy of the one-app tree).

## Verdict

Feasible both ways. **Recommended: Tailscale built in (libtailscale + own per-app VpnService).**
- It works with the server as it is today (the container is already on the tailnet at 100.123.38.124, and LinkService
  already learns `host_remote` from `ts_ip`). No router port forward, works behind CGNAT/hotel Wi-Fi via NAT traversal.
- Cost: +26 MB per ABI APK (libgojni.so, stored uncompressed), a Go toolchain in the build (~6 min first build), and
  ~400 lines of Java. Login is headless with an auth key, or one browser tap with an interactive login URL.
- **Fallback: plain WireGuard** (`com.wireguard.android:tunnel` from Maven Central). +3.4 MB, about 100 lines, no Go
  build, but needs `wg` on the server, a UDP port forward on the router, a public IPv4 (no CGNAT) or DDNS, and key
  distribution. Choose it only if APK size or the Go build are unacceptable.

## Research findings

### Tailscale (tailscale/tailscale-android, BSD-3-Clause; GPL-3 app may include it, keep the BSD notice)
- `libtailscale/` is a Go package bound with `gomobile bind` into `libtailscale.aar` (Java package `libtailscale`,
  classes.jar ~29 KB + `libgojni.so`). Its API is a clean interface set with no hardcoded Java class names (checked:
  no JNI FindClass of `com.tailscale.*`), so any app can implement it:
  - `Libtailscale.start(dataDir, directFileRoot, hwAttestation, AppContext) -> Application` (once per process).
  - `AppContext` (Java side): log, encrypt/decryptToPref + getStateStoreKeysJSON (state store), OS/SDK/device name,
    `getInterfacesAsJson` (needed: Android 11+ blocks netlink), syspolicy getters (throw = unset), hardware
    attestation (return unsupported), bindSocketToNetwork, getUserCACertsPEM.
  - `IPNService` (implemented by our VpnService): id, protect(fd), newBuilder() -> `VPNServiceBuilder`
    (setMTU/addAddress/addRoute/excludeRoute/addDNSServer/addSearchDomain/establish), close, disconnectVPN,
    updateVpnStatus. Flow: service start -> `Libtailscale.requestVPN(this)`; Go calls `newBuilder()` whenever the
    netmap changes; stop -> `Libtailscale.serviceDisconnect(this)`.
  - `Application.callLocalAPI(timeoutMs, method, endpoint, body)`: the LocalAPI. `watchNotifications(mask, cb)`
    delivers `ipn.Notify` JSON (State, BrowseToURL, NetMap, Prefs).
  - `Libtailscale.onAndroidNetworkChanged(ifname, networkHandle, gateway, dnsConfig)`: must be fed from a
    ConnectivityManager callback so roaming Wi-Fi <-> mobile rebinds quickly.
- Per-app: the real app adds `addDisallowedApplication` for excluded apps; we instead call
  `Builder.addAllowedApplication(getPackageName())` in `newBuilder()`. Only VMDroid's sockets (Java *and* native,
  i.e. moonlight-common-c's UDP 47998-48010 / TCP 47984/47989/48010) see the tun. Go's own control/DERP/WireGuard
  sockets live in the same UID, so they must be protected: libtailscale already calls `IPNService.protect(fd)` for
  every socket it opens (it has to in the real app too, which routes itself), and our `protect()` is VpnService's.
  Without an exit node Go only adds 100.64.0.0/10 + fd7a:115c:a1e0::/48 (+ MagicDNS 100.100.100.100), so even
  VMDroid's other traffic (LAN probes, internet) stays off the tunnel.
- Login, headless: LocalAPI `POST start` with `{"AuthKey":"tskey-auth-...","UpdatePrefs":{"WantRunning":true,
  "Hostname":"vmdroid-<model>"}}` (exactly what the real app's IntegrationLoginWorker / "Use an auth key" does).
  Keys: one-off or reusable, optional tags + pre-approved, key itself valid <= 90 days; the node stays logged in after
  the key expires (node key expiry 180 days default; disabled for tagged nodes). State persists in the state store,
  so later starts need no key.
- Login, interactive: `POST login-interactive`, then `ipn.Notify.BrowseToURL` arrives (login.tailscale.com/a/...);
  open it in the browser (or show a QR for another device). One tap if the browser is already signed in.
- Build: `make libtailscale` uses `./tool/go`, which downloads Tailscale's pinned Go fork (go.mod: go 1.27.4,
  go.toolchain.rev) and installs gomobile/gobind from golang.org/x/mobile pinned in go.mod. NDK: highest under
  `$ANDROID_HOME/ndk` (27.0.12077973 worked; Makefile's 16 KB-page linker flag is written for NDK 23 but linked fine).
  `-androidapi 26` = our minSdk.
- tsnet / userspace (e.g. the MIT `tailscale` Dart/Flutter packages, tailsocks): tsnet gives in-process TCP/UDP
  dial/listen APIs or a SOCKS5/HTTP proxy, without a VpnService. **Not usable for Moonlight**: moonlight-common-c opens
  plain BSD sockets in C (ENet UDP for control/video/audio, TCP for RTSP/HTTP), Android has no per-app SOCKS hook, and
  SOCKS5 UDP ASSOCIATE would need rewriting the C networking. Only a tun that the kernel routes the app's sockets into
  (per-app VpnService) is transparent. tsnet could only carry LinkService's Java JSON link, not the stream.

### WireGuard (com.wireguard.android:tunnel, Apache-2.0, latest 1.0.20260102 on Maven Central)
- `GoBackend(context)`, `backend.setState(tunnel, Tunnel.State.UP, Config.parse(wg-quick text))`; the AAR's manifest
  brings `com.wireguard.android.backend.GoBackend$VpnService` (BIND_VPN_SERVICE, merged automatically, verified in the
  built APK). Per-app via the config key `IncludedApplications = com.vmdroid.stream` (maps to addAllowedApplication).
  The Go WireGuard socket is protected by the library.
- Config example (phone):
  ```
  [Interface]
  PrivateKey = <phone key>
  Address = 10.66.0.2/32
  MTU = 1280
  IncludedApplications = com.vmdroid.stream
  [Peer]
  PublicKey = <server key>
  Endpoint = <public IP or DDNS>:51820
  AllowedIPs = 10.66.0.1/32
  PersistentKeepalive = 25
  ```
- Server: `wg` interface in LXC 200 (privileged; WireGuard is in the Proxmox kernel, or use wireguard-go), UDP 51820
  forwarded on the router to 192.168.1.173, DDNS if the public IP changes; fails on CGNAT mobile/ISP. navkeyd could
  generate the phone keypair and hand the config over during home pairing (QR or link message).

## Recommended design (Tailscale)

New package `com.vmdroid.tunnel` (fork-only, under `fork/src/com/vmdroid/tunnel/`, copied by apply.py like
DirectPair; the standalone companion keeps using the Tailscale app and never loads these classes):

- `TsBackend` (implements `libtailscale.AppContext`): singleton; `Libtailscale.start(filesDir/ts, cacheDir, false, this)`
  lazily, only when away mode is first needed (the Go runtime costs an estimated 30-50 MB RSS once started). State store in a
  private SharedPreferences file (optionally Keystore-encrypted); `isClientLoggingEnabled()=false` (no log upload).
  Methods: `login(authKey)`, `loginInteractive(cb)`, `logout()`, `state()` from `watchNotifications`
  (NoState/NeedsLogin/Starting/Running), `selfIp()`, and a NetworkCallback that feeds `onAndroidNetworkChanged`.
  Proof version: `proof/TsProbe.java` (AppContext, builder wrapper, LocalAPI body, auth-key start) compiled.
- `AwayVpnService extends VpnService implements libtailscale.IPNService`: `newBuilder()` with
  `addAllowedApplication(own package)`, `setSession("VMDroid away")`, `setMetered(false)` (Q+),
  `setUnderlyingNetworks` from the network callback; `onRevoke()` -> close + mark "permission lost".
- `Tunnel` facade used by VMDroid code: `boolean wanted(ctx)`, `void ensureUp(ctx)`, `void idleDown(ctx)`,
  `boolean up()`. Keeps VMDroid code free of libtailscale types (and lets a WireGuard implementation slot in).

Hooks into existing code:
- `Cfg`: prefs `away` (off/tailscale/wireguard), `away_ok` (VPN consent granted). `Cfg.hosts()` stays
  `[host, host_remote]`; `host_remote` is still the server's 100.x learned from `ts_ip` (or 10.66.0.1 for WG).
- `LinkService.linkLoop`: before trying `host_remote`, if `Tunnel.wanted()` and no system VPN already routes 100.x
  (check `ConnectivityManager` for an active TRANSPORT_VPN that is not ours, i.e. the user's Tailscale app), call
  `Tunnel.ensureUp()` and wait up to ~10 s for Running, then connect as today. While connected via the tunnel, probe
  the LAN `host` every ~30 s (TCP connect, 1 s timeout; LAN traffic is outside the tunnel's routes) and move back to
  it when it answers; `Tunnel.idleDown()` ~2 min after the link is on the LAN or LinkService stops.
  `Cfg.live()` then naturally returns the tunnel address, so icons/pairing/HTTP follow.
- Stream start (Launch / DirectPair / Artemis computer entry): pass `Cfg.live()` as the address Artemis connects to.
  The address must already be routable when Artemis starts (ensureUp before launching). Moonlight's native sockets
  are captured by the per-app tun with no change to moonlight-common-c.
- Settings (Main): "Away from home" section: switch, "Log in with auth key" (paste field), "Log in with browser"
  (login-interactive -> open BrowseToURL), status line (tailnet IP / state), "Log out". Turning it on first calls
  `VpnService.prepare(activity)` and launches the returned consent Intent (one-time, from an Activity; must be redone
  after another VPN app took the slot -> onRevoke clears `away_ok`).
- Nice extra: navkeyd mints a one-off tagged, pre-approved auth key (Tailscale API with an OAuth client on the server)
  and sends it over the LAN link at pairing, so the phone logs in with zero UI.

Manifest (apply.py, `VMDROID-HOOK`):
```xml
<uses-permission android:name="android.permission.FOREGROUND_SERVICE_SYSTEM_EXEMPTED"/>
<service android:name="com.vmdroid.tunnel.AwayVpnService" android:exported="false"
    android:permission="android.permission.BIND_VPN_SERVICE" android:foregroundServiceType="systemExempted">
  <intent-filter><action android:name="android.net.VpnService"/></intent-filter>
</service>
```
`systemExempted` is the FGS type Android 14 allows for VPN apps (the same one Tailscale uses). Start the service from
LinkService (already a foreground service, so background start limits do not apply) and call `startForeground` on
API 26+ with the VMDroid notification channel; API 34 requires the declared type. ProGuard/R8:
`-keep class go.** { *; } -keep class libtailscale.** { *; } -keep class com.vmdroid.tunnel.** { *; }` (gomobile's JNI bridge looks the
generated proxy classes up by name, so R8 must not rename them).

Build integration (build-fork.sh): build or reuse a cached `libtailscale.aar` (pin the tailscale-android commit like
ART_REF), copy it to `app/libs/`, add `implementation files("libs/libtailscale.aar")`. Build only
`GOMOBILE_TARGET=android/arm,android/arm64` (+ android/amd64 if the x86_64 APK must have it) to save time/size.

## Battery, latency, behaviour
- Only up while away: the tunnel starts only when the LAN host fails and stops ~2 min after LAN is back or VMDroid
  stops. While up, tailscaled keeps a DERP TCP connection and control long-poll: an estimated few mAh/hour idle, comparable to
  the Tailscale app (not measured). WireGuard idle cost is just the 25 s keepalive.
- Latency: direct (UDP hole-punched) path adds ~1 ms of crypto overhead; Tailscale is fine for streaming then. If NAT
  traversal fails it relays via DERP (TCP, far away): unusable for video. Show "relayed" in the status (from the netmap
  / `ping` LocalAPI) so the user knows why it stutters. WireGuard is always direct but needs the port forward.
- MTU 1280 on both: keep Moonlight's packet size <= 1024 (moonlight's "remote" packet size) when on the tunnel; the
  100.x address may be classified as local by moonlight-common-c, so force remote settings when `Cfg.live()` is the
  tunnel address.
- Only one VPN can be active on Android. Starting ours disconnects the user's Tailscale app (or any VPN) and vice
  versa; hence the "already routed" check above and an explicit setting.

## Work estimate
- Tailscale: 2.5-3.5 days. Java classes ~400 lines (0.5 d), login UI + notify parsing (0.5 d), LinkService switching +
  LAN probe + Artemis address/packet-size (0.5-1 d), build-fork.sh AAR step + cache (0.25 d), testing away from home
  on the Tab S2 and a phone on mobile data, roaming, revoke, reboot (1 d).
- WireGuard: 1.5-2 days (client ~100 lines + settings + config hand-over from navkeyd, server wg + router forward
  + DDNS 0.5 d, testing 0.5 d).

## Risks
- libtailscale's Java interface is internal and changes between releases (AppContext grew attestation, CA-cert and
  bindSocket methods recently): pin the commit, expect small fixes on each bump.
- APK +26 MB per ABI (arm64 59 -> 88 MB in the proof). armeabi-v7a AAR's .so is left unstripped by the Makefile
  (34 MB); strip it ourselves with llvm-objcopy.
- Go runtime in the app process: ~30-50 MB RAM, slower cold start when first used; a Go panic kills the whole app
  (the stream too).
- DERP-only paths (symmetric NAT on both sides) make streaming poor; WireGuard has the equivalent problem as CGNAT.
- One VPN slot (conflicts with the Tailscale app / work VPN); consent dialog must come from an Activity.
- Each phone becomes a tailnet node (free plan limits are generous; use tags/ACLs so phones can reach only the server).
- License: BSD-3 (Tailscale) and Apache-2.0 (WireGuard) are GPL-3 compatible; ship their notices.

## Exact build steps that worked (container LXC 200, x86_64, JDK 21, SDK at /opt/android-sdk, NDK 27.0.12077973)
1. libtailscale.aar (`proof/ts-build.sh`, 5 min 48 s, 2.3 GB in /root/tunnel-go):
   ```
   apt-get install -y make zip unzip
   export HOME=/root/tunnel-go ANDROID_HOME=/opt/android-sdk ANDROID_SDK_ROOT=/opt/android-sdk
   git clone --depth 1 https://github.com/tailscale/tailscale-android /root/tunnel-ts   # tested 50b3dca9 (2026-12-03)
   cd /root/tunnel-ts && make libtailscale GOMOBILE_TARGET=android/arm,android/arm64
   # -> android/libs/libtailscale.aar (27 MB; jni/arm64-v8a 28 MB stripped, armeabi-v7a 35 MB unstripped)
   ```
2. WireGuard compile proof (`proof/wg-build.sh`, ~4 min): copy of the applied tree `/root/vmdroid-one` ->
   `/root/vmdroid-one-td`, `proof/WgProbe.java` into `app/src/main/java/com/vmdroid/tunnel/`, append to
   `app/build.gradle`: `dependencies { implementation "com.wireguard.android:tunnel:1.0.20260102" }`, then
   `./gradlew --no-daemon -q assembleNonRoot_gameRelease`. Builds; minSdk 26 / targetSdk 34 unchanged; APK has
   libwg-go.so etc. and the merged `GoBackend$VpnService`; arm64 APK +3.4 MB.
3. Tailscale compile proof (`proof/ts-link.sh`, 1.5 min incremental, on top of 2): `libtailscale.aar` -> `app/libs/`,
   `proof/TsProbe.java` into `com/vmdroid/tunnel/`, `dependencies { implementation files("libs/libtailscale.aar") }`,
   the keep rules above in `app/proguard-rules.pro`, same Gradle command. Builds with javac/R8 accepting TsProbe
   against the AAR API; arm64 APK 88 MB with libgojni.so (25.8 MB). Unsigned proof APK: /root/apks-td/.
Not tested: running either tunnel on a device (no install was allowed).
