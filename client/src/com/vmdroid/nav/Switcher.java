package com.vmdroid.nav;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.Color;
import android.graphics.PixelFormat;
import android.graphics.drawable.GradientDrawable;
import android.os.Handler;
import android.os.Looper;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.view.WindowManager;
import android.widget.FrameLayout;
import android.widget.GridLayout;
import android.widget.HorizontalScrollView;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import java.util.ArrayList;
import java.util.List;
import org.json.JSONArray;
import org.json.JSONObject;

/**
 * The in-stream app switcher, opened by VMDroid's floating menu button. It is an overlay on top of the running stream,
 * so the stream keeps playing underneath: switching only brings another already-running app to the front on the
 * server (its task resumes where it was), and adding an app starts it next to the others in the same session.
 *   open apps:  every app of this session, with its instance (Normal / Incognito / Separate); tap to switch
 *   + Add app:  any server app, in the chosen instance, added to the session
 *   Stream menu: the streaming app's own menu (disconnect, keyboard, …)
 */
final class Switcher {
    static View root;
    static final Handler ui = new Handler(Looper.getMainLooper());

    static boolean isOpen() { return root != null; }

    static void toggle(KeyService s) { if (root != null) close(s); else open(s); }

    static void close(KeyService s) {
        View v = root; root = null;
        if (v == null || s.wm == null) return;
        v.animate().alpha(0f).setDuration(150).withEndAction(() -> { try { s.wm.removeViewImmediate(v); } catch (Exception ignored) {} }).start();
    }

    static int dp(Context c, float v) { return Math.round(v * c.getResources().getDisplayMetrics().density); }

    static GradientDrawable round(int color, float r) {
        GradientDrawable g = new GradientDrawable(); g.setColor(color); g.setCornerRadius(r); return g;
    }

    static TextView text(Context c, String t, float sp, int color) {
        TextView v = new TextView(c); v.setText(t); v.setTextSize(sp); v.setTextColor(color); return v;
    }

    static TextView button(Context c, String t, boolean accent) {
        TextView b = text(c, t, 14, accent ? Color.WHITE : 0xFFE0E0E0);
        b.setGravity(Gravity.CENTER); b.setPadding(dp(c, 14), dp(c, 10), dp(c, 14), dp(c, 10));
        b.setBackground(round(accent ? 0xFF3D7BFD : 0x33FFFFFF, dp(c, 20)));
        return b;
    }

    static void open(KeyService s) {
        if (s.wm == null) return;
        Context c = s;
        FrameLayout dim = new FrameLayout(c);
        dim.setBackgroundColor(0x99000000);
        dim.setOnClickListener(v -> close(s));
        LinearLayout card = new LinearLayout(c);
        card.setOrientation(LinearLayout.VERTICAL);
        card.setPadding(dp(c, 18), dp(c, 16), dp(c, 18), dp(c, 16));
        card.setBackground(round(0xF0202124, dp(c, 24)));
        card.setClickable(true);                                       // taps on the card don't close it
        FrameLayout.LayoutParams clp = new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.BOTTOM);
        clp.setMargins(dp(c, 12), 0, dp(c, 12), dp(c, 24));
        dim.addView(card, clp);
        WindowManager.LayoutParams lp = new WindowManager.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT,
                WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE | WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN, PixelFormat.TRANSLUCENT);
        dim.setAlpha(0f);
        try { s.wm.addView(dim, lp); } catch (Exception e) { return; }
        root = dim;
        dim.animate().alpha(1f).setDuration(150).start();
        card.setTranslationY(dp(c, 40)); card.animate().translationY(0).setDuration(200).start();
        showOpen(s, card);
    }

    /** The open apps of this session. */
    static void showOpen(KeyService s, LinearLayout card) {
        Context c = s;
        card.removeAllViews();
        card.addView(text(c, "Open apps", 18, Color.WHITE));
        TextView sub = text(c, "Loading…", 13, 0xAAFFFFFF); sub.setPadding(0, dp(c, 2), 0, dp(c, 10));
        card.addView(sub);
        HorizontalScrollView hs = new HorizontalScrollView(c); hs.setHorizontalScrollBarEnabled(false);
        LinearLayout row = new LinearLayout(c); hs.addView(row);
        card.addView(hs);
        LinearLayout btns = new LinearLayout(c); btns.setPadding(0, dp(c, 14), 0, 0);
        TextView add = button(c, "+ Add app", true), menu = button(c, "Stream menu", false), done = button(c, "Close", false);
        LinearLayout.LayoutParams bl = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f); bl.setMargins(dp(c, 4), 0, dp(c, 4), 0);
        btns.addView(add, bl); btns.addView(menu, new LinearLayout.LayoutParams(bl)); btns.addView(done, new LinearLayout.LayoutParams(bl));
        card.addView(btns);
        add.setOnClickListener(v -> showAdd(s, card));
        menu.setOnClickListener(v -> { close(s); ui.postDelayed(s::exitStream, 180); });
        done.setOnClickListener(v -> close(s));
        final String host = Cfg.live(c);
        new Thread(() -> {
            String js = Cfg.getStr("http://" + host + ":" + Cfg.HTTP_PORT + "/session", 2500);
            List<JSONObject> list = new ArrayList<>(); int fu = -1; String fp = "";
            try {
                JSONObject o = new JSONObject(js);
                JSONArray a = o.getJSONArray("apps");
                for (int i = 0; i < a.length(); i++) list.add(a.getJSONObject(i));
                JSONArray f = o.optJSONArray("front");
                if (f != null) { fu = f.getInt(0); fp = f.getString(1); }
            } catch (Exception ignored) {}
            final int fu2 = fu; final String fp2 = fp;
            List<Bitmap> icons = new ArrayList<>();
            for (JSONObject a : list) icons.add(UiAppCache.loadIcon(c, a.optString("pkg")));
            ui.post(() -> {
                if (root == null) return;
                sub.setText(js == null ? "Server not reachable" : list.isEmpty() ? "Nothing open yet: add an app to switch between apps"
                        : "Tap to switch: apps keep running, the stream doesn't restart");
                for (int i = 0; i < list.size(); i++) {
                    JSONObject a = list.get(i);
                    int uid = a.optInt("uid"); String pkg = a.optString("pkg");
                    row.addView(tile(c, icons.get(i), a.optString("name", pkg), a.optString("mode", "normal"),
                            uid == fu2 && pkg.equals(fp2), v -> { close(s); new Thread(() -> Cfg.udp(host, "SWITCH " + uid + " " + pkg)).start(); }));
                }
            });
        }).start();
    }

    static final String[][] MODES = {{"normal", "Normal"}, {"incognito", "Incognito"}, {"separate", "Separate"}};

    /** Pick an instance and an app to add to this session. */
    static void showAdd(KeyService s, LinearLayout card) {
        Context c = s;
        card.removeAllViews();
        LinearLayout head = new LinearLayout(c); head.setGravity(Gravity.CENTER_VERTICAL);
        TextView back = text(c, "‹", 26, Color.WHITE); back.setPadding(0, 0, dp(c, 12), 0);
        back.setOnClickListener(v -> showOpen(s, card));
        head.addView(back); head.addView(text(c, "Add an app", 18, Color.WHITE));
        card.addView(head);
        final String[] mode = {Cfg.p(c).getString("switch_mode", "normal")};
        LinearLayout chips = new LinearLayout(c); chips.setPadding(0, dp(c, 10), 0, dp(c, 10));
        List<TextView> cv = new ArrayList<>();
        for (String[] m : MODES) {
            TextView t = text(c, m[1], 13, Color.WHITE);
            t.setPadding(dp(c, 14), dp(c, 7), dp(c, 14), dp(c, 7));
            LinearLayout.LayoutParams l = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            l.setMargins(0, 0, dp(c, 8), 0);
            chips.addView(t, l); cv.add(t);
        }
        Runnable paint = () -> { for (int i = 0; i < MODES.length; i++) cv.get(i).setBackground(round(MODES[i][0].equals(mode[0]) ? 0xFF3D7BFD : 0x33FFFFFF, dp(c, 16))); };
        for (int i = 0; i < MODES.length; i++) {
            final String m = MODES[i][0];
            cv.get(i).setOnClickListener(v -> { mode[0] = m; Cfg.p(c).edit().putString("switch_mode", m).apply(); paint.run(); });
        }
        paint.run();
        card.addView(chips);
        ScrollView sv = new ScrollView(c);
        GridLayout g = new GridLayout(c); g.setColumnCount(4);
        sv.addView(g);
        int h = Math.round(c.getResources().getDisplayMetrics().heightPixels * 0.45f);
        card.addView(sv, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, h));
        final String host = Cfg.live(c);
        new Thread(() -> {
            List<String[]> apps = UiAppCache.get(c);
            if (apps == null || UiAppCache.stale()) { UiAppCache.refresh(c); apps = UiAppCache.get(c); }
            final List<String[]> list = apps == null ? new ArrayList<>() : apps;
            List<Bitmap> icons = new ArrayList<>();
            for (String[] a : list) icons.add(UiAppCache.loadIcon(c, a[0]));
            ui.post(() -> {
                if (root == null) return;
                int w = (card.getWidth() - card.getPaddingLeft() - card.getPaddingRight()) / 4;
                for (int i = 0; i < list.size(); i++) {
                    String pkg = list.get(i)[0];
                    View t = tile(c, icons.get(i), list.get(i)[1], null, false, v -> {
                        close(s);
                        new Thread(() -> Cfg.udp(host, "LAUNCH " + pkg + " " + mode[0] + " add")).start();
                    });
                    GridLayout.LayoutParams gl = new GridLayout.LayoutParams(); gl.width = Math.max(dp(c, 72), w);
                    g.addView(t, gl);
                }
            });
        }).start();
    }

    static View tile(Context c, Bitmap icon, String name, String mode, boolean front, View.OnClickListener click) {
        LinearLayout t = new LinearLayout(c); t.setOrientation(LinearLayout.VERTICAL); t.setGravity(Gravity.CENTER_HORIZONTAL);
        t.setPadding(dp(c, 8), dp(c, 8), dp(c, 8), dp(c, 8));
        if (front) t.setBackground(round(0x223D7BFD, dp(c, 16)));
        ImageView iv = new ImageView(c);
        if (icon != null) iv.setImageBitmap(icon); else iv.setImageResource(android.R.drawable.sym_def_app_icon);
        t.addView(iv, new LinearLayout.LayoutParams(dp(c, 52), dp(c, 52)));
        TextView n = text(c, name, 12, Color.WHITE); n.setMaxLines(1); n.setEllipsize(android.text.TextUtils.TruncateAt.END);
        n.setGravity(Gravity.CENTER); n.setPadding(0, dp(c, 4), 0, 0); n.setMaxWidth(dp(c, 76));
        t.addView(n);
        if (mode != null && !mode.equals("normal")) {
            TextView b = text(c, mode.equals("incognito") ? "Incognito" : "Separate", 10, Color.WHITE);
            b.setPadding(dp(c, 6), dp(c, 1), dp(c, 6), dp(c, 1));
            b.setBackground(round(mode.equals("incognito") ? 0xFF6B4FBB : 0xFF1E8E5A, dp(c, 8)));
            t.addView(b);
        }
        t.setOnClickListener(click);
        return t;
    }

    private Switcher() {}
}
