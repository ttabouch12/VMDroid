package com.vmdroid.hub;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.ComponentName;
import android.content.Intent;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.provider.Settings;
import android.view.Gravity;
import android.view.View;
import android.widget.*;
import org.json.JSONArray;
import org.json.JSONObject;

/** Control panel inside the server's Android: linked devices, their features and profiles, live stats. */
public class Hub extends Activity {
    static final String[][] FEATURES = {
            {"battery", "Battery", "Show this device's battery level in the server's Android"},
            {"vibration", "Vibration", "Server app vibrations make this device vibrate"},
            {"clipboard", "Clipboard", "Copy and paste between this device and server apps"},
            {"notifications", "Notifications", "Server notifications pop up on this device, even when the stream is closed"},
            {"mic", "Microphone", "Server apps can use this device's microphone (only while they record)"},
            {"rotation", "Rotation", "Turning this device rotates the server's Android (experimental)"}};
    final Handler h = new Handler(Looper.getMainLooper());
    LinearLayout root, devices; TextView server, notifState;
    String lastJson = "";
    boolean resumed;
    final int fg = Color.rgb(230, 230, 235), dim = Color.rgb(150, 150, 160), accent = Color.rgb(120, 170, 255);

    @Override protected void onCreate(Bundle b) {
        super.onCreate(b);
        ScrollView sv = new ScrollView(this); sv.setBackgroundColor(Color.rgb(18, 18, 22));
        root = new LinearLayout(this); root.setOrientation(LinearLayout.VERTICAL); root.setPadding(40, 48, 40, 96);
        sv.addView(root);
        TextView t = label("VMDroid Hub", 26, fg); t.setTypeface(Typeface.DEFAULT_BOLD); root.addView(t);
        root.addView(label("Devices that stream from this server, what each one shares, and how the server is doing.", 14, dim));
        root.addView(section("Server"));
        server = label("Loading…", 15, fg); root.addView(card(server));
        root.addView(section("Notification mirroring"));
        LinearLayout nl = new LinearLayout(this); nl.setOrientation(LinearLayout.VERTICAL);
        notifState = label("", 15, fg); nl.addView(notifState);
        Button nb = button("Notification access settings"); nb.setOnClickListener(v -> startActivity(new Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS)));
        nl.addView(nb); root.addView(card(nl));
        root.addView(section("Devices"));
        devices = new LinearLayout(this); devices.setOrientation(LinearLayout.VERTICAL); root.addView(devices);
        setContentView(sv);
    }

    @Override protected void onResume() {
        super.onResume(); resumed = true; lastJson = ""; poll();
        String en = Settings.Secure.getString(getContentResolver(), "enabled_notification_listeners");
        boolean on = en != null && en.contains(new ComponentName(this, NotifListener.class).flattenToString());
        notifState.setText(on ? "✓ On — server notifications are sent to your devices" : "✗ Off — allow \"VMDroid notification mirroring\"");
    }
    @Override protected void onPause() { super.onPause(); resumed = false; }

    void poll() {
        if (!resumed) return;
        new Thread(() -> {
            JSONObject s = Api.get(this, "/state");
            h.post(() -> { render(s); h.postDelayed(this::poll, 2000); });
        }).start();
    }

    void render(JSONObject s) {
        if (s == null) { server.setText("✗ Can't reach the VMDroid service at " + Api.base(this)); return; }
        JSONObject sv = s.optJSONObject("server"); if (sv == null) sv = new JSONObject();
        JSONObject ap = sv.optJSONObject("applied"); if (ap == null) ap = new JSONObject();
        server.setText("CPU " + sv.optInt("cpu", 0) + " %   ·   RAM " + String.format(java.util.Locale.US, "%.1f / %.0f GB", sv.optInt("ram_used_mb") / 1024f, sv.optInt("ram_total_mb") / 1024f)
                + (sv.has("temp_c") ? "   ·   " + sv.optInt("temp_c") + " °C" : "")
                + "\nStreaming service: " + sv.optString("sunshine", "?")
                + (ap.has("w") ? "\nScreen now: " + ap.optInt("w") + "×" + ap.optInt("h") + " at " + ap.optInt("density") + " dpi" : "")
                + (s.optBoolean("mic_in_use") ? "\n🎙 An app is using the microphone" : ""));
        // only rebuild device cards when something changed (keeps switches responsive)
        JSONArray ds = s.optJSONArray("devices"); if (ds == null) ds = new JSONArray();
        String key = ds.toString().replaceAll("\"(rtt|last_seen|temp)\":[-\\d.]+", "") + s.optString("active");
        if (key.equals(lastJson)) { updateStats(ds); return; }
        lastJson = key;
        devices.removeAllViews();
        if (ds.length() == 0) devices.addView(card(label("No devices yet. Install the VMDroid app on a phone or tablet and open it once.", 15, dim)));
        for (int i = 0; i < ds.length(); i++) devices.addView(deviceCard(ds.optJSONObject(i), s.optString("active")));
    }

    void updateStats(JSONArray ds) {
        for (int i = 0; i < ds.length(); i++) {
            JSONObject d = ds.optJSONObject(i);
            View v = devices.findViewWithTag("stats:" + d.optString("id"));
            if (v instanceof TextView) ((TextView) v).setText(statsLine(d));
        }
    }

    String statsLine(JSONObject d) {
        StringBuilder sb = new StringBuilder();
        if (d.optBoolean("online")) {
            JSONObject st = d.optJSONObject("stats");
            sb.append("● Online");
            if (st != null) {
                if (st.optLong("rtt", -1) >= 0) sb.append(" · ").append(st.optLong("rtt")).append(" ms");
                if (st.has("rssi")) sb.append(" · Wi-Fi ").append(st.optInt("freq") > 4900 ? "5 GHz " : "2.4 GHz ").append(st.optInt("rssi")).append(" dBm, ")
                        .append(st.optInt("link_mbps")).append(" Mbit/s");
                if (st.has("host")) sb.append(" · via ").append(st.optString("host"));
            }
        } else {
            long ago = System.currentTimeMillis() / 1000 - d.optLong("last_seen");
            sb.append("○ Offline").append(d.has("last_seen") ? " · seen " + (ago < 3600 ? ago / 60 + " min" : ago / 3600 + " h") + " ago" : "");
        }
        JSONObject bt = d.optJSONObject("battery");
        if (bt != null) sb.append("\nBattery ").append(bt.optInt("level")).append(" %").append(bt.optBoolean("plugged") ? " ⚡" : "");
        return sb.toString();
    }

    View deviceCard(JSONObject d, String active) {
        final String id = d.optString("id");
        LinearLayout c = new LinearLayout(this); c.setOrientation(LinearLayout.VERTICAL);
        TextView name = label(d.optString("name", id) + (id.equals(active) ? "   ▶ streaming" : ""), 19, id.equals(active) ? accent : fg);
        name.setTypeface(Typeface.DEFAULT_BOLD); c.addView(name);
        c.addView(label(d.optInt("w") + "×" + d.optInt("h") + " @ " + d.optInt("dpi") + " dpi" + (d.has("last_w") ? " · streams at " + d.optInt("last_w") + "×" + d.optInt("last_h") : "")
                + (d.has("ver") ? " · app " + d.optString("ver") : ""), 13, dim));
        TextView st = label(statsLine(d), 14, fg); st.setTag("stats:" + id); st.setPadding(0, 8, 0, 8); c.addView(st);
        JSONObject f = d.optJSONObject("features"); if (f == null) f = new JSONObject();
        for (String[] ft : FEATURES) {
            Switch sw = new Switch(this); sw.setText(ft[1]); sw.setTextColor(fg); sw.setTextSize(16); sw.setPadding(0, 10, 0, 0);
            sw.setChecked(f.optBoolean(ft[0], true));
            sw.setOnCheckedChangeListener((b, on) -> set(id, "features." + ft[0], on));
            c.addView(sw);
            c.addView(label(ft[2], 12, dim));
        }
        // text size (density) profile
        int dens = d.optInt("density", 0);
        TextView dl = label("Text & icon size: " + (dens > 0 ? dens + " dpi (fixed)" : "automatic"), 15, fg); dl.setPadding(0, 18, 0, 4); c.addView(dl);
        LinearLayout row = new LinearLayout(this);
        int base = dens > 0 ? dens : autoDensity(d);
        Button smaller = button("Smaller"), bigger = button("Bigger"), auto = button("Auto");
        smaller.setOnClickListener(v -> set(id, "density", Math.max(120, base - 20)));
        bigger.setOnClickListener(v -> set(id, "density", Math.min(640, base + 20)));
        auto.setOnClickListener(v -> set(id, "density", 0));
        for (Button bt : new Button[]{smaller, bigger, auto}) row.addView(bt, new LinearLayout.LayoutParams(0, -2, 1));
        c.addView(row);
        Button forget = button("Forget this device");
        forget.setOnClickListener(v -> new AlertDialog.Builder(this).setMessage("Forget " + d.optString("name", id) + "? It comes back the next time it connects, with default settings.")
                .setPositiveButton("Forget", (x, y) -> set(id, "forget", true)).setNegativeButton("Cancel", null).show());
        c.addView(forget);
        return card(c);
    }

    int autoDensity(JSONObject d) {
        int w = d.optInt("last_w", d.optInt("w")), hh = d.optInt("last_h", d.optInt("h"));
        int pw = Math.max(1, Math.min(d.optInt("w", 1), d.optInt("h", 1)));
        return Math.round(d.optInt("dpi", 320) * Math.min(w, hh) / (float) pw);
    }

    void set(String id, String key, Object value) {
        new Thread(() -> {
            try { Api.post(this, "/set", new JSONObject().put("id", id).put("key", key).put("value", value)); } catch (Exception ignored) {}
            h.post(() -> { lastJson = ""; });
        }).start();
    }

    // ---------------------------------------------------------------- ui helpers
    TextView label(String s, int sp, int color) { TextView v = new TextView(this); v.setText(s); v.setTextSize(sp); v.setTextColor(color); return v; }
    TextView section(String s) { TextView v = label(s.toUpperCase(), 13, accent); v.setPadding(8, 40, 0, 12); v.setLetterSpacing(0.08f); return v; }
    Button button(String s) { Button b = new Button(this); b.setText(s); b.setAllCaps(false); return b; }
    View card(View inner) {
        LinearLayout c = new LinearLayout(this); c.setOrientation(LinearLayout.VERTICAL); c.setPadding(36, 32, 36, 32);
        GradientDrawable bg = new GradientDrawable(); bg.setColor(Color.rgb(32, 32, 40)); bg.setCornerRadius(28); c.setBackground(bg);
        c.addView(inner);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-1, -2); lp.setMargins(0, 0, 0, 24); c.setLayoutParams(lp);
        return c;
    }
}
