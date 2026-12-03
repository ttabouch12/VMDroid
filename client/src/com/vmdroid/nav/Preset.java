package com.vmdroid.nav;

import android.content.Context;

/** Stream quality presets. Resolutions are portrait and computed from this device's own screen. */
final class Preset {
    final String key, name, desc; final float scale; final int fps, mbps;

    Preset(String key, String name, String desc, float scale, int fps, int mbps) {
        this.key = key; this.name = name; this.desc = desc; this.scale = scale; this.fps = fps; this.mbps = mbps;
    }

    static final Preset[] ALL = {
            new Preset("smooth", "Smooth", "¾ resolution, 60 fps, 30 Mbit/s. Best for older devices.", 0.75f, 60, 30),
            new Preset("sharp", "Sharp", "Full resolution, 50 fps, 40 Mbit/s. Sharpest picture older decoders can keep up with.", 1f, 50, 40),
            new Preset("native", "Native 60", "Full resolution, 60 fps, 40 Mbit/s. For newer devices.", 1f, 60, 40),
            new Preset("max", "Maximum", "Full resolution, 60 fps forced, 80 Mbit/s. Needs strong 5 GHz Wi-Fi.", 1f, 60, 80),
            new Preset("saver", "Data saver", "¾ resolution, 60 fps, 15 Mbit/s. For Tailscale or mobile data.", 0.75f, 60, 15)};

    static Preset get(String key) { for (Preset p : ALL) if (p.key.equals(key)) return p; return ALL[0]; }

    /** "WxH" in portrait, rounded to multiples of 8 (encoders like that). */
    String resolution(Context c) {
        int[] s = Cfg.screen(c);
        int w = Math.round(s[0] * scale / 8) * 8, h = Math.round(s[1] * scale / 8) * 8;
        return w + "x" + h;
    }

    /** Sensible default: older / big-screen-on-old-SoC devices get Smooth, the rest Native 60. */
    static String suggested(Context c) {
        android.app.ActivityManager.MemoryInfo mi = new android.app.ActivityManager.MemoryInfo();
        ((android.app.ActivityManager) c.getSystemService(Context.ACTIVITY_SERVICE)).getMemoryInfo(mi);
        String soc = android.os.Build.VERSION.SDK_INT >= 31 ? android.os.Build.SOC_MODEL : "";
        boolean old = android.os.Build.VERSION.SDK_INT < 29 || mi.totalMem < 3_800_000_000L
                || soc.matches("(?i)(msm89|sdm4|sdm6|mt67|mt65).*");
        return old ? "smooth" : "native";
    }
}
