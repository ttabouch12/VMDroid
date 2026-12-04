package com.vmdroid.nav;

import android.app.Dialog;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.ColorDrawable;
import android.net.wifi.WifiManager;
import android.os.SystemClock;
import android.view.Gravity;
import android.view.View;
import android.view.Window;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.TextView;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.util.Locale;
import java.util.concurrent.atomic.AtomicBoolean;

/** Animated connection test: 10 latency pings, then a 40 MB download, shown on a live gauge with a result card. */
final class UiSpeed {
    private UiSpeed() {}
    static final int PINGS = 10, MB = 40;

    static final class Ui {
        UiGauge g; TextView phase; LinearLayout results; Button again; volatile boolean running;
    }

    static void show(Main m) {
        m.save();
        final String hst = Cfg.live(m);
        Dialog d = new Dialog(m);
        d.requestWindowFeature(Window.FEATURE_NO_TITLE);
        LinearLayout root = new LinearLayout(m); root.setOrientation(LinearLayout.VERTICAL); root.setPadding(m.dp(22), m.dp(20), m.dp(22), m.dp(18));
        root.setBackground(UiKit.rounded(m.card, m.dp(26)));
        TextView t = m.label("Speed test", 22, m.fg); t.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL)); root.addView(t);
        root.addView(m.label("This device ⇄ " + Cfg.p(m).getString("hostname", "server") + " (" + hst + ")", 13, m.dim));
        final Ui u = new Ui();
        u.g = new UiGauge(m, m.tileC, m.fg, m.dim, m.accent);
        LinearLayout gw = new LinearLayout(m); gw.setGravity(Gravity.CENTER_HORIZONTAL);
        gw.addView(u.g, new LinearLayout.LayoutParams(m.dp(230), -2)); root.addView(gw, m.lp(-1, -2, 0, m.dp(14), 0, 0));
        u.phase = m.label("", 14, m.dim); u.phase.setGravity(Gravity.CENTER); root.addView(u.phase, m.lp(-1, -2, 0, m.dp(2), 0, m.dp(6)));
        u.results = new LinearLayout(m); u.results.setOrientation(LinearLayout.VERTICAL); u.results.setVisibility(View.GONE);
        root.addView(u.results, new LinearLayout.LayoutParams(-1, -2));
        LinearLayout btns = new LinearLayout(m);
        u.again = m.secondary("Run again"); Button done = m.primary("Done");
        btns.addView(u.again, new LinearLayout.LayoutParams(0, m.dp(48), 1));
        LinearLayout.LayoutParams dp2 = new LinearLayout.LayoutParams(0, m.dp(48), 1); dp2.setMargins(m.dp(10), 0, 0, 0); btns.addView(done, dp2);
        root.addView(btns, m.lp(-1, -2, 0, m.dp(14), 0, 0));
        d.setContentView(root);
        final AtomicBoolean stop = new AtomicBoolean();
        d.setOnDismissListener(x -> stop.set(true));
        done.setOnClickListener(v -> d.dismiss());
        u.again.setOnClickListener(v -> { if (!u.running) run(m, hst, u, stop); });
        d.show();
        Window w = d.getWindow();
        if (w != null) {
            w.setBackgroundDrawable(new ColorDrawable(Color.TRANSPARENT));
            w.setLayout(Math.min(m.dp(440), Math.round(m.getResources().getDisplayMetrics().widthPixels * 0.92f)), -2);
        }
        root.setAlpha(0f); root.setScaleX(0.94f); root.setScaleY(0.94f);
        root.animate().alpha(1f).scaleX(1f).scaleY(1f).setDuration(220).start();
        run(m, hst, u, stop);
    }

    static int latencyColor(long ms) { return ms <= 10 ? UiKit.GREEN : ms <= 25 ? UiKit.AMBER : UiKit.RED; }
    static int speedColor(double mbps) { return mbps >= 40 ? UiKit.GREEN : mbps >= 15 ? UiKit.AMBER : UiKit.RED; }

    static void run(Main m, String hst, Ui u, AtomicBoolean stop) {
        u.running = true; u.again.setEnabled(false); u.again.setAlpha(0.4f);
        if (u.results.getVisibility() == View.VISIBLE) UiKit.collapse(u.results);
        u.g.setColors(m.accent, Color.rgb(64, 214, 255)); u.g.setFraction(0, 300); u.g.setText("…", "ms", "Latency"); u.g.setBusy(true);
        u.phase.setTextColor(m.dim); u.phase.setText("Measuring latency…");
        m.say("Testing connection to " + hst + "…");
        new Thread(() -> {
            long best = Long.MAX_VALUE, sum = 0; int ok = 0;
            for (int i = 0; i < PINGS; i++) {
                if (stop.get()) return;
                long t0 = SystemClock.elapsedRealtimeNanos();
                boolean got = Cfg.getStr("http://" + hst + ":" + Cfg.HTTP_PORT + "/ping", 2000) != null;
                final long d = (SystemClock.elapsedRealtimeNanos() - t0) / 1000000;
                if (got) { best = Math.min(best, d); sum += d; ok++; }
                final int n = i + 1; final boolean fg = got;
                m.h.post(() -> {
                    u.g.setFraction(n / (float) PINGS, 260);
                    if (fg) u.g.setNumber(d, "ms", "Latency");
                    u.phase.setText("Ping " + n + " of " + PINGS);
                });
            }
            if (ok == 0) { fail(m, u, "Server not reachable at " + hst); return; }
            final long avg = sum / ok, bestF = best;
            m.h.post(() -> { u.g.setFraction(0, 350); u.g.setNumber(0, "Mbit/s", "Download"); u.phase.setText("Downloading " + MB + " MB…"); });
            double mbps = -1;
            HttpURLConnection c = null;
            try {
                c = (HttpURLConnection) new URL("http://" + hst + ":" + Cfg.HTTP_PORT + "/speed?mb=" + MB).openConnection();
                c.setConnectTimeout(3000); c.setReadTimeout(15000);
                if (c.getResponseCode() == 200) {
                    long total = c.getContentLengthLong(); if (total <= 0) total = (long) MB << 20;
                    InputStream in = c.getInputStream(); byte[] buf = new byte[65536];
                    long n = 0, last = 0, t0 = SystemClock.elapsedRealtimeNanos(); int r;
                    while ((r = in.read(buf)) > 0) {
                        n += r;
                        if (stop.get()) { c.disconnect(); return; }
                        long now = SystemClock.elapsedRealtimeNanos();
                        if (now - last > 150_000_000L) {
                            last = now;
                            final float f = n / (float) total; final float live = (float) (n * 8 / ((now - t0) / 1e9) / 1e6); final long got = n;
                            m.h.post(() -> {
                                u.g.setFraction(f, 180); u.g.setNumber(live, "Mbit/s", "Download");
                                u.phase.setText(String.format(Locale.US, "%.0f of %d MB", got / 1048576.0, MB));
                            });
                        }
                    }
                    double sec = (SystemClock.elapsedRealtimeNanos() - t0) / 1e9;
                    if (n > 0 && sec > 0) mbps = n * 8 / sec / 1e6;
                }
            } catch (Exception ignored) {
            } finally { if (c != null) c.disconnect(); }
            String wifi = "";
            try {
                android.net.wifi.WifiInfo wi = ((WifiManager) m.getApplicationContext().getSystemService(android.content.Context.WIFI_SERVICE)).getConnectionInfo();
                if (wi != null && wi.getNetworkId() != -1)
                    wifi = "Wi-Fi " + (wi.getFrequency() > 4900 ? "5 GHz" : "2.4 GHz") + " · signal " + wi.getRssi() + " dBm · link " + wi.getLinkSpeed() + " Mbit/s";
            } catch (Exception ignored) {}
            final double fm = mbps; final String fw = wifi;
            String advice = (avg > 25 ? "High latency: use 5 GHz Wi-Fi, closer to the router." : "Latency is good.")
                    + (fm >= 0 && fm < 40 ? " Keep the stream bitrate under " + Math.max(10, Math.round(fm * 0.7)) + " Mbit/s." : "");
            m.say("Latency " + avg + " ms (best " + bestF + ") · Download " + (fm < 0 ? "failed" : Math.round(fm) + " Mbit/s"));
            m.h.post(() -> done(m, u, avg, bestF, fm, fw, advice));
        }).start();
    }

    static void fail(Main m, Ui u, String why) {
        m.say("✗ " + why);
        m.h.post(() -> {
            u.g.setBusy(false); u.g.setFraction(0, 300); u.g.setText("—", "", "No reply");
            u.phase.setTextColor(UiKit.RED); u.phase.setText(why);
            u.running = false; u.again.setEnabled(true); u.again.setAlpha(1f);
        });
    }

    static void done(Main m, Ui u, long avg, long best, double mbps, String wifi, String advice) {
        u.g.setBusy(false);
        if (mbps >= 0) {
            int col = speedColor(mbps);
            u.g.setColors(col, col == UiKit.GREEN ? Color.rgb(64, 214, 255) : col);
            u.g.setFraction(Math.min(1f, (float) (Math.log10(1 + mbps) / Math.log10(1 + 500))), 600);
            u.g.setNumber((float) mbps, "Mbit/s", "Download");
        } else { u.g.setFraction(0, 300); u.g.setText("—", "", "Download failed"); }
        u.phase.setTextColor(m.dim); u.phase.setText("Finished");
        u.results.removeAllViews();
        u.results.addView(UiKit.tileRow(m,
                UiKit.tile(m, "Latency", avg + " ms", "average", latencyColor(avg)),
                UiKit.tile(m, "Best", best + " ms", "fastest ping", latencyColor(best)),
                UiKit.tile(m, "Download", mbps < 0 ? "failed" : Math.round(mbps) + "", mbps < 0 ? "" : "Mbit/s", mbps < 0 ? UiKit.RED : speedColor(mbps))),
                m.lp(-1, -2, 0, m.dp(6), 0, 0));
        if (!wifi.isEmpty()) {
            TextView wv = m.label(wifi, 13, m.dim); wv.setPadding(m.dp(4), m.dp(12), 0, 0); u.results.addView(wv);
        }
        LinearLayout adv = new LinearLayout(m); adv.setGravity(Gravity.CENTER_VERTICAL); adv.setPadding(m.dp(14), m.dp(12), m.dp(14), m.dp(12));
        adv.setBackground(UiKit.rounded(m.tileC, m.dp(14)));
        boolean good = avg <= 25 && mbps >= 40;
        adv.addView(UiKit.dot(m, good ? UiKit.GREEN : UiKit.AMBER, m.dp(10)));
        TextView at = m.label(advice, 14, m.fg); adv.addView(at, new LinearLayout.LayoutParams(0, -2, 1));
        u.results.addView(adv, m.lp(-1, -2, 0, m.dp(10), 0, 0));
        UiKit.expand(u.results); UiKit.fadeInChildren(u.results);
        u.running = false; u.again.setEnabled(true); u.again.setAlpha(1f);
    }
}
