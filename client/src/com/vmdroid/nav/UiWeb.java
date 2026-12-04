package com.vmdroid.nav;

import android.app.AlertDialog;
import android.app.Dialog;
import android.content.Intent;
import android.graphics.Bitmap;
import android.graphics.Color;
import android.graphics.drawable.ClipDrawable;
import android.graphics.drawable.ColorDrawable;
import android.graphics.drawable.LayerDrawable;
import android.net.Uri;
import android.net.http.SslError;
import android.text.InputType;
import android.view.Gravity;
import android.view.KeyEvent;
import android.view.View;
import android.webkit.HttpAuthHandler;
import android.webkit.SslErrorHandler;
import android.webkit.WebChromeClient;
import android.webkit.WebResourceRequest;
import android.webkit.WebSettings;
import android.webkit.WebView;
import android.webkit.WebViewClient;
import android.widget.CheckBox;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.ProgressBar;
import android.widget.TextView;

/**
 * Sunshine's web settings page, opened inside VMDroid (a full-screen sheet with a WebView) instead of the browser.
 * Sunshine serves a self-signed certificate on port 47990; that certificate is accepted for that exact host:port only.
 */
final class UiWeb {
    private UiWeb() {}
    static final int PORT = 47990;

    static void openSunshine(Main m) {
        final String host = Cfg.live(m);
        final WebView wv = new WebView(m);
        WebSettings s = wv.getSettings();
        s.setJavaScriptEnabled(true); s.setDomStorageEnabled(true);           // Sunshine's UI is a JS app with local storage
        s.setLoadWithOverviewMode(true); s.setUseWideViewPort(true); s.setBuiltInZoomControls(true); s.setDisplayZoomControls(false);
        wv.setBackgroundColor(m.bg);

        ProgressBar bar = new ProgressBar(m, null, android.R.attr.progressBarStyleHorizontal);
        bar.setMax(100); bar.setIndeterminate(false);
        ClipDrawable fill = new ClipDrawable(new ColorDrawable(m.accent), Gravity.START, ClipDrawable.HORIZONTAL);
        LayerDrawable ld = new LayerDrawable(new android.graphics.drawable.Drawable[]{new ColorDrawable(Color.TRANSPARENT), fill});
        ld.setId(0, android.R.id.background); ld.setId(1, android.R.id.progress); bar.setProgressDrawable(ld);

        FrameLayout body = new FrameLayout(m);
        body.addView(wv, new FrameLayout.LayoutParams(-1, -1));
        body.addView(bar, new FrameLayout.LayoutParams(-1, m.dp(3), Gravity.TOP));

        TextView back = UiKit.iconButton(m, "←"), reload = UiKit.iconButton(m, "↻");
        Dialog d = UiKit.sheet(m, "Sunshine settings", body, back, reload);
        back.setOnClickListener(v -> { if (wv.canGoBack()) wv.goBack(); else d.dismiss(); });
        reload.setOnClickListener(v -> wv.reload());
        wv.setWebViewClient(new Client(m, host, bar));
        wv.setWebChromeClient(new Chrome(bar));
        // hardware/system back walks the page history first
        d.setOnKeyListener((di, code, ev) -> {
            if (code != KeyEvent.KEYCODE_BACK) return false;
            if (ev.getAction() == KeyEvent.ACTION_UP) { if (wv.canGoBack()) wv.goBack(); else di.dismiss(); }
            return true;
        });
        d.setOnDismissListener(x -> { wv.stopLoading(); wv.destroy(); });
        wv.loadUrl("https://" + host + ":" + PORT);
    }

    static boolean ours(String url, String host) {
        try {
            Uri u = Uri.parse(url);
            return "https".equals(u.getScheme()) && host.equalsIgnoreCase(u.getHost()) && u.getPort() == PORT;
        } catch (Exception e) { return false; }
    }

    static final class Chrome extends WebChromeClient {
        final ProgressBar bar;
        Chrome(ProgressBar b) { bar = b; }
        @Override public void onProgressChanged(WebView v, int p) {
            bar.setProgress(p);
            if (p >= 100) bar.animate().alpha(0f).setDuration(300).start(); else bar.setAlpha(1f);
        }
    }

    static final class Client extends WebViewClient {
        final Main m; final String host; final ProgressBar bar; int authTries;
        Client(Main m, String host, ProgressBar bar) { this.m = m; this.host = host; this.bar = bar; }

        @Override public void onReceivedSslError(WebView v, SslErrorHandler hd, SslError e) {
            // only Sunshine's own self-signed certificate, nothing else
            if (e != null && ours(e.getUrl(), host)) hd.proceed(); else hd.cancel();
        }

        @Override public boolean shouldOverrideUrlLoading(WebView v, WebResourceRequest r) {
            Uri u = r.getUrl();
            if (u != null && host.equalsIgnoreCase(u.getHost())) return false;
            try { m.startActivity(new Intent(Intent.ACTION_VIEW, u)); } catch (Exception ignored) {}
            return true;                         // other sites open in the browser
        }

        @Override public void onPageStarted(WebView v, String url, Bitmap fav) { bar.setAlpha(1f); }
        @Override public void onPageFinished(WebView v, String url) { authTries = 0; }

        @Override public void onReceivedHttpAuthRequest(WebView v, HttpAuthHandler hd, String h, String realm) {
            String user = Cfg.p(m).getString("user", ""), pass = Cfg.p(m).getString("pass", "");
            authTries++;
            // try the saved Sunshine login once; if it is missing or was refused, ask
            if (authTries == 1 && !user.isEmpty()) { hd.proceed(user, pass); return; }
            login(m, hd, user);
        }
    }

    static void login(Main m, HttpAuthHandler hd, String user) {
        LinearLayout f = new LinearLayout(m); f.setOrientation(LinearLayout.VERTICAL); f.setPadding(m.dp(22), m.dp(8), m.dp(22), 0);
        f.addView(m.label("Sunshine asks for its web login (set when Sunshine was installed).", 13, m.dim));
        EditText u = m.edit("Username", user, InputType.TYPE_CLASS_TEXT);
        EditText p = m.edit("Password", "", InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_PASSWORD);
        CheckBox keep = new CheckBox(m); keep.setText("Remember on this device"); keep.setTextColor(m.fg); keep.setChecked(true);
        f.addView(u); f.addView(p); f.addView(keep);
        new AlertDialog.Builder(m).setTitle("Sign in to Sunshine").setView(f)
                .setPositiveButton("Sign in", (d, w) -> {
                    String us = u.getText().toString(), ps = p.getText().toString();
                    if (keep.isChecked()) {
                        Cfg.p(m).edit().putString("user", us).putString("pass", ps).apply();
                        if (m.user != null) m.user.setText(us);
                        if (m.pass != null) m.pass.setText(ps);
                    }
                    hd.proceed(us, ps);
                })
                .setNegativeButton("Cancel", (d, w) -> hd.cancel())
                .setOnCancelListener(d -> hd.cancel())
                .show();
    }
}
