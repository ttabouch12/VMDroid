package com.vmdroid.nav;

import android.app.Activity;
import android.app.AlertDialog;
import android.app.PendingIntent;
import android.content.ComponentName;
import android.content.Intent;
import android.content.pm.PackageInstaller;
import android.content.pm.PackageManager;
import android.content.pm.ShortcutInfo;
import android.content.pm.ShortcutManager;
import android.content.res.Configuration;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.Icon;
import android.net.Uri;
import android.net.wifi.WifiManager;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.provider.Settings;
import android.text.InputType;
import android.view.Gravity;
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

/** Guided setup (one "Continue" button), stream quality presets, per-device features, advanced settings. */
public class Main extends Activity {
    EditText host, user, pass, remote;
    TextView status, sLink, sQuality, stepsView, nextTitle, nextDesc;
    Button cont;
    LinearLayout advanced, featureBox;
    final Handler h = new Handler(Looper.getMainLooper());
    final List<ShortcutInfo> pinQueue = new ArrayList<>();
    int bg, card, fg, dim, accent;

    static final String[][] FEATURES = {
            {"notifications", "Notifications", "Server app notifications pop up here, even when the stream is closed"},
            {"clipboard", "Clipboard", "Copy and paste between this device and server apps"},
            {"battery", "Battery", "Server apps see this device's battery"},
            {"vibration", "Vibration", "Server app vibrations buzz this device"},
            {"mic", "Microphone", "Server apps can use this mic, only while they record"},
            {"rotation", "Rotation", "Turning this device rotates the server's Android"}};

    // ------------------------------------------------------------------ layout
    @Override protected void onCreate(Bundle b) {
        super.onCreate(b);
        if (getActionBar() != null) getActionBar().hide();
        boolean dark = (getResources().getConfiguration().uiMode & Configuration.UI_MODE_NIGHT_MASK) == Configuration.UI_MODE_NIGHT_YES;
        bg = dark ? Color.BLACK : Color.rgb(246, 247, 251); card = dark ? Color.rgb(24, 25, 30) : Color.WHITE;
        fg = dark ? Color.rgb(236, 237, 242) : Color.rgb(20, 22, 28); dim = dark ? Color.rgb(150, 152, 165) : Color.rgb(100, 104, 118);
        accent = Color.rgb(92, 140, 255);
        getWindow().setStatusBarColor(bg); getWindow().setNavigationBarColor(bg);
        if (!dark) getWindow().getDecorView().setSystemUiVisibility(View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR);

        ScrollView sv = new ScrollView(this); sv.setBackgroundColor(bg); sv.setFillViewport(true);
        LinearLayout l = new LinearLayout(this); l.setOrientation(LinearLayout.VERTICAL); l.setPadding(dp(20), dp(28), dp(20), dp(48));
        int max = dp(720); LinearLayout wrap = new LinearLayout(this); wrap.setGravity(Gravity.CENTER_HORIZONTAL); wrap.addView(l, new LinearLayout.LayoutParams(-1, -2));
        l.setLayoutParams(new LinearLayout.LayoutParams(Math.min(max, getResources().getDisplayMetrics().widthPixels), -2));
        sv.addView(wrap);

        TextView t = label("VMDroid", 30, fg); t.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL)); l.addView(t);
        l.addView(label("Your server's Android apps, on this device.", 15, dim));

        // --- setup card
        LinearLayout c1 = cardBox(l, "Set up this device");
        stepsView = label("", 15, fg); stepsView.setLineSpacing(dp(4), 1f); c1.addView(stepsView);
        nextTitle = label("", 17, fg); nextTitle.setTypeface(Typeface.DEFAULT_BOLD); nextTitle.setPadding(0, dp(14), 0, dp(2)); c1.addView(nextTitle);
        nextDesc = label("", 14, dim); c1.addView(nextDesc);
        cont = primary("Continue"); cont.setOnClickListener(v -> next()); c1.addView(cont, lp(-1, dp(52), 0, dp(14), 0, 0));
        status = label("", 14, accent); status.setPadding(0, dp(8), 0, 0); c1.addView(status);

        // --- quality
        LinearLayout c2 = cardBox(l, "Stream quality");
        sQuality = label("", 14, dim); c2.addView(sQuality);
        Button q = secondary("Choose a preset…"); q.setOnClickListener(v -> choosePreset()); c2.addView(q, lp(-1, -2, 0, dp(10), 0, 0));

        // --- features
        LinearLayout c3 = cardBox(l, "On this device");
        sLink = label("", 14, dim); c3.addView(sLink);
        featureBox = new LinearLayout(this); featureBox.setOrientation(LinearLayout.VERTICAL); c3.addView(featureBox);
        for (String[] f : FEATURES) {
            Switch sw = new Switch(this); sw.setText(f[1]); sw.setTextColor(fg); sw.setTextSize(16); sw.setTag(f[0]);
            sw.setPadding(0, dp(12), 0, 0);
            sw.setOnCheckedChangeListener((x, on) -> { if (x.isPressed()) { LinkService.setFeature(f[0], on); if (on && f[0].equals("notifications")) askPerms(); if (on && f[0].equals("mic")) askPerms(); } });
            featureBox.addView(sw); featureBox.addView(label(f[2], 13, dim));
        }
        if (Cfg.merged()) {
            Button pa = secondary("Quality per app (e.g. YouTube on Sharp)"); pa.setOnClickListener(v -> perAppQuality());
            c2.addView(pa, lp(-1, -2, 0, dp(6), 0, 0));
        }
        Button ap = secondary("Add more server apps to the home screen"); ap.setOnClickListener(v -> chooseApps()); c3.addView(ap, lp(-1, -2, 0, dp(14), 0, 0));
        Button cp = secondary("Copy an app from this phone to the server"); cp.setOnClickListener(v -> copyApp()); c3.addView(cp, lp(-1, -2, 0, dp(6), 0, 0));
        c3.addView(label("Tip: share any .apk or Play Store link to VMDroid to install it on the server.", 12, dim));
        Button sp = secondary("Check connection speed"); sp.setOnClickListener(v -> speedTest()); c3.addView(sp, lp(-1, -2, 0, dp(6), 0, 0));

        // --- server tools
        LinearLayout c7 = cardBox(l, "Server tools");
        c7.addView(label("Restart parts of the server or see what is wrong. Only devices set up with this server can use these.", 13, dim));
        row(c7, secondary("Diagnose", v -> admin("diag")), secondary("Logs", v -> admin("logs")));
        row(c7, secondary("Restart streaming", v -> confirmAdmin("restart_stream", "Restart the streaming service? Open streams stop.")),
                secondary("Restart Android", v -> confirmAdmin("restart_android", "Restart the server's Android? Takes about a minute.")));
        row(c7, secondary("Reboot server", v -> confirmAdmin("reboot", "Reboot the whole server container? Takes about 2 minutes.")),
                secondary("SSH", v -> openSsh()));
        c7.addView(secondary("Sunshine web page", v -> startActivity(new Intent(Intent.ACTION_VIEW, Uri.parse("https://" + Cfg.live(this) + ":47990")))));

        // --- advanced (collapsed)
        TextView adv = label("Advanced ▾", 15, accent); adv.setPadding(dp(4), dp(22), 0, dp(8)); l.addView(adv);
        advanced = new LinearLayout(this); advanced.setOrientation(LinearLayout.VERTICAL); advanced.setVisibility(View.GONE); l.addView(advanced);
        adv.setOnClickListener(v -> { boolean open = advanced.getVisibility() != View.VISIBLE; advanced.setVisibility(open ? View.VISIBLE : View.GONE); adv.setText(open ? "Advanced ▴" : "Advanced ▾"); });
        LinearLayout c4 = cardBox(advanced, "Server");
        host = edit(c4, "Server address (e.g. 192.168.1.173)", Cfg.host(this), InputType.TYPE_CLASS_TEXT);
        remote = edit(c4, "Away-from-home address (Tailscale IP, optional)", Cfg.remoteHost(this), InputType.TYPE_CLASS_TEXT);
        row(c4, secondary("Find automatically", v -> discover()), secondary("Save & test", v -> test()));
        LinearLayout c5 = cardBox(advanced, "Sunshine login (only if pairing asks for it)");
        user = edit(c5, "Sunshine username", Cfg.p(this).getString("user", ""), InputType.TYPE_CLASS_TEXT);
        pass = edit(c5, "Sunshine password", Cfg.p(this).getString("pass", ""), InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_PASSWORD);
        c5.addView(secondary("Save", v -> { save(); toast("Saved"); }));
        LinearLayout c6 = cardBox(advanced, "Manual steps");
        c6.addView(secondary("Install / update Artemis", v -> installArtemis()));
        c6.addView(secondary("Accessibility settings", v -> startActivity(new Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS))));
        c6.addView(secondary("Pair again", v -> pair()));
        c6.addView(secondary("Wake the server (Wake-on-LAN)", v -> { new Thread(() -> Cfg.wake(this)).start(); toast(Cfg.p(this).getString("wol_mac", "").isEmpty() ? "Server address for waking not known yet" : "Wake signal sent"); }));
        c6.addView(secondary("Open the full Android desktop", v -> startActivity(new Intent(this, Launch.class).putExtra("pkg", ""))));
        int[] s = Cfg.screen(this);
        c6.addView(label("Screen " + s[0] + "×" + s[1] + " @ " + s[2] + " dpi · " + Cfg.deviceName() + " · id " + Cfg.deviceId(this) + " · VMDroid " + BuildConfigVer.NAME, 12, dim));
        setContentView(sv);
    }

    @Override protected void onResume() {
        super.onResume(); refresh();
        if (!Cfg.host(this).isEmpty()) LinkService.start(this, true);
        else if (!searched) { searched = true; discover(); }          // fresh install: look for the server straight away
        h.removeCallbacks(tick); h.postDelayed(tick, 1500);
        if (!pinQueue.isEmpty()) h.postDelayed(this::pinNext, 400);
    }
    @Override protected void onPause() { super.onPause(); h.removeCallbacks(tick); }
    @Override public void onWindowFocusChanged(boolean f) { super.onWindowFocusChanged(f); if (f) LinkService.pushClipboard(this); }
    @Override public void onRequestPermissionsResult(int c, String[] p, int[] r) { LinkService.start(this, true); refresh(); }

    final Runnable tick = new Tick(this);
    static final class Tick implements Runnable {
        final Main m; Tick(Main m) { this.m = m; }
        public void run() { m.refresh(); m.h.postDelayed(this, 1500); }
    }

    // ------------------------------------------------------------------ guided setup
    static final int S_SERVER = 0, S_ARTEMIS = 1, S_ACCESS = 2, S_PAIR = 3, S_QUALITY = 4, S_APPS = 5, S_DONE = 6;
    static final String[] STEP_NAMES = {"Find your server", "Install Artemis (the streaming app)", "Turn on VMDroid in Accessibility",
            "Pair with the server", "Pick stream quality", "Put server apps on this home screen"};

    boolean done(int st) {
        switch (st) {
            case S_SERVER: return !Cfg.host(this).isEmpty() && !Cfg.p(this).getString("uuid", "").isEmpty();
            case S_ARTEMIS: return Cfg.artemisPkg(this) != null;      // always true in the one-app build
            case S_ACCESS: return KeyService.instance != null;
            case S_PAIR: return Cfg.p(this).getBoolean("paired", false);
            case S_QUALITY: return !Cfg.p(this).getString("preset", "").isEmpty();
            case S_APPS: return Cfg.p(this).getBoolean("apps_done", false);
        }
        return true;
    }
    int current() { for (int i = 0; i < S_DONE; i++) if (!done(i)) return i; return S_DONE; }

    boolean autoPaired = false, searched = false;
    void refresh() {
        // one app: pair silently as soon as the server is known; nothing to tap
        if (Cfg.merged() && !autoPaired && done(S_SERVER) && !done(S_PAIR)) { autoPaired = true; pair(); }
        int cur = current();
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < S_DONE; i++) sb.append(done(i) ? "✓  " : i == cur ? "➜  " : "○  ").append(STEP_NAMES[i]).append(i < S_DONE - 1 ? "\n" : "");
        stepsView.setText(sb);
        String[] d = describe(cur);
        nextTitle.setText(d[0]); nextDesc.setText(d[1]); cont.setText(d[2]);
        if (KeyService.pairing) status.setText(KeyService.pairStatus);
        else if (KeyService.applying != null || !KeyService.applyStatus.isEmpty()) status.setText(KeyService.applyStatus);
        Preset p = Cfg.p(this).getString("preset", "").isEmpty() ? null : Preset.get(Cfg.p(this).getString("preset", ""));
        sQuality.setText(p == null ? "Not set yet. Suggested for this device: " + Preset.get(Preset.suggested(this)).name
                : "Current: " + p.name + " · " + p.resolution(this) + ", " + p.fps + " fps, " + p.mbps + " Mbit/s");
        linkStatus();
    }

    String[] describe(int st) {
        switch (st) {
            case S_SERVER: return new String[]{"Find your server", "VMDroid looks for the server on this Wi-Fi.", "Find server"};
            case S_ARTEMIS: return new String[]{"Install Artemis", "Artemis shows the server's screen. VMDroid downloads the right build from your server; confirm the install.", "Install Artemis"};
            case S_ACCESS: return new String[]{"Turn on VMDroid in Accessibility",
                    "Needed for Back / Home / Recents, the menu button, and to set up Artemis for you. Find 'VMDroid' in the list and turn it on."
                            + (Build.VERSION.SDK_INT >= 33 ? "\nIf the switch is greyed out: App info › ⋮ › 'Allow restricted settings', then try again." : ""), "Open Accessibility"};
            case S_PAIR: return new String[]{"Pair with the server", Cfg.merged() ? "Happens by itself in the background." : "VMDroid confirms the pairing code for you.", "Pair now"};
            case S_QUALITY: return new String[]{"Pick stream quality", "VMDroid sets Artemis up for you. You can change this any time.", "Choose quality"};
            case S_APPS: return new String[]{"Add server apps", "Pick which server apps get an icon here.", "Choose apps"};
        }
        return new String[]{"All set", "Tap any server app icon on your home screen. The accessibility button opens Artemis' menu while streaming.", "Open the server's Android"};
    }

    void next() {
        save();
        switch (current()) {
            case S_SERVER: if (Cfg.host(this).isEmpty()) discover(); else test(); break;
            case S_ARTEMIS: installArtemis(); break;
            case S_ACCESS:
                if (Build.VERSION.SDK_INT >= 33) new AlertDialog.Builder(this).setTitle("Turn on VMDroid")
                        .setMessage("In the next screen open 'VMDroid' (sometimes under 'Downloaded apps') and switch it on.\n\nIf it is greyed out, Android is blocking settings for apps installed outside the Play Store: tap 'App info' below, then ⋮ (top right) › 'Allow restricted settings', and come back.")
                        .setPositiveButton("Open Accessibility", (x, y) -> startActivity(new Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS)))
                        .setNeutralButton("App info", (x, y) -> startActivity(new Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:" + getPackageName()))))
                        .show();
                else startActivity(new Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS));
                break;
            case S_PAIR:
                new AlertDialog.Builder(this).setTitle("Server notifications")
                        .setMessage("Show the server's app notifications on this device too? You can change this later.")
                        .setPositiveButton("Yes", (x, y) -> { Cfg.p(this).edit().putBoolean("want_notif", true).apply(); askPerms(); pair(); })
                        .setNegativeButton("No", (x, y) -> { Cfg.p(this).edit().putBoolean("want_notif", false).apply(); askMic(); pair(); }).show();
                break;
            case S_QUALITY: choosePreset(); break;
            case S_APPS: Cfg.p(this).edit().putBoolean("apps_done", true).apply(); chooseApps(); break;
            default: startActivity(new Intent(this, Launch.class).putExtra("pkg", ""));
        }
    }

    void askMic() { if (checkSelfPermission(android.Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) requestPermissions(new String[]{android.Manifest.permission.RECORD_AUDIO}, 4); }

    void pair() {
        save();
        if (Cfg.merged()) {                                   // one app: pair in the background, nothing to watch
            say("Pairing with your server…");
            new Thread(() -> {
                String err = Cfg.directPair(this);
                LinkService.setFeature("notifications", Cfg.p(this).getBoolean("want_notif", false));
                say(err == null ? "✓ Paired" : "✗ Pairing failed: " + err);
                h.post(this::refresh);
            }).start();
            return;
        }
        String ml = Cfg.artemisPkg(this);
        if (ml == null) { toast("Install Artemis first"); return; }
        if (KeyService.instance == null) { toast("Turn on VMDroid in Accessibility first"); return; }
        KeyService.startPairing();
        Intent i = new Intent(); i.setComponent(new ComponentName(ml, "com.limelight.PcView")); i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
        startActivity(i);
        h.postDelayed(() -> LinkService.setFeature("notifications", Cfg.p(this).getBoolean("want_notif", false)), 20000);
    }

    void choosePreset() {
        if (KeyService.instance == null) { toast("Turn on VMDroid in Accessibility first"); return; }
        String cur = Cfg.p(this).getString("preset", Preset.suggested(this)), sug = Preset.suggested(this);
        String[] names = new String[Preset.ALL.length]; int sel = 0;
        for (int i = 0; i < names.length; i++) {
            Preset p = Preset.ALL[i];
            names[i] = p.name + (p.key.equals(sug) ? "  (suggested)" : "") + "\n" + p.resolution(this) + " · " + p.desc;
            if (p.key.equals(cur)) sel = i;
        }
        final int[] pick = {sel};
        new AlertDialog.Builder(this).setTitle("Stream quality")
                .setSingleChoiceItems(names, sel, (d, w) -> pick[0] = w)
                .setPositiveButton("Apply", (d, w) -> {
                    LinkService.finishGame();
                    if (KeyService.startApply(Preset.ALL[pick[0]])) say(Cfg.merged() ? KeyService.applyStatus : "Setting up Artemis… don't touch the screen for ~20 seconds.");
                    else toast("Install Artemis and turn on Accessibility first");
                })
                .setNegativeButton("Cancel", null).show();
    }

    void copyApp() {
        android.content.pm.PackageManager pm = getPackageManager();
        List<android.content.pm.ApplicationInfo> apps = new ArrayList<>();
        for (android.content.pm.ApplicationInfo ai : pm.getInstalledApplications(0))
            if ((ai.flags & android.content.pm.ApplicationInfo.FLAG_SYSTEM) == 0 && pm.getLaunchIntentForPackage(ai.packageName) != null
                    && !ai.packageName.equals(getPackageName())) apps.add(ai);
        java.util.Collections.sort(apps, (a, b) -> pm.getApplicationLabel(a).toString().compareToIgnoreCase(pm.getApplicationLabel(b).toString()));
        String[] names = new String[apps.size()];
        for (int i = 0; i < names.length; i++) names[i] = pm.getApplicationLabel(apps.get(i)).toString();
        new AlertDialog.Builder(this).setTitle("Copy to the server").setItems(names, (d, w) -> {
            say("Sending " + names[w] + " to your server…");
            new Thread(() -> { ServerInstall.copyInstalled(getApplicationContext(), apps.get(w), names[w]); say("Done: check the notification"); }).start();
        }).show();
    }

    void confirmAdmin(String action, String q) {
        new AlertDialog.Builder(this).setMessage(q).setPositiveButton("Yes", (d, w) -> admin(action)).setNegativeButton("Cancel", null).show();
    }

    void admin(String action) {
        say("Asking the server…");
        new Thread(() -> {
            String res = null;
            try {
                java.net.HttpURLConnection hc = (java.net.HttpURLConnection) new java.net.URL("http://" + Cfg.live(this) + ":" + Cfg.HTTP_PORT + "/admin").openConnection();
                hc.setConnectTimeout(3000); hc.setReadTimeout(70000); hc.setDoOutput(true); hc.setRequestProperty("Content-Type", "application/json");
                JSONObject o = new JSONObject().put("action", action).put("id", Cfg.deviceId(this)).put("token", Cfg.p(this).getString("token", ""));
                try (OutputStream os = hc.getOutputStream()) { os.write(o.toString().getBytes()); }
                JSONObject r = new JSONObject(new String(Cfg.readAll(hc.getInputStream())));
                res = r.optBoolean("ok") ? r.optString("text") : "Refused: " + r.optString("error");
            } catch (Exception e) { res = "Server not reachable: " + e.getMessage(); }
            final String text = res;
            h.post(() -> {
                say("");
                TextView tv = label(text, 12, fg); tv.setTypeface(Typeface.MONOSPACE); tv.setTextIsSelectable(true); tv.setPadding(dp(18), dp(12), dp(18), dp(12));
                ScrollView sv = new ScrollView(this); sv.addView(tv);
                new AlertDialog.Builder(this).setTitle(action.replace('_', ' ')).setView(sv).setPositiveButton("OK", null).show();
            });
        }).start();
    }

    void openSsh() {
        String uri = "ssh://root@" + Cfg.live(this);
        try { startActivity(new Intent(Intent.ACTION_VIEW, Uri.parse(uri))); }
        catch (Exception e) {
            ((android.content.ClipboardManager) getSystemService(CLIPBOARD_SERVICE)).setPrimaryClip(android.content.ClipData.newPlainText("ssh", "ssh root@" + Cfg.live(this)));
            new AlertDialog.Builder(this).setTitle("SSH").setMessage("No SSH app found. Copied: ssh root@" + Cfg.live(this)
                    + "\n\nInstall an SSH app (Termux, JuiceSSH, ConnectBot) and paste it there. The server's container accepts the root password or your SSH key.")
                    .setPositiveButton("OK", null).show();
        }
    }

    void perAppQuality() {
        final String hst = Cfg.live(this);
        new Thread(() -> {
            String body = Cfg.getStr("http://" + hst + ":" + Cfg.HTTP_PORT + "/apps", 5000);
            if (body == null) { say("Server not reachable"); return; }
            try {
                JSONArray a = new JSONArray(body);
                String[] names = new String[a.length()], pkgs = new String[a.length()];
                for (int i = 0; i < a.length(); i++) {
                    pkgs[i] = a.getJSONObject(i).getString("pkg");
                    String k = Cfg.p(this).getString("preset_app_" + pkgs[i], "");
                    names[i] = a.getJSONObject(i).getString("name") + (k.isEmpty() ? "" : "  ·  " + Preset.get(k).name);
                }
                h.post(() -> new AlertDialog.Builder(this).setTitle("Pick an app").setItems(names, (d, w) -> {
                    String[] opts = new String[Preset.ALL.length + 1]; opts[0] = "Same as this device";
                    for (int i = 0; i < Preset.ALL.length; i++) opts[i + 1] = Preset.ALL[i].name + " · " + Preset.ALL[i].fps + " fps, " + Preset.ALL[i].mbps + " Mbit/s";
                    new AlertDialog.Builder(this).setTitle(names[w].split("  ·  ")[0]).setItems(opts, (d2, o) -> {
                        Cfg.p(this).edit().putString("preset_app_" + pkgs[w], o == 0 ? "" : Preset.ALL[o - 1].key).apply();
                        toast("Saved");
                    }).show();
                }).show());
            } catch (Exception e) { say("Bad app list"); }
        }).start();
    }

    void linkStatus() {
        if (sLink == null) return;
        sLink.setText(LinkService.connected ? "Connected to " + LinkService.liveHost + (LinkService.rtt >= 0 ? " · " + LinkService.rtt + " ms" : "")
                : Cfg.host(this).isEmpty() ? "Not set up yet" : "Connecting to the server…");
        LinkService ls = LinkService.inst;
        for (int i = 0; i < featureBox.getChildCount(); i++) {
            View v = featureBox.getChildAt(i);
            if (v instanceof Switch && ls != null) {
                Switch sw = (Switch) v; String k = (String) sw.getTag();
                boolean on = ls.features.optBoolean(k, !k.equals("notifications"));
                if (sw.isChecked() != on && !sw.isPressed()) sw.setChecked(on);
                sw.setEnabled(LinkService.connected && LinkService.trusted);
            }
        }
    }

    void save() {
        if (host == null) return;
        Cfg.p(this).edit().putString("host", host.getText().toString().trim())
                .putString("host_remote", remote.getText().toString().trim())
                .putString("user", user.getText().toString()).putString("pass", pass.getText().toString()).apply();
    }

    void test() {
        save();
        final String hst = Cfg.host(this);
        say("Testing " + hst + "…");
        new Thread(() -> {
            String si = Cfg.getStr("http://" + hst + ":" + Cfg.HTTP_PORT + "/stream-info", 3000);
            if (si == null) { say("✗ No VMDroid server at " + hst); return; }
            try {
                JSONObject o = new JSONObject(si);
                if (o.optString("ts_ip").startsWith("100.")) Cfg.p(this).edit().putString("host_remote", o.optString("ts_ip")).apply();
                Cfg.p(this).edit().putString("uuid", o.optString("uuid")).putString("hostname", o.optString("hostname"))
                        .putString("appid", o.optString("appid")).putString("appname", o.optString("appname", "Android")).apply();
                say("✓ Connected to " + o.optString("hostname") + " (" + hst + ")");
            } catch (Exception e) { say("✗ Bad reply: " + e); }
        }).start();
    }

    /** Find the server: on this Wi-Fi, and over Tailscale (the server is "vmdroid" on your tailnet), so setup works away from home too. */
    void discover() {
        say("Looking for your server (home Wi-Fi and Tailscale)…");
        new Thread(() -> {
            AtomicReference<String> found = new AtomicReference<>();
            ExecutorService ex = Executors.newFixedThreadPool(48);
            // 1. Tailscale: MagicDNS name, then any remembered remote address
            for (String name : new String[]{"vmdroid", Cfg.remoteHost(this)}) {
                if (name.isEmpty()) continue;
                ex.submit(() -> {
                    try {
                        String ipAddr = java.net.InetAddress.getByName(name).getHostAddress();
                        if (Cfg.getStr("http://" + ipAddr + ":" + Cfg.HTTP_PORT + "/stream-info", 2500) != null) {
                            Cfg.p(this).edit().putString("host_remote", ipAddr).apply();
                            found.compareAndSet(null, "ts:" + ipAddr);
                        }
                    } catch (Exception ignored) {}
                });
            }
            // 2. home Wi-Fi: scan the local subnet (wins over Tailscale when both answer)
            int ip = 0;
            try { ip = ((WifiManager) getApplicationContext().getSystemService(WIFI_SERVICE)).getConnectionInfo().getIpAddress(); } catch (Exception ignored) {}
            if (ip != 0) {
                String base = (ip & 0xff) + "." + ((ip >> 8) & 0xff) + "." + ((ip >> 16) & 0xff) + ".";
                for (int i = 1; i < 255; i++) {
                    final String cand = base + i;
                    ex.submit(() -> { if (Cfg.getStr("http://" + cand + ":" + Cfg.HTTP_PORT + "/stream-info", 400) != null) found.set(cand); });
                }
            }
            ex.shutdown();
            try { ex.awaitTermination(20, TimeUnit.SECONDS); } catch (InterruptedException ignored) {}
            String f = found.get();
            if (f == null) { say("✗ No server found. On mobile data, turn Tailscale on; or type the address under Advanced."); return; }
            final String addr = f.startsWith("ts:") ? f.substring(3) : f;
            h.post(() -> { host.setText(addr); test(); });
        }).start();
    }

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

    void askPerms() {
        java.util.List<String> want = new java.util.ArrayList<>();
        want.add(android.Manifest.permission.RECORD_AUDIO);
        if (Build.VERSION.SDK_INT >= 33) want.add("android.permission.POST_NOTIFICATIONS");
        requestPermissions(want.toArray(new String[0]), 3);
    }
    // ------------------------------------------------------------------ ui helpers
    int dp(int v) { return Math.round(v * getResources().getDisplayMetrics().density); }
    void say(String s) { h.post(() -> status.setText(s)); }
    void toast(String s) { Toast.makeText(this, s, Toast.LENGTH_SHORT).show(); }
    TextView label(String s, int sp, int color) { TextView v = new TextView(this); v.setText(s); v.setTextSize(sp); v.setTextColor(color); return v; }
    LinearLayout.LayoutParams lp(int w, int hh, int l, int t, int r, int b) { LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(w, hh); p.setMargins(l, t, r, b); return p; }
    LinearLayout cardBox(LinearLayout parent, String title) {
        TextView t = label(title.toUpperCase(), 12, accent); t.setLetterSpacing(0.08f); t.setPadding(dp(4), dp(22), 0, dp(8)); parent.addView(t);
        LinearLayout c = new LinearLayout(this); c.setOrientation(LinearLayout.VERTICAL); c.setPadding(dp(18), dp(16), dp(18), dp(18));
        GradientDrawable g = new GradientDrawable(); g.setColor(card); g.setCornerRadius(dp(20)); c.setBackground(g);
        parent.addView(c, new LinearLayout.LayoutParams(-1, -2)); return c;
    }
    Button primary(String s) {
        Button b = new Button(this); b.setText(s); b.setAllCaps(false); b.setTextColor(Color.WHITE); b.setTextSize(16);
        GradientDrawable g = new GradientDrawable(); g.setColor(accent); g.setCornerRadius(dp(26)); b.setBackground(g); b.setStateListAnimator(null); return b;
    }
    Button secondary(String s) {
        Button b = new Button(this); b.setText(s); b.setAllCaps(false); b.setTextColor(accent); b.setTextSize(15);
        GradientDrawable g = new GradientDrawable(); g.setColor(Color.TRANSPARENT); g.setStroke(dp(1), Color.argb(90, 92, 140, 255)); g.setCornerRadius(dp(22));
        b.setBackground(g); b.setStateListAnimator(null); return b;
    }
    Button secondary(String s, View.OnClickListener c) { Button b = secondary(s); b.setOnClickListener(c); return b; }
    EditText edit(LinearLayout l, String hint, String val, int type) {
        EditText e = new EditText(this); e.setHint(hint); e.setText(val); e.setInputType(type); e.setSingleLine(); e.setTextColor(fg); e.setHintTextColor(dim); l.addView(e); return e;
    }
    void row(LinearLayout l, View... vs) {
        LinearLayout r = new LinearLayout(this);
        for (View v : vs) { LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(0, -2, 1); p.setMargins(dp(3), dp(6), dp(3), 0); r.addView(v, p); }
        l.addView(r);
    }
}
