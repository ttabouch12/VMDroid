package com.vmdroid.nav;

import android.app.PendingIntent;
import android.appwidget.AppWidgetManager;
import android.appwidget.AppWidgetProvider;
import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.widget.RemoteViews;

/** Home-screen widget: server status, "Open Android", and Wake-on-LAN. */
public class ServerWidget extends AppWidgetProvider {
    static final String WAKE = "com.vmdroid.nav.WAKE";

    @Override public void onUpdate(Context c, AppWidgetManager m, int[] ids) { update(c); }

    @Override public void onReceive(Context c, Intent i) {
        super.onReceive(c, i);
        if (WAKE.equals(i.getAction())) {
            final PendingResult pr = goAsync();
            new Thread(() -> { Cfg.wake(c); pr.finish(); }).start();
            android.widget.Toast.makeText(c, "Wake signal sent to the server", android.widget.Toast.LENGTH_SHORT).show();
        }
    }

    static void update(Context c) {
        AppWidgetManager m = AppWidgetManager.getInstance(c);
        int[] ids = m.getAppWidgetIds(new ComponentName(c, ServerWidget.class));
        if (ids.length == 0) return;
        // resources looked up by name so the same code works standalone and inside the merged app
        android.content.res.Resources r = c.getResources(); String pk = c.getPackageName();
        int layout = r.getIdentifier("vmd_widget", "layout", pk), idStatus = r.getIdentifier("vmd_status", "id", pk),
                idOpen = r.getIdentifier("vmd_open", "id", pk), idTitle = r.getIdentifier("vmd_title", "id", pk), idWake = r.getIdentifier("vmd_wake", "id", pk);
        RemoteViews v = new RemoteViews(pk, layout);
        String st;
        if (Cfg.host(c).isEmpty()) st = "Open VMDroid to set up";
        else if (LinkService.connected) st = "Server online" + (LinkService.rtt >= 0 ? " · " + LinkService.rtt + " ms" : "")
                + (LinkService.liveHost != null && LinkService.liveHost.startsWith("100.") ? " · away (Tailscale)" : "");
        else st = "Server not reachable";
        v.setTextViewText(idStatus, st);
        Intent open = new Intent("com.vmdroid.nav.LAUNCH").setClass(c, Launch.class).putExtra("pkg", "").addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
        v.setOnClickPendingIntent(idOpen, PendingIntent.getActivity(c, 7, open, PendingIntent.FLAG_IMMUTABLE | PendingIntent.FLAG_UPDATE_CURRENT));
        v.setOnClickPendingIntent(idTitle, PendingIntent.getActivity(c, 8, new Intent(c, Main.class), PendingIntent.FLAG_IMMUTABLE));
        v.setOnClickPendingIntent(idWake, PendingIntent.getBroadcast(c, 9, new Intent(WAKE).setClass(c, ServerWidget.class), PendingIntent.FLAG_IMMUTABLE));
        m.updateAppWidget(ids, v);
    }
}
