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
import android.view.inputmethod.EditorInfo;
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

/**
 * VMDroid's main screen. Until the device is set up it shows the setup steps; after that it is a tabbed app:
 * Home (status, open Android), Apps (server apps, installing apps), Server (diagnostics, logs, terminal, restarts)
 * and Settings (stream quality, device features, the server Android's settings, advanced).
 */
public class Main extends Activity {
    final Handler h = new Handler(Looper.getMainLooper());
    final List<ShortcutInfo> pinQueue = new ArrayList<>();
    int bg, card, fg, dim, accent, tileC; boolean dark;
    FrameLayout content; LinearLayout tabBar; TextView status; int tab = 0;
    EditText host, user, pass, remote;            // live in Settings › Advanced (also used by setup)
    TextView stepsView, nextTitle, nextDesc, sLink, homeStatus; Button cont;
    LinearLayout featureBox, appsGrid, vmBox, healthBox; JSONObject vm; int appsMax;
    View openChoice;                              // the expanded choice list in Settings › Server's Android
    static String lastDiag;                       // last health report, shown at once when the Server tab opens
    static final String[] TABS = {"Home", "Apps", "Server", "Settings"};
    static final String[] TAB_ICONS = {"⌂", "▦", "▤", "⚙"};

    static final String[][] FEATURES = {
            {"notifications", "Notifications", "Server app notifications pop up here, even when the stream is closed"},
            {"clipboard", "Clipboard", "Copy and paste between this device and server apps"},
            {"battery", "Battery", "Server apps see this device's battery"},
            {"vibration", "Vibration", "Server app vibrations buzz this device"},
            {"mic", "Microphone", "Server apps can use this mic, only while they record"},
            {"rotation", "Rotation", "Turning this device rotates the server's Android"}};

    // ------------------------------------------------------------------ frame
    @Override protected void onCreate(Bundle b) {
        super.onCreate(b);
        if (getActionBar() != null) getActionBar().hide();
        // the keyboard only opens when a text box is tapped
        getWindow().setSoftInputMode(android.view.WindowManager.LayoutParams.SOFT_INPUT_STATE_ALWAYS_HIDDEN | android.view.WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE);
        dark = (getResources().getConfiguration().uiMode & Configuration.UI_MODE_NIGHT_MASK) == Configuration.UI_MODE_NIGHT_YES;
        bg = dark ? Color.BLACK : Color.rgb(246, 247, 251); card = dark ? Color.rgb(24, 25, 30) : Color.WHITE;
        fg = dark ? Color.rgb(236, 237, 242) : Color.rgb(20, 22, 28); dim = dark ? Color.rgb(150, 152, 165) : Color.rgb(100, 104, 118);
        tileC = dark ? Color.rgb(34, 36, 44) : Color.rgb(236, 240, 250);
        accent = Color.rgb(92, 140, 255);
        getWindow().setStatusBarColor(bg); getWindow().setNavigationBarColor(card);
        if (!dark) getWindow().getDecorView().setSystemUiVisibility(View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR | View.SYSTEM_UI_FLAG_LIGHT_NAVIGATION_BAR);
        LinearLayout root = new LinearLayout(this); root.setOrientation(LinearLayout.VERTICAL); root.setBackgroundColor(bg);
        content = new FrameLayout(this); root.addView(content, new LinearLayout.LayoutParams(-1, 0, 1));
        status = label("", 13, accent); status.setPadding(dp(20), dp(4), dp(20), dp(4)); status.setGravity(Gravity.CENTER);
        root.addView(status, new LinearLayout.LayoutParams(-1, -2));
        tabBar = new LinearLayout(this); tabBar.setBackgroundColor(card); tabBar.setPadding(0, dp(6), 0, dp(6));
        for (int i = 0; i < TABS.length; i++) {
            final int k = i;
            LinearLayout t = new LinearLayout(this); t.setOrientation(LinearLayout.VERTICAL); t.setGravity(Gravity.CENTER);
            TextView ic = label(TAB_ICONS[i], 20, dim); ic.setGravity(Gravity.CENTER); t.addView(ic);
            TextView tx = label(TABS[i], 12, dim); tx.setGravity(Gravity.CENTER); t.addView(tx);
            t.setOnClickListener(v -> showTab(k));
            tabBar.addView(t, new LinearLayout.LayoutParams(0, dp(56), 1));
        }
        root.addView(tabBar, new LinearLayout.LayoutParams(-1, -2));
        setContentView(root);
        buildAdvancedFields();
        if (setupDone()) showTab(Cfg.p(this).getInt("tab", 0)); else showSetup();
    }

    @Override protected void onResume() {
        super.onResume();
        if (!Cfg.host(this).isEmpty()) LinkService.start(this, true);
        else if (!searched) { searched = true; discover(); }
        h.removeCallbacks(tick); h.postDelayed(tick, 1200);
        if (!pinQueue.isEmpty()) h.postDelayed(this::pinNext, 400);
    }
    @Override protected void onPause() { super.onPause(); h.removeCallbacks(tick); }
    @Override public void onWindowFocusChanged(boolean f) { super.onWindowFocusChanged(f); if (f) LinkService.pushClipboard(this); }
    @Override public void onRequestPermissionsResult(int c, String[] p, int[] r) { LinkService.start(this, true); }
    @Override public void onBackPressed() { if (tab != 0 && setupDone()) showTab(0); else super.onBackPressed(); }

    final Runnable tick = new Tick(this);
    static final class Tick implements Runnable {
        final Main m; Tick(Main m) { this.m = m; }
        public void run() { m.refresh(); m.h.postDelayed(this, 1500); }
    }

    void refresh() {
        if (!setupDone()) { if (stepsView != null) refreshSetup(); return; }
        if (stepsView != null) { showTab(0); return; }               // setup just finished
        if (homeStatus != null) homeStatus.setText(statusLine());
        if (KeyService.pairing) say(KeyService.pairStatus);
        if (sLink != null) linkStatus();
    }

    void showTab(int k) {
        tab = k; Cfg.p(this).edit().putInt("tab", k).apply();
        stepsView = null; homeStatus = null; sLink = null; appsGrid = null; healthBox = null; vmBox = null; openChoice = null;
        tabBar.setVisibility(View.VISIBLE);
        for (int i = 0; i < tabBar.getChildCount(); i++) {
            LinearLayout t = (LinearLayout) tabBar.getChildAt(i);
            int c = i == k ? accent : dim;
            ((TextView) t.getChildAt(0)).setTextColor(c); ((TextView) t.getChildAt(1)).setTextColor(c);
        }
        content.removeAllViews();
        LinearLayout page = page(TABS[k]);
        if (k == 0) buildHome(page); else if (k == 1) buildApps(page); else if (k == 2) buildServer(page); else buildSettings(page);
    }

    LinearLayout page(String title) {
        ScrollView sv = new ScrollView(this); sv.setFillViewport(true);
        LinearLayout l = new LinearLayout(this); l.setOrientation(LinearLayout.VERTICAL); l.setPadding(dp(20), dp(24), dp(20), dp(24));
        LinearLayout wrap = new LinearLayout(this); wrap.setGravity(Gravity.CENTER_HORIZONTAL);
        wrap.addView(l, new LinearLayout.LayoutParams(Math.min(dp(720), getResources().getDisplayMetrics().widthPixels), -2));
        sv.addView(wrap); content.addView(sv);
        sv.setAlpha(0f); sv.animate().alpha(1f).setDuration(160).start();     // soft cross-fade between tabs
        TextView t = label(title, 30, fg); t.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL)); l.addView(t);
        return l;
    }

    // ------------------------------------------------------------------ setup (once)
    static final int S_SERVER = 0, S_ARTEMIS = 1, S_ACCESS = 2, S_PAIR = 3, S_QUALITY = 4, S_DONE = 5;
    static final String[] STEP_NAMES = {"Find your server", "Install the streaming app", "Turn on VMDroid in Accessibility", "Pair with the server", "Pick stream quality"};
    boolean searched, autoPaired;

    boolean done(int st) {
        switch (st) {
            case S_SERVER: return !Cfg.host(this).isEmpty() && !Cfg.p(this).getString("uuid", "").isEmpty();
            case S_ARTEMIS: return Cfg.artemisPkg(this) != null;
            case S_ACCESS: return KeyService.instance != null || Cfg.p(this).getBoolean("a11y_seen", false);
            case S_PAIR: return Cfg.p(this).getBoolean("paired", false);
            case S_QUALITY: return !Cfg.p(this).getString("preset", "").isEmpty();
        }
        return true;
    }
    boolean setupDone() { return Cfg.p(this).getBoolean("setup_done", false); }
    int current() { for (int i = 0; i < S_DONE; i++) if (!done(i)) return i; return S_DONE; }

    void showSetup() {
        tabBar.setVisibility(View.GONE); content.removeAllViews();
        LinearLayout l = page("VMDroid");
        l.addView(label("Your server's Android apps, on this device. Set up once, then you're done.", 15, dim));
        LinearLayout c = cardBox(l, "Set up this device");
        stepsView = label("", 16, fg); stepsView.setLineSpacing(dp(6), 1f); c.addView(stepsView);
        nextTitle = label("", 18, fg); nextTitle.setTypeface(Typeface.DEFAULT_BOLD); nextTitle.setPadding(0, dp(16), 0, dp(2)); c.addView(nextTitle);
        nextDesc = label("", 14, dim); c.addView(nextDesc);
        cont = primary("Continue"); cont.setOnClickListener(v -> next()); c.addView(cont, lp(-1, dp(54), 0, dp(16), 0, 0));
        LinearLayout adv = cardBox(l, "Server not found?");
        adv.addView(label("Type its address (home Wi-Fi or Tailscale) and tap Save.", 13, dim));
        reparent(host, adv); reparent(remote, adv);
        adv.addView(secondary("Save & test", v -> test()));
        refreshSetup();
    }
    void reparent(View v, LinearLayout to) { if (v.getParent() != null) ((android.view.ViewGroup) v.getParent()).removeView(v); to.addView(v); }

    void refreshSetup() {
        if (KeyService.instance != null) Cfg.p(this).edit().putBoolean("a11y_seen", true).apply();
        if (Cfg.merged() && !autoPaired && done(S_SERVER) && !done(S_PAIR)) { autoPaired = true; pair(); }
        int cur = current();
        if (cur == S_DONE) { Cfg.p(this).edit().putBoolean("setup_done", true).apply(); showTab(0); return; }
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < S_DONE; i++) {
            if (i == S_ARTEMIS && Cfg.merged()) continue;
            sb.append(done(i) ? "✓  " : i == cur ? "➜  " : "○  ").append(STEP_NAMES[i]).append("\n");
        }
        stepsView.setText(sb.toString().trim());
        String[] d = describe(cur);
        nextTitle.setText(d[0]); nextDesc.setText(d[1]); cont.setText(d[2]);
        if (KeyService.pairing) say(KeyService.pairStatus);
        else if (KeyService.applying != null) say(KeyService.applyStatus);
    }

    String[] describe(int st) {
        switch (st) {
            case S_SERVER: return new String[]{"Find your server", "Looking on this Wi-Fi and on Tailscale.", "Search again"};
            case S_ARTEMIS: return new String[]{"Install the streaming app", "VMDroid downloads it from your server; confirm the install.", "Install"};
            case S_ACCESS: return new String[]{"Turn on VMDroid in Accessibility",
                    "Needed for Back / Home / Recents and the in-stream menu button. Find 'VMDroid' and switch it on."
                            + (Build.VERSION.SDK_INT >= 33 ? "\nGreyed out? App info › ⋮ › 'Allow restricted settings', then try again." : ""), "Open Accessibility"};
            case S_PAIR: return new String[]{"Pair with the server", Cfg.merged() ? "Happens by itself in the background." : "VMDroid confirms the pairing code for you.", "Pair now"};
            case S_QUALITY: return new String[]{"Pick stream quality", "You can change it any time in Settings.", "Choose quality"};
        }
        return new String[]{"All set", "", "Open"};
    }

    void next() {
        switch (current()) {
            case S_SERVER: if (Cfg.host(this).isEmpty()) discover(); else test(); break;
            case S_ARTEMIS: installArtemis(); break;
            case S_ACCESS:
                new AlertDialog.Builder(this).setTitle("Turn on VMDroid")
                        .setMessage("In the next screen open 'VMDroid' (sometimes under 'Downloaded apps') and switch it on.\n\nIf it is greyed out: tap 'App info' below, then ⋮ (top right) › 'Allow restricted settings', and come back.")
                        .setPositiveButton("Open Accessibility", (x, y) -> startActivity(new Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS)))
                        .setNeutralButton("App info", (x, y) -> startActivity(new Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:" + getPackageName()))))
                        .show();
                break;
            case S_PAIR: pair(); break;
            case S_QUALITY: choosePreset(); break;
        }
    }

    void pair() {
        save();
        if (Cfg.merged()) {
            say("Pairing with your server…");
            new Thread(() -> {
                String err = Cfg.directPair(this);
                say(err == null ? "✓ Paired" : "✗ Pairing failed: " + err);
            }).start();
            return;
        }
        String ml = Cfg.artemisPkg(this);
        if (ml == null) { toast("Install the streaming app first"); return; }
        if (KeyService.instance == null) { toast("Turn on VMDroid in Accessibility first"); return; }
        KeyService.startPairing();
        Intent i = new Intent(); i.setComponent(new ComponentName(ml, "com.limelight.PcView")); i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
        startActivity(i);
    }

    // ------------------------------------------------------------------ Home
    void buildHome(LinearLayout l) {
        homeStatus = label(statusLine(), 15, dim); l.addView(homeStatus);
        Button open = primary("Open the server's Android");
        open.setOnClickListener(v -> startActivity(new Intent("com.vmdroid.nav.LAUNCH").setClass(this, Launch.class).putExtra("pkg", "")));
        l.addView(open, lp(-1, dp(56), 0, dp(20), 0, 0));
        LinearLayout c = cardBox(l, "Your apps");
        appsGrid = new LinearLayout(this); appsGrid.setOrientation(LinearLayout.VERTICAL); c.addView(appsGrid);
        appsMax = 8; loadApps(false);
        TextView all = linkButton("See all apps  ›"); all.setOnClickListener(v -> showTab(1)); c.addView(all);
        LinearLayout q = cardBox(l, "Quick");
        row(q, secondary("Quality", v -> choosePreset()), secondary("Speed test", v -> speedTest()));
        row(q, secondary("Install app", v -> installMenu()), secondary("Wake server", v -> { new Thread(() -> Cfg.wake(this)).start(); toast("Wake signal sent"); }));
    }

    String statusLine() {
        Preset p = Preset.get(Cfg.p(this).getString("preset", Preset.suggested(this)));
        String net = LinkService.connected ? "● Connected to " + Cfg.p(this).getString("hostname", "server")
                + (LinkService.liveHost != null && LinkService.liveHost.startsWith("100.") ? " over Tailscale" : "")
                + (LinkService.rtt >= 0 ? " · " + LinkService.rtt + " ms" : "") : "○ Connecting to your server…";
        return net + "\nQuality: " + p.name + " · " + p.resolution(this) + ", " + p.fps + " fps, " + p.mbps + " Mbit/s";
    }

    // ------------------------------------------------------------------ Apps
    void buildApps(LinearLayout l) {
        l.addView(label("Tap to open. Long-press for a home-screen icon or its own quality.", 14, dim));
        Button inst = primary("Install an app on the server"); inst.setOnClickListener(v -> installMenu());
        l.addView(inst, lp(-1, dp(52), 0, dp(16), 0, 0));
        LinearLayout c = cardBox(l, "On your server");
        appsGrid = new LinearLayout(this); appsGrid.setOrientation(LinearLayout.VERTICAL); c.addView(appsGrid);
        appsMax = 999; loadApps(false);
        TextView rf = linkButton("↻  Refresh list"); rf.setOnClickListener(v -> { say("Updating the app list…"); loadApps(true); }); c.addView(rf);
        LinearLayout c2 = cardBox(l, "Home-screen icons");
        c2.addView(secondary("Choose apps for this home screen", v -> chooseApps()));
        Switch auto = new Switch(this); auto.setText("Offer an icon when a new app is installed"); auto.setTextColor(fg); auto.setTextSize(15);
        auto.setChecked(Cfg.p(this).getBoolean(AppSync.PREF_AUTO, true));
        auto.setOnCheckedChangeListener((x, on) -> Cfg.p(this).edit().putBoolean(AppSync.PREF_AUTO, on).apply());
        c2.addView(auto, lp(-1, -2, 0, dp(10), 0, 0));
    }

    /**
     * Server apps as an icon grid (4 per row). The list comes from UiAppCache (memory, then disk) so tab switches are
     * instant; it is refreshed in the background only when older than a few minutes, or when force is set.
     */
    void loadApps(boolean force) {
        final LinearLayout grid = appsGrid; if (grid == null) return;
        List<String[]> cached = UiAppCache.get(this);
        if (cached != null) renderApps(grid, cached, appsMax, false);
        else { grid.removeAllViews(); grid.addView(label("Loading your apps…", 14, dim)); }
        if ((!force && cached != null && !UiAppCache.stale()) || UiAppCache.refreshing) return;
        UiAppCache.refreshing = true;
        new Thread(() -> {
            int r = UiAppCache.refresh(getApplicationContext());
            h.post(() -> {
                UiAppCache.refreshing = false;
                if (force) say(r == UiAppCache.FAILED ? "✗ Server not reachable right now" : "✓ App list is up to date");
                if (appsGrid == null) return;                 // tab changed meanwhile: the next visit shows the new list
                if (r == UiAppCache.CHANGED) renderApps(appsGrid, UiAppCache.apps, appsMax, true);
                else if (r == UiAppCache.FAILED && UiAppCache.apps == null) { appsGrid.removeAllViews(); appsGrid.addView(label("Server not reachable right now.", 14, dim)); }
            });
        }).start();
    }

    void renderApps(LinearLayout grid, List<String[]> all, int max, boolean animate) {
        grid.removeAllViews();
        LinearLayout row = null; List<String> missing = new ArrayList<>(); int n = Math.min(max, all.size());
        for (int i = 0; i < n; i++) {
            if (i % 4 == 0) { row = new LinearLayout(this); grid.addView(row); }
            final String[] ap = all.get(i);
            LinearLayout cell = new LinearLayout(this); cell.setOrientation(LinearLayout.VERTICAL); cell.setGravity(Gravity.CENTER_HORIZONTAL);
            cell.setPadding(0, dp(10), 0, dp(6)); cell.setBackground(UiKit.ripple(Color.TRANSPARENT, dp(16), UiKit.rippleColor(this)));
            ImageView iv = new ImageView(this); iv.setTag("icon:" + ap[0]);
            Bitmap bm = UiAppCache.memIcon(ap[0]);
            if (bm != null) iv.setImageBitmap(bm); else { iv.setImageResource(android.R.drawable.sym_def_app_icon); iv.setAlpha(0.35f); missing.add(ap[0]); }
            cell.addView(iv, new LinearLayout.LayoutParams(dp(52), dp(52)));
            TextView nm = label(ap[1], 12, fg); nm.setGravity(Gravity.CENTER); nm.setMaxLines(1); nm.setEllipsize(android.text.TextUtils.TruncateAt.END);
            nm.setPadding(dp(2), dp(6), dp(2), 0); cell.addView(nm);
            cell.setOnClickListener(v -> startActivity(new Intent("com.vmdroid.nav.LAUNCH").setClass(this, Launch.class).putExtra("pkg", ap[0]).putExtra("name", ap[1])));
            cell.setOnLongClickListener(v -> { appMenu(ap[0], ap[1]); return true; });
            row.addView(cell, new LinearLayout.LayoutParams(0, -2, 1));
            if (animate) UiKit.fadeIn(cell, i);
        }
        if (row != null) for (int k = row.getChildCount(); k < 4; k++) row.addView(new View(this), new LinearLayout.LayoutParams(0, 1, 1));
        if (n == 0) grid.addView(label("No apps yet.", 14, dim));
        if (missing.isEmpty()) return;
        // icons not in memory yet: disk cache first, the server only for ones never fetched
        new Thread(() -> {
            for (String pkg : missing) {
                Bitmap b = UiAppCache.loadIcon(getApplicationContext(), pkg);
                h.post(() -> {
                    View v = grid.findViewWithTag("icon:" + pkg);
                    if (!(v instanceof ImageView)) return;
                    if (b != null) ((ImageView) v).setImageBitmap(b);
                    v.animate().alpha(1f).setDuration(200).start();
                });
            }
        }).start();
    }

    void appMenu(String pkg, String name) {
        List<String> items = new ArrayList<>();
        items.add("Add icon to home screen");
        if (Cfg.merged()) items.add("Quality for this app");
        new AlertDialog.Builder(this).setTitle(name).setItems(items.toArray(new String[0]), (d, w) -> {
            if (w == 0) new Thread(() -> {
                ShortcutInfo si = AppSync.shortcut(this, Cfg.live(this), pkg, name);
                h.post(() -> { try { getSystemService(ShortcutManager.class).requestPinShortcut(si, null); } catch (Exception ignored) {} });
            }).start();
            else {
                String[] opts = new String[Preset.ALL.length + 1]; opts[0] = "Same as this device";
                for (int i = 0; i < Preset.ALL.length; i++) opts[i + 1] = Preset.ALL[i].name + " · " + Preset.ALL[i].fps + " fps, " + Preset.ALL[i].mbps + " Mbit/s";
                new AlertDialog.Builder(this).setTitle(name).setItems(opts, (d2, o) -> {
                    Cfg.p(this).edit().putString("preset_app_" + pkg, o == 0 ? "" : Preset.ALL[o - 1].key).apply(); toast("Saved");
                }).show();
            }
        }).show();
    }

    // ------------------------------------------------------------------ installing apps
    static final int PICK_APK = 41;
    void installMenu() {
        new AlertDialog.Builder(this).setTitle("Install on the server").setItems(new String[]{
                "Choose an APK file on this device", "Copy an app installed on this device", "Play Store link or app name"}, (d, w) -> {
            if (w == 0) {
                Intent i = new Intent(Intent.ACTION_OPEN_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE).setType("*/*")
                        .putExtra(Intent.EXTRA_MIME_TYPES, new String[]{"application/vnd.android.package-archive", "application/octet-stream"})
                        .putExtra(Intent.EXTRA_ALLOW_MULTIPLE, true);
                startActivityForResult(i, PICK_APK);
            } else if (w == 1) copyApp();
            else storeLink();
        }).show();
    }

    @Override protected void onActivityResult(int req, int res, Intent data) {
        if (req != PICK_APK || res != RESULT_OK || data == null) return;
        final List<Uri> uris = new ArrayList<>();
        if (data.getClipData() != null) for (int i = 0; i < data.getClipData().getItemCount(); i++) uris.add(data.getClipData().getItemAt(i).getUri());
        else if (data.getData() != null) uris.add(data.getData());
        say("Sending to your server…");
        new Thread(() -> { String r = ServerInstall.upload(getApplicationContext(), uris, null, "App"); say(r); }).start();
    }

    void storeLink() {
        EditText e = new EditText(this); e.setHint("Play Store link, package name, or app name"); e.setSingleLine();
        String clip = "";
        try { clip = String.valueOf(((android.content.ClipboardManager) getSystemService(CLIPBOARD_SERVICE)).getPrimaryClip().getItemAt(0).getText()); } catch (Exception ignored) {}
        if (clip.contains("play.google.com")) e.setText(clip);
        FrameLayout f = new FrameLayout(this); f.setPadding(dp(20), dp(8), dp(20), 0); f.addView(e);
        new AlertDialog.Builder(this).setTitle("Open in the server's Play Store").setView(f).setPositiveButton("Open", (d, w) -> {
            String t = e.getText().toString().trim();
            if (t.isEmpty()) return;
            if (!t.contains("id=") && !t.matches("[a-zA-Z][\\w]*(\\.[\\w]+)+")) t = "search:" + t;
            ServerInstall.openStore(this, t);
        }).setNegativeButton("Cancel", null).show();
    }

    // ------------------------------------------------------------------ Server
    void buildServer(LinearLayout l) {
        LinearLayout c = cardBox(l, "Health");
        healthBox = new LinearLayout(this); healthBox.setOrientation(LinearLayout.VERTICAL); c.addView(healthBox);
        if (lastDiag != null) UiServer.health(this, healthBox, lastDiag, false);
        else { healthBox.addView(label("Checking…", 14, dim)); }
        loadHealth();
        row(c, secondary("Refresh", v -> loadHealth()), secondary("Logs", v -> UiServer.logs(this)));
        LinearLayout r = cardBox(l, "Restart");
        row(r, secondary("Streaming", v -> confirmAdmin("restart_stream", "Restart the streaming service? Open streams stop.")),
                secondary("Android", v -> confirmAdmin("restart_android", "Restart the server's Android? Takes about a minute.")));
        r.addView(secondary("Reboot the server", v -> confirmAdmin("reboot", "Reboot the server container? Takes about 2 minutes.")));
        LinearLayout t = cardBox(l, "Terminal");
        t.addView(label("Run commands on the server or inside its Android, right here.", 13, dim));
        final TextView out = label("", 12, fg); out.setTypeface(Typeface.MONOSPACE); out.setTextIsSelectable(true);
        out.setBackgroundColor(Color.rgb(12, 12, 16)); out.setTextColor(Color.rgb(170, 230, 170)); out.setPadding(dp(10), dp(10), dp(10), dp(10));
        out.setMinHeight(dp(160));
        final RadioGroup target = new RadioGroup(this); target.setOrientation(LinearLayout.HORIZONTAL);
        RadioButton rs = new RadioButton(this); rs.setText("Server"); rs.setTextColor(fg); rs.setId(View.generateViewId());
        RadioButton ra = new RadioButton(this); ra.setText("Android"); ra.setTextColor(fg); ra.setId(View.generateViewId());
        target.addView(rs); target.addView(ra); target.check(rs.getId()); t.addView(target);
        final EditText cmd = new EditText(this); cmd.setHint("e.g. uptime, df -h, waydroid status"); cmd.setSingleLine(); cmd.setTextColor(fg); cmd.setHintTextColor(dim);
        cmd.setTypeface(Typeface.MONOSPACE); cmd.setImeOptions(EditorInfo.IME_ACTION_SEND);
        Runnable run = () -> {
            String c0 = cmd.getText().toString().trim(); if (c0.isEmpty()) return;
            out.append((out.length() > 0 ? "\n" : "") + (target.getCheckedRadioButtonId() == ra.getId() ? "android$ " : "server# ") + c0 + "\n");
            cmd.setText("");
            adminShell(c0, target.getCheckedRadioButtonId() == ra.getId() ? "android" : "server", res -> out.append(res));
        };
        cmd.setOnEditorActionListener((v, a, e) -> { run.run(); return true; });
        t.addView(cmd); t.addView(secondary("Run", v -> run.run()));
        t.addView(out, lp(-1, -2, 0, dp(8), 0, 0));
        LinearLayout w = cardBox(l, "Web");
        w.addView(secondary("Sunshine settings page", v -> UiWeb.openSunshine(this)));
    }

    void loadHealth() {
        final LinearLayout box = healthBox; if (box == null) return;
        if (box.getChildCount() > 1) box.animate().alpha(0.5f).setDuration(150).start();   // old report stays visible, dimmed
        admin("diag", t -> {
            if (!t.startsWith("✗")) lastDiag = t;
            if (healthBox == box) UiServer.health(this, box, t, true);
        });
    }

    // ------------------------------------------------------------------ Settings
    void buildSettings(LinearLayout l) {
        LinearLayout q = cardBox(l, "Stream quality");
        Preset cur = Preset.get(Cfg.p(this).getString("preset", Preset.suggested(this)));
        q.addView(label("Now: " + cur.name + " · " + cur.resolution(this) + ", " + cur.fps + " fps, " + cur.mbps + " Mbit/s", 14, dim));
        q.addView(secondary("Change quality", v -> choosePreset()));
        if (Cfg.merged()) q.addView(secondary("Quality per app", v -> perAppQuality()));

        LinearLayout f = cardBox(l, "This device");
        sLink = label("", 13, dim); f.addView(sLink);
        featureBox = new LinearLayout(this); featureBox.setOrientation(LinearLayout.VERTICAL); f.addView(featureBox);
        for (String[] ft : FEATURES) {
            Switch sw = new Switch(this); sw.setText(ft[1]); sw.setTextColor(fg); sw.setTextSize(16); sw.setTag(ft[0]); sw.setPadding(0, dp(12), 0, 0);
            sw.setOnCheckedChangeListener((x, on) -> { if (x.isPressed()) { LinkService.setFeature(ft[0], on); if (on && (ft[0].equals("notifications") || ft[0].equals("mic"))) askPerms(); } });
            featureBox.addView(sw); featureBox.addView(label(ft[2], 12, dim));
        }
        linkStatus();

        LinearLayout v = cardBox(l, "Server's Android");
        vmBox = new LinearLayout(this); vmBox.setOrientation(LinearLayout.VERTICAL); v.addView(vmBox);
        vmBox.addView(label("Loading…", 13, dim));
        loadVmSettings();

        LinearLayout a = cardBox(l, "Advanced");
        reparent(host, a); reparent(remote, a); reparent(user, a);
        a.addView(passRow());
        row(a, secondary("Find server", x -> discover()), secondary("Save & test", x -> test()));
        row(a, secondary("Pair again", x -> pair()), secondary("Accessibility", x -> startActivity(new Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS))));
        row(a, secondary("Permissions", x -> askPerms()), secondary("Run setup again", x -> { Cfg.p(this).edit().putBoolean("setup_done", false).apply(); showSetup(); }));
        int[] s = Cfg.screen(this);
        a.addView(label("Screen " + s[0] + "×" + s[1] + " @ " + s[2] + " dpi · " + Cfg.deviceName() + " · id " + Cfg.deviceId(this) + " · VMDroid " + BuildConfigVer.NAME, 12, dim));
    }

    /** The Sunshine password stays hidden; the eye shows it while needed. */
    LinearLayout passRow() {
        if (pass.getParent() instanceof android.view.ViewGroup) ((android.view.ViewGroup) pass.getParent()).removeView(pass);
        LinearLayout r = new LinearLayout(this); r.setGravity(Gravity.CENTER_VERTICAL);
        r.addView(pass, new LinearLayout.LayoutParams(0, -2, 1));
        TextView eye = label("Show", 14, accent); eye.setPadding(dp(12), dp(10), dp(8), dp(10));
        eye.setBackground(UiKit.ripple(Color.TRANSPARENT, dp(12), UiKit.rippleColor(this))); eye.setClickable(true);
        eye.setOnClickListener(v -> {
            boolean hidden = (pass.getInputType() & InputType.TYPE_TEXT_VARIATION_PASSWORD) == InputType.TYPE_TEXT_VARIATION_PASSWORD;
            int sel = pass.getSelectionEnd();
            pass.setInputType(InputType.TYPE_CLASS_TEXT | (hidden ? InputType.TYPE_TEXT_VARIATION_VISIBLE_PASSWORD : InputType.TYPE_TEXT_VARIATION_PASSWORD));
            pass.setTypeface(android.graphics.Typeface.DEFAULT);
            if (sel >= 0) pass.setSelection(Math.min(sel, pass.length()));
            eye.setText(hidden ? "Hide" : "Show");
        });
        r.addView(eye);
        return r;
    }

    void buildAdvancedFields() {
        host = edit("Server address (home Wi-Fi)", Cfg.host(this), InputType.TYPE_CLASS_TEXT);
        remote = edit("Away-from-home address (Tailscale)", Cfg.remoteHost(this), InputType.TYPE_CLASS_TEXT);
        user = edit("Sunshine username (only if asked)", Cfg.p(this).getString("user", ""), InputType.TYPE_CLASS_TEXT);
        pass = edit("Sunshine password", Cfg.p(this).getString("pass", ""), InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_PASSWORD);
    }

    void loadVmSettings() {
        admin("settings_get", null, r -> {
            vm = r.optJSONObject("settings");
            if (vmBox == null) return;
            vmBox.removeAllViews(); openChoice = null;
            if (vm == null) { vmBox.addView(label("Server not reachable right now: " + r.optString("error"), 13, dim)); return; }
            LinearLayout g = vmGroup("Display");
            vmSwitch(g, "android.dark", "Dark mode", "The server's Android in dark theme");
            vmChoice(g, "android.font_scale", "Text size", new String[]{"Small", "Normal", "Large", "Larger"}, new Object[]{0.85, 1.0, 1.15, 1.3});
            vmChoice(g, "android.animations", "Animations", new String[]{"Off (fastest)", "Fast", "Normal"}, new Object[]{0.0, 0.5, 1.0});
            vmSwitch(g, "android.stay_awake", "Stay awake", "The server's screen never turns off");
            g = vmGroup("Sound");
            int max = vm.optInt("android.media_volume_max", 15);
            vmChoice(g, "android.media_volume", "Media volume", new String[]{"25 %", "50 %", "75 %", "100 %"}, new Object[]{max / 4, max / 2, max * 3 / 4, max});
            g = vmGroup("Streaming");
            vmChoice(g, "stream.codec", "Video codec", new String[]{"HEVC (sharper)", "H.264 (older devices)"}, new Object[]{"hevc", "h264"});
            vmChoice(g, "stream.fec", "Error correction", new String[]{"Low 10 % (more picture)", "Normal 20 %", "High 35 % (bad Wi-Fi)"}, new Object[]{10, 20, 35});
            TextView note = label("Codec and error-correction changes apply when no one is streaming.", 12, dim); note.setPadding(dp(6), dp(6), dp(6), 0);
            vmBox.addView(note);
            g = vmGroup("Server");
            vmChoice(g, "server.nav", "Navigation bar", new String[]{"Automatic", "Always buttons", "Never"}, new Object[]{"auto", "buttons", "none"});
            vmSwitch(g, "server.session_reset", "Fresh start per device", "End a stream's session when it closes, so each device gets its own size");
            vmSwitch(g, "server.require_approval", "Ask before new devices pair", "Off: devices on your network or Tailscale pair by themselves");
            resourceRows();
            UiKit.fadeInChildren(vmBox);
        });
    }

    /** RAM, CPU cores and storage of the server, offered only up to what the Proxmox host has free. */
    void resourceRows() {
        if (!vm.has("res.memory")) {
            if (vm.has("res.error")) vmBox.addView(label("Resources: " + vm.optString("res.error"), 12, dim));
            return;
        }
        LinearLayout g = vmGroup("Resources");
        int mem = vm.optInt("res.memory"), memMax = vm.optInt("res.memory_max", mem);
        List<String> mn = new ArrayList<>(); List<Object> mv = new ArrayList<>();
        for (int m = 2048; m <= memMax; m += m < 8192 ? 1024 : 2048) { mn.add(gb(m) + (m == mem ? " (now)" : "")); mv.add(m); }
        if (!mv.contains(mem)) { mn.add(gb(mem) + " (now)"); mv.add(mem); }
        vmChoice(g, "res.memory", "RAM", mn.toArray(new String[0]), mv.toArray());
        int cores = vm.optInt("res.cores"), cMax = vm.optInt("res.cores_max", cores);
        List<String> cn = new ArrayList<>(); List<Object> cv = new ArrayList<>();
        for (int c = 1; c <= cMax; c++) { cn.add(c + (c == 1 ? " core" : " cores") + (c == cores ? " (now)" : "")); cv.add(c); }
        vmChoice(g, "res.cores", "CPU cores", cn.toArray(new String[0]), cv.toArray());
        int disk = vm.optInt("res.disk"), dMax = vm.optInt("res.disk_max", disk);
        List<String> dn = new ArrayList<>(); List<Object> dv = new ArrayList<>();
        dn.add(disk + " GB (now)"); dv.add(disk);
        for (int add : new int[]{8, 16, 32, 64, 128, 256}) if (disk + add <= dMax) { dn.add((disk + add) + " GB  (+" + add + " GB)"); dv.add(disk + add); }
        vmChoice(g, "res.disk", "Storage", dn.toArray(new String[0]), dv.toArray());
        TextView note = label("Applied live, no restart. The host has " + gb(vm.optInt("res.memory_total")) + " RAM and " + cMax
                + " cores; storage can only grow (up to " + dMax + " GB here).", 12, dim);
        note.setPadding(dp(6), dp(6), dp(6), 0);
        vmBox.addView(note);
    }
    static String gb(int mb) { return (mb % 1024 == 0 ? String.valueOf(mb / 1024) : String.format(java.util.Locale.US, "%.1f", mb / 1024f)) + " GB"; }

    /** A titled, rounded group of setting rows. */
    LinearLayout vmGroup(String title) {
        TextView t = label(title.toUpperCase(), 11, dim); t.setLetterSpacing(0.08f); t.setPadding(dp(6), vmBox.getChildCount() == 0 ? dp(2) : dp(18), 0, dp(6));
        vmBox.addView(t);
        LinearLayout g = new LinearLayout(this); g.setOrientation(LinearLayout.VERTICAL); g.setBackground(UiKit.rounded(tileC, dp(16)));
        vmBox.addView(g, new LinearLayout.LayoutParams(-1, -2));
        return g;
    }
    /** One tappable row: title, a sub line, and a widget on the right. Ripple shows the tap. */
    LinearLayout vmRow(LinearLayout g, String title, TextView sub, View right) {
        if (g.getChildCount() > 0) g.addView(UiServer.divider(this));
        LinearLayout r = new LinearLayout(this); r.setGravity(Gravity.CENTER_VERTICAL); r.setPadding(dp(16), dp(12), dp(12), dp(12));
        r.setMinimumHeight(dp(60)); r.setBackground(UiKit.ripple(Color.TRANSPARENT, dp(16), UiKit.rippleColor(this))); r.setClickable(true);
        LinearLayout tx = new LinearLayout(this); tx.setOrientation(LinearLayout.VERTICAL);
        tx.addView(label(title, 16, fg)); tx.addView(sub);
        r.addView(tx, new LinearLayout.LayoutParams(0, -2, 1));
        r.addView(right);
        g.addView(r, new LinearLayout.LayoutParams(-1, -2));
        return r;
    }
    void vmSwitch(LinearLayout g, String key, String title, String desc) {
        Switch sw = new Switch(this); sw.setChecked(vm.optBoolean(key)); sw.setPadding(dp(12), 0, 0, 0);
        TextView sub = label(desc, 13, dim); sub.setPadding(0, dp(2), 0, 0);
        LinearLayout r = vmRow(g, title, sub, sw);
        // the whole row toggles; onClick (not onCheckedChanged) so only real taps reach the server
        sw.setOnClickListener(v -> setVm(key, sw.isChecked(), () -> sw.setChecked(!sw.isChecked())));
        r.setOnClickListener(v -> { sw.setChecked(!sw.isChecked()); setVm(key, sw.isChecked(), () -> sw.setChecked(!sw.isChecked())); });
    }
    void vmChoice(LinearLayout g, String key, String title, String[] names, Object[] values) {
        int sel = -1; Object curV = vm.opt(key);
        for (int i = 0; i < values.length; i++) if (curV != null && String.valueOf(values[i]).equals(String.valueOf(curV))) sel = i;
        if (sel < 0 && curV instanceof Number) {        // nearest for numeric settings
            double best = Double.MAX_VALUE; for (int i = 0; i < values.length; i++) { double dd = Math.abs(((Number) values[i]).doubleValue() - ((Number) curV).doubleValue()); if (dd < best) { best = dd; sel = i; } }
        }
        final int[] cur = {sel};
        TextView value = label(sel >= 0 ? names[sel] : "Not set", 14, accent); value.setPadding(0, dp(2), 0, 0);
        TextView chev = label("›", 24, dim); chev.setPadding(dp(12), 0, dp(6), 0);
        LinearLayout r = vmRow(g, title, value, chev);
        // inline choices under the row, opened with a short expand animation
        LinearLayout opts = new LinearLayout(this); opts.setOrientation(LinearLayout.VERTICAL); opts.setVisibility(View.GONE); opts.setPadding(0, 0, 0, dp(6));
        List<TextView> marks = new ArrayList<>();
        for (int i = 0; i < names.length; i++) {
            final int k = i;
            LinearLayout o = new LinearLayout(this); o.setGravity(Gravity.CENTER_VERTICAL); o.setPadding(dp(28), dp(10), dp(16), dp(10));
            o.setBackground(UiKit.ripple(Color.TRANSPARENT, dp(12), UiKit.rippleColor(this))); o.setClickable(true);
            TextView mk = label(i == sel ? "◉" : "○", 18, i == sel ? accent : dim); mk.setPadding(0, 0, dp(14), 0); marks.add(mk); o.addView(mk);
            o.addView(label(names[i], 15, fg), new LinearLayout.LayoutParams(0, -2, 1));
            o.setOnClickListener(v -> {
                final int before = cur[0];
                cur[0] = k; markChoice(marks, k); value.setText(names[k]);
                h.postDelayed(() -> toggleChoice(opts, chev), 160);
                if (k != before) setVm(key, values[k], () -> { cur[0] = before; markChoice(marks, before); value.setText(before >= 0 ? names[before] : "Not set"); });
            });
            opts.addView(o);
        }
        g.addView(opts, new LinearLayout.LayoutParams(-1, -2));
        chev.setTag(opts);
        r.setOnClickListener(v -> toggleChoice(opts, chev));
    }
    void markChoice(List<TextView> marks, int k) {
        for (int i = 0; i < marks.size(); i++) { marks.get(i).setText(i == k ? "◉" : "○"); marks.get(i).setTextColor(i == k ? accent : dim); }
    }
    /** Open one choice list at a time; the chevron turns to show the state. */
    void toggleChoice(View opts, TextView chev) {
        boolean open = opts.getVisibility() == View.VISIBLE;
        if (!open && openChoice != null && openChoice != opts && openChoice.getVisibility() == View.VISIBLE) {
            UiKit.collapse(openChoice);
            Object c = openChoice.getTag(); if (c instanceof View) ((View) c).animate().rotation(0).setDuration(180).start();
        }
        chev.animate().rotation(open ? 0 : 90).setDuration(180).start();
        if (open) { UiKit.collapse(opts); if (openChoice == opts) openChoice = null; }
        else { UiKit.expand(opts); opts.setTag(chev); openChoice = opts; }
    }
    void setVm(String key, Object value) { setVm(key, value, null); }
    /** Change a server setting; onFail puts the row back as it was. */
    void setVm(String key, Object value, Runnable onFail) {
        try {
            admin("settings_set", new JSONObject().put("key", key).put("value", value), r -> {
                say(r.optBoolean("ok") ? "✓ Saved" : "✗ " + r.optString("error"));
                if (!r.optBoolean("ok") && onFail != null) onFail.run();
            });
        } catch (Exception ignored) {}
    }

    // ------------------------------------------------------------------ server calls
    interface Txt { void on(String t); }
    interface Js { void on(JSONObject o); }
    void confirmAdmin(String action, String q) {
        new AlertDialog.Builder(this).setMessage(q).setPositiveButton("Yes", (d, w) -> admin(action, t -> say(t))).setNegativeButton("Cancel", null).show();
    }
    void admin(String action, Txt cb) { admin(action, null, r -> cb.on(r.optBoolean("ok") ? r.optString("text") : "✗ " + r.optString("error"))); }
    void adminShell(String cmd, String target, Txt cb) {
        try { admin("shell", new JSONObject().put("cmd", cmd).put("target", target), r -> cb.on(r.optBoolean("ok") ? r.optString("text") : "✗ " + r.optString("error"))); } catch (Exception ignored) {}
    }
    void admin(String action, JSONObject extra, Js cb) {
        new Thread(() -> {
            JSONObject r;
            try {
                java.net.HttpURLConnection hc = (java.net.HttpURLConnection) new java.net.URL("http://" + Cfg.live(this) + ":" + Cfg.HTTP_PORT + "/admin").openConnection();
                hc.setConnectTimeout(3000); hc.setReadTimeout(70000); hc.setDoOutput(true); hc.setRequestProperty("Content-Type", "application/json");
                JSONObject o = extra != null ? extra : new JSONObject();
                o.put("action", action).put("id", Cfg.deviceId(this)).put("token", Cfg.p(this).getString("token", ""));
                try (OutputStream os = hc.getOutputStream()) { os.write(o.toString().getBytes()); }
                r = new JSONObject(new String(Cfg.readAll(hc.getInputStream())));
            } catch (Exception e) { r = new JSONObject(); try { r.put("ok", false).put("error", "server not reachable"); } catch (Exception ignored) {} }
            final JSONObject fr = r;
            h.post(() -> cb.on(fr));
        }).start();
    }
    void showText(String title, String text) {
        TextView tv = label(text, 11, fg); tv.setTypeface(Typeface.MONOSPACE); tv.setTextIsSelectable(true); tv.setPadding(dp(18), dp(12), dp(18), dp(12));
        ScrollView sv = new ScrollView(this); sv.addView(tv);
        new AlertDialog.Builder(this).setTitle(title).setView(sv).setPositiveButton("OK", null).show();
    }

    void choosePreset() {
        if (!Cfg.merged() && KeyService.instance == null) { toast("Turn on VMDroid in Accessibility first"); return; }
        String cur = Cfg.p(this).getString("preset", Preset.suggested(this)), sug = Preset.suggested(this);
        String[] names = new String[Preset.ALL.length]; int sel = 0;
        for (int i = 0; i < names.length; i++) {
            Preset p = Preset.ALL[i];
            names[i] = p.name + (p.key.equals(sug) ? "  (suggested)" : "") + "\n" + p.resolution(this) + " · " + p.desc;
            if (p.key.equals(cur)) sel = i;
        }
        final int[] pick = {sel};
        new AlertDialog.Builder(this).setTitle("Stream quality").setSingleChoiceItems(names, sel, (d, w) -> pick[0] = w)
                .setPositiveButton("Apply", (d, w) -> {
                    LinkService.finishGame();
                    if (KeyService.startApply(Preset.ALL[pick[0]]) || Cfg.merged()) {
                        if (Cfg.merged()) { Preset.ALL[pick[0]].writeDirect(this); Cfg.p(this).edit().putString("preset", Preset.ALL[pick[0]].key).apply(); }
                        say(Cfg.merged() ? "✓ " + Preset.ALL[pick[0]].name + " applied" : "Setting up the streaming app… don't touch the screen for ~20 seconds.");
                        if (setupDone()) h.postDelayed(() -> showTab(tab), 300);
                    } else toast("Turn on Accessibility first");
                }).setNegativeButton("Cancel", null).show();
    }

    void linkStatus() {
        if (sLink == null) return;
        sLink.setText(LinkService.connected ? "Connected to " + LinkService.liveHost + (LinkService.rtt >= 0 ? " · " + LinkService.rtt + " ms" : "") : "Connecting to the server…");
        LinkService ls = LinkService.inst;
        for (int i = 0; featureBox != null && i < featureBox.getChildCount(); i++) {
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
        Cfg.p(this).edit().putString("host", host.getText().toString().trim()).putString("host_remote", remote.getText().toString().trim())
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
            UiAppCache.store(getApplicationContext(), js);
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

    void speedTest() { UiSpeed.show(this); }

    void askPerms() {
        java.util.List<String> want = new java.util.ArrayList<>();
        want.add(android.Manifest.permission.RECORD_AUDIO);
        if (Build.VERSION.SDK_INT >= 33) want.add("android.permission.POST_NOTIFICATIONS");
        requestPermissions(want.toArray(new String[0]), 3);
    }

    void askMic() { if (checkSelfPermission(android.Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) requestPermissions(new String[]{android.Manifest.permission.RECORD_AUDIO}, 4); }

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

    void perAppQuality() {
        final String hst = Cfg.live(this);
        new Thread(() -> {
            String body = Cfg.getStr("http://" + hst + ":" + Cfg.HTTP_PORT + "/apps", 5000);
            if (body == null) { say("Server not reachable"); return; }
            UiAppCache.store(getApplicationContext(), body);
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
    /** Quiet text button (e.g. "See all apps ›") with ripple feedback. */
    TextView linkButton(String s) {
        TextView t = label(s, 14, accent); t.setGravity(Gravity.CENTER); t.setPadding(dp(12), dp(12), dp(12), dp(10));
        t.setBackground(UiKit.ripple(Color.TRANSPARENT, dp(18), UiKit.rippleColor(this))); t.setClickable(true);
        t.setLayoutParams(lp(-1, -2, 0, dp(6), 0, 0));
        return t;
    }
    Button secondary(String s, View.OnClickListener c) { Button b = secondary(s); b.setOnClickListener(c); return b; }
    EditText edit(String hint, String val, int type) {
        EditText e = new EditText(this); e.setHint(hint); e.setText(val); e.setInputType(type); e.setSingleLine(); e.setTextColor(fg); e.setHintTextColor(dim); return e;
    }
    void row(LinearLayout l, View... vs) {
        LinearLayout r = new LinearLayout(this);
        for (View v : vs) { LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(0, -2, 1); p.setMargins(dp(3), dp(6), dp(3), 0); r.addView(v, p); }
        l.addView(r);
    }
}
