package com.vmdroid.nav;

import android.accessibilityservice.AccessibilityButtonController;
import android.accessibilityservice.AccessibilityService;
import android.accessibilityservice.AccessibilityServiceInfo;
import android.content.Intent;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.util.Log;
import android.view.KeyEvent;
import android.view.accessibility.AccessibilityEvent;
import android.view.accessibility.AccessibilityNodeInfo;
import android.widget.Toast;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * 1. While a stream is open: Back / Home / Recents go to the server (long-press = this device).
 * 2. Accessibility button: leave the stream (go to this device's home screen).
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
        AccessibilityServiceInfo info = getServiceInfo();
        if (info != null) { info.flags |= AccessibilityServiceInfo.FLAG_REQUEST_ACCESSIBILITY_BUTTON; setServiceInfo(info); }
        if (Build.VERSION.SDK_INT >= 26) getAccessibilityButtonController().registerAccessibilityButtonCallback(new ExitButton(this));
    }

    static final class ExitButton extends AccessibilityButtonController.AccessibilityButtonCallback {
        final KeyService s;
        ExitButton(KeyService s) { this.s = s; }
        @Override public void onClicked(AccessibilityButtonController c) { s.exitStream(); }
    }

    @Override public boolean onUnbind(Intent i) { instance = null; return super.onUnbind(i); }

    /** Leave the stream: go to this device's home screen (Artemis keeps the session for instant resume). */
    void exitStream() {
        performGlobalAction(GLOBAL_ACTION_HOME);
    }

    // ---------------------------------------------------------------- streaming detection + keys
    static volatile String fgPkg = "", fgClass = "";

    /** True when a Moonlight/Artemis stream window is the focused app window (ignores overlays such as the a11y button). */
    boolean isStreaming() { return streaming(); }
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
                if (!p.startsWith("com.limelight")) return false;
                if (!r.findAccessibilityNodeInfosByViewId(p + ":id/surfaceView").isEmpty()) return true;
            }
        } catch (Exception ignored) {}
        return fgPkg.startsWith("com.limelight") && fgClass.endsWith(".Game");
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
    static void startPairing() { pairing = true; pairStatus = "Opening Artemis…"; if (instance != null) instance.pinSent = false; }

    @Override public void onAccessibilityEvent(AccessibilityEvent e) {
        if (e.getEventType() == AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED && e.getPackageName() != null) {
            String p = e.getPackageName().toString(), c = e.getClassName() == null ? "" : e.getClassName().toString();
            if (p.startsWith("com.limelight")) { if (c.startsWith("com.limelight")) { fgPkg = p; fgClass = c; } }
            else if (!p.equals("android") && !p.equals("com.android.systemui") && !p.equals(getPackageName())) { fgPkg = p; fgClass = c; }
            boolean st = streaming();
            if (st && !wasStreaming) onStreamFocus();
            wasStreaming = st;
        }
        if (!pairing || e.getPackageName() == null || !e.getPackageName().toString().startsWith("com.limelight")) return;
        long now = System.currentTimeMillis();
        if (now - lastAction < 900) return;
        AccessibilityNodeInfo root = getRootInActiveWindow();
        if (root == null) return;
        String pkg = root.getPackageName() == null ? "" : root.getPackageName().toString();
        String host = Cfg.host(this);

        // a) PIN dialog -> read PIN, send to Sunshine
        String all = collectText(root, new StringBuilder()).toString();
        Matcher m = Pattern.compile("PIN[^0-9]{0,80}(\\d{4})").matcher(all);
        if (m.find() && !pinSent) {
            final String pin = m.group(1);
            pinSent = true; lastAction = now; pairStatus = "Sending PIN " + pin + " to the server…";
            new Thread(() -> {
                int code = Cfg.sendPin(this, pin, android.os.Build.MODEL);
                pairStatus = code == 200 ? "PIN accepted. Finishing pairing…" : ("Server refused the PIN (HTTP " + code + "). Check the Sunshine login.");
                Log.i(TAG, "pin " + pin + " -> " + code);
                if (code != 200) { pairing = false; toast(pairStatus); }
            }).start();
            return;
        }
        // b) app list shown -> paired, done
        if (!root.findAccessibilityNodeInfosByViewId(pkg + ":id/appListText").isEmpty()) {
            pairing = false; pairStatus = "Paired ✓"; toast("VMDroid: paired with your server");
            performGlobalAction(GLOBAL_ACTION_BACK);
            h.postDelayed(() -> startActivity(new Intent(this, Main.class).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_REORDER_TO_FRONT)), 600);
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
        List<AccessibilityNodeInfo> tiles = root.findAccessibilityNodeInfosByViewId(pkg + ":id/grid_text");
        String hostname = Cfg.p(this).getString("hostname", "Android-Server");
        for (AccessibilityNodeInfo t : tiles) {
            CharSequence tx = t.getText();
            if (tx != null && (tx.toString().equals(hostname) || tx.toString().equals(host))) {
                if (clickUp(t)) { lastAction = now; pairStatus = "Pairing with " + tx + "…"; }
                return;
            }
        }
        // e) server not listed yet -> open "add PC manually"
        List<AccessibilityNodeInfo> add = root.findAccessibilityNodeInfosByViewId(pkg + ":id/manuallyAddPc");
        if (!add.isEmpty() && add.get(0).performAction(AccessibilityNodeInfo.ACTION_CLICK)) { lastAction = now; pairStatus = "Opening 'add computer'…"; }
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
    static boolean clickText(AccessibilityNodeInfo root, String t) {
        for (AccessibilityNodeInfo n : root.findAccessibilityNodeInfosByText(t)) {
            if (n.getText() != null && n.getText().toString().equalsIgnoreCase(t) && clickUp(n)) return true;
        }
        return false;
    }
    static boolean clickUp(AccessibilityNodeInfo n) {
        for (int i = 0; n != null && i < 5; i++, n = n.getParent()) if (n.isClickable()) return n.performAction(AccessibilityNodeInfo.ACTION_CLICK);
        return false;
    }

    @Override public void onInterrupt() {}
}
