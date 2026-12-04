package com.vmdroid.nav;

import android.app.Activity;
import android.content.ComponentName;
import android.content.Intent;
import android.content.SharedPreferences;
import android.os.Bundle;
import android.widget.Toast;
import org.json.JSONObject;

/** Home-screen icon target: tell the server which device this is, open the app there, jump into the stream. */
public class Launch extends Activity {
    String[] pick;
    android.widget.TextView sub;

    /** Android-style splash: the app's icon on black, scaling in, while the stream starts behind it. */
    void splash(String pkg) {
        android.widget.FrameLayout root = new android.widget.FrameLayout(this);
        root.setBackgroundColor(android.graphics.Color.BLACK);
        android.widget.LinearLayout col = new android.widget.LinearLayout(this);
        col.setOrientation(android.widget.LinearLayout.VERTICAL); col.setGravity(android.view.Gravity.CENTER_HORIZONTAL);
        float d = getResources().getDisplayMetrics().density;
        final android.widget.ImageView iv = new android.widget.ImageView(this);
        android.graphics.Bitmap bm = Cfg.cachedIcon(this, pkg);
        int own = getResources().getIdentifier("vmd_icon", "drawable", getPackageName());
        if (bm != null) iv.setImageBitmap(bm); else iv.setImageResource(own != 0 ? own : android.R.drawable.sym_def_app_icon);
        col.addView(iv, new android.widget.LinearLayout.LayoutParams((int) (112 * d), (int) (112 * d)));
        sub = new android.widget.TextView(this); sub.setTextColor(0x99FFFFFF); sub.setTextSize(13); sub.setGravity(android.view.Gravity.CENTER);
        sub.setPadding(0, (int) (20 * d), 0, 0); col.addView(sub);
        root.addView(col, new android.widget.FrameLayout.LayoutParams(-2, -2, android.view.Gravity.CENTER));
        setContentView(root);
        iv.setScaleX(0.82f); iv.setScaleY(0.82f); iv.setAlpha(0f);
        iv.animate().scaleX(1f).scaleY(1f).alpha(1f).setDuration(260).setInterpolator(new android.view.animation.DecelerateInterpolator(1.6f)).start();
        if (bm == null && pkg != null && !pkg.isEmpty()) new Thread(() -> {     // first launch: fetch the real icon
            android.graphics.Bitmap f = Cfg.fetchIcon(this, pkg);
            if (f != null) runOnUiThread(() -> iv.setImageBitmap(f));
        }).start();
        // the status line only shows up if things are slow
        sub.postDelayed(() -> { if (sub.getText().length() == 0) sub.setText("Connecting…"); }, 1500);
    }
    void status(String t) { runOnUiThread(() -> { if (sub != null) sub.setText(t); }); }

    @Override protected void onCreate(Bundle b) {
        super.onCreate(b);
        final String preset = getIntent().getStringExtra("preset");
        if (preset == null) splash(getIntent().getStringExtra("pkg"));
        if (preset != null) {                         // apply a quality preset (also usable from automation apps)
            if (!KeyService.startApply(Preset.get(preset))) startActivity(new Intent(this, Main.class));
            finish(); return;
        }
        final String pkg = getIntent().getStringExtra("pkg");
        if (pkg != null) Cfg.p(this).edit().putString("last_pkg", pkg).apply();
        if (!Cfg.p(this).getBoolean("paired", false) && Cfg.merged()) {
            // one app, not paired yet: pair silently, then open the app
            status("Pairing with your server…");
            new Thread(() -> {
                String err = Cfg.directPair(this);
                runOnUiThread(() -> {
                    if (err != null) { Toast.makeText(this, "Pairing failed: " + err, Toast.LENGTH_LONG).show(); finish(); }
                    else startActivity(new Intent(getIntent()).setClass(this, Launch.class)); finish();
                });
            }).start();
            return;
        }
        if (!Cfg.p(this).getBoolean("paired", false) && KeyService.instance != null && Cfg.artemisPkg(this) != null) {
            // not paired yet: pair first (automatic on the home network), then this app opens by itself
            Cfg.p(this).edit().putString("pending_pkg", pkg == null ? "" : pkg).apply();
            KeyService.startPairing();
            Intent i = new Intent(); i.setComponent(new ComponentName(Cfg.artemisPkg(this), "com.limelight.PcView"));
            i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK); startActivity(i);
            finish(); return;
        }
        final SharedPreferences p = Cfg.p(this);
        final String host = Cfg.live(this);
        LinkService.start(this, true);
        if (host.isEmpty() || Cfg.artemisPkg(this) == null) {
            startActivity(new Intent(this, Main.class)); finish(); return;
        }
        Runnable go = () -> new Thread(() -> {
            int[] s = Cfg.screen(this);
            // the stream size this launch will ask for, so the server can end a session that has a different size
            String want = (Cfg.merged() || !Cfg.p(this).getString("preset", "").isEmpty()) ? Preset.forApp(this, getIntent().getStringExtra("pkg")).resolution(this).replace("x", " ") : "";
            String r = Cfg.udpAsk(host, "ACTIVE " + Cfg.deviceId(this) + " " + s[0] + " " + s[1] + " " + s[2] + (want.isEmpty() ? "" : " " + want), 8000);
            // the server ended the old session (new size or another device had it): close its frozen stream screen first
            if (r != null && (r.contains("resized") || r.contains("handoff")) && LinkService.finishGame()) android.os.SystemClock.sleep(900);
            if (r == null && !Cfg.p(this).getString("wol_mac", "").isEmpty()) {
                // server asleep or off: wake it and give it time to come up
                status("Waking your server…");
                Cfg.wake(this);
                for (int i = 0; i < 12 && r == null; i++) r = Cfg.udpAsk(host, "ACTIVE " + Cfg.deviceId(this) + " " + s[0] + " " + s[1] + " " + s[2], 5000);
            }
            if (pkg != null && !pkg.isEmpty()) {
                if (pick != null && !Instances.NORMAL.equals(pick[0])) status(Instances.INCOGNITO.equals(pick[0]) ? "Opening incognito…" : "Opening separate instance…");
                Instances.launchAndWait(host, pkg, pick);
            } else Cfg.udp(host, "HOME");
            // refresh stream identity (host uuid / app id) in the background
            String si = Cfg.getStr("http://" + host + ":" + Cfg.HTTP_PORT + "/stream-info", 2000);
            if (si != null) try {
                JSONObject o = new JSONObject(si);
                p.edit().putString("uuid", o.optString("uuid", p.getString("uuid", "")))
                        .putString("hostname", o.optString("hostname", p.getString("hostname", "")))
                        .putString("appid", o.optString("appid", p.getString("appid", "")))
                        .putString("appname", o.optString("appname", "Android")).apply();
            } catch (Exception ignored) {}
            final boolean handoff = r != null && r.contains("handoff");
            runOnUiThread(() -> {
                if (handoff) Toast.makeText(this, "Taking over from your other device…", Toast.LENGTH_SHORT).show();
                openStream();
            });
        }).start();
        // pick the instance (normal / incognito / separate, app-only) every time an app opens
        if (pkg != null && !pkg.isEmpty())
            Instances.choose(this, pkg, getIntent().getStringExtra("name"), r -> { if (r == null) finish(); else { pick = r; go.run(); } });
        else go.run();
    }

    @Override public void onWindowFocusChanged(boolean f) {
        super.onWindowFocusChanged(f);
        if (f) LinkService.pushClipboard(this);   // copy on this device, open a server app, paste there
    }

    void openStream() {
        if (Cfg.merged()) Preset.forApp(this, getIntent().getStringExtra("pkg")).writeDirect(this);   // per-app quality
        SharedPreferences p = Cfg.p(this);
        String ml = Cfg.artemisPkg(this);
        Intent i = new Intent(Intent.ACTION_VIEW);
        i.setComponent(new ComponentName(ml, "com.limelight.ShortcutTrampoline"));
        i.putExtra("Name", p.getString("hostname", "Android-Server"));
        i.putExtra("UUID", p.getString("uuid", ""));
        i.putExtra("AppId", p.getString("appid", ""));
        i.putExtra("AppName", p.getString("appname", "Android"));
        i.putExtra("HDR", false);
        i.putExtra("AppUUID", "");
        i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
        try { startActivity(i); overridePendingTransition(android.R.anim.fade_in, android.R.anim.fade_out); }
        catch (Exception e) { Toast.makeText(this, "Artemis not ready: " + e.getMessage(), Toast.LENGTH_LONG).show(); finish(); }
        // the splash stays until the stream covers it (noHistory removes it once it is hidden)
    }
}
