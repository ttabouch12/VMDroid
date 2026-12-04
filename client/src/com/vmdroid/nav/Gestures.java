package com.vmdroid.nav;

import android.app.Activity;
import android.app.ActivityManager;
import android.content.Context;
import android.content.Intent;
import android.content.pm.ResolveInfo;
import android.os.SystemClock;
import android.provider.Settings;
import android.view.KeyEvent;
import android.view.Window;
import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Proxy;

/**
 * Gesture navigation (one-app build). Phones without buttons never send key events that an accessibility service
 * can catch, so:
 *  - the back swipe reaches the stream window as a Back key: it is taken there and sent to the server's Android;
 *  - the home swipe is noticed when the phone's home screen appears mid-stream: Home goes to the server and the
 *    stream comes straight back. A second home swipe within 2 seconds really leaves.
 */
final class Gestures {
    static volatile long allowLocalBackUntil = 0;     // the accessibility button opens Artemis' own menu with a Back
    static long lastBounce = 0;

    static boolean gestureNav(Context c) {
        try { return Settings.Secure.getInt(c.getContentResolver(), "navigation_mode", 0) == 2; } catch (Exception e) { return false; }
    }

    static void wrapBack(Activity a) {
        final Window w = a.getWindow();
        final Window.Callback orig = w.getCallback();
        if (orig == null || Proxy.isProxyClass(orig.getClass())) return;
        final Context app = a.getApplicationContext();
        w.setCallback((Window.Callback) Proxy.newProxyInstance(Window.Callback.class.getClassLoader(), new Class[]{Window.Callback.class},
                (proxy, m, args) -> {
                    if ("dispatchKeyEvent".equals(m.getName()) && args != null && args[0] instanceof KeyEvent) {
                        KeyEvent e = (KeyEvent) args[0];
                        if (e.getKeyCode() == KeyEvent.KEYCODE_BACK && SystemClock.uptimeMillis() > allowLocalBackUntil) {
                            if (e.getAction() == KeyEvent.ACTION_UP && !e.isCanceled()) send(app, "BACK");
                            return true;
                        }
                    }
                    try { return m.invoke(orig, args); } catch (InvocationTargetException ex) { throw ex.getCause(); }
                }));
    }

    static void send(Context c, String key) {
        final String host = Cfg.live(c);
        new Thread(() -> Cfg.udp(host, key)).start();
    }

    /** Called by the accessibility service when the phone's own home screen came up while a stream was in front. */
    static void onLeftStreamToHome(Context c) {
        if (!Cfg.merged() || !gestureNav(c) || LinkService.gameTask < 0) return;
        long now = SystemClock.uptimeMillis();
        if (now - lastBounce < 2000) { lastBounce = 0; return; }       // second swipe: really leave
        lastBounce = now;
        send(c, "HOME");
        try { ((ActivityManager) c.getSystemService(Context.ACTIVITY_SERVICE)).moveTaskToFront(LinkService.gameTask, 0); } catch (Exception ignored) {}
    }

    static String homePackage(Context c) {
        ResolveInfo r = c.getPackageManager().resolveActivity(new Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME), 0);
        return r == null || r.activityInfo == null ? "" : r.activityInfo.packageName;
    }

    private Gestures() {}
}
