package com.vmdroid.nav;

import android.content.Context;
import android.content.SharedPreferences;
import android.provider.Settings;
import android.util.Base64;
import android.util.DisplayMetrics;
import android.view.WindowManager;
import org.json.JSONObject;
import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.DatagramPacket;
import java.net.DatagramSocket;
import java.net.HttpURLConnection;
import java.net.InetAddress;
import java.net.URL;
import java.security.cert.X509Certificate;
import javax.net.ssl.HostnameVerifier;
import javax.net.ssl.HttpsURLConnection;
import javax.net.ssl.SSLContext;
import javax.net.ssl.TrustManager;
import javax.net.ssl.X509TrustManager;

/** Shared settings and small network helpers. */
final class Cfg {
    static final int NAV_PORT = 47555, HTTP_PORT = 47556, SUNSHINE_HTTP = 47989, SUNSHINE_API = 47990;

    static SharedPreferences p(Context c) { return c.getSharedPreferences("p", 0); }
    static String host(Context c) { return p(c).getString("host", ""); }
    /** Second address for the same server, e.g. its Tailscale IP, used when the home address does not answer. */
    static String remoteHost(Context c) { return p(c).getString("host_remote", ""); }
    static String[] hosts(Context c) { return new String[]{host(c), remoteHost(c)}; }
    /** The address the server link is currently using (falls back to the home address). */
    static String live(Context c) { String l = LinkService.liveHost; return l != null && LinkService.connected ? l : host(c); }

    static String deviceId(Context c) {
        String id = p(c).getString("devid", null);
        if (id == null) {
            String a = Settings.Secure.getString(c.getContentResolver(), Settings.Secure.ANDROID_ID);
            id = (android.os.Build.MODEL.replaceAll("[^A-Za-z0-9]", "") + "-" + (a == null ? "x" : a.substring(0, Math.min(6, a.length()))));
            p(c).edit().putString("devid", id).apply();
        }
        return id;
    }

    /** Physical portrait size and density of this device. */
    static int[] screen(Context c) {
        DisplayMetrics m = new DisplayMetrics();
        ((WindowManager) c.getSystemService(Context.WINDOW_SERVICE)).getDefaultDisplay().getRealMetrics(m);
        return new int[]{Math.min(m.widthPixels, m.heightPixels), Math.max(m.widthPixels, m.heightPixels), m.densityDpi};
    }

    /** The screen exactly as it is now (orientation included): stream sizes follow its shape, e.g. 1920x1080 stays 16:9. */
    static int[] screenNow(Context c) {
        DisplayMetrics m = new DisplayMetrics();
        ((WindowManager) c.getSystemService(Context.WINDOW_SERVICE)).getDefaultDisplay().getRealMetrics(m);
        return new int[]{m.widthPixels, m.heightPixels, m.densityDpi};
    }

    static void udp(String host, String msg) {
        try (DatagramSocket s = new DatagramSocket()) {
            byte[] b = msg.getBytes();
            s.send(new DatagramPacket(b, b.length, InetAddress.getByName(host), NAV_PORT));
        } catch (Exception ignored) {}
    }

    /** Send and wait for a reply (used for the device hand-off handshake). */
    static String udpAsk(String host, String msg, int timeoutMs) {
        try (DatagramSocket s = new DatagramSocket()) {
            s.setSoTimeout(timeoutMs);
            byte[] b = msg.getBytes();
            s.send(new DatagramPacket(b, b.length, InetAddress.getByName(host), NAV_PORT));
            byte[] r = new byte[128];
            DatagramPacket in = new DatagramPacket(r, r.length);
            s.receive(in);
            return new String(in.getData(), 0, in.getLength());
        } catch (Exception e) { return null; }
    }

    static byte[] get(String url, int timeoutMs) {
        try {
            HttpURLConnection c = (HttpURLConnection) new URL(url).openConnection();
            c.setConnectTimeout(timeoutMs); c.setReadTimeout(Math.max(timeoutMs, 15000));
            if (c.getResponseCode() != 200) return null;
            return readAll(c.getInputStream());
        } catch (Exception e) { return null; }
    }

    static String getStr(String url, int timeoutMs) {
        byte[] b = get(url, timeoutMs);
        return b == null ? null : new String(b);
    }

    static byte[] readAll(InputStream in) throws java.io.IOException {
        ByteArrayOutputStream bo = new ByteArrayOutputStream(); byte[] buf = new byte[16384]; int n;
        while ((n = in.read(buf)) > 0) bo.write(buf, 0, n);
        in.close(); return bo.toByteArray();
    }

    /** POST the Artemis pairing PIN to Sunshine's web API (self-signed cert, LAN only). Returns HTTP code or -1. */
    static int sendPin(Context c, String pin, String name) {
        try {
            String host = host(c);
            SSLContext ctx = SSLContext.getInstance("TLS");
            ctx.init(null, new TrustManager[]{new X509TrustManager() {
                public void checkClientTrusted(X509Certificate[] a, String b) {}
                public void checkServerTrusted(X509Certificate[] a, String b) {}
                public X509Certificate[] getAcceptedIssuers() { return new X509Certificate[0]; }
            }}, null);
            HttpsURLConnection h = (HttpsURLConnection) new URL("https://" + host + ":" + SUNSHINE_API + "/api/pin").openConnection();
            h.setSSLSocketFactory(ctx.getSocketFactory());
            final String expect = host;
            h.setHostnameVerifier((HostnameVerifier) (hn, s) -> hn.equals(expect));
            String auth = p(c).getString("user", "") + ":" + p(c).getString("pass", "");
            h.setRequestProperty("Authorization", "Basic " + Base64.encodeToString(auth.getBytes(), Base64.NO_WRAP));
            h.setRequestProperty("Content-Type", "application/json");
            h.setDoOutput(true); h.setConnectTimeout(5000); h.setReadTimeout(8000);
            JSONObject o = new JSONObject(); o.put("pin", pin); o.put("name", name);
            try (OutputStream os = h.getOutputStream()) { os.write(o.toString().getBytes()); }
            return h.getResponseCode();
        } catch (Exception e) { return -1; }
    }

    /** Wake-on-LAN magic packet to the server's host (MAC learned from the server while it was up). */
    static void wake(Context c) {
        String mac = p(c).getString("wol_mac", "");
        if (!mac.matches("([0-9a-fA-F]{2}:){5}[0-9a-fA-F]{2}")) return;
        try {
            byte[] m = new byte[6]; String[] parts = mac.split(":");
            for (int i = 0; i < 6; i++) m[i] = (byte) Integer.parseInt(parts[i], 16);
            byte[] pkt = new byte[102];
            for (int i = 0; i < 6; i++) pkt[i] = (byte) 0xff;
            for (int i = 6; i < 102; i++) pkt[i] = m[(i - 6) % 6];
            java.net.DatagramSocket ds = new java.net.DatagramSocket(); ds.setBroadcast(true);
            for (String target : new String[]{"255.255.255.255", host(c).replaceAll("\\.\\d+$", ".255")})
                for (int port : new int[]{9, 7}) ds.send(new java.net.DatagramPacket(pkt, pkt.length, java.net.InetAddress.getByName(target), port));
            ds.close();
        } catch (Exception ignored) {}
    }

    /** Server app icons, cached on this device for the launch splash and shortcuts. */
    static android.graphics.Bitmap cachedIcon(Context c, String pkg) {
        if (pkg == null || pkg.isEmpty() || !pkg.matches("[\\w.]+")) return null;
        java.io.File f = new java.io.File(c.getCacheDir(), "icon_" + pkg + ".png");
        return f.exists() ? android.graphics.BitmapFactory.decodeFile(f.getPath()) : null;
    }
    static android.graphics.Bitmap fetchIcon(Context c, String pkg) {
        if (pkg == null || !pkg.matches("[\\w.]+")) return null;
        byte[] png = get("http://" + live(c) + ":" + HTTP_PORT + "/icon/" + pkg, 3000);
        if (png == null) return null;
        try (java.io.FileOutputStream o = new java.io.FileOutputStream(new java.io.File(c.getCacheDir(), "icon_" + pkg + ".png"))) { o.write(png); } catch (Exception ignored) {}
        return android.graphics.BitmapFactory.decodeByteArray(png, 0, png.length);
    }

    static String deviceName() {
        String m = android.os.Build.MODEL, b = android.os.Build.MANUFACTURER;
        return (m.toLowerCase().startsWith(b.toLowerCase()) ? m : b.substring(0, 1).toUpperCase() + b.substring(1) + " " + m);
    }

    static String jsonStr(String json, String key) {
        try { JSONObject o = new JSONObject(json); return o.has(key) ? o.getString(key) : null; } catch (Exception e) { return null; }
    }

    /** Ask the VMDroid server to confirm this Artemis pairing PIN (no Sunshine login needed on the device). */
    static String requestPair(Context c, String pin) {
        try {
            HttpURLConnection h = (HttpURLConnection) new URL("http://" + live(c) + ":" + HTTP_PORT + "/pair").openConnection();
            h.setConnectTimeout(3000); h.setReadTimeout(8000); h.setDoOutput(true);
            h.setRequestProperty("Content-Type", "application/json");
            JSONObject o = new JSONObject().put("pin", pin).put("id", deviceId(c)).put("name", deviceName());
            try (OutputStream os = h.getOutputStream()) { os.write(o.toString().getBytes()); }
            return h.getResponseCode() == 200 ? new String(readAll(h.getInputStream())) : null;
        } catch (Exception e) { return null; }
    }

    /** True when VMDroid is built into the Artemis fork (one app): the streaming client is this very package. */
    static Boolean merged;
    static boolean merged() {
        if (merged == null) { try { Class.forName("com.limelight.Game"); merged = true; } catch (Throwable t) { merged = false; } }
        return merged;
    }
    static boolean isStreamPkg(Context c, String p) {
        return p != null && (p.startsWith("com.limelight") || (merged() && p.equals(c.getPackageName())));
    }

    /** Ask the VMDroid server to confirm a pairing PIN and wait for the answer. null = confirmed, else the reason. */
    static String confirmPin(Context c, String pin) {
        String r = requestPair(c, pin);
        String state = jsonStr(r, "state"), rid = jsonStr(r, "rid");
        if (r == null) return "server not reachable";
        if ("no_login".equals(state)) {
            if (p(c).getString("user", "").isEmpty()) return "the server needs its Sunshine login once (VMDroid Hub › Set up easy pairing)";
            return sendPin(c, pin, deviceName()) == 200 ? null : "server refused the PIN";
        }
        long end = System.currentTimeMillis() + 300_000;
        while (System.currentTimeMillis() < end) {
            String st = getStr("http://" + live(c) + ":" + HTTP_PORT + "/pair/status?rid=" + rid, 3000);
            String s2 = jsonStr(st, "state");
            if ("approved".equals(s2)) {
                String tok = jsonStr(st, "token");
                if (tok != null) p(c).edit().putString("token", tok).apply();
                return null;
            }
            if (s2 != null && !"waiting".equals(s2)) return "pairing " + s2;
            android.os.SystemClock.sleep(1000);
        }
        return "no answer from the server";
    }

    /** One-app build: pair silently through the streaming client's own code. Returns null when paired. */
    static String directPair(Context c) {
        try {
            Object r = Class.forName("com.vmdroid.nav.DirectPair").getMethod("pair", Context.class, String.class, String.class)
                    .invoke(null, c, live(c), p(c).getString("uuid", ""));
            if (r == null) p(c).edit().putBoolean("paired", true).apply();
            return (String) r;
        } catch (Throwable t) { return "silent pairing unavailable (" + t.getClass().getSimpleName() + ")"; }
    }

    static String artemisPkg(Context c) {
        if (merged()) return c.getPackageName();
        for (String pk : new String[]{"com.limelight.noir", "com.limelight"}) {
            try { c.getPackageManager().getPackageInfo(pk, 0); return pk; } catch (Exception ignored) {}
        }
        return null;
    }

    private Cfg() {}
}
