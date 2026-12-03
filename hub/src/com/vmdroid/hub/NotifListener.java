package com.vmdroid.hub;

import android.app.Notification;
import android.content.pm.PackageManager;
import android.os.Bundle;
import android.service.notification.NotificationListenerService;
import android.service.notification.StatusBarNotification;
import org.json.JSONObject;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/** Mirrors this Android's notifications to every linked device (they show up there as real notifications). */
public class NotifListener extends NotificationListenerService {
    final ExecutorService q = Executors.newSingleThreadExecutor();

    static boolean skip(StatusBarNotification s) {
        String p = s.getPackageName();
        Notification n = s.getNotification();
        return s.isOngoing() || (n.flags & Notification.FLAG_GROUP_SUMMARY) != 0 || p.equals("android") || p.equals("com.android.systemui")
                || p.equals("com.vmdroid.hub") || Notification.CATEGORY_SERVICE.equals(n.category) || Notification.CATEGORY_PROGRESS.equals(n.category);
    }

    @Override public void onNotificationPosted(StatusBarNotification s) {
        if (skip(s)) return;
        Bundle x = s.getNotification().extras;
        CharSequence title = x.getCharSequence(Notification.EXTRA_TITLE), text = x.getCharSequence(Notification.EXTRA_BIG_TEXT);
        if (text == null) text = x.getCharSequence(Notification.EXTRA_TEXT);
        if (title == null && text == null) return;
        String app = s.getPackageName();
        try { PackageManager pm = getPackageManager(); app = pm.getApplicationLabel(pm.getApplicationInfo(s.getPackageName(), 0)).toString(); }
        catch (Exception ignored) {}
        try {
            final JSONObject o = new JSONObject().put("key", s.getKey()).put("pkg", s.getPackageName()).put("app", app)
                    .put("title", title == null ? "" : title.toString()).put("text", text == null ? "" : text.toString())
                    .put("when", s.getNotification().when);
            q.execute(() -> Api.post(this, "/notif", o));
        } catch (Exception ignored) {}
    }

    @Override public void onNotificationRemoved(StatusBarNotification s) {
        if (skip(s)) return;
        try {
            final JSONObject o = new JSONObject().put("key", s.getKey());
            q.execute(() -> Api.post(this, "/notif_rm", o));
        } catch (Exception ignored) {}
    }
}
