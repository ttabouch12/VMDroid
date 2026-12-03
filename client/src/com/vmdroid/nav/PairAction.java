package com.vmdroid.nav;

import android.app.NotificationManager;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import org.json.JSONObject;

/** "Allow" / "Deny" on the new-device notification. */
public class PairAction extends BroadcastReceiver {
    @Override public void onReceive(Context c, Intent i) {
        final String rid = i.getStringExtra("rid"); final boolean allow = i.getBooleanExtra("allow", false);
        c.getSystemService(NotificationManager.class).cancel("pair", rid == null ? 0 : rid.hashCode());
        final PendingResult pr = goAsync();
        new Thread(() -> {
            try { LinkService.send(new JSONObject().put("t", "pair_answer").put("rid", rid).put("allow", allow)); } catch (Exception ignored) {}
            pr.finish();
        }).start();
    }
}
