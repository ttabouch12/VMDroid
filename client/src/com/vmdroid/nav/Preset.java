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
            new Preset("saver", "Data saver", "¾ resolution, 60 fps, 15 Mbit/s. For Tailscale or mobile data.", 0.75f, 60, 15),
            new Preset("ultra", "Ultra low", "½ resolution, 60 fps, 6 Mbit/s. Smoothest on weak mobile data.", 0.5f, 60, 6)};

    static Preset get(String key) { for (Preset p : ALL) if (p.key.equals(key)) return p; return ALL[0]; }

    /**
     * "WxH" with the shape of this screen as it is held right now (portrait phone 20:9, landscape TV 16:9, ...),
     * in multiples of 16 (other sizes get padded and rescaled by the encoder). The height follows the rounded width
     * so the shape stays as close to the screen's as possible.
     */
    String resolution(Context c) {
        int[] s = Cfg.screenNow(c);
        int w = Math.max(16, Math.round(s[0] * scale / 16) * 16);
        int h = Math.max(16, Math.round(w * (float) s[1] / s[0] / 16) * 16);
        return w + "x" + h;
    }

    /** One-app build only: write the stream settings straight into the client's own preferences (instant). */
    void writeDirect(Context c) {
        int[] sc = Cfg.screen(c);
        boolean phone = Math.max(sc[0], sc[1]) / (float) Math.min(sc[0], sc[1]) > 1.5f;
        String res = resolution(c);
        android.preference.PreferenceManager.getDefaultSharedPreferences(c).edit()
                .putString("list_resolution", res).putString("edit_diy_w_h", res)
                .putString("list_fps", String.valueOf(fps)).putInt("seekbar_bitrate_kbps", mbps * 1000)
                .putString("frame_pacing", "balanced").putBoolean("checkbox_reduce_refresh_rate", true)
                .putBoolean("checkbox_auto_invert_video_resolution", false).putBoolean("checkbox_auto_orientation", true)
                .commit();
        try {   // what the streaming client will actually use
            Object pc = Class.forName("com.limelight.preferences.PreferenceConfiguration").getMethod("readPreferences", Context.class).invoke(null, c);
            android.util.Log.i("VMNav", "preset " + key + " wrote " + res + " -> client reads " + pc.getClass().getField("width").get(pc) + "x" + pc.getClass().getField("height").get(pc)
                    + " @" + pc.getClass().getField("fps").get(pc) + " " + pc.getClass().getField("bitrate").get(pc) + "kbps");
        } catch (Throwable t) { android.util.Log.i("VMNav", "preset " + key + " wrote " + res + " (" + t + ")"); }
    }

    /** The preset a server app should stream with: its own if set, else this device's default. */
    static Preset forApp(Context c, String pkg) {
        String k = pkg == null || pkg.isEmpty() ? "" : Cfg.p(c).getString("preset_app_" + pkg, "");
        return get(k.isEmpty() ? Cfg.p(c).getString("preset", suggested(c)) : k);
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
