package com.vmdroid.nav;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;

/** Keep the server link (notifications, battery) running after a reboot or app update. */
public class BootReceiver extends BroadcastReceiver {
    @Override public void onReceive(Context c, Intent i) {
        if (!Cfg.host(c).isEmpty()) LinkService.start(c, false);
    }
}
