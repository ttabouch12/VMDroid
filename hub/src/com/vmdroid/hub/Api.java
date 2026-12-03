package com.vmdroid.hub;

import android.content.Context;
import android.net.ConnectivityManager;
import android.net.LinkProperties;
import android.net.RouteInfo;
import org.json.JSONObject;
import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;

/** Talks to the VMDroid daemon on the container that hosts this Android (its default gateway). */
final class Api {
    static volatile String base;

    static String base(Context c) {
        if (base != null) return base;
        String gw = "192.168.240.1";
        try {
            ConnectivityManager cm = c.getSystemService(ConnectivityManager.class);
            LinkProperties lp = cm.getLinkProperties(cm.getActiveNetwork());
            if (lp != null) for (RouteInfo r : lp.getRoutes())
                if (r.isDefaultRoute() && r.getGateway() != null && r.getGateway().getHostAddress().indexOf(':') < 0) gw = r.getGateway().getHostAddress();
        } catch (Exception ignored) {}
        return base = "http://" + gw + ":47556";
    }

    static JSONObject get(Context c, String path) {
        try {
            HttpURLConnection h = (HttpURLConnection) new URL(base(c) + path).openConnection();
            h.setConnectTimeout(2000); h.setReadTimeout(4000);
            if (h.getResponseCode() != 200) return null;
            return new JSONObject(read(h.getInputStream()));
        } catch (Exception e) { return null; }
    }

    static boolean post(Context c, String path, JSONObject body) {
        try {
            HttpURLConnection h = (HttpURLConnection) new URL(base(c) + path).openConnection();
            h.setConnectTimeout(2000); h.setReadTimeout(4000); h.setDoOutput(true);
            h.setRequestProperty("Content-Type", "application/json");
            try (OutputStream os = h.getOutputStream()) { os.write(body.toString().getBytes("UTF-8")); }
            return h.getResponseCode() == 200;
        } catch (Exception e) { return false; }
    }

    static JSONObject postJson(Context c, String path, JSONObject body) {
        try {
            HttpURLConnection h = (HttpURLConnection) new URL(base(c) + path).openConnection();
            h.setConnectTimeout(2000); h.setReadTimeout(10000); h.setDoOutput(true);
            h.setRequestProperty("Content-Type", "application/json");
            try (OutputStream os = h.getOutputStream()) { os.write(body.toString().getBytes("UTF-8")); }
            return h.getResponseCode() == 200 ? new JSONObject(read(h.getInputStream())) : null;
        } catch (Exception e) { return null; }
    }

    static String read(InputStream in) throws java.io.IOException {
        ByteArrayOutputStream bo = new ByteArrayOutputStream(); byte[] b = new byte[8192]; int n;
        while ((n = in.read(b)) > 0) bo.write(b, 0, n);
        in.close(); return bo.toString("UTF-8");
    }

    private Api() {}
}
