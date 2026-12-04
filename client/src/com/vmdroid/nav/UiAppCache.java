package com.vmdroid.nav;

import android.content.Context;
import android.graphics.Bitmap;
import org.json.JSONArray;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * The server's app list, kept in memory for the process and as JSON in the cache dir, so the Home and Apps tabs show it
 * instantly; it is refreshed quietly in the background at most every few minutes (or when the user asks).
 * Icons are kept in memory too; on disk they live in Cfg's icon cache.
 */
final class UiAppCache {
    private UiAppCache() {}
    static final long FRESH_MS = 3 * 60_000;
    static final int FAILED = -1, SAME = 0, CHANGED = 1;

    static volatile List<String[]> apps;          // {pkg, name}
    static volatile String json;
    static volatile long fetchedAt;
    static volatile boolean refreshing;
    static final Map<String, Bitmap> icons = new HashMap<>();
    static final Set<String> noIcon = new HashSet<>();   // the server had no icon: don't ask again this run

    static File file(Context c) { return new File(c.getCacheDir(), "apps.json"); }

    /** The cached list (memory, else disk), or null when there is none yet. */
    static List<String[]> get(Context c) {
        if (apps != null) return apps;
        File f = file(c);
        if (!f.exists()) return null;
        try (FileInputStream in = new FileInputStream(f)) {
            String s = new String(Cfg.readAll(in));
            apps = parse(s); json = s; fetchedAt = f.lastModified();
        } catch (Exception e) { return null; }
        return apps;
    }

    static boolean stale() { return System.currentTimeMillis() - fetchedAt > FRESH_MS; }

    static List<String[]> parse(String s) throws Exception {
        JSONArray a = new JSONArray(s);
        List<String[]> l = new ArrayList<>();
        for (int i = 0; i < a.length(); i++) l.add(new String[]{a.getJSONObject(i).getString("pkg"), a.getJSONObject(i).optString("name", a.getJSONObject(i).getString("pkg"))});
        return l;
    }

    /** Remember a fresh /apps reply (also used by screens that fetch the list themselves). Returns SAME or CHANGED. */
    static int store(Context c, String s) {
        try {
            List<String[]> l = parse(s);
            fetchedAt = System.currentTimeMillis();
            if (s.equals(json)) { file(c).setLastModified(fetchedAt); return SAME; }
            apps = l; json = s;
            try (FileOutputStream o = new FileOutputStream(file(c))) { o.write(s.getBytes()); } catch (Exception ignored) {}
            return CHANGED;
        } catch (Exception e) { return FAILED; }
    }

    /** Network fetch (call off the main thread). */
    static int refresh(Context c) {
        String s = Cfg.getStr("http://" + Cfg.live(c) + ":" + Cfg.HTTP_PORT + "/apps", 5000);
        return s == null ? FAILED : store(c, s);
    }

    static Bitmap memIcon(String pkg) { synchronized (icons) { return icons.get(pkg); } }

    /** Icon from memory, else disk, else the server (once per run). Off the main thread. */
    static Bitmap loadIcon(Context c, String pkg) {
        Bitmap b = memIcon(pkg);
        if (b != null) return b;
        b = Cfg.cachedIcon(c, pkg);
        if (b == null) {
            synchronized (icons) { if (noIcon.contains(pkg)) return null; }
            b = Cfg.fetchIcon(c, pkg);
            if (b == null && LinkService.connected) synchronized (icons) { noIcon.add(pkg); }
        }
        if (b != null) synchronized (icons) { icons.put(pkg, b); }
        return b;
    }
}
