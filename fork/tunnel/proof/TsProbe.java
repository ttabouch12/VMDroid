package com.vmdroid.tunnel;

import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.net.VpnService;
import android.os.Build;
import java.net.InterfaceAddress;
import java.net.NetworkInterface;
import java.util.Collections;
import java.util.UUID;
import org.json.JSONArray;
import org.json.JSONObject;

/** Compile proof only: the minimum Java side libtailscale needs (AppContext + IPNService + builder), per-app VPN. */
public final class TsProbe implements libtailscale.AppContext {
    static libtailscale.Application app;
    private final Context c;
    private TsProbe(Context c) { this.c = c.getApplicationContext(); }
    private SharedPreferences sp() { return c.getSharedPreferences("ts_state", Context.MODE_PRIVATE); }

    /** Start the Go backend once per process, then log in headlessly with a pre-auth key. */
    public static synchronized libtailscale.Application start(Context c, String authKey) throws Exception {
        if (app == null) app = libtailscale.Libtailscale.start(c.getFilesDir().getAbsolutePath(), c.getCacheDir().getAbsolutePath(), false, new TsProbe(c));
        JSONObject opts = new JSONObject().put("AuthKey", authKey)
                .put("UpdatePrefs", new JSONObject().put("WantRunning", true).put("Hostname", "vmdroid-" + Build.MODEL.replaceAll("\\W", "")));
        app.callLocalAPI(30000, "POST", "start", new Body(opts.toString().getBytes("UTF-8")));
        return app;
    }

    // ---- AppContext
    @Override public void log(String tag, String line) { android.util.Log.d("ts/" + tag, line); }
    @Override public void encryptToPref(String k, String v) { sp().edit().putString("statestore-" + k, v).apply(); }
    @Override public String decryptFromPref(String k) { return sp().getString("statestore-" + k, ""); }
    @Override public String getStateStoreKeysJSON() {
        JSONArray a = new JSONArray();
        for (String k : sp().getAll().keySet()) if (k.startsWith("statestore-")) a.put(k.substring(11));
        return a.toString();
    }
    @Override public String getOSVersion() { return Build.VERSION.RELEASE; }
    @Override public long getSDKInt() { return Build.VERSION.SDK_INT; }
    @Override public String getDeviceName() { return Build.MODEL; }
    @Override public String getInstallSource() { return "vmdroid"; }
    @Override public boolean shouldUseGoogleDNSFallback() { return false; }
    @Override public boolean isChromeOS() { return false; }
    @Override public boolean isClientLoggingEnabled() { return false; }   // no log upload to Tailscale
    @Override public String getInterfacesAsJson() throws Exception {
        JSONArray out = new JSONArray();
        for (NetworkInterface n : Collections.list(NetworkInterface.getNetworkInterfaces())) {
            JSONArray addrs = new JSONArray();
            for (InterfaceAddress ia : n.getInterfaceAddresses())
                if (ia.getAddress() != null) addrs.put(new JSONObject().put("ip", ia.getAddress().getHostAddress()).put("prefixLen", ia.getNetworkPrefixLength()));
            out.put(new JSONObject().put("name", n.getName()).put("index", n.getIndex()).put("mtu", n.getMTU()).put("up", n.isUp())
                    .put("broadcast", n.supportsMulticast()).put("loopback", n.isLoopback()).put("pointToPoint", n.isPointToPoint())
                    .put("multicast", n.supportsMulticast()).put("addrs", addrs));
        }
        return out.toString();
    }
    @Override public String getSyspolicyStringValue(String k) throws Exception { throw new Exception("no policy"); }
    @Override public boolean getSyspolicyBooleanValue(String k) throws Exception { throw new Exception("no policy"); }
    @Override public String getSyspolicyStringArrayJSONValue(String k) throws Exception { throw new Exception("no policy"); }
    @Override public boolean hardwareAttestationKeySupported() { return false; }
    @Override public String hardwareAttestationKeyCreate() throws Exception { throw new Exception("unsupported"); }
    @Override public void hardwareAttestationKeyRelease(String id) {}
    @Override public byte[] hardwareAttestationKeyPublic(String id) throws Exception { throw new Exception("unsupported"); }
    @Override public byte[] hardwareAttestationKeySign(String id, byte[] d) throws Exception { throw new Exception("unsupported"); }
    @Override public void hardwareAttestationKeyLoad(String id) throws Exception { throw new Exception("unsupported"); }
    @Override public boolean bindSocketToNetwork(int fd) { return false; }
    @Override public byte[] getUserCACertsPEM() { return new byte[0]; }

    /** LocalAPI request body: one chunk, then EOF. */
    static final class Body implements libtailscale.InputStream {
        private byte[] b;
        Body(byte[] b) { this.b = b; }
        @Override public byte[] read() { byte[] r = b; b = null; return r; }   // null = EOF
        @Override public void close() {}
    }

    /** The VpnService Go drives. Only this app's traffic enters the tunnel (addAllowedApplication). */
    public static final class Vpn extends VpnService implements libtailscale.IPNService {
        private final String id = UUID.randomUUID().toString();
        @Override public int onStartCommand(Intent i, int f, int s) { libtailscale.Libtailscale.requestVPN(this); return START_STICKY; }
        @Override public String id() { return id; }
        @Override public libtailscale.VPNServiceBuilder newBuilder() {
            Builder b = new Builder().setSession("VMDroid away");
            try { b.addAllowedApplication(getPackageName()); } catch (Exception ignored) {}
            if (Build.VERSION.SDK_INT >= 29) b.setMetered(false);
            return new Wrap(b);
        }
        @Override public void close() { libtailscale.Libtailscale.serviceDisconnect(this); stopSelf(); }
        @Override public void disconnectVPN() { stopSelf(); }
        @Override public void updateVpnStatus(boolean up) {}
        @Override public void onRevoke() { close(); super.onRevoke(); }
    }

    static final class Wrap implements libtailscale.VPNServiceBuilder {
        private final VpnService.Builder b;
        Wrap(VpnService.Builder b) { this.b = b; }
        @Override public void setMTU(int m) { b.setMtu(m); }
        @Override public void addDNSServer(String s) { b.addDnsServer(s); }
        @Override public void addSearchDomain(String s) { b.addSearchDomain(s); }
        @Override public void addRoute(String a, int p) { b.addRoute(a, p); }
        @Override public void excludeRoute(String a, int p) throws Exception {
            if (Build.VERSION.SDK_INT >= 33) b.excludeRoute(new android.net.IpPrefix(java.net.InetAddress.getByName(a), p));
        }
        @Override public void addAddress(String a, int p) { b.addAddress(a, p); }
        @Override public libtailscale.ParcelFileDescriptor establish() throws Exception {
            android.os.ParcelFileDescriptor fd = b.establish();
            if (fd == null) throw new Exception("VPN not prepared");
            return new Fd(fd);
        }
    }
    static final class Fd implements libtailscale.ParcelFileDescriptor {
        private final android.os.ParcelFileDescriptor fd;
        Fd(android.os.ParcelFileDescriptor fd) { this.fd = fd; }
        @Override public int detach() { return fd.detachFd(); }
    }
}
