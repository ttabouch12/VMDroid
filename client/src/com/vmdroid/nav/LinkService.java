package com.vmdroid.nav;

import android.Manifest;
import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.Service;
import android.content.BroadcastReceiver;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.content.pm.PackageManager;
import android.content.pm.ServiceInfo;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.media.AudioFormat;
import android.media.AudioRecord;
import android.media.MediaRecorder;
import android.net.ConnectivityManager;
import android.net.Network;
import android.net.wifi.WifiInfo;
import android.net.wifi.WifiManager;
import android.os.BatteryManager;
import android.os.Build;
import android.os.Handler;
import android.os.IBinder;
import android.os.Looper;
import android.os.SystemClock;
import android.os.VibrationEffect;
import android.os.Vibrator;
import android.util.Log;
import android.view.OrientationEventListener;
import org.json.JSONObject;
import java.io.BufferedReader;
import java.io.InputStreamReader;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.net.Socket;
import java.util.HashMap;
import java.util.Map;

/**
 * Permanent link to the server (TCP 47557, one JSON object per line).
 * Out: hello, battery, clipboard, focus, rotation, ping, link stats.  In: vibration, clipboard, notifications, mic on/off, feature flags.
 */
public class LinkService extends Service {
    static final String TAG = "VMLink";
    static final int LINK_PORT = 47557, FG_ID = 1;
    static volatile LinkService inst;
    static volatile String liveHost = null;      // address that answered (LAN or Tailscale)
    static volatile long rtt = -1;
    static volatile boolean connected = false, micActive = false, trusted = false;

    final Handler h = new Handler(Looper.getMainLooper());
    final Object wlock = new Object();
    volatile Socket sock; volatile OutputStream out;
    volatile boolean running = true;
    volatile JSONObject features = new JSONObject();
    volatile String lastClip = null;
    JSONObject lastBatt = null;
    Thread linkThread, micThread;
    OrientationEventListener orient; int lastRot = -1; long rotSince = 0; int pendingRot = -1;
    final Map<String, Bitmap> iconCache = new HashMap<>();
    boolean micType = false;

    static void start(Context c, boolean foreground) {
        Intent i = new Intent(c, LinkService.class).putExtra("fg", foreground);
        try { if (Build.VERSION.SDK_INT >= 26) c.startForegroundService(i); else c.startService(i); }
        catch (Exception e) { Log.w(TAG, "start: " + e); }
    }

    static boolean send(JSONObject o) {
        LinkService s = inst;
        return s != null && s.write(o);
    }

    // ------------------------------------------------------------------ lifecycle
    @Override public void onCreate() {
        super.onCreate(); inst = this;
        NotificationManager nm = getSystemService(NotificationManager.class);
        if (Build.VERSION.SDK_INT >= 26) {
            nm.createNotificationChannel(new NotificationChannel("link", "Server connection", NotificationManager.IMPORTANCE_MIN));
            nm.createNotificationChannel(new NotificationChannel("vm", "Server app notifications", NotificationManager.IMPORTANCE_DEFAULT));
            nm.createNotificationChannel(new NotificationChannel("apps", "New server apps", NotificationManager.IMPORTANCE_DEFAULT));
            nm.createNotificationChannel(new NotificationChannel("pair", "New device requests", NotificationManager.IMPORTANCE_HIGH));
        }
        goForeground(false);
        registerReceiver(battRx, new IntentFilter(Intent.ACTION_BATTERY_CHANGED));
        orient = new Orient(this);
        if (orient.canDetectOrientation()) orient.enable();
        linkThread = new Thread(this::linkLoop, "vm-link"); linkThread.start();
        if (Cfg.merged()) ((android.app.Application) getApplicationContext()).registerActivityLifecycleCallbacks(new StreamOrientation(this));
        new Thread(this::pingLoop, "vm-ping").start();
        new Thread(this::homeProbeLoop, "vm-homeprobe").start();
        try { getSystemService(ConnectivityManager.class).registerDefaultNetworkCallback(netCb); }
        catch (Exception e) { Log.w(TAG, "net callback: " + e); }
    }

    @Override public int onStartCommand(Intent i, int f, int id) {
        if (i != null && i.getBooleanExtra("fg", false) && !micType) goForeground(true);   // upgrade: allow the mic later
        return START_STICKY;
    }

    void goForeground(boolean fromForeground) {
        Notification n = statusNotif();
        if (Build.VERSION.SDK_INT >= 29) {
            int t = ServiceInfo.FOREGROUND_SERVICE_TYPE_CONNECTED_DEVICE;
            boolean mic = fromForeground && checkSelfPermission(Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED;
            if (mic) t |= ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE;
            try { startForeground(FG_ID, n, t); micType = mic; }
            catch (Exception e) { try { startForeground(FG_ID, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_CONNECTED_DEVICE); } catch (Exception ignored) {} }
        } else startForeground(FG_ID, n);
    }

    Notification statusNotif() {
        String txt = micActive ? "Server app is using the microphone" : connected ? ("Connected" + (rtt >= 0 ? " · " + rtt + " ms" : "")) : "Connecting…";
        Notification.Builder b = Build.VERSION.SDK_INT >= 26 ? new Notification.Builder(this, "link") : new Notification.Builder(this);
        return b.setSmallIcon(micActive ? android.R.drawable.ic_btn_speak_now : android.R.drawable.ic_menu_compass)
                .setContentTitle("VMDroid").setContentText(txt).setOngoing(true)
                .setContentIntent(PendingIntent.getActivity(this, 0, new Intent(this, Main.class), PendingIntent.FLAG_IMMUTABLE)).build();
    }
    void updateStatus() { h.post(() -> { getSystemService(NotificationManager.class).notify(FG_ID, statusNotif()); ServerWidget.update(this); }); }

    @Override public void onDestroy() {
        running = false; inst = null; connected = false;
        try { unregisterReceiver(battRx); } catch (Exception ignored) {}
        if (orient != null) orient.disable();
        try { getSystemService(ConnectivityManager.class).unregisterNetworkCallback(netCb); } catch (Exception ignored) {}
        kick();
        stopMic(); closeSock();
        super.onDestroy();
    }
    @Override public IBinder onBind(Intent i) { return null; }

    // ------------------------------------------------------------------ connection
    boolean write(JSONObject o) {
        OutputStream os = out;
        if (os == null) return false;
        try { synchronized (wlock) { os.write((o.toString() + "\n").getBytes("UTF-8")); os.flush(); } return true; }
        catch (Exception e) { closeSock(); return false; }
    }
    void closeSock() { out = null; try { if (sock != null) sock.close(); } catch (Exception ignored) {} }

    void linkLoop() {
        int backoff = 1000;
        while (running) {
            String[] hosts = Cfg.hosts(this);
            for (String host : hosts) {
                if (!running || host.isEmpty()) continue;
                try {
                    Socket s = new Socket();
                    s.connect(new InetSocketAddress(host, LINK_PORT), 3000);
                    s.setTcpNoDelay(true); s.setKeepAlive(true);
                    sock = s; out = s.getOutputStream(); liveHost = host; connected = true; backoff = 1000;
                    Log.i(TAG, "connected to " + host);
                    int[] scr = Cfg.screen(this);
                    write(new JSONObject().put("t", "hello").put("id", Cfg.deviceId(this)).put("model", Build.MODEL)
                            .put("w", scr[0]).put("h", scr[1]).put("dpi", scr[2]).put("ver", BuildConfigVer.NAME).put("sdk", Build.VERSION.SDK_INT)
                            .put("token", Cfg.p(this).getString("token", "")).put("name", Cfg.deviceName())
                            .put("gesture_nav", Gestures.gestureNav(this)));
                    if (lastBatt != null) write(lastBatt);
                    new Thread(() -> AppSync.sync(this)).start();
                    updateStatus();
                    BufferedReader r = new BufferedReader(new InputStreamReader(s.getInputStream(), "UTF-8"));
                    String line;
                    while (running && (line = r.readLine()) != null) {
                        try { handle(new JSONObject(line)); } catch (Exception e) { Log.w(TAG, "msg: " + e); }
                    }
                } catch (Exception e) { Log.i(TAG, host + ": " + e.getMessage()); }
                connected = false; closeSock(); stopMic(); updateStatus();
            }
            synchronized (wake) {                                  // wait, unless a network change asks to retry now
                if (!kicked) try { wake.wait(backoff); } catch (InterruptedException ignored) {}
                if (kicked) backoff = 500;
                kicked = false;
            }
            backoff = Math.min(backoff * 2, 15000);
        }
    }

    // ------------------------------------------------------------------ LAN / Tailscale switching
    final Object wake = new Object();
    boolean kicked = false;                                // guarded by wake
    /** Make linkLoop skip its back-off wait and try the addresses (home first) right away. */
    void kick() { synchronized (wake) { kicked = true; wake.notifyAll(); } }

    /** Drop the current link and reconnect at once (home address first). */
    void reconnect(String why) {
        Log.i(TAG, "reconnect: " + why);
        kick(); closeSock();
    }

    /** While connected over the remote (Tailscale) address, check now and then whether home is reachable again. */
    void homeProbeLoop() {
        while (running) {
            SystemClock.sleep(20000);
            String home = Cfg.host(this), remote = Cfg.remoteHost(this), live = liveHost;
            if (!connected || home.isEmpty() || remote.isEmpty() || home.equals(remote) || !remote.equals(live)) continue;
            if (homeAnswers(home)) reconnect("home address " + home + " answers again");
        }
    }

    static boolean homeAnswers(String home) {
        java.net.HttpURLConnection c = null;
        try {
            c = (java.net.HttpURLConnection) new java.net.URL("http://" + home + ":" + Cfg.HTTP_PORT + "/ping").openConnection();
            c.setConnectTimeout(1000); c.setReadTimeout(1000); c.setUseCaches(false);
            if (c.getResponseCode() != 200) return false;
            byte[] b = new byte[16]; int n = c.getInputStream().read(b);
            return n > 0 && new String(b, 0, n, "UTF-8").trim().startsWith("pong");   // not some other box on a foreign LAN
        } catch (Exception e) { return false; }
        finally { if (c != null) c.disconnect(); }
    }

    /** Default network changed (Wi-Fi <-> mobile, joined home Wi-Fi…): the old socket is dead or the wrong route, reconnect. */
    volatile Network curNet;
    final NetCb netCb = new NetCb(this);
    static final class NetCb extends ConnectivityManager.NetworkCallback {
        final LinkService s; NetCb(LinkService s) { this.s = s; }
        @Override public void onAvailable(Network n) {
            Network old = s.curNet; s.curNet = n;
            if (old == null) { if (!connected) s.kick(); return; }          // first call = the network we started on
            if (!old.equals(n)) s.reconnect("network changed");
        }
        @Override public void onLost(Network n) {
            if (n.equals(s.curNet)) { s.curNet = null; s.reconnect("network lost"); }
        }
    }

    void pingLoop() {
        int n = 0;
        while (running) {
            SystemClock.sleep(5000);
            if (!connected) continue;
            try {
                write(new JSONObject().put("t", "ping").put("ts", SystemClock.elapsedRealtime()));
                if (n++ % 2 == 0) {
                    JSONObject st = new JSONObject().put("t", "stats").put("rtt", rtt).put("host", liveHost);
                    WifiInfo wi = ((WifiManager) getApplicationContext().getSystemService(WIFI_SERVICE)).getConnectionInfo();
                    if (wi != null && wi.getNetworkId() != -1) st.put("rssi", wi.getRssi()).put("link_mbps", wi.getLinkSpeed()).put("freq", wi.getFrequency());
                    write(st);
                }
            } catch (Exception ignored) {}
        }
    }

    boolean on(String f) { return features.optBoolean(f, true); }

    void handle(JSONObject m) throws Exception {
        switch (m.optString("t")) {
            case "pong": rtt = SystemClock.elapsedRealtime() - m.optLong("ts"); if (rtt >= 0) updateStatus(); break;
            case "cfg":
                features = m.optJSONObject("features") != null ? m.getJSONObject("features") : new JSONObject();
                trusted = m.optBoolean("trusted");
                if (m.optString("ts_ip").startsWith("100.") && Cfg.remoteHost(this).isEmpty())
                    Cfg.p(this).edit().putString("host_remote", m.optString("ts_ip")).apply();   // away-from-home address, learned once
                if (m.optString("wol_mac").length() == 17) Cfg.p(this).edit().putString("wol_mac", m.optString("wol_mac")).apply();
                // hand the Sunshine login to the server once, so new devices can pair without typing it
                String u = Cfg.p(this).getString("user", ""), pw = Cfg.p(this).getString("pass", "");
                if (m.optBoolean("need_login") && !u.isEmpty()) write(new JSONObject().put("t", "sunshine_login").put("user", u).put("pass", pw));
                break;
            case "token": Cfg.p(this).edit().putString("token", m.optString("token")).apply(); trusted = true; break;
            case "apps": new Thread(() -> AppSync.sync(this)).start(); break;
            case "pair_req": pairRequestNotif(m.optString("rid"), m.optString("name")); break;
            case "pair_done": getSystemService(NotificationManager.class).cancel("pair", m.optString("rid").hashCode()); break;
            case "vib":
                if (!on("vibration")) break;
                long ms = Math.max(5, Math.min(5000, m.optLong("ms", 30)));
                Vibrator v = (Vibrator) getSystemService(VIBRATOR_SERVICE);
                if (v != null) { if (Build.VERSION.SDK_INT >= 26) v.vibrate(VibrationEffect.createOneShot(ms, VibrationEffect.DEFAULT_AMPLITUDE)); else v.vibrate(ms); }
                break;
            case "clip":
                if (!on("clipboard")) break;
                final String text = m.optString("text");
                lastClip = text;
                h.post(() -> {
                    try { ((ClipboardManager) getSystemService(CLIPBOARD_SERVICE)).setPrimaryClip(ClipData.newPlainText("VMDroid", text)); }
                    catch (Exception ignored) {}
                });
                break;
            case "notif": if (on("notifications")) postNotif(m); break;
            case "notif_rm": getSystemService(NotificationManager.class).cancel("vm", m.optString("key").hashCode()); break;
            case "mic": if (m.optBoolean("on") && on("mic")) startMic(); else stopMic(); break;
        }
    }

    // ------------------------------------------------------------------ approving a new device
    void pairRequestNotif(String rid, String name) {
        Intent yes = new Intent(this, PairAction.class).putExtra("rid", rid).putExtra("allow", true);
        Intent no = new Intent(this, PairAction.class).putExtra("rid", rid).putExtra("allow", false);
        int f = PendingIntent.FLAG_IMMUTABLE | PendingIntent.FLAG_UPDATE_CURRENT;
        Notification.Builder b = Build.VERSION.SDK_INT >= 26 ? new Notification.Builder(this, "pair") : new Notification.Builder(this);
        b.setSmallIcon(android.R.drawable.ic_lock_lock).setContentTitle("Allow " + name + " to use your server?")
                .setContentText("It is asking to pair with VMDroid. Only allow it if it is yours.").setAutoCancel(true)
                .addAction(new Notification.Action.Builder(null, "Allow", PendingIntent.getBroadcast(this, (rid + "y").hashCode(), yes, f)).build())
                .addAction(new Notification.Action.Builder(null, "Deny", PendingIntent.getBroadcast(this, (rid + "n").hashCode(), no, f)).build());
        getSystemService(NotificationManager.class).notify("pair", rid.hashCode(), b.build());
    }

    /** Turn a feature on or off for this device (stored on the server). */
    static void setFeature(String name, boolean on) {
        LinkService s = inst;
        if (s == null) return;
        try { s.features.put(name, on); } catch (Exception ignored) {}
        new Thread(() -> { try { send(new JSONObject().put("t", "set").put("key", "features." + name).put("value", on)); } catch (Exception ignored) {} }).start();
    }

    // ------------------------------------------------------------------ clipboard (device -> server)
    /** Called from a focused activity (Android only lets the focused app read the clipboard). */
    static void pushClipboard(Context c) {
        LinkService s = inst;
        if (s == null || !s.on("clipboard")) return;
        try {
            ClipData cd = ((ClipboardManager) c.getSystemService(CLIPBOARD_SERVICE)).getPrimaryClip();
            if (cd == null || cd.getItemCount() == 0) return;
            CharSequence t = cd.getItemAt(0).coerceToText(c);
            if (t == null || t.length() == 0 || t.toString().equals(s.lastClip)) return;
            s.lastClip = t.toString();
            final String text = s.lastClip;
            new Thread(() -> { try { send(new JSONObject().put("t", "clip").put("text", text)); } catch (Exception ignored) {} }).start();
        } catch (Exception ignored) {}
    }

    // ------------------------------------------------------------------ battery
    static final class Orient extends OrientationEventListener {
        final LinkService s;
        Orient(LinkService s) { super(s); this.s = s; }
        @Override public void onOrientationChanged(int deg) { s.onOrient(deg); }
    }

    final BroadcastReceiver battRx = new BattRx(this);
    static final class BattRx extends BroadcastReceiver {
        final LinkService s;
        BattRx(LinkService s) { this.s = s; }
        @Override public void onReceive(Context c, Intent i) { s.onBattery(i); }
    }

    void onBattery(Intent i) {
        {
            int lvl = i.getIntExtra(BatteryManager.EXTRA_LEVEL, -1), sc = i.getIntExtra(BatteryManager.EXTRA_SCALE, 100);
            if (lvl < 0) return;
            try {
                JSONObject b = new JSONObject().put("t", "batt").put("level", lvl * 100 / Math.max(sc, 1))
                        .put("plugged", i.getIntExtra(BatteryManager.EXTRA_PLUGGED, 0) != 0)
                        .put("temp", i.getIntExtra(BatteryManager.EXTRA_TEMPERATURE, 0));
                if (lastBatt != null && lastBatt.optInt("level") == b.optInt("level") && lastBatt.optBoolean("plugged") == b.optBoolean("plugged")
                        && Math.abs(lastBatt.optInt("temp") - b.optInt("temp")) < 20) return;
                lastBatt = b;
                new Thread(() -> send(b)).start();
            } catch (Exception ignored) {}
        }
    }

    /**
     * One app: keep the stream screen fixed in the orientation it started in. The server's Android does the rotating;
     * if the client rotated too, the picture would be turned twice (what went wrong on phones).
     */
    static final class StreamOrientation implements android.app.Application.ActivityLifecycleCallbacks {
        final LinkService s; StreamOrientation(LinkService s) { this.s = s; }
        public void onActivityResumed(android.app.Activity a) {
            if (!a.getClass().getName().equals("com.limelight.Game")) return;
            gameTask = a.getTaskId(); game = new java.lang.ref.WeakReference<>(a);
            edgeToEdge(a);
            if (s.on("rotation")) a.setRequestedOrientation(android.content.pm.ActivityInfo.SCREEN_ORIENTATION_LOCKED);
            Gestures.wrapBack(a);
        }
        public void onActivityCreated(android.app.Activity a, android.os.Bundle b) {
            if (a.getClass().getName().equals("com.limelight.Game")) edgeToEdge(a);
        }
        public void onActivityStarted(android.app.Activity a) {}
        public void onActivityPaused(android.app.Activity a) {}
        public void onActivityStopped(android.app.Activity a) {}
        public void onActivitySaveInstanceState(android.app.Activity a, android.os.Bundle b) {}
        public void onActivityDestroyed(android.app.Activity a) { if (a.getClass().getName().equals("com.limelight.Game")) gameTask = -1; }
    }
    /** The stream fills the whole screen, under the status bar and the camera cutout, whatever was on screen before it. */
    static void edgeToEdge(android.app.Activity a) {
        try {
            android.view.Window w = a.getWindow();
            android.view.WindowManager.LayoutParams lp = w.getAttributes();
            if (Build.VERSION.SDK_INT >= 30) lp.layoutInDisplayCutoutMode = android.view.WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_ALWAYS;
            else if (Build.VERSION.SDK_INT >= 28) lp.layoutInDisplayCutoutMode = android.view.WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES;
            w.setAttributes(lp);
            w.addFlags(android.view.WindowManager.LayoutParams.FLAG_FULLSCREEN);
            if (Build.VERSION.SDK_INT >= 30) {
                w.setDecorFitsSystemWindows(false);
                android.view.WindowInsetsController c = w.getInsetsController();
                if (c != null) {
                    c.hide(android.view.WindowInsets.Type.systemBars());
                    c.setSystemBarsBehavior(android.view.WindowInsetsController.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE);
                }
            }
        } catch (Exception ignored) {}
    }
    static volatile int gameTask = -1;
    static volatile java.lang.ref.WeakReference<android.app.Activity> game;
    /** One app: close the stream screen (its session ended on the server, e.g. new size). Returns true if one was open. */
    static boolean finishGame() {
        android.app.Activity a = game == null ? null : game.get();
        if (a == null || a.isFinishing() || a.isDestroyed()) return false;
        a.runOnUiThread(a::finish); return true;
    }

    // ------------------------------------------------------------------ rotation while streaming
    void onOrient(int deg) {
        if (deg == OrientationEventListener.ORIENTATION_UNKNOWN || !on("rotation")) return;
        int[] sc = Cfg.screen(this);
        // standalone on phones: Artemis turns its own screen there, so the server must not turn as well
        if (!Cfg.merged() && Math.max(sc[0], sc[1]) / (float) Math.min(sc[0], sc[1]) > 1.5f) return;
        KeyService ks = KeyService.instance;
        if (ks == null || !ks.isStreaming()) { lastRot = -1; return; }
        int r = -1;
        for (int t : new int[]{0, 90, 180, 270, 360}) if (Math.abs(deg - t) < 30) r = t % 360;
        if (r < 0) return;
        int rot = r == 0 ? 0 : r == 90 ? 3 : r == 180 ? 2 : 1;          // device turned clockwise -> display rotation 270, …
        long now = SystemClock.elapsedRealtime();
        if (rot != pendingRot) { pendingRot = rot; rotSince = now; return; }
        if (rot == lastRot || now - rotSince < 500) return;
        lastRot = rot;
        final int fr = rot;
        new Thread(() -> { try { send(new JSONObject().put("t", "rot").put("r", fr)); } catch (Exception ignored) {} }).start();
    }

    // ------------------------------------------------------------------ notifications from the server
    void postNotif(JSONObject m) {
        final String key = m.optString("key"), pkg = m.optString("pkg");
        new Thread(() -> {
            Bitmap icon;
            synchronized (iconCache) { icon = iconCache.get(pkg); }
            if (icon == null && liveHost != null && pkg.matches("[\\w.]+")) {
                byte[] png = Cfg.get("http://" + liveHost + ":" + Cfg.HTTP_PORT + "/icon/" + pkg, 3000);
                if (png != null) { icon = BitmapFactory.decodeByteArray(png, 0, png.length); synchronized (iconCache) { iconCache.put(pkg, icon); } }
            }
            Intent open = new Intent("com.vmdroid.nav.LAUNCH").setClass(this, Launch.class).putExtra("pkg", pkg)
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
            PendingIntent pi = PendingIntent.getActivity(this, key.hashCode(), open, PendingIntent.FLAG_IMMUTABLE | PendingIntent.FLAG_UPDATE_CURRENT);
            Notification.Builder b = Build.VERSION.SDK_INT >= 26 ? new Notification.Builder(this, "vm") : new Notification.Builder(this);
            b.setSmallIcon(android.R.drawable.stat_notify_more).setContentTitle(m.optString("title")).setContentText(m.optString("text"))
                    .setStyle(new Notification.BigTextStyle().bigText(m.optString("text")))
                    .setSubText(m.optString("app")).setGroup("vm_" + pkg).setAutoCancel(true).setContentIntent(pi);
            if (m.optLong("when") > 0) b.setWhen(m.optLong("when")).setShowWhen(true);
            if (icon != null) b.setLargeIcon(icon);
            try { getSystemService(NotificationManager.class).notify("vm", key.hashCode(), b.build()); } catch (Exception ignored) {}
        }).start();
    }

    // ------------------------------------------------------------------ microphone (only while a server app records)
    synchronized void startMic() {
        if (micThread != null || checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) return;
        micActive = true; updateStatus();
        micThread = new Thread(() -> {
            AudioRecord rec = null; Socket ms = null;
            try {
                ms = new Socket(); ms.connect(new InetSocketAddress(liveHost, LINK_PORT), 3000); ms.setTcpNoDelay(true);
                OutputStream os = ms.getOutputStream();
                os.write((new JSONObject().put("t", "mic").put("id", Cfg.deviceId(this)).toString() + "\n").getBytes());
                int min = AudioRecord.getMinBufferSize(48000, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT);
                rec = new AudioRecord(MediaRecorder.AudioSource.VOICE_COMMUNICATION, 48000, AudioFormat.CHANNEL_IN_MONO,
                        AudioFormat.ENCODING_PCM_16BIT, Math.max(min, 9600));
                rec.startRecording();
                byte[] buf = new byte[1920];                                  // 20 ms
                while (micActive && !Thread.currentThread().isInterrupted()) {
                    int n = rec.read(buf, 0, buf.length);
                    if (n > 0) os.write(buf, 0, n);
                }
            } catch (Exception e) { Log.w(TAG, "mic: " + e); }
            finally {
                try { if (rec != null) { rec.stop(); rec.release(); } } catch (Exception ignored) {}
                try { if (ms != null) ms.close(); } catch (Exception ignored) {}
                synchronized (LinkService.this) { micThread = null; }
                micActive = false; updateStatus();
            }
        }, "vm-mic");
        micThread.start();
    }
    synchronized void stopMic() { micActive = false; if (micThread != null) micThread.interrupt(); }
}
