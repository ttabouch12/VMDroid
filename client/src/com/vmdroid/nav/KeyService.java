package com.vmdroid.nav;

import android.accessibilityservice.AccessibilityService;
import android.content.Intent;
import android.graphics.PixelFormat;
import android.graphics.drawable.GradientDrawable;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.util.Log;
import android.view.Gravity;
import android.view.KeyEvent;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewConfiguration;
import android.view.WindowManager;
import android.view.accessibility.AccessibilityEvent;
import android.view.accessibility.AccessibilityNodeInfo;
import android.widget.TextView;
import android.widget.Toast;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * 1. While a stream is open: Back / Home / Recents go to the server (long-press = this device).
 * 2. Own floating menu button, only while streaming: tap = the stream's menu, long-press = server Recents.
 * 3. One-shot pairing helper: drives Artemis' "add PC" + reads its PIN and sends it to Sunshine.
 */
public class KeyService extends AccessibilityService {
    static final String TAG = "VMNav";
    static volatile KeyService instance;
    static volatile boolean pairing = false;
    static volatile String pairStatus = "";

    static final long LONG_MS = 450;
    long downAt = 0; int downKey = -1;
    long lastAction = 0; boolean pinSent = false;
    final Handler h = new Handler(Looper.getMainLooper());

    @Override protected void onServiceConnected() {
        instance = this;
        wm = (WindowManager) getSystemService(WINDOW_SERVICE);
        // screenshots for the guide and bug reports: only the adb shell may ask (it holds DUMP, normal apps don't)
        //   adb shell am broadcast -a com.vmdroid.nav.SHOT --es name home   ->  Android/data/<pkg>/files/shots/home.png
        try {
            android.content.IntentFilter f = new android.content.IntentFilter("com.vmdroid.nav.SHOT");
            if (Build.VERSION.SDK_INT >= 33) registerReceiver(shotRx, f, android.Manifest.permission.DUMP, null, RECEIVER_EXPORTED);
            else registerReceiver(shotRx, f, android.Manifest.permission.DUMP, null);
        } catch (Exception e) { Log.w(TAG, "shot receiver: " + e); }
    }
    final ShotRx shotRx = new ShotRx(this);
    static final class ShotRx extends android.content.BroadcastReceiver {
        final KeyService s; ShotRx(KeyService s) { this.s = s; }
        @Override public void onReceive(android.content.Context c, Intent i) {
            String n = i.getStringExtra("name");
            if (n == null || !n.matches("[\\w-]+") || Build.VERSION.SDK_INT < 30) return;
            s.takeScreenshot(android.view.Display.DEFAULT_DISPLAY, s.getMainExecutor(), new ShotCb(s, n));
        }
    }
    static final class ShotCb implements TakeScreenshotCallback {
        final KeyService s; final String name; ShotCb(KeyService s, String n) { this.s = s; this.name = n; }
        @Override public void onSuccess(ScreenshotResult r) {
            new Thread(() -> {
                try {
                    android.graphics.Bitmap b = android.graphics.Bitmap.wrapHardwareBuffer(r.getHardwareBuffer(), r.getColorSpace())
                            .copy(android.graphics.Bitmap.Config.ARGB_8888, false);
                    java.io.File d = new java.io.File(s.getExternalFilesDir(null), "shots"); d.mkdirs();
                    try (java.io.FileOutputStream o = new java.io.FileOutputStream(new java.io.File(d, name + ".png"))) {
                        b.compress(android.graphics.Bitmap.CompressFormat.PNG, 100, o);
                    }
                    r.getHardwareBuffer().close();
                    Log.i(TAG, "shot saved " + name);
                } catch (Exception e) { Log.w(TAG, "shot: " + e); }
            }).start();
        }
        @Override public void onFailure(int code) { Log.w(TAG, "shot failed " + code); }
    }

    @Override public boolean onUnbind(Intent i) { removeFab(); instance = null; return super.onUnbind(i); }
    @Override public void onDestroy() { try { unregisterReceiver(shotRx); } catch (Exception ignored) {} removeFab(); if (instance == this) instance = null; super.onDestroy(); }

    /** Menu button: while streaming, open the streaming app's own menu (disconnect, keyboard, stats…); otherwise go home. */
    void exitStream() {
        Gestures.allowLocalBackUntil = android.os.SystemClock.uptimeMillis() + 800;   // let this Back reach Artemis (its menu)
        performGlobalAction(streaming() ? GLOBAL_ACTION_BACK : GLOBAL_ACTION_HOME);
    }

    // ---------------------------------------------------------------- own floating menu button (only while streaming)
    // The system accessibility button can't be hidden by apps on Android 12+, so VMDroid draws its own button in an
    // accessibility overlay window (no "draw over apps" permission needed). It exists only while a stream is in front.
    WindowManager wm;
    View fab; WindowManager.LayoutParams fabLp;
    boolean fabWanted = false;
    static final int FAB_DP = 44;

    void showFab(boolean show) {
        fabWanted = show;
        if (show) {
            if (fab == null) addFab();
            if (fab == null) return;
            fab.animate().cancel();
            fab.setOnTouchListener(new FabTouch(this));                // (it was dropped if the button was fading out)
            fab.animate().alpha(1f).setDuration(220).start();
            h.removeCallbacks(fabCheck); h.postDelayed(fabCheck, 1500);
        } else {
            h.removeCallbacks(fabCheck);
            Switcher.close(this);
            if (fab == null) return;
            fab.animate().cancel();
            fab.setOnTouchListener(null);                               // a fading button must not catch touches
            fab.animate().alpha(0f).setDuration(220).withEndAction(() -> { if (!fabWanted) removeFab(); }).start();
        }
    }

    void addFab() {
        if (wm == null) return;
        float d = getResources().getDisplayMetrics().density;
        int size = Math.round(FAB_DP * d);
        TextView v = new TextView(this);
        v.setText("\u22EE"); v.setTextColor(0xFFFFFFFF); v.setTextSize(22); v.setGravity(Gravity.CENTER);
        GradientDrawable bg = new GradientDrawable();
        bg.setShape(GradientDrawable.OVAL); bg.setColor(0x88000000); bg.setStroke(Math.round(1.5f * d), 0x88FFFFFF);
        v.setBackground(bg); v.setAlpha(0f);
        v.setContentDescription("VMDroid menu");
        WindowManager.LayoutParams lp = new WindowManager.LayoutParams(size, size,
                WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE | WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
                PixelFormat.TRANSLUCENT);
        lp.gravity = Gravity.TOP | Gravity.START;
        fab = v; fabLp = lp;
        placeFab();
        try { wm.addView(v, lp); } catch (Exception e) { Log.w(TAG, "fab: " + e); fab = null; fabLp = null; }
    }

    void removeFab() {
        h.removeCallbacks(fabCheck);
        if (Switcher.root != null && wm != null) { try { wm.removeViewImmediate(Switcher.root); } catch (Exception ignored) {} Switcher.root = null; }
        View v = fab; fab = null; fabLp = null;
        if (v == null || wm == null) return;
        v.animate().cancel();
        try { wm.removeViewImmediate(v); } catch (Exception ignored) {}
    }

    int[] screenSize() {
        android.util.DisplayMetrics m = new android.util.DisplayMetrics();
        wm.getDefaultDisplay().getRealMetrics(m);
        return new int[]{m.widthPixels, m.heightPixels};
    }

    /** Position = which edge + height as a fraction of the screen, so it survives rotation. */
    void placeFab() {
        if (fabLp == null) return;
        int[] sc = screenSize();
        boolean right = Cfg.p(this).getBoolean("fab_right", true);
        float fy = Cfg.p(this).getFloat("fab_y", 0.35f);
        fabLp.x = right ? sc[0] - fabLp.width : 0;
        fabLp.y = Math.round(fy * Math.max(0, sc[1] - fabLp.height));
    }

    @Override public void onConfigurationChanged(android.content.res.Configuration c) {
        super.onConfigurationChanged(c);
        if (fab != null) { placeFab(); try { wm.updateViewLayout(fab, fabLp); } catch (Exception ignored) {} }
    }

    /** Long-press: the server's Recents (same as a short press on the Recents key while streaming). */
    void fabLongPress() {
        if (fab != null) fab.performHapticFeedback(android.view.HapticFeedbackConstants.LONG_PRESS);
        final String host = Cfg.live(this);
        new Thread(() -> Cfg.udp(host, "RECENTS")).start();
    }

    /** Drag along the edge (snaps to the nearer side on release), tap = app switcher, long-press = server Recents. */
    static final class FabTouch implements View.OnTouchListener {
        final KeyService s;
        float downX, downY; int startX, startY; boolean dragging, longDone;
        final Runnable longPress;
        FabTouch(KeyService s) { this.s = s; this.longPress = () -> { longDone = true; s.fabLongPress(); }; }
        @Override public boolean onTouch(View v, MotionEvent e) {
            WindowManager.LayoutParams lp = s.fabLp;
            if (lp == null) return false;
            switch (e.getActionMasked()) {
                case MotionEvent.ACTION_DOWN:
                    downX = e.getRawX(); downY = e.getRawY(); startX = lp.x; startY = lp.y; dragging = false; longDone = false;
                    s.h.postDelayed(longPress, ViewConfiguration.getLongPressTimeout());
                    v.animate().cancel(); v.setAlpha(1f);
                    return true;
                case MotionEvent.ACTION_MOVE: {
                    float dx = e.getRawX() - downX, dy = e.getRawY() - downY;
                    if (!dragging && !longDone && Math.hypot(dx, dy) > ViewConfiguration.get(s).getScaledTouchSlop()) {
                        dragging = true; s.h.removeCallbacks(longPress);
                    }
                    if (dragging) {
                        lp.x = startX + Math.round(dx); lp.y = startY + Math.round(dy);
                        try { s.wm.updateViewLayout(v, lp); } catch (Exception ignored) {}
                    }
                    return true;
                }
                case MotionEvent.ACTION_UP:
                    s.h.removeCallbacks(longPress);
                    if (dragging) {
                        int[] sc = s.screenSize();
                        boolean right = lp.x + lp.width / 2 > sc[0] / 2;
                        float fy = Math.max(0f, Math.min(1f, lp.y / (float) Math.max(1, sc[1] - lp.height)));
                        Cfg.p(s).edit().putBoolean("fab_right", right).putFloat("fab_y", fy).apply();
                        s.placeFab();
                        try { s.wm.updateViewLayout(v, lp); } catch (Exception ignored) {}
                    } else if (!longDone) Switcher.toggle(s);          // tap: open apps / add app / stream menu
                    return true;
                case MotionEvent.ACTION_CANCEL:
                    s.h.removeCallbacks(longPress);
                    return true;
            }
            return false;
        }
    }

    /** Safety net while the button is up: if no stream is in front any more (missed event), take it away. */
    final Runnable fabCheck = new FabCheck(this);
    static final class FabCheck implements Runnable {
        final KeyService s; FabCheck(KeyService s) { this.s = s; }
        public void run() { if (s.fab != null) { s.updateStreaming(); if (s.fabWanted) s.h.postDelayed(this, 1500); } }
    }

    /** Re-check whether a stream is in front; on a change tell the server and show/hide the menu button. */
    void updateStreaming() {
        boolean st = streaming();
        if (st && !wasStreaming) onStreamFocus();
        if (st != wasStreaming || st != fabWanted) showFab(st);
        wasStreaming = st;
    }

    // ---------------------------------------------------------------- streaming detection + keys
    static volatile String fgPkg = "", fgClass = "";

    /** True when a Moonlight/Artemis stream window is the focused app window (ignores overlays such as our menu button). */
    boolean isStreaming() { return streaming(); }
    String homePkg;
    String homePkg() { if (homePkg == null) homePkg = Gestures.homePackage(this); return homePkg; }

    /** View ids are "<package>:id/x"; inside the merged app they may still carry Artemis' "com.limelight" resource package. */
    static List<AccessibilityNodeInfo> byId(AccessibilityNodeInfo root, String pkg, String name) {
        List<AccessibilityNodeInfo> l = root.findAccessibilityNodeInfosByViewId(pkg + ":id/" + name);
        if (l.isEmpty() && !pkg.equals("com.limelight")) l = root.findAccessibilityNodeInfosByViewId("com.limelight:id/" + name);
        return l;
    }
    boolean wasStreaming = false;

    /** A stream window just appeared (new launch or resume): tell the server which device is now in front. */
    void onStreamFocus() {
        Log.i(TAG, "stream focus");
        final String id = Cfg.deviceId(this), host = Cfg.live(this);
        new Thread(() -> {
            boolean ok = false;
            try { ok = LinkService.send(new org.json.JSONObject().put("t", "focus").put("on", true)); } catch (Exception ignored) {}
            if (!ok) Cfg.udp(host, "FOCUS " + id);
        }).start();
    }

    boolean streaming() {
        try {
            for (android.view.accessibility.AccessibilityWindowInfo w : getWindows()) {
                if (w.getType() != android.view.accessibility.AccessibilityWindowInfo.TYPE_APPLICATION || !w.isFocused()) continue;
                AccessibilityNodeInfo r = w.getRoot();
                if (r == null || r.getPackageName() == null) continue;
                String p = r.getPackageName().toString();
                if (!Cfg.isStreamPkg(this, p)) return false;
                if (!byId(r, p, "surfaceView").isEmpty()) return true;
            }
        } catch (Exception ignored) {}
        return Cfg.isStreamPkg(this, fgPkg) && fgClass.endsWith(".Game");
    }

    @Override protected boolean onKeyEvent(KeyEvent ev) {
        int k = ev.getKeyCode();
        if (k != KeyEvent.KEYCODE_BACK && k != KeyEvent.KEYCODE_HOME && k != KeyEvent.KEYCODE_APP_SWITCH) return false;
        boolean st = streaming();
        if (ev.getAction() == KeyEvent.ACTION_DOWN && ev.getRepeatCount() == 0) Log.i(TAG, "key " + k + " streaming=" + st + " fg=" + fgPkg + "/" + fgClass);
        if (!st) return false;
        if (ev.getAction() == KeyEvent.ACTION_DOWN) {
            if (ev.getRepeatCount() == 0) { downAt = ev.getEventTime(); downKey = k; }
            return true;
        }
        if (ev.getAction() == KeyEvent.ACTION_UP && k == downKey) {
            downKey = -1;
            if (ev.getEventTime() - downAt >= LONG_MS) {
                performGlobalAction(k == KeyEvent.KEYCODE_BACK ? GLOBAL_ACTION_BACK
                        : k == KeyEvent.KEYCODE_HOME ? GLOBAL_ACTION_HOME : GLOBAL_ACTION_RECENTS);
            } else {
                final String cmd = k == KeyEvent.KEYCODE_BACK ? "BACK" : k == KeyEvent.KEYCODE_HOME ? "HOME" : "RECENTS";
                final String host = Cfg.live(this);
                new Thread(() -> Cfg.udp(host, cmd)).start();
            }
        }
        return true;
    }

    // ---------------------------------------------------------------- pairing automation
    static void startPairing() {
        pairing = true; pairStatus = "Opening Artemis…";
        KeyService k = instance;
        if (k != null) { k.pinSent = false; k.pairStarted = System.currentTimeMillis(); k.h.removeCallbacks(k.pairTick); k.h.postDelayed(k.pairTick, 1200); }
    }

    @Override public void onAccessibilityEvent(AccessibilityEvent e) {
        if (e.getEventType() == AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED && e.getPackageName() != null) {
            String p = e.getPackageName().toString(), c = e.getClassName() == null ? "" : e.getClassName().toString();
            if (Cfg.isStreamPkg(this, p)) { if (c.startsWith("com.limelight")) { fgPkg = p; fgClass = c; } }
            else if (!p.equals("android") && !p.equals("com.android.systemui") && !p.equals(getPackageName())) { fgPkg = p; fgClass = c; }
            updateStreaming();
        }
        if (e.getPackageName() == null || !Cfg.isStreamPkg(this, e.getPackageName().toString())) return;
        if (!pairing && applying == null) { notPairedCheck(); return; }
        if (pairing) handlePairing();
    }

    /** Pairing runs on a timer as well as on screen events, so a screen that stops changing can't stall it. */
    final Runnable pairTick = new PairTick(this);
    static final class PairTick implements Runnable {
        final KeyService s; PairTick(KeyService s) { this.s = s; }
        public void run() {
            if (!pairing) return;
            if (System.currentTimeMillis() - s.pairStarted > 180_000) { pairing = false; pairStatus = "Pairing timed out. Tap 'Pair now' to try again."; s.toast(pairStatus); return; }
            s.handlePairing(); s.h.postDelayed(this, 800);
        }
    }
    long pairStarted;

    String loggedStatus = "";
    void handlePairing() {
        if (!pairStatus.equals(loggedStatus)) { loggedStatus = pairStatus; Log.i(TAG, "pair: " + pairStatus); }
        long now = System.currentTimeMillis();
        if (now - lastAction < 900) return;
        AccessibilityNodeInfo root = getRootInActiveWindow();
        if (root == null || root.getPackageName() == null || !Cfg.isStreamPkg(this, root.getPackageName().toString())) return;
        String pkg = root.getPackageName() == null ? "" : root.getPackageName().toString();
        String host = Cfg.host(this);

        // a) PIN dialog -> read PIN, send to Sunshine
        String all = collectText(root, new StringBuilder()).toString();
        Matcher m = Pattern.compile("PIN[^0-9]{0,80}(\\d{4})").matcher(all);
        if (m.find() && !pinSent) {
            final String pin = m.group(1);
            pinSent = true; lastAction = now; pairStatus = "Sending PIN " + pin + " to the server…";
            new Thread(() -> serverPair(pin)).start();
            return;
        }
        // a2) an error dialog while pairing (timeout, "unexpected end of stream", failed): dismiss it and try again
        if (dialogTitle(root) != null && Pattern.compile("(?i)(fail|error|not paired|unexpected|timed out)").matcher(all).find() && !all.contains("PIN")) {
            clickButton(root, "button1"); lastAction = now; pinSent = false; pairStatus = "Retrying…";
            return;
        }
        // b) app list shown -> paired, done
        if (!byId(root, pkg, "appListText").isEmpty()) {
            pairing = false; pairStatus = "Paired ✓"; toast("VMDroid: paired with your server");
            Cfg.p(this).edit().putBoolean("paired", true).apply();
            performGlobalAction(GLOBAL_ACTION_BACK);
            final String pend = Cfg.p(this).getString("pending_pkg", null);
            Cfg.p(this).edit().remove("pending_pkg").apply();
            h.postDelayed(() -> {
                if (pend != null) startActivity(new Intent("com.vmdroid.nav.LAUNCH").setClass(this, Launch.class).putExtra("pkg", pend).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
                else startActivity(new Intent(this, Main.class).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_REORDER_TO_FRONT));
            }, 700);
            return;
        }
        // c) "add PC manually" dialog -> type the address, confirm
        List<AccessibilityNodeInfo> edits = findByClass(root, "android.widget.EditText");
        if (!edits.isEmpty()) {
            AccessibilityNodeInfo ed = edits.get(0);
            CharSequence cur = ed.getText();
            if (cur == null || !cur.toString().equals(host)) {
                Bundle a = new Bundle(); a.putCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE, host);
                ed.performAction(AccessibilityNodeInfo.ACTION_SET_TEXT, a); lastAction = now; pairStatus = "Adding " + host + "…";
                return;
            }
            if (clickText(root, "OK") || clickText(root, "Add") || clickText(root, "ADD")) { lastAction = now; return; }
        }
        // d) computer grid: tap our server (locked -> Artemis starts pairing and shows the PIN)
        List<AccessibilityNodeInfo> tiles = byId(root, pkg, "grid_text");
        String hostname = Cfg.p(this).getString("hostname", "Android-Server");
        for (AccessibilityNodeInfo t : tiles) {
            CharSequence tx = t.getText();
            if (tx != null && (tx.toString().equals(hostname) || tx.toString().equals(host))) {
                if (clickUp(t)) { lastAction = now; pairStatus = "Pairing with " + tx + "…"; }
                return;
            }
        }
        // e) server not listed yet -> open "add PC manually"
        List<AccessibilityNodeInfo> add = byId(root, pkg, "manuallyAddPc");
        if (!add.isEmpty() && clickUp(add.get(0))) { lastAction = now; pairStatus = "Opening 'add computer'…"; }
    }

    /** Ask the server to confirm the PIN. The first device is approved at once; later ones need a tap on a set-up device or in the Hub. */
    void serverPair(String pin) {
        pairStatus = "Confirming the PIN with your server…";
        String err = Cfg.confirmPin(this, pin);
        if (err == null) { pairStatus = "Approved. Finishing pairing…"; return; }
        pairing = false; pairStatus = "Pairing failed: " + err; toast(pairStatus);
    }

    /** Artemis says "PC not paired" (new app, reset server, lost certificate): pair again by itself, then open what was asked for. */
    long notPairedAt = 0;
    void notPairedCheck() {
        if (System.currentTimeMillis() - notPairedAt < 15000) return;
        AccessibilityNodeInfo root = getRootInActiveWindow();
        if (root == null || dialogTitle(root) == null) return;
        String all = collectText(root, new StringBuilder()).toString();
        if (!all.toLowerCase().contains("not paired")) return;
        notPairedAt = System.currentTimeMillis();
        Log.i(TAG, "Artemis says not paired: pairing again");
        clickButton(root, "button1");
        Cfg.p(this).edit().putBoolean("paired", false).apply();
        if (Cfg.merged()) {                                   // one app: re-pair silently and reopen what was tapped
            final String pend = Cfg.p(this).getString("last_pkg", "");
            toast("VMDroid: pairing with your server…");
            new Thread(() -> {
                String err = Cfg.directPair(this);
                h.post(() -> {
                    if (err != null) toast("VMDroid: pairing failed: " + err);
                    else startActivity(new Intent("com.vmdroid.nav.LAUNCH").setClass(this, Launch.class).putExtra("pkg", pend).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
                });
            }).start();
            return;
        }
        if (Cfg.p(this).getString("pending_pkg", null) == null) Cfg.p(this).edit().putString("pending_pkg", Cfg.p(this).getString("last_pkg", "")).apply();
        startPairing(); toast("VMDroid: pairing with your server…");
        h.postDelayed(() -> {
            Intent i = new Intent(); i.setComponent(new android.content.ComponentName(Cfg.artemisPkg(this), "com.limelight.PcView"));
            i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_CLEAR_TOP); startActivity(i);
        }, 500);
    }

    // ---------------------------------------------------------------- apply a quality preset by driving Artemis' settings
    static volatile Preset applying = null;
    static volatile String applyStatus = "";
    int aStep, aPhase, aScrollDir = 1, aScrolls; long aStepAt; String aRes;
    final Runnable applyTick = new ApplyTick(this);
    static final class ApplyTick implements Runnable {
        final KeyService s; ApplyTick(KeyService s) { this.s = s; }
        public void run() { s.tickApply(); }
    }

    static boolean startApply(Preset p) {
        if (Cfg.merged() && instance != null) {                   // one-app build: no need to drive the settings screen
            p.writeDirect(instance); Cfg.p(instance).edit().putString("preset", p.key).apply();
            applyStatus = "✓ " + p.name + " applied (" + p.resolution(instance) + ", " + p.fps + " fps, " + p.mbps + " Mbit/s)";
            return true;
        }
        KeyService k = instance;
        String ml = k == null ? null : Cfg.artemisPkg(k);
        if (k == null || ml == null) return false;
        applying = p; applyStatus = "Opening Artemis settings…";
        k.aTrace.setLength(0); k.aStep = 0; k.aPhase = 0; k.aScrolls = 0; k.aScrollDir = 1; k.aStepAt = System.currentTimeMillis(); k.aRes = p.resolution(k);
        Intent i = new Intent(); i.setComponent(new android.content.ComponentName(ml, "com.limelight.PcView"));
        i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_CLEAR_TOP);
        k.startActivity(i);
        k.h.postDelayed(k.applyTick, 1200);
        return true;
    }

    final StringBuilder aTrace = new StringBuilder();
    void sendTrace(String result) {
        final String msg = "preset " + (applying != null ? applying.key : "") + " " + aRes + " -> " + result + " | " + aTrace;
        aTrace.setLength(0);
        new Thread(() -> { try { LinkService.send(new org.json.JSONObject().put("t", "log").put("msg", msg)); } catch (Exception ignored) {} }).start();
    }
    void applyNext(String status) { aTrace.append(aStep).append(':').append(aScrolls).append(' '); aStep++; aPhase = 0; aScrolls = 0; aScrollDir = 1; aStepAt = System.currentTimeMillis(); if (status != null) applyStatus = status; }

    void tickApply() {
        Preset p = applying;
        if (p == null) return;
        if (System.currentTimeMillis() - aStepAt > 15000) { applyFail("Stuck at step " + (aStep + 1)); return; }
        AccessibilityNodeInfo root = getRootInActiveWindow();
        if (root == null || root.getPackageName() == null || !Cfg.isStreamPkg(this, root.getPackageName().toString())) {
            h.postDelayed(applyTick, 400); return;
        }
        String pkg = root.getPackageName().toString();
        boolean done = false;
        AccessibilityNodeInfo dlg = dialogTitle(root);
        Log.i(TAG, "apply step=" + aStep + " phase=" + aPhase + " scrolls=" + aScrolls + " dialog=" + (dlg == null ? "-" : dlg.getText()));
        try {
            switch (aStep) {
                case 0: // open settings
                    if (!root.findAccessibilityNodeInfosByText("Video Settings").isEmpty()) { applyNext("Video settings…"); break; }
                    List<AccessibilityNodeInfo> b = byId(root, pkg, "settingsButton");
                    if (!b.isEmpty()) clickUp(b.get(0));
                    break;
                case 1: // expand "Advanced" under Video Settings
                    if (findTitle(root, "Custom Resolution") != null || findTitle(root, "Video frame pacing") != null) { applyNext(null); break; }
                    boolean clicked = false;
                    for (AccessibilityNodeInfo n : root.findAccessibilityNodeInfosByText("Video bitrate on metered networks")) {
                        Log.i(TAG, "adv candidate id=" + n.getViewIdResourceName() + " text=" + n.getText());
                        if (n.getViewIdResourceName() != null && n.getViewIdResourceName().endsWith("summary")) { clicked = clickUp(n); break; }
                    }
                    if (!clicked) scrollFor(root);
                    break;
                case 2: if (setEdit(root, "Custom Resolution", aRes)) applyNext("Resolution " + aRes + "…"); break;
                case 3: if (pickList(root, "Video resolution", "Custom (")) applyNext("Frame rate…"); break;
                case 4:
                    if (p.fps == 60) { if (pickList(root, "Video frame rate", "60 FPS")) applyNext(null); }
                    else if (aPhase < 10) { if (setEdit(root, "Custom refresh rate", String.valueOf(p.fps))) { aPhase = 10; } }
                    else if (pickList(root, "Video frame rate", "Custom (")) applyNext(null);
                    break;
                case 5: if (setEdit(root, "Custom bitrate", String.valueOf(p.mbps))) applyNext("Bitrate " + p.mbps + " Mbit/s…"); break;
                case 6: if (pickList(root, "Video frame pacing", "Balanced")) applyNext("Frame pacing…"); break;
                case 7: if (setCheck(root, "LFR (Experimental)", true)) applyNext(null); break;
                case 8: if (setCheck(root, "Auto Invert Resolution", false)) applyNext(null); break;
                case 9: { // phones: Artemis forces landscape unless Auto Orientation is on
                    int[] sc = Cfg.screen(this);
                    boolean phone = Math.max(sc[0], sc[1]) / (float) Math.min(sc[0], sc[1]) > 1.5f;
                    if (setCheck(root, "Auto Orientation", phone)) applyNext(null);
                    break; }
                case 10: if (setCheck(root, "Back Menu", true)) applyNext("Saving…"); break;
                case 11: // leave settings so Artemis saves them
                    performGlobalAction(GLOBAL_ACTION_BACK); done = true; break;
            }
        } catch (Exception e) { Log.w(TAG, "apply: " + e); }
        if (done) {
            sendTrace("ok");
            Cfg.p(this).edit().putString("preset", p.key).apply();
            applyStatus = "✓ " + p.name + " applied (" + aRes + ", " + p.fps + " fps, " + p.mbps + " Mbit/s)";
            applying = null; toast("VMDroid: " + applyStatus);
            h.postDelayed(() -> startActivity(new Intent(this, Main.class).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_REORDER_TO_FRONT)), 700);
            return;
        }
        h.postDelayed(applyTick, 450);
    }

    void applyFail(String why) {
        AccessibilityNodeInfo r = getRootInActiveWindow();
        aTrace.append("FAIL step ").append(aStep).append(" phase ").append(aPhase).append(" window ").append(r == null ? "?" : r.getPackageName());
        sendTrace(why);
        applyStatus = "✗ Could not apply automatically (" + why + "). Set it by hand in Artemis › Settings.";
        applying = null; toast(applyStatus);
    }

    /** A preference title on screen; scrolls the list to find it. */
    AccessibilityNodeInfo findTitle(AccessibilityNodeInfo root, String title) {
        for (AccessibilityNodeInfo n : root.findAccessibilityNodeInfosByText(title)) {
            CharSequence t = n.getText();
            if (t != null && t.toString().equals(title) && n.getViewIdResourceName() != null && n.getViewIdResourceName().endsWith(":id/title")) return n;
        }
        return null;
    }
    /** Artemis collapses "Advanced" under Video Settings whenever it redraws; expand it again if visible. */
    boolean expandVideoAdvanced(AccessibilityNodeInfo root) {
        for (AccessibilityNodeInfo n : root.findAccessibilityNodeInfosByText("Video bitrate on metered networks,")) {
            if (n.getViewIdResourceName() != null && n.getViewIdResourceName().endsWith("summary")) return clickUp(n);
        }
        return false;
    }
    boolean scrollFor(AccessibilityNodeInfo root) {
        if (expandVideoAdvanced(root)) return true;
        AccessibilityNodeInfo sc = findScrollable(root);
        if (sc == null || aScrolls > 30) return false;
        aScrolls++;
        boolean ok = sc.performAction(aScrollDir > 0 ? AccessibilityNodeInfo.ACTION_SCROLL_FORWARD : AccessibilityNodeInfo.ACTION_SCROLL_BACKWARD);
        if (!ok) aScrollDir = -aScrollDir;
        return true;
    }
    static AccessibilityNodeInfo findScrollable(AccessibilityNodeInfo n) {
        if (n == null) return null;
        if (n.isScrollable()) return n;
        for (int i = 0; i < n.getChildCount(); i++) { AccessibilityNodeInfo r = findScrollable(n.getChild(i)); if (r != null) return r; }
        return null;
    }
    static AccessibilityNodeInfo dialogTitle(AccessibilityNodeInfo root) {
        for (String id : new String[]{":id/alertTitle"}) {
            List<AccessibilityNodeInfo> l = root.findAccessibilityNodeInfosByViewId(root.getPackageName() + id);
            if (l.isEmpty()) l = root.findAccessibilityNodeInfosByViewId("com.limelight" + id);
            if (l.isEmpty()) l = root.findAccessibilityNodeInfosByViewId("android" + id);
            if (!l.isEmpty()) return l.get(0);
        }
        return null;
    }
    boolean clickButton(AccessibilityNodeInfo root, String id) {
        List<AccessibilityNodeInfo> l = root.findAccessibilityNodeInfosByViewId("android:id/" + id);
        return !l.isEmpty() && clickUp(l.get(0));
    }
    /** Open a preference by title (phase 0), then act on its dialog (phase 1). Returns true when the dialog is closed again. */
    boolean openPref(AccessibilityNodeInfo root, String title) {
        if (aPhase % 10 != 0) return true;
        if (dialogTitle(root) != null) return false;
        AccessibilityNodeInfo t = findTitle(root, title);
        if (t == null) { scrollFor(root); return false; }
        clickUp(t); aPhase++; return false;
    }
    boolean setEdit(AccessibilityNodeInfo root, String title, String value) {
        if (aPhase % 10 == 0) { openPref(root, title); return false; }
        AccessibilityNodeInfo dt = dialogTitle(root);
        if (dt == null) { return aPhase % 10 == 2; }
        List<AccessibilityNodeInfo> ed = root.findAccessibilityNodeInfosByViewId("android:id/edit");
        if (ed.isEmpty()) ed = findByClass(root, "android.widget.EditText");
        if (ed.isEmpty()) return false;
        Bundle a = new Bundle(); a.putCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE, value);
        ed.get(0).performAction(AccessibilityNodeInfo.ACTION_SET_TEXT, a);
        if (clickButton(root, "button1")) aPhase = (aPhase / 10) * 10 + 2;
        return false;
    }
    boolean pickList(AccessibilityNodeInfo root, String title, String itemPrefix) {
        if (aPhase % 10 == 0) { openPref(root, title); return false; }
        AccessibilityNodeInfo dt = dialogTitle(root);
        if (dt == null) return aPhase % 10 == 2;
        if (dt.getText() != null && dt.getText().toString().toLowerCase().contains("warning")) { clickButton(root, "button1"); aPhase = (aPhase / 10) * 10 + 2; return false; }
        for (AccessibilityNodeInfo n : findByClass(root, "android.widget.CheckedTextView")) {
            CharSequence t = n.getText();
            if (t != null && (t.toString().startsWith(itemPrefix) || t.toString().contains(itemPrefix))) {
                clickUp(n); aPhase = (aPhase / 10) * 10 + 2; return false;
            }
        }
        clickButton(root, "button2"); return false;      // option not offered: close and move on
    }
    boolean setCheck(AccessibilityNodeInfo root, String title, boolean want) {
        AccessibilityNodeInfo t = findTitle(root, title);
        if (t == null) { if (!scrollFor(root)) return true; return false; }
        AccessibilityNodeInfo row = t;
        for (int i = 0; i < 4 && row != null && !row.isClickable(); i++) row = row.getParent();
        if (row == null) return true;
        AccessibilityNodeInfo box = findCheckable(row);
        if (box == null || box.isChecked() == want) return true;
        if (aPhase == 0) { row.performAction(AccessibilityNodeInfo.ACTION_CLICK); aPhase = 1; return false; }
        return true;
    }
    static AccessibilityNodeInfo findCheckable(AccessibilityNodeInfo n) {
        if (n == null) return null;
        if (n.isCheckable()) return n;
        for (int i = 0; i < n.getChildCount(); i++) { AccessibilityNodeInfo r = findCheckable(n.getChild(i)); if (r != null) return r; }
        return null;
    }

    void toast(String s) { h.post(() -> Toast.makeText(this, s, Toast.LENGTH_LONG).show()); }

    static StringBuilder collectText(AccessibilityNodeInfo n, StringBuilder sb) {
        if (n == null) return sb;
        if (n.getText() != null) sb.append(n.getText()).append(' ');
        for (int i = 0; i < n.getChildCount(); i++) collectText(n.getChild(i), sb);
        return sb;
    }
    static List<AccessibilityNodeInfo> findByClass(AccessibilityNodeInfo n, String cls) {
        List<AccessibilityNodeInfo> out = new java.util.ArrayList<>(); walk(n, cls, out); return out;
    }
    static void walk(AccessibilityNodeInfo n, String cls, List<AccessibilityNodeInfo> out) {
        if (n == null) return;
        if (n.getClassName() != null && n.getClassName().toString().equals(cls)) out.add(n);
        for (int i = 0; i < n.getChildCount(); i++) walk(n.getChild(i), cls, out);
    }
    boolean clickText(AccessibilityNodeInfo root, String t) {
        for (AccessibilityNodeInfo n : root.findAccessibilityNodeInfosByText(t)) {
            if (n.getText() != null && n.getText().toString().equalsIgnoreCase(t) && clickUp(n)) return true;
        }
        return false;
    }
    /** Click a node; if neither it nor a parent accepts an accessibility click, tap its centre with a real touch gesture. */
    boolean clickUp(AccessibilityNodeInfo n) {
        AccessibilityNodeInfo start = n;
        for (int i = 0; n != null && i < 5; i++, n = n.getParent())
            if (n.isClickable() && n.performAction(AccessibilityNodeInfo.ACTION_CLICK)) return true;
        return start != null && tap(start);
    }
    boolean tap(AccessibilityNodeInfo n) {
        android.graphics.Rect r = new android.graphics.Rect(); n.getBoundsInScreen(r);
        if (r.isEmpty()) return false;
        android.graphics.Path p = new android.graphics.Path(); p.moveTo(r.exactCenterX(), r.exactCenterY());
        return dispatchGesture(new android.accessibilityservice.GestureDescription.Builder()
                .addStroke(new android.accessibilityservice.GestureDescription.StrokeDescription(p, 0, 60)).build(), null, null);
    }

    @Override public void onInterrupt() {}
}
