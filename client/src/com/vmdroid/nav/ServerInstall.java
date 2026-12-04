package com.vmdroid.nav;

import android.app.Activity;
import android.app.Notification;
import android.app.NotificationManager;
import android.content.Context;
import android.content.Intent;
import android.content.pm.ApplicationInfo;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.widget.Toast;
import org.json.JSONObject;
import java.io.File;
import java.io.FileInputStream;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.net.URLEncoder;
import java.util.ArrayList;
import java.util.List;

/**
 * Install apps on the server from this device:
 *  - share an .apk (file manager, browser download) to "Install on server";
 *  - share a Play Store link: its page opens in the server's Play Store;
 *  - VMDroid › "Copy an app from this phone" sends an installed app's APK files (split APKs included).
 * The server installs it and its icon then shows up on every device by itself.
 */
public class ServerInstall extends Activity {
    @Override protected void onCreate(Bundle b) {
        super.onCreate(b);
        Intent i = getIntent();
        String text = i.getStringExtra(Intent.EXTRA_TEXT);
        Uri uri = Intent.ACTION_SEND.equals(i.getAction()) ? i.getParcelableExtra(Intent.EXTRA_STREAM) : i.getData();
        if (uri == null && text != null && text.contains("id=")) { openStore(this, text); finish(); return; }
        if (uri == null) { Toast.makeText(this, "Nothing to install", Toast.LENGTH_SHORT).show(); finish(); return; }
        final Uri u = uri;
        Toast.makeText(this, "Sending to your server…", Toast.LENGTH_SHORT).show();
        final Context app = getApplicationContext();
        new Thread(() -> {
            List<Uri> l = new ArrayList<>(); l.add(u);
            notifyResult(app, upload(app, l, null, "app"));
        }).start();
        finish();
    }

    /** Copy an installed app (base + split APKs) to the server. */
    static void copyInstalled(Context c, ApplicationInfo ai, String label) {
        List<File> files = new ArrayList<>();
        files.add(new File(ai.sourceDir));
        if (ai.splitSourceDirs != null) for (String s : ai.splitSourceDirs) files.add(new File(s));
        notifyResult(c, upload(c, null, files, label));
    }

    static void openStore(Context c, String link) {
        new Thread(() -> {
            try {
                JSONObject r = post(c, "/store", new JSONObject().put("link", link));
                if (r != null && r.optBoolean("ok")) c.startActivity(new Intent("com.vmdroid.nav.LAUNCH").setClass(c, Launch.class).putExtra("pkg", "")
                        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
            } catch (Exception ignored) {}
        }).start();
    }

    static String upload(Context c, List<Uri> uris, List<File> files, String label) {
        String sid = Long.toHexString(System.nanoTime());
        int n = uris != null ? uris.size() : files.size();
        String last = null;
        for (int k = 0; k < n; k++) {
            try (InputStream in = uris != null ? c.getContentResolver().openInputStream(uris.get(k)) : new FileInputStream(files.get(k))) {
                String q = "id=" + enc(Cfg.deviceId(c)) + "&token=" + enc(Cfg.p(c).getString("token", "")) + "&sid=" + sid
                        + "&part=" + k + "&parts=" + n + "&name=" + enc(label);
                HttpURLConnection h = (HttpURLConnection) new URL("http://" + Cfg.live(c) + ":" + Cfg.HTTP_PORT + "/install?" + q).openConnection();
                h.setRequestMethod("PUT"); h.setDoOutput(true); h.setConnectTimeout(4000); h.setReadTimeout(300_000);
                long len = uris == null ? files.get(k).length() : -1;
                if (len > 0) h.setFixedLengthStreamingMode(len); else h.setChunkedStreamingMode(1 << 16);
                try (OutputStream os = h.getOutputStream()) { byte[] buf = new byte[1 << 16]; int r; while ((r = in.read(buf)) > 0) os.write(buf, 0, r); }
                last = new String(Cfg.readAll(h.getInputStream()));
            } catch (Exception e) { return "Could not send " + label + ": " + e.getMessage(); }
        }
        JSONObject o; try { o = new JSONObject(last); } catch (Exception e) { return "Odd answer from the server"; }
        if (o.optBoolean("ok") && "installed".equals(o.optString("state"))) return "✓ " + label + " installed on your server";
        return "✗ " + label + ": " + (o.has("error") ? o.optString("error") : o.optString("text"));
    }

    static JSONObject post(Context c, String path, JSONObject body) throws Exception {
        body.put("id", Cfg.deviceId(c)).put("token", Cfg.p(c).getString("token", ""));
        HttpURLConnection h = (HttpURLConnection) new URL("http://" + Cfg.live(c) + ":" + Cfg.HTTP_PORT + path).openConnection();
        h.setConnectTimeout(4000); h.setReadTimeout(20000); h.setDoOutput(true); h.setRequestProperty("Content-Type", "application/json");
        try (OutputStream os = h.getOutputStream()) { os.write(body.toString().getBytes()); }
        return new JSONObject(new String(Cfg.readAll(h.getInputStream())));
    }

    static String enc(String s) { try { return URLEncoder.encode(s, "UTF-8"); } catch (Exception e) { return ""; } }

    static void notifyResult(Context c, String msg) {
        Notification.Builder b = Build.VERSION.SDK_INT >= 26 ? new Notification.Builder(c, "apps") : new Notification.Builder(c);
        b.setSmallIcon(android.R.drawable.stat_sys_upload_done).setContentTitle("VMDroid").setContentText(msg).setAutoCancel(true);
        c.getSystemService(NotificationManager.class).notify("install", msg.hashCode(), b.build());
    }
}
