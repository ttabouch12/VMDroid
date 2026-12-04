package com.vmdroid.nav;

import android.content.ClipData;
import android.content.ClipboardManager;
import android.graphics.Color;
import android.graphics.Typeface;
import android.text.SpannableStringBuilder;
import android.text.Spanned;
import android.text.style.ForegroundColorSpan;
import android.view.Gravity;
import android.view.View;
import android.widget.HorizontalScrollView;
import android.widget.LinearLayout;
import android.widget.ProgressBar;
import android.widget.ScrollView;
import android.widget.TextView;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Server tab: health (parsed from navkeyd's admin "diag" text) as tiles and status rows, and logs in a styled
 * full-screen viewer with one section per "== name" block.
 */
final class UiServer {
    private UiServer() {}

    // services listed by diag, with friendly names
    static final String[][] SERVICES = {
            {"android-session", "Android session"}, {"sunshine-android", "Streaming (Sunshine)"}, {"navkeyd", "VMDroid service"},
            {"touchproxy", "Touch input"}, {"waydroid-container", "Waydroid container"}, {"tailscaled", "Tailscale"}, {"ssh", "SSH"}};
    static final Pattern SVC = Pattern.compile("^([\\w@.-]+)(?:\\s+(\\S*))?\\s*$");
    static final Pattern STATS = Pattern.compile("CPU\\s+(\\S+)%\\s+RAM\\s+(\\d+)/(\\d+) MB\\s+(\\S+) °C");
    static final Pattern KV = Pattern.compile("^([A-Za-z][A-Za-z ]{0,30}):\\s*(.*)$");

    static final class Diag {
        final List<String[]> status = new ArrayList<>();   // {name, state text, colour}
        final List<String[]> info = new ArrayList<>();     // {key, value}
        final List<String> activity = new ArrayList<>();
        String cpu, temp; long ramUsed = -1, ramTotal;
        boolean parsed;
    }

    static String friendly(String unit) { for (String[] s : SERVICES) if (s[0].equals(unit)) return s[1]; return null; }

    static Diag parse(String t) {
        Diag d = new Diag();
        for (String raw : t.split("\n")) {
            String l = raw.trim();
            if (l.isEmpty()) continue;
            if (l.contains("CLIENT") || l.contains("Resolution") || l.contains("bitrate is")) { d.activity.add(l); continue; }
            Matcher m = STATS.matcher(l);
            if (m.find()) {
                d.cpu = m.group(1); d.temp = m.group(4);
                try { d.ramUsed = Long.parseLong(m.group(2)); d.ramTotal = Long.parseLong(m.group(3)); } catch (Exception ignored) {}
                d.parsed = true; continue;
            }
            m = SVC.matcher(l);
            if (m.matches() && friendly(m.group(1)) != null) {
                String st = m.group(2) == null ? "" : m.group(2);
                d.status.add(new String[]{friendly(m.group(1)), stateText(st), String.valueOf(stateColor(st))}); d.parsed = true; continue;
            }
            if (l.startsWith("up ")) { d.info.add(new String[]{"Uptime", l.substring(3)}); continue; }
            m = KV.matcher(l);
            if (m.matches()) {
                String k = m.group(1).trim(), v = m.group(2).trim();
                if (k.equals("Session") || k.equals("Container")) {
                    int c = v.equalsIgnoreCase("RUNNING") ? UiKit.GREEN : v.equalsIgnoreCase("FROZEN") ? UiKit.AMBER : UiKit.RED;
                    d.status.add(new String[]{"Waydroid " + k.toLowerCase(Locale.US), v.toLowerCase(Locale.US), String.valueOf(c)});
                } else if (k.equals("Android adb")) {
                    d.status.add(new String[]{"Android (adb)", v.equals("ok") ? "reachable" : v.toLowerCase(Locale.US), String.valueOf(v.equals("ok") ? UiKit.GREEN : UiKit.RED)});
                } else d.info.add(new String[]{cap(k), v.isEmpty() ? "–" : v});
                d.parsed = true; continue;
            }
            d.activity.add(l);
        }
        return d;
    }
    static String cap(String s) { return s.isEmpty() ? s : Character.toUpperCase(s.charAt(0)) + s.substring(1); }
    static String stateText(String s) {
        switch (s) {
            case "active": return "running";
            case "inactive": return "stopped";
            case "": return "unknown";
            default: return s;
        }
    }
    static int stateColor(String s) {
        switch (s) {
            case "active": return UiKit.GREEN;
            case "activating": case "reloading": case "deactivating": return UiKit.AMBER;
            case "failed": return UiKit.RED;
            default: return Color.rgb(140, 142, 155);
        }
    }

    static double num(String s) { try { return Double.parseDouble(s); } catch (Exception e) { return -1; } }
    static int level(double v, double warn, double bad) { return v < 0 ? Color.rgb(140, 142, 155) : v >= bad ? UiKit.RED : v >= warn ? UiKit.AMBER : UiKit.GREEN; }

    /** Fill the Health card's box from a diag reply. */
    static void health(Main m, LinearLayout box, String text, boolean animate) {
        box.removeAllViews(); box.setAlpha(1f);
        Diag d = parse(text);
        if (!d.parsed) {                        // an error ("✗ server not reachable") or an unexpected format
            TextView t = m.label(text, 13, text.startsWith("✗") ? UiKit.RED : m.fg); t.setTypeface(Typeface.MONOSPACE); box.addView(t);
            return;
        }
        // summary line
        int bad = 0; for (String[] s : d.status) if (Integer.parseInt(s[2]) != UiKit.GREEN) bad++;
        LinearLayout sum = new LinearLayout(m); sum.setGravity(Gravity.CENTER_VERTICAL);
        sum.addView(UiKit.dot(m, bad == 0 ? UiKit.GREEN : UiKit.AMBER, m.dp(12)));
        TextView st = m.label(bad == 0 ? "Everything is running" : bad + (bad == 1 ? " thing needs" : " things need") + " attention", 17, m.fg);
        st.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL)); sum.addView(st);
        box.addView(sum);
        // CPU / RAM / temperature
        if (d.cpu != null || d.ramUsed >= 0 || d.temp != null) {
            double cpu = num(d.cpu), temp = num(d.temp), ram = d.ramTotal > 0 ? d.ramUsed / (double) d.ramTotal : -1;
            LinearLayout t1 = statTile(m, "CPU", cpu < 0 ? "?" : Math.round(cpu) + "%", "load", cpu / 100, level(cpu, 70, 90));
            LinearLayout t2 = statTile(m, "RAM", ram < 0 ? "?" : String.format(Locale.US, "%.1f", d.ramUsed / 1024.0),
                    ram < 0 ? "" : String.format(Locale.US, "of %.1f GB", d.ramTotal / 1024.0), ram, level(ram * 100, 75, 90));
            LinearLayout t3 = statTile(m, "Temp", temp < 0 ? "?" : Math.round(temp) + "°", "celsius", temp / 100, level(temp, 65, 80));
            box.addView(UiKit.tileRow(m, t1, t2, t3), m.lp(-1, -2, 0, m.dp(14), 0, 0));
        }
        // services
        if (!d.status.isEmpty()) {
            box.addView(section(m, "Services"));
            LinearLayout g = group(m);
            for (int i = 0; i < d.status.size(); i++) {
                String[] s = d.status.get(i);
                if (i > 0) g.addView(divider(m));
                g.addView(statusRow(m, s[0], s[1], Integer.parseInt(s[2])));
            }
            box.addView(g);
        }
        if (!d.info.isEmpty()) {
            box.addView(section(m, "Details"));
            LinearLayout g = group(m);
            for (int i = 0; i < d.info.size(); i++) { if (i > 0) g.addView(divider(m)); g.addView(infoRow(m, d.info.get(i)[0], d.info.get(i)[1])); }
            box.addView(g);
        }
        if (!d.activity.isEmpty()) {
            box.addView(section(m, "Recent stream activity"));
            StringBuilder sb = new StringBuilder();
            for (String a : d.activity) sb.append(sb.length() > 0 ? "\n" : "").append(a);
            box.addView(terminal(m, color(sb.toString()), 11));
        }
        if (animate) UiKit.fadeInChildren(box);
    }

    static LinearLayout statTile(Main m, String cap, String value, String sub, double frac, int color) {
        LinearLayout t = UiKit.tile(m, cap, value, sub, m.fg);
        UiKit.Bar b = new UiKit.Bar(m, m.dark ? Color.rgb(50, 52, 62) : Color.rgb(214, 220, 236));
        t.addView(b, m.lp(-1, m.dp(5), 0, m.dp(8), 0, 0));
        b.set((float) Math.max(0, frac), color);
        return t;
    }
    static TextView section(Main m, String title) {
        TextView t = m.label(title.toUpperCase(Locale.US), 11, m.dim); t.setLetterSpacing(0.08f); t.setPadding(m.dp(4), m.dp(18), 0, m.dp(6));
        return t;
    }
    static LinearLayout group(Main m) {
        LinearLayout g = new LinearLayout(m); g.setOrientation(LinearLayout.VERTICAL); g.setBackground(UiKit.rounded(m.tileC, m.dp(14)));
        return g;
    }
    static View divider(Main m) {
        View v = new View(m); v.setBackgroundColor(m.card);
        LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(-1, Math.max(1, m.dp(1))); p.setMargins(m.dp(14), 0, 0, 0); v.setLayoutParams(p);
        return v;
    }
    static LinearLayout statusRow(Main m, String name, String state, int color) {
        LinearLayout r = new LinearLayout(m); r.setGravity(Gravity.CENTER_VERTICAL); r.setPadding(m.dp(14), m.dp(12), m.dp(14), m.dp(12));
        r.addView(UiKit.dot(m, color, m.dp(10)));
        r.addView(m.label(name, 15, m.fg), new LinearLayout.LayoutParams(0, -2, 1));
        TextView s = m.label(state, 13, color == UiKit.GREEN ? m.dim : color); r.addView(s);
        return r;
    }
    static LinearLayout infoRow(Main m, String k, String v) {
        LinearLayout r = new LinearLayout(m); r.setGravity(Gravity.CENTER_VERTICAL); r.setPadding(m.dp(14), m.dp(11), m.dp(14), m.dp(11));
        r.addView(m.label(k, 14, m.dim), new LinearLayout.LayoutParams(-2, -2));
        TextView tv = m.label(v, 14, m.fg); tv.setGravity(Gravity.END); tv.setTextIsSelectable(true); tv.setPadding(m.dp(16), 0, 0, 0);
        r.addView(tv, new LinearLayout.LayoutParams(0, -2, 1));
        return r;
    }

    /** A dark, monospace, horizontally scrollable text block (always dark, like a terminal). */
    static HorizontalScrollView terminal(Main m, CharSequence text, int sp) {
        TextView tv = m.label("", sp, Color.rgb(205, 210, 222)); tv.setText(text); tv.setTypeface(Typeface.MONOSPACE);
        tv.setTextIsSelectable(true); tv.setLineSpacing(m.dp(2), 1f); tv.setPadding(m.dp(12), m.dp(10), m.dp(12), m.dp(10));
        HorizontalScrollView hs = new HorizontalScrollView(m); hs.setBackground(UiKit.rounded(Color.rgb(16, 17, 23), m.dp(12)));
        hs.setHorizontalScrollBarEnabled(false); hs.addView(tv);
        return hs;
    }

    /** Colour error and warning lines. */
    static CharSequence color(String text) {
        SpannableStringBuilder sb = new SpannableStringBuilder();
        String[] lines = text.split("\n", -1);
        for (int i = 0; i < lines.length; i++) {
            String l = lines[i], low = l.toLowerCase(Locale.US);
            int start = sb.length(); sb.append(l); if (i < lines.length - 1) sb.append('\n');
            int c = low.contains("error") || low.contains("fatal") || low.contains("fail") || low.contains("exception") || low.contains("traceback") ? Color.rgb(255, 120, 110)
                    : low.contains("warn") ? Color.rgb(255, 196, 92)
                    : low.contains("client connected") || low.contains("✓") ? Color.rgb(120, 220, 140) : 0;
            if (c != 0) sb.setSpan(new ForegroundColorSpan(c), start, start + l.length(), Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
        }
        return sb;
    }

    // ------------------------------------------------------------------ logs viewer
    static final String[][] LOG_TITLES = {{"streaming", "Streaming (Sunshine)"}, {"VMDroid", "VMDroid service"}, {"screen", "Screen changes"}};

    static void logs(Main m) {
        ScrollView sv = new ScrollView(m); sv.setFillViewport(true);
        LinearLayout list = new LinearLayout(m); list.setOrientation(LinearLayout.VERTICAL); list.setPadding(m.dp(16), m.dp(8), m.dp(16), m.dp(24));
        sv.addView(list);
        TextView refresh = UiKit.pill(m, "↻ Refresh"), copy = UiKit.pill(m, "Copy");
        final String[] last = {""};
        UiKit.sheet(m, "Server logs", sv, refresh, copy);
        Runnable load = () -> loadLogs(m, list, last);
        refresh.setOnClickListener(v -> load.run());
        copy.setOnClickListener(v -> {
            if (last[0].isEmpty()) return;
            ((ClipboardManager) m.getSystemService(Main.CLIPBOARD_SERVICE)).setPrimaryClip(ClipData.newPlainText("VMDroid logs", last[0]));
            m.toast("Logs copied");
        });
        load.run();
    }

    static void loadLogs(Main m, LinearLayout list, String[] last) {
        list.removeAllViews();
        LinearLayout wait = new LinearLayout(m); wait.setGravity(Gravity.CENTER); wait.setPadding(0, m.dp(60), 0, 0); wait.setOrientation(LinearLayout.VERTICAL);
        wait.addView(new ProgressBar(m));
        TextView wt = m.label("Fetching logs from the server…", 14, m.dim); wt.setPadding(0, m.dp(12), 0, 0); wait.addView(wt);
        list.addView(wait);
        m.admin("logs", t -> {
            list.removeAllViews();
            if (t.startsWith("✗")) { TextView e = m.label(t, 15, UiKit.RED); e.setPadding(m.dp(4), m.dp(24), 0, 0); list.addView(e); return; }
            last[0] = t;
            // split into "== name" sections; the reply is cut to its last 12 KB, so text before the first header is "Earlier"
            List<String[]> secs = new ArrayList<>(); String name = "Earlier"; StringBuilder cur = new StringBuilder();
            for (String l : t.split("\n", -1)) {
                if (l.startsWith("== ")) {
                    if (cur.toString().trim().length() > 0) secs.add(new String[]{name, cur.toString().replaceAll("\\s+$", "")});
                    name = l.substring(3).trim(); cur.setLength(0);
                } else cur.append(l).append('\n');
            }
            if (cur.toString().trim().length() > 0) secs.add(new String[]{name, cur.toString().replaceAll("\\s+$", "")});
            for (String[] s : secs) list.addView(logSection(m, s[0], s[1]));
            if (secs.isEmpty()) list.addView(m.label("(no log lines)", 14, m.dim));
            UiKit.fadeInChildren(list);
        });
    }

    static LinearLayout logSection(Main m, String key, String body) {
        String title = key; for (String[] lt : LOG_TITLES) if (lt[0].equalsIgnoreCase(key)) title = lt[1];
        String[] lines = body.split("\n");
        int errs = 0; for (String l : lines) { String low = l.toLowerCase(Locale.US); if (low.contains("error") || low.contains("fail") || low.contains("fatal")) errs++; }
        LinearLayout c = new LinearLayout(m); c.setOrientation(LinearLayout.VERTICAL); c.setPadding(m.dp(14), m.dp(6), m.dp(14), m.dp(14));
        c.setBackground(UiKit.rounded(m.card, m.dp(18)));
        LinearLayout.LayoutParams cp = new LinearLayout.LayoutParams(-1, -2); cp.setMargins(0, m.dp(12), 0, 0); c.setLayoutParams(cp);
        LinearLayout head = new LinearLayout(m); head.setGravity(Gravity.CENTER_VERTICAL); head.setPadding(m.dp(4), m.dp(10), m.dp(4), m.dp(10));
        head.setBackground(UiKit.ripple(Color.TRANSPARENT, m.dp(12), UiKit.rippleColor(m))); head.setClickable(true);
        head.addView(UiKit.dot(m, errs > 0 ? UiKit.RED : UiKit.GREEN, m.dp(9)));
        TextView tt = m.label(title, 16, m.fg); tt.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
        head.addView(tt, new LinearLayout.LayoutParams(0, -2, 1));
        head.addView(m.label(lines.length + " lines" + (errs > 0 ? " · " + errs + " errors" : ""), 12, errs > 0 ? UiKit.RED : m.dim));
        TextView chev = m.label("›", 22, m.dim); chev.setPadding(m.dp(12), 0, m.dp(4), 0); chev.setRotation(90); head.addView(chev);
        c.addView(head);
        HorizontalScrollView term = terminal(m, color(body), 11);
        c.addView(term, new LinearLayout.LayoutParams(-1, -2));
        head.setOnClickListener(v -> {
            boolean open = term.getVisibility() == View.VISIBLE;
            chev.animate().rotation(open ? 0 : 90).setDuration(180).start();
            if (open) UiKit.collapse(term); else UiKit.expand(term);
        });
        return c;
    }
}
