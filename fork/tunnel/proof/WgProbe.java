package com.vmdroid.tunnel;

import android.content.Context;
import com.wireguard.android.backend.GoBackend;
import com.wireguard.android.backend.Tunnel;
import com.wireguard.config.Config;
import java.io.ByteArrayInputStream;

/** Compile proof only: brings up a WireGuard tunnel that carries only this app's traffic (IncludedApplications). */
public final class WgProbe implements Tunnel {
    private static GoBackend backend;
    @Override public String getName() { return "vmdroid"; }
    @Override public void onStateChange(Tunnel.State s) {}

    public static Tunnel.State up(Context c, String privKey, String serverPub, String endpoint) throws Exception {
        String conf = "[Interface]\nPrivateKey = " + privKey + "\nAddress = 10.66.0.2/32\nMTU = 1280\n"
                + "IncludedApplications = " + c.getPackageName() + "\n"
                + "[Peer]\nPublicKey = " + serverPub + "\nEndpoint = " + endpoint + "\nAllowedIPs = 10.66.0.1/32\nPersistentKeepalive = 25\n";
        Config cfg = Config.parse(new ByteArrayInputStream(conf.getBytes("UTF-8")));
        if (backend == null) backend = new GoBackend(c.getApplicationContext());
        return backend.setState(new WgProbe(), Tunnel.State.UP, cfg);
    }
}
