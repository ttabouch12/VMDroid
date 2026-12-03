package com.vmdroid.nav;

import android.app.Activity;
import android.app.AlertDialog;
import android.app.PendingIntent;
import android.content.ComponentName;
import android.content.Intent;
import android.content.pm.PackageInstaller;
import android.content.pm.ShortcutInfo;
import android.content.pm.ShortcutManager;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Canvas;
import android.graphics.drawable.Icon;
import android.net.wifi.WifiManager;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.provider.Settings;
import android.text.InputType;
import android.view.View;
import android.widget.*;
import org.json.JSONArray;
import org.json.JSONObject;
import java.io.OutputStream;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;

/** Setup wizard + control panel. */
public class Main extends Activity {
    EditText host, user, pass, remote;
    TextView sLink;
    TextView status, sArtemis, sAccess, sPair, sDevice;
    final Handler h = new Handler(Looper.getMainLooper());
    final List<ShortcutInfo> pinQueue = new ArrayList<>();

    @Override protected void onCreate(Bundle b) {
        super.onCreate(b);
        ScrollView sv = new ScrollView(this);
        LinearLayout l = new LinearLayout(this); l.setOrientation(LinearLayout.VERTICAL); l.setPadding(48, 48, 48, 96);
        sv.addView(l);

        title(l, "VMDroid");
        text(l, "Run Android apps on your server, use them here as if they were installed.");

        title(l, "1 · Server");
        host = edit(l, "Server address (e.g. 192.168.1.173)", Cfg.host(this), InputType.TYPE_CLASS_TEXT);
        row(l, button("Find automatically", v -> discover()), button("Test", v -> test()));

        title(l, "2 · Sunshine login (used once to pair)");
        user = edit(l, "Sunshine username", Cfg.p(this).getString("user", ""), InputType.TYPE_CLASS_TEXT);
        pass = edit(l, "Sunshine password", Cfg.p(this).getString("pass", ""), InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_PASSWORD);
        l.addView(button("Save", v -> { save(); toast("Saved"); }));

        title(l, "3 · Streaming app (Artemis)");
        sArtemis = text(l, "");
        l.addView(button("Install / update Artemis from the server", v -> installArtemis()));

        title(l, "4 · Keys & exit button");
        sAccess = text(l, "");
        l.addView(button("Open Accessibility settings → enable 'VMDroid'", v -> startActivity(new Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS))));

        title(l, "5 · Pair this device");
        sPair = text(l, "");
        l.addView(button("Pair automatically", v -> pair()));

        title(l, "6 · Apps on your home screen");
        l.addView(button("Choose server apps to add…", v -> chooseApps()));
        l.addView(button("Open the full Android desktop", v -> startActivity(new Intent(this, Launch.class).putExtra("pkg", ""))));

        title(l, "7 · Phone features");
        sLink = text(l, "");
        l.addView(button("Allow microphone + notifications", v -> askPerms()));
        remote = edit(l, "Away-from-home address (Tailscale IP, optional)", Cfg.remoteHost(this), InputType.TYPE_CLASS_TEXT);
        l.addView(button("Check connection speed", v -> speedTest()));

        title(l, "This device");
        sDevice = text(l, "");
        status = text(l, "");
        setContentView(sv);
    }

    @Override protected void onResume() {
        super.onResume(); refresh();
        if (!Cfg.host(this).isEmpty()) LinkService.start(this, true);
        h.removeCallbacks(tick); h.postDelayed(tick, 2000);
        if (!pinQueue.isEmpty()) h.postDelayed(this::pinNext, 400);
    }

    @Override public void onWindowFocusChanged(boolean f) {
        super.onWindowFocusChanged(f);
        if (f) LinkService.pushClipboard(this);
    }

    void askPerms() {
        java.util.List<String> want = new java.util.ArrayList<>();
        want.add(android.Manifest.permission.RECORD_AUDIO);
        if (Build.VERSION.SDK_INT >= 33) want.add("android.permission.POST_NOTIFICATIONS");
        requestPermissions(want.toArray(new String[0]), 3);
    }
    @Override public void onRequestPermissionsResult(int c, String[] p, int[] r) { LinkService.start(this, true); refresh(); }

    final Runnable tick = new Tick(this);
    static final class Tick implements Runnable {
        final Main m;
        Tick(Main m) { this.m = m; }
        public void run() { m.linkStatus(); m.h.postDelayed(this, 2000); }
    }
    @Override protected void onPause() { super.onPause(); h.removeCallbacks(tick); }

    void linkStatus() {
        if (sLink == null) return;
        boolean mic = checkSelfPermission(android.Manifest.permission.RECORD_AUDIO) == android.content.pm.PackageManager.PERMISSION_GRANTED;
        boolean nt = Build.VERSION.SDK_INT < 33 || checkSelfPermission("android.permission.POST_NOTIFICATIONS") == android.content.pm.PackageManager.PERMISSION_GRANTED;
        sLink.setText((LinkService.connected ? "✓ Linked to " + LinkService.liveHost + (LinkService.rtt >= 0 ? " · " + LinkService.rtt + " ms" : "") : "✗ Not linked yet")
                + "\nBattery, vibration, clipboard, rotation and notifications follow this device. Turn each on or off in the VMDroid Hub app on the server."
                + "\nMicrophone: " + (mic ? "allowed (only used while a server app records)" : "not allowed")
                + " · Notifications: " + (nt ? "allowed" : "not allowed"));
    }

    void speedTest() {
        save();
        final String hst = Cfg.live(this);
        say("Testing connection to " + hst + "…");
        new Thread(() -> {
            long best = Long.MAX_VALUE, sum = 0; int ok = 0;
            for (int i = 0; i < 10; i++) {
                long t0 = android.os.SystemClock.elapsedRealtimeNanos();
                if (Cfg.getStr("http://" + hst + ":" + Cfg.HTTP_PORT + "/ping", 2000) != null) {
                    long d = (android.os.SystemClock.elapsedRealtimeNanos() - t0) / 1000000; best = Math.min(best, d); sum += d; ok++;
                }
            }
            if (ok == 0) { say("✗ Server not reachable at " + hst); return; }
            long t0 = android.os.SystemClock.elapsedRealtimeNanos();
            byte[] b = Cfg.get("http://" + hst + ":" + Cfg.HTTP_PORT + "/speed?mb=40", 3000);
            double sec = (android.os.SystemClock.elapsedRealtimeNanos() - t0) / 1e9;
            String mbps = b == null ? "failed" : Math.round(b.length * 8 / sec / 1e6) + " Mbit/s";
            String wifi = "";
            try {
                android.net.wifi.WifiInfo wi = ((WifiManager) getApplicationContext().getSystemService(WIFI_SERVICE)).getConnectionInfo();
                if (wi != null && wi.getNetworkId() != -1) wifi = "\nWi-Fi: " + (wi.getFrequency() > 4900 ? "5 GHz" : "2.4 GHz") + ", signal " + wi.getRssi() + " dBm, link " + wi.getLinkSpeed() + " Mbit/s";
            } catch (Exception ignored) {}
            long avg = sum / ok;
            say("Latency " + avg + " ms (best " + best + ") · Download " + mbps + wifi
                    + "\n" + (avg > 25 ? "High latency: use 5 GHz Wi-Fi, closer to the router." : "Latency is good.")
                    + (b != null && b.length * 8 / sec / 1e6 < 40 ? " Keep Artemis bitrate under " + Math.max(10, Math.round(b.length * 8 / sec / 1e6 * 0.7)) + " Mbit/s." : ""));
        }).start();
    }

    void refresh() {
        linkStatus();
        String ml = Cfg.artemisPkg(this);
        sArtemis.setText(ml == null ? "✗ Not installed" : "✓ Installed (" + ml + ")");
        sAccess.setText(KeyService.instance != null ? "✓ Enabled — tap the accessibility button to leave a stream" : "✗ Not enabled");
        sPair.setText(KeyService.pairing ? KeyService.pairStatus : (KeyService.pairStatus.isEmpty() ? "Needs steps 1–4 first" : KeyService.pairStatus));
        int[] s = Cfg.screen(this);
        int w = Math.round(s[0] * 0.75f / 8) * 8, hh = Math.round(s[1] * 0.75f / 8) * 8;
        boolean old = Build.VERSION.SDK_INT < 29 || Runtime.getRuntime().availableProcessors() <= 6 && s[0] * s[1] > 2_500_000;
        sDevice.setText("Screen " + s[0] + "×" + s[1] + " @ " + s[2] + " dpi · id " + Cfg.deviceId(this)
                + "\n\nIn Artemis › Settings set:"
                + "\n • Resolution: " + (old ? "Custom " + w + "x" + hh + " (full " + s[0] + "x" + s[1] + " if your device keeps 60 fps)"
                                             : "\"Native (Portrait)\" — a landscape resolution makes the server landscape")
                + "\n • Frame pacing: Balanced · LFR: on · Codec: HEVC\n • Auto Invert Resolution: off"
                + "\nThe server adapts its screen and text size to whatever you pick.");
        if (KeyService.pairing) h.postDelayed(this::refresh, 1000);
    }

    void save() {
        Cfg.p(this).edit().putString("host", host.getText().toString().trim())
                .putString("host_remote", remote == null ? Cfg.remoteHost(this) : remote.getText().toString().trim())
                .putString("user", user.getText().toString()).putString("pass", pass.getText().toString()).apply();
    }

    // -------------------------------------------------------------- server
    void test() {
        save();
        final String hst = Cfg.host(this);
        say("Testing " + hst + "…");
        new Thread(() -> {
            String si = Cfg.getStr("http://" + hst + ":" + Cfg.HTTP_PORT + "/stream-info", 3000);
            if (si == null) { say("✗ No VMDroid server at " + hst); return; }
            try {
                JSONObject o = new JSONObject(si);
                Cfg.p(this).edit().putString("uuid", o.optString("uuid")).putString("hostname", o.optString("hostname"))
                        .putString("appid", o.optString("appid")).putString("appname", o.optString("appname", "Android")).apply();
                say("✓ Connected to " + o.optString("hostname") + " (" + hst + ")");
            } catch (Exception e) { say("✗ Bad reply: " + e); }
        }).start();
    }

    void discover() {
        say("Searching your network…");
        new Thread(() -> {
            int ip = ((WifiManager) getApplicationContext().getSystemService(WIFI_SERVICE)).getConnectionInfo().getIpAddress();
            if (ip == 0) { say("✗ Not on Wi-Fi"); return; }
            String base = (ip & 0xff) + "." + ((ip >> 8) & 0xff) + "." + ((ip >> 16) & 0xff) + ".";
            AtomicReference<String> found = new AtomicReference<>();
            ExecutorService ex = Executors.newFixedThreadPool(48);
            for (int i = 1; i < 255; i++) {
                final String cand = base + i;
                ex.submit(() -> { if (found.get() == null && Cfg.getStr("http://" + cand + ":" + Cfg.HTTP_PORT + "/stream-info", 400) != null) found.compareAndSet(null, cand); });
            }
            ex.shutdown();
            try { ex.awaitTermination(20, TimeUnit.SECONDS); } catch (InterruptedException ignored) {}
            String f = found.get();
            if (f == null) { say("✗ No server found — type the address"); return; }
            h.post(() -> { host.setText(f); test(); });
        }).start();
    }

    // -------------------------------------------------------------- Artemis install
    void installArtemis() {
        save();
        final String hst = Cfg.host(this);
        String abi = Build.SUPPORTED_ABIS.length > 0 ? Build.SUPPORTED_ABIS[0] : "arm64-v8a";
        final String name = abi.startsWith("arm64") ? "artemis.apk" : abi.startsWith("armeabi") ? "artemis-armv7.apk" : "artemis-x86_64.apk";
        say("Downloading Artemis (" + abi + ")…");
        new Thread(() -> {
            byte[] apk = Cfg.get("http://" + hst + ":" + Cfg.HTTP_PORT + "/apk/" + name, 5000);
            if (apk == null && !name.equals("artemis.apk")) apk = Cfg.get("http://" + hst + ":" + Cfg.HTTP_PORT + "/apk/artemis.apk", 5000);
            if (apk == null) { say("✗ Download failed"); return; }
            try {
                PackageInstaller pi = getPackageManager().getPackageInstaller();
                int id = pi.createSession(new PackageInstaller.SessionParams(PackageInstaller.SessionParams.MODE_FULL_INSTALL));
                PackageInstaller.Session s = pi.openSession(id);
                try (OutputStream os = s.openWrite("artemis.apk", 0, apk.length)) { os.write(apk); s.fsync(os); }
                Intent cb = new Intent(this, InstallReceiver.class);
                int fl = PendingIntent.FLAG_UPDATE_CURRENT | (Build.VERSION.SDK_INT >= 31 ? PendingIntent.FLAG_MUTABLE : 0);
                s.commit(PendingIntent.getBroadcast(this, 7, cb, fl).getIntentSender());
                say("Confirm the install on screen…");
            } catch (Exception e) {
                say("✗ " + e.getMessage() + (e instanceof SecurityException ? " — allow 'Install unknown apps' for VMDroid" : ""));
                h.post(() -> startActivity(new Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, android.net.Uri.parse("package:" + getPackageName()))));
            }
        }).start();
    }

    // -------------------------------------------------------------- pairing
    void pair() {
        save();
        if (Cfg.host(this).isEmpty() || Cfg.p(this).getString("user", "").isEmpty()) { toast("Fill in steps 1 and 2 first"); return; }
        String ml = Cfg.artemisPkg(this);
        if (ml == null) { toast("Install Artemis first (step 3)"); return; }
        if (KeyService.instance == null) { toast("Enable VMDroid in Accessibility first (step 4)"); return; }
        test();
        KeyService.startPairing();
        Intent i = new Intent(); i.setComponent(new ComponentName(ml, "com.limelight.PcView"));
        i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
        startActivity(i);
        h.postDelayed(this::refresh, 1000);
    }

    // -------------------------------------------------------------- app icons
    void chooseApps() {
        save();
        final String hst = Cfg.live(this);
        say("Loading app list…");
        new Thread(() -> {
            String js = Cfg.getStr("http://" + hst + ":" + Cfg.HTTP_PORT + "/apps", 8000);
            if (js == null) { say("✗ Could not load apps"); return; }
            try {
                JSONArray a = new JSONArray(js);
                Set<String> have = new HashSet<>();
                for (ShortcutInfo s : getSystemService(ShortcutManager.class).getPinnedShortcuts()) have.add(s.getId());
                String[] names = new String[a.length()]; String[] pkgs = new String[a.length()]; boolean[] chk = new boolean[a.length()];
                for (int i = 0; i < a.length(); i++) {
                    names[i] = a.getJSONObject(i).getString("name"); pkgs[i] = a.getJSONObject(i).getString("pkg");
                    chk[i] = false;
                    if (have.contains("vm_" + pkgs[i])) names[i] += "  (on home screen)";
                }
                h.post(() -> new AlertDialog.Builder(this).setTitle("Add to home screen")
                        .setMultiChoiceItems(names, chk, (d, w, c) -> chk[w] = c)
                        .setPositiveButton("Add", (d, w) -> {
                            List<String> sel = new ArrayList<>(); List<String> lab = new ArrayList<>();
                            for (int i = 0; i < chk.length; i++) if (chk[i]) { sel.add(pkgs[i]); lab.add(names[i].replace("  (on home screen)", "")); }
                            buildShortcuts(sel, lab);
                        }).setNegativeButton("Cancel", null).show());
                say("");
            } catch (Exception e) { say("✗ " + e); }
        }).start();
    }

    void buildShortcuts(List<String> pkgs, List<String> labels) {
        final String hst = Cfg.live(this);
        new Thread(() -> {
            for (int i = 0; i < pkgs.size(); i++) {
                String pkg = pkgs.get(i);
                byte[] png = Cfg.get("http://" + hst + ":" + Cfg.HTTP_PORT + "/icon/" + pkg, 4000);
                Bitmap bm = png == null ? null : BitmapFactory.decodeByteArray(png, 0, png.length);
                Intent it = new Intent("com.vmdroid.nav.LAUNCH").setClass(this, Launch.class).putExtra("pkg", pkg);
                ShortcutInfo.Builder sb = new ShortcutInfo.Builder(this, "vm_" + pkg).setShortLabel(labels.get(i)).setIntent(it)
                        .setIcon(bm != null ? Icon.createWithAdaptiveBitmap(pad(bm)) : Icon.createWithResource(this, android.R.drawable.sym_def_app_icon));
                synchronized (pinQueue) { pinQueue.add(sb.build()); }
            }
            h.post(this::pinNext);
        }).start();
    }

    void pinNext() {
        ShortcutInfo s;
        synchronized (pinQueue) { if (pinQueue.isEmpty()) { say("Done adding icons"); return; } s = pinQueue.remove(0); }
        getSystemService(ShortcutManager.class).requestPinShortcut(s, null);
        say("Adding " + s.getShortLabel() + " (" + pinQueue.size() + " more after this)");
    }

    static Bitmap pad(Bitmap src) {
        int sz = Math.max(src.getWidth(), src.getHeight()), c = sz * 3 / 2;
        Bitmap b = Bitmap.createBitmap(c, c, Bitmap.Config.ARGB_8888);
        new Canvas(b).drawBitmap(src, (c - src.getWidth()) / 2f, (c - src.getHeight()) / 2f, null);
        return b;
    }

    // -------------------------------------------------------------- ui helpers
    void say(String s) { h.post(() -> status.setText(s)); }
    void toast(String s) { Toast.makeText(this, s, Toast.LENGTH_SHORT).show(); }
    TextView title(LinearLayout l, String t) { TextView v = new TextView(this); v.setText(t); v.setTextSize(20); v.setPadding(0, 36, 0, 8); l.addView(v); return v; }
    TextView text(LinearLayout l, String t) { TextView v = new TextView(this); v.setText(t); v.setTextSize(15); l.addView(v); return v; }
    EditText edit(LinearLayout l, String hint, String val, int type) { EditText e = new EditText(this); e.setHint(hint); e.setText(val); e.setInputType(type); e.setSingleLine(); l.addView(e); return e; }
    Button button(String t, View.OnClickListener c) { Button b = new Button(this); b.setText(t); b.setAllCaps(false); b.setOnClickListener(c); return b; }
    void row(LinearLayout l, View... vs) { LinearLayout r = new LinearLayout(this); for (View v : vs) r.addView(v, new LinearLayout.LayoutParams(0, -2, 1)); l.addView(r); }
}
