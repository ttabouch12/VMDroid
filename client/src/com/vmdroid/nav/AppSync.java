package com.vmdroid.nav;

import android.app.Activity;
import android.app.Notification;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.pm.ShortcutInfo;
import android.content.pm.ShortcutManager;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.drawable.Icon;
import android.os.Build;
import android.os.Bundle;
import org.json.JSONArray;
import org.json.JSONObject;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

/**
 * Keeps this device's server-app icons in step with the server: new apps get a one-tap "Add icon" notification,
 * pinned icons are refreshed, and icons of uninstalled apps are disabled. Runs when the server says its app list changed.
 */
final class AppSync {
    static final String PREF_KNOWN = "known_apps", PREF_AUTO = "auto_icons";

    static ShortcutInfo shortcut(Context c, String host, String pkg, String label) {
        byte[] png = Cfg.get("http://" + host + ":" + Cfg.HTTP_PORT + "/icon/" + pkg, 4000);
        Bitmap bm = png == null ? null : BitmapFactory.decodeByteArray(png, 0, png.length);
        Intent it = new Intent("com.vmdroid.nav.LAUNCH").setClass(c, Launch.class).putExtra("pkg", pkg);
        return new ShortcutInfo.Builder(c, "vm_" + pkg).setShortLabel(label).setLongLabel(label).setIntent(it)
                .setIcon(bm != null ? Icon.createWithAdaptiveBitmap(Main.pad(bm)) : Icon.createWithResource(c, android.R.drawable.sym_def_app_icon))
                .build();
    }

    /** Called off the main thread. */
    static void sync(Context c) {
        String host = Cfg.live(c);
        String body = Cfg.getStr("http://" + host + ":" + Cfg.HTTP_PORT + "/apps", 5000);
        if (body == null) return;
        try {
            JSONArray arr = new JSONArray(body);
            SharedPreferences p = Cfg.p(c);
            Set<String> known = new HashSet<>(p.getStringSet(PREF_KNOWN, new HashSet<>()));
            boolean first = known.isEmpty();
            Set<String> now = new HashSet<>();
            ShortcutManager sm = c.getSystemService(ShortcutManager.class);
            Set<String> pinned = new HashSet<>();
            for (ShortcutInfo si : sm.getPinnedShortcuts()) pinned.add(si.getId());
            List<ShortcutInfo> refresh = new ArrayList<>();
            for (int i = 0; i < arr.length(); i++) {
                JSONObject a = arr.getJSONObject(i);
                String pkg = a.getString("pkg"), name = a.getString("name");
                now.add(pkg);
                if (pinned.contains("vm_" + pkg)) refresh.add(shortcut(c, host, pkg, name));
                else if (!first && !known.contains(pkg) && p.getBoolean(PREF_AUTO, true)) offer(c, pkg, name);
            }
            if (!refresh.isEmpty()) { sm.enableShortcuts(ids(refresh)); sm.updateShortcuts(refresh); }
            List<String> gone = new ArrayList<>();
            for (String id : pinned) if (id.startsWith("vm_") && !now.contains(id.substring(3))) gone.add(id);
            if (!gone.isEmpty()) sm.disableShortcuts(gone, "This app was removed from the server");
            p.edit().putStringSet(PREF_KNOWN, now).apply();
        } catch (Exception ignored) {}
    }

    static List<String> ids(List<ShortcutInfo> l) { List<String> r = new ArrayList<>(); for (ShortcutInfo s : l) r.add(s.getId()); return r; }

    static void offer(Context c, String pkg, String name) {
        Intent add = new Intent(c, AddIcon.class).putExtra("pkg", pkg).putExtra("name", name).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
        PendingIntent pi = PendingIntent.getActivity(c, ("add" + pkg).hashCode(), add, PendingIntent.FLAG_IMMUTABLE | PendingIntent.FLAG_UPDATE_CURRENT);
        Notification.Builder b = Build.VERSION.SDK_INT >= 26 ? new Notification.Builder(c, "apps") : new Notification.Builder(c);
        b.setSmallIcon(android.R.drawable.ic_menu_add).setContentTitle("New on your server: " + name)
                .setContentText("Tap to put its icon on this home screen").setAutoCancel(true).setContentIntent(pi);
        c.getSystemService(NotificationManager.class).notify("apps", pkg.hashCode(), b.build());
    }

    /** Transparent activity: Android only lets a visible app ask the launcher to pin an icon. */
    public static class AddIcon extends Activity {
        @Override protected void onCreate(Bundle b) {
            super.onCreate(b);
            final String pkg = getIntent().getStringExtra("pkg"), name = getIntent().getStringExtra("name");
            final String host = Cfg.live(this);
            new Thread(() -> {
                ShortcutInfo si = shortcut(this, host, pkg, name);
                runOnUiThread(() -> {
                    try { getSystemService(ShortcutManager.class).requestPinShortcut(si, null); } catch (Exception ignored) {}
                    finish();
                });
            }).start();
        }
    }

    private AppSync() {}
}
