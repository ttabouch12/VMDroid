package com.vmdroid.nav;

import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.content.ServiceConnection;
import android.os.IBinder;
import com.limelight.binding.PlatformBinding;
import com.limelight.computers.ComputerManagerService;
import com.limelight.nvstream.http.ComputerDetails;
import com.limelight.nvstream.http.NvHTTP;
import com.limelight.nvstream.http.PairingManager;
import com.limelight.utils.ServerHelper;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;

/**
 * One-app build only: pair with the server in the background by calling the streaming client's own pairing code.
 * No screens, no PIN dialog: the PIN goes straight to the VMDroid server, which confirms it with Sunshine.
 * Called by reflection from shared code, so the standalone companion still builds without it.
 */
public final class DirectPair {
    /** @return null when paired, otherwise a short reason. Blocks; call from a background thread. */
    public static String pair(Context c, String host, String uuid) {
        final CountDownLatch ready = new CountDownLatch(1);
        final ComputerManagerService.ComputerManagerBinder[] b = new ComputerManagerService.ComputerManagerBinder[1];
        ServiceConnection conn = new ServiceConnection() {
            @Override public void onServiceConnected(ComponentName n, IBinder s) { b[0] = (ComputerManagerService.ComputerManagerBinder) s; ready.countDown(); }
            @Override public void onServiceDisconnected(ComponentName n) {}
        };
        c.bindService(new Intent(c, ComputerManagerService.class), conn, Context.BIND_AUTO_CREATE);
        try {
            if (!ready.await(10, TimeUnit.SECONDS)) return "streaming service did not start";
            ComputerManagerService.ComputerManagerBinder binder = b[0];
            binder.waitForReady();

            // 1. make sure the server is in the client's list
            ComputerDetails computer = uuid == null || uuid.isEmpty() ? null : binder.getComputer(uuid);
            if (computer == null || computer.activeAddress == null) {
                ComputerDetails d = new ComputerDetails();
                d.manualAddress = new ComputerDetails.AddressTuple(host, NvHTTP.DEFAULT_HTTP_PORT);
                if (!binder.addComputerBlocking(d)) return "server not reachable at " + host;
                computer = binder.getComputer(d.uuid);
                if (computer == null) computer = d;
            }

            // 2. already paired?
            NvHTTP http = new NvHTTP(ServerHelper.getCurrentAddressFromComputer(computer), computer.httpsPort,
                    binder.getUniqueId(), computer.serverCert, PlatformBinding.getCryptoProvider(c));
            if (http.getPairState() == PairingManager.PairState.PAIRED && computer.serverCert != null) return null;

            // 3. pair: the client waits inside pair() while the server confirms the PIN
            final String pin = PairingManager.generatePinString();
            final String[] confirm = new String[1];
            Thread t = new Thread(() -> {
                android.os.SystemClock.sleep(1500);
                confirm[0] = Cfg.confirmPin(c, pin);
            });
            t.start();
            PairingManager pm = http.getPairingManager();
            PairingManager.PairState st = pm.pair(http.getServerInfo(true), pin, null);
            t.join(5000);
            if (st == PairingManager.PairState.PAIRED) {
                final String id = computer.uuid;
                binder.getComputer(id).serverCert = pm.getPairedCert();
                binder.invalidateStateForComputer(id);
                // the client saves the certificate on its next poll; poll until it reports the server as paired
                final CountDownLatch saved = new CountDownLatch(1);
                binder.startPolling(details -> {
                    if (id.equals(details.uuid) && details.pairState == PairingManager.PairState.PAIRED) saved.countDown();
                });
                saved.await(15, TimeUnit.SECONDS);
                binder.stopPolling();
                return null;
            }
            return confirm[0] != null ? confirm[0] : "pairing " + st.toString().toLowerCase().replace('_', ' ');
        } catch (Exception e) {
            return e.getClass().getSimpleName() + (e.getMessage() != null ? ": " + e.getMessage() : "");
        } finally {
            try { c.unbindService(conn); } catch (Exception ignored) {}
        }
    }

    private DirectPair() {}
}
