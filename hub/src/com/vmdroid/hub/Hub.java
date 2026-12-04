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
    Switch approval;
    LinearLayout root, devices, tiles; TextView server, notifState;
    String lastJson = "";
    boolean resumed;
    int bg, cardC, fg, dim, accent, tile;
    LinearLayout pairBox;

    void theme() {
        String t = getSharedPreferences("p", 0).getString("theme", "system");
        boolean night = (getResources().getConfiguration().uiMode & android.content.res.Configuration.UI_MODE_NIGHT_MASK) == android.content.res.Configuration.UI_MODE_NIGHT_YES;
        boolean dark = t.equals("dark") || t.equals("amoled") || (t.equals("system") && night);
        accent = Color.rgb(92, 140, 255);
        if (t.equals("amoled")) { bg = Color.BLACK; cardC = Color.rgb(14, 14, 18); tile = Color.rgb(26, 26, 34); }
        else if (dark) { bg = Color.rgb(18, 19, 24); cardC = Color.rgb(30, 32, 40); tile = Color.rgb(42, 45, 56); }
        else { bg = Color.rgb(244, 246, 251); cardC = Color.WHITE; tile = Color.rgb(236, 240, 250); }
        fg = dark ? Color.rgb(236, 237, 242) : Color.rgb(20, 22, 28); dim = dark ? Color.rgb(150, 153, 168) : Color.rgb(96, 100, 116);
        getWindow().setStatusBarColor(bg); getWindow().setNavigationBarColor(bg);
        getWindow().getDecorView().setSystemUiVisibility(dark ? 0 : View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR | View.SYSTEM_UI_FLAG_LIGHT_NAVIGATION_BAR);
    }
    int dp(int v) { return Math.round(v * getResources().getDisplayMetrics().density); }

    @Override protected void onCreate(Bundle b) {
        super.onCreate(b);
        theme();
        ScrollView sv = new ScrollView(this); sv.setBackgroundColor(bg);
        root = new LinearLayout(this); root.setOrientation(LinearLayout.VERTICAL); root.setPadding(dp(20), dp(28), dp(20), dp(48));
        LinearLayout wrap = new LinearLayout(this); wrap.setGravity(Gravity.CENTER_HORIZONTAL);
        wrap.addView(root, new LinearLayout.LayoutParams(Math.min(dp(760), getResources().getDisplayMetrics().widthPixels), -2));
        sv.addView(wrap);
        TextView t = label("VMDroid Hub", 30, fg); t.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL)); root.addView(t);
        root.addView(label("Your devices, what each one shares, and how the server is doing.", 15, dim));
        // theme chips
        LinearLayout chips = new LinearLayout(this); chips.setPadding(0, dp(14), 0, 0);
        String cur = getSharedPreferences("p", 0).getString("theme", "system");
        for (String[] th : new String[][]{{"system", "Auto"}, {"light", "Light"}, {"dark", "Dark"}, {"amoled", "AMOLED"}}) {
            TextView c = label(th[1], 14, th[0].equals(cur) ? Color.WHITE : fg); c.setGravity(Gravity.CENTER);
            c.setPadding(dp(16), dp(8), dp(16), dp(8));
            GradientDrawable g = new GradientDrawable(); g.setCornerRadius(dp(18));
            if (th[0].equals(cur)) g.setColor(accent); else { g.setColor(Color.TRANSPARENT); g.setStroke(dp(1), dim); }
            c.setBackground(g);
            c.setOnClickListener(v -> { getSharedPreferences("p", 0).edit().putString("theme", th[0]).apply(); recreate(); });
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-2, -2); lp.setMargins(0, 0, dp(8), 0); chips.addView(c, lp);
        }
        root.addView(chips);
        pairBox = new LinearLayout(this); pairBox.setOrientation(LinearLayout.VERTICAL); root.addView(pairBox);
        root.addView(section("Server"));
        server = label("Loading…", 14, dim);
        LinearLayout sc = new LinearLayout(this); sc.setOrientation(LinearLayout.VERTICAL);
        tiles = new LinearLayout(this); sc.addView(tiles); sc.addView(server); root.addView(card(sc));
        root.addView(section("Notification mirroring"));
        LinearLayout nl = new LinearLayout(this); nl.setOrientation(LinearLayout.VERTICAL);
        notifState = label("", 15, fg); nl.addView(notifState);
        Button nb = button("Notification access settings"); nb.setOnClickListener(v -> startActivity(new Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS)));
        nb.setTextColor(accent); nb.setBackgroundColor(Color.TRANSPARENT); nb.setGravity(Gravity.START | Gravity.CENTER_VERTICAL); nb.setPadding(0, 0, 0, 0);
        nl.addView(nb); root.addView(card(nl));
        root.addView(section("Pairing"));
        LinearLayout pl = new LinearLayout(this); pl.setOrientation(LinearLayout.VERTICAL);
        approval = new Switch(this); approval.setText("Ask before a new device can pair"); approval.setTextColor(fg); approval.setTextSize(16);
        approval.setOnCheckedChangeListener((sw, on) -> { if (sw.isPressed()) set("", "server.require_approval", on); });
        pl.addView(approval);
        pl.addView(label("Off: phones and tablets on your home network or Tailscale pair by themselves. On: you tap Allow here or on a device that is already set up.", 12, dim));
        root.addView(card(pl));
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
        tiles.removeAllViews();
        addTile("CPU", sv.optInt("cpu", 0) + "%");
        addTile("RAM", String.format(java.util.Locale.US, "%.1f/%.0f GB", sv.optInt("ram_used_mb") / 1024f, sv.optInt("ram_total_mb") / 1024f));
        if (sv.has("temp_c")) addTile("Temp", sv.optInt("temp_c") + "°C");
        renderPairs(s.optJSONArray("pairing"));
        loginCard(s.optBoolean("has_login", true));
        if (!approval.isPressed() && approval.isChecked() != s.optBoolean("require_approval")) approval.setChecked(s.optBoolean("require_approval"));
        server.setText("Streaming service: " + sv.optString("sunshine", "?")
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

    void addTile(String k, String v) {
        LinearLayout t = new LinearLayout(this); t.setOrientation(LinearLayout.VERTICAL); t.setPadding(dp(14), dp(12), dp(14), dp(12));
        GradientDrawable g = new GradientDrawable(); g.setColor(tile); g.setCornerRadius(dp(14)); t.setBackground(g);
        TextView val = label(v, 20, fg); val.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL)); t.addView(val); t.addView(label(k, 12, dim));
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0, -2, 1); lp.setMargins(0, 0, dp(8), dp(12)); tiles.addView(t, lp);
    }

    View loginView;
    void loginCard(boolean has) {
        if (has) { if (loginView != null) { pairBox.removeView(loginView); loginView = null; } return; }
        if (loginView != null) return;
        LinearLayout c = new LinearLayout(this); c.setOrientation(LinearLayout.VERTICAL);
        TextView tt = label("Set up easy pairing", 18, fg); tt.setTypeface(Typeface.DEFAULT_BOLD); c.addView(tt);
        c.addView(label("Enter the server's Sunshine login once. New devices then pair without it: you just tap Allow here or on a device that is already set up.", 14, dim));
        EditText u = new EditText(this); u.setHint("Sunshine username"); u.setSingleLine(); u.setTextColor(fg); u.setHintTextColor(dim); c.addView(u);
        EditText pw = new EditText(this); pw.setHint("Sunshine password"); pw.setSingleLine(); pw.setTextColor(fg); pw.setHintTextColor(dim);
        pw.setInputType(android.text.InputType.TYPE_CLASS_TEXT | android.text.InputType.TYPE_TEXT_VARIATION_PASSWORD); c.addView(pw);
        TextView res = label("", 14, accent);
        Button save = pill("Save", true);
        save.setOnClickListener(v -> new Thread(() -> {
            JSONObject r = null;
            try { r = Api.postJson(this, "/login", new JSONObject().put("user", u.getText().toString()).put("pass", pw.getText().toString())); } catch (Exception ignored) {}
            final boolean ok = r != null && r.optBoolean("ok");
            h.post(() -> res.setText(ok ? "✓ Saved" : "✗ Wrong login"));
        }).start());
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-1, dp(46)); lp.setMargins(0, dp(10), 0, 0); c.addView(save, lp); c.addView(res);
        loginView = card(c); pairBox.addView(loginView, 0);
    }

    String pairKey = "";
    void renderPairs(JSONArray ps) {
        String k = ps == null ? "" : ps.toString();
        if (k.equals(pairKey)) return;
        pairKey = k; pairBox.removeAllViews();
        if (ps == null) return;
        for (int i = 0; i < ps.length(); i++) {
            JSONObject r = ps.optJSONObject(i);
            LinearLayout c = new LinearLayout(this); c.setOrientation(LinearLayout.VERTICAL);
            TextView tt = label("New device: " + r.optString("name"), 18, fg); tt.setTypeface(Typeface.DEFAULT_BOLD); c.addView(tt);
            c.addView(label("It wants to pair with this server. Only allow it if it is yours.", 14, dim));
            LinearLayout row = new LinearLayout(this); row.setPadding(0, dp(10), 0, 0);
            Button allow = pill("Allow", true), deny = pill("Deny", false);
            allow.setOnClickListener(v -> answer(r.optString("rid"), true)); deny.setOnClickListener(v -> answer(r.optString("rid"), false));
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0, dp(46), 1); lp.setMargins(0, 0, dp(8), 0);
            row.addView(allow, lp); row.addView(deny, new LinearLayout.LayoutParams(0, dp(46), 1)); c.addView(row);
            View cv = card(c); pairBox.addView(section("Pairing request")); pairBox.addView(cv);
        }
    }
    void answer(String rid, boolean allow) {
        new Thread(() -> { try { Api.post(this, "/pair/answer", new JSONObject().put("rid", rid).put("allow", allow)); } catch (Exception ignored) {} h.post(() -> pairKey = "-"); }).start();
    }
    Button pill(String s, boolean primary) {
        Button b = new Button(this); b.setText(s); b.setAllCaps(false); b.setTextSize(15); b.setStateListAnimator(null);
        GradientDrawable g = new GradientDrawable(); g.setCornerRadius(dp(23));
        if (primary) { g.setColor(accent); b.setTextColor(Color.WHITE); } else { g.setColor(Color.TRANSPARENT); g.setStroke(dp(1), dim); b.setTextColor(fg); }
        b.setBackground(g); return b;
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
        TextView name = label(d.optString("name", id) + (id.equals(active) ? "  ·  streaming" : ""), 19, fg);
        name.setTypeface(Typeface.DEFAULT_BOLD); c.addView(name);
        c.addView(label(d.optInt("w") + "×" + d.optInt("h") + " @ " + d.optInt("dpi") + " dpi" + (d.has("last_w") ? " · streams at " + d.optInt("last_w") + "×" + d.optInt("last_h") : "")
                + (d.has("ver") ? " · app " + d.optString("ver") : ""), 13, dim));
        TextView st = label(statsLine(d), 14, fg); st.setTag("stats:" + id); st.setPadding(0, 8, 0, 8); c.addView(st);
        JSONObject f = d.optJSONObject("features"); if (f == null) f = new JSONObject();
        for (String[] ft : FEATURES) {
            Switch sw = new Switch(this); sw.setText(ft[1]); sw.setTextColor(fg); sw.setTextSize(16); sw.setPadding(0, dp(12), 0, 0);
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
        Button smaller = pill("A−", false), bigger = pill("A+", false), auto = pill("Auto", dens == 0);
        smaller.setOnClickListener(v -> set(id, "density", Math.max(120, base - 20)));
        bigger.setOnClickListener(v -> set(id, "density", Math.min(640, base + 20)));
        auto.setOnClickListener(v -> set(id, "density", 0));
        for (Button bt : new Button[]{smaller, bigger, auto}) { LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0, dp(44), 1); lp.setMargins(0, 0, dp(6), 0); row.addView(bt, lp); }
        c.addView(row);
        Button forget = pill("Forget this device", false); forget.setTextColor(Color.rgb(230, 90, 90));
        forget.setOnClickListener(v -> new AlertDialog.Builder(this).setMessage("Forget " + d.optString("name", id) + "? It comes back the next time it connects, with default settings.")
                .setPositiveButton("Forget", (x, y) -> set(id, "forget", true)).setNegativeButton("Cancel", null).show());
        LinearLayout.LayoutParams fl = new LinearLayout.LayoutParams(-1, dp(44)); fl.setMargins(0, dp(14), 0, 0); c.addView(forget, fl);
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
    TextView section(String s) { TextView v = label(s.toUpperCase(), 12, accent); v.setPadding(dp(4), dp(24), 0, dp(8)); v.setLetterSpacing(0.08f); return v; }
    Button button(String s) { Button b = new Button(this); b.setText(s); b.setAllCaps(false); return b; }
    View card(View inner) {
        LinearLayout c = new LinearLayout(this); c.setOrientation(LinearLayout.VERTICAL); c.setPadding(dp(18), dp(16), dp(18), dp(18));
        GradientDrawable g = new GradientDrawable(); g.setColor(cardC); g.setCornerRadius(dp(22)); c.setBackground(g);
        c.addView(inner);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-1, -2); lp.setMargins(0, 0, 0, dp(12)); c.setLayoutParams(lp);
        return c;
    }
}
