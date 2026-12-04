package com.vmdroid.nav;

import android.app.Activity;
import android.app.AlertDialog;
import android.widget.CheckBox;
import android.widget.LinearLayout;
import android.widget.RadioButton;
import android.widget.RadioGroup;
import android.widget.TextView;
import java.util.function.Consumer;

/**
 * App instances on the server: which Android user an app opens in, and whether it is pinned.
 * The server (navkeyd) does the work; this only asks the person and sends "LAUNCH <pkg> <mode> [pin]".
 *   normal    = the server's own Android user (their Google account), as before
 *   incognito = a throwaway profile made for this launch; navkeyd deletes it with all its data when the stream ends
 *   separate  = a kept second profile with its own data (e.g. a second account)
 * App-only pins the app (screen pinning) so Home/Recents cannot drop into the full Android desktop.
 */
final class Instances {
    static final String NORMAL = "normal", INCOGNITO = "incognito", SEPARATE = "separate";
    private Instances() {}

    /** The UDP command for one launch; old servers read only the package and open it normally. */
    static String command(String pkg, String mode, boolean pin) {
        String m = INCOGNITO.equals(mode) || SEPARATE.equals(mode) ? mode : NORMAL;
        return "LAUNCH " + pkg + " " + m + (pin ? " pin" : "");
    }

    /** Open pkg on the server in this mode (call off the UI thread, like Cfg.udp). */
    static void launch(String host, String pkg, String mode, boolean pin) { Cfg.udp(host, command(pkg, mode, pin)); }

    /** Same, with the {mode, pin} pair that choose() hands back. */
    static void launch(String host, String pkg, String[] pick) {
        launch(host, pkg, pick == null ? NORMAL : pick[0], pick != null && "1".equals(pick[1]));
    }

    /** Open it and wait until the app is in front on the server (so the stream never shows the desktop first). */
    static String launchAndWait(String host, String pkg, String[] pick) {
        String mode = pick == null ? NORMAL : pick[0];
        String r = Cfg.udpAsk(host, command(pkg, mode, pick != null && "1".equals(pick[1])), 15000);
        if (r == null) android.os.SystemClock.sleep(NORMAL.equals(mode) ? 600 : 2500);   // older server: no answer
        return r;
    }

    /**
     * Ask how to open this app: Normal / Incognito / Separate instance, plus the App-only switch.
     * onPick gets {mode, "1"|"0"} on Open, or null when the person backs out. App-only is remembered per app;
     * the mode always starts at Normal so nobody lands in an incognito or second account by accident.
     */
    static void choose(Activity a, String pkg, String name, Consumer<String[]> onPick) {
        float d = a.getResources().getDisplayMetrics().density;
        int pad = (int) (20 * d);
        LinearLayout col = new LinearLayout(a); col.setOrientation(LinearLayout.VERTICAL); col.setPadding(pad, (int) (8 * d), pad, 0);
        RadioGroup g = new RadioGroup(a);
        String[][] opts = {
                {NORMAL, "Normal", "Your usual apps and Google account"},
                {INCOGNITO, "Incognito", "Nothing is kept: everything is deleted when you quit"},
                {SEPARATE, "Separate instance", "Its own data that stays, e.g. a second account"}};
        for (int i = 0; i < opts.length; i++) {
            RadioButton r = new RadioButton(a); r.setId(1000 + i);
            r.setText(opts[i][1] + "\n" + opts[i][2]); r.setPadding(0, (int) (6 * d), 0, (int) (6 * d));
            g.addView(r);
        }
        g.check(1000);
        col.addView(g);
        CheckBox pin = new CheckBox(a);
        pin.setText("App only (no Android desktop)");
        pin.setChecked(Cfg.p(a).getBoolean("inst_pin_" + pkg, false));
        pin.setPadding(0, (int) (10 * d), 0, 0);
        col.addView(pin);
        TextView hint = new TextView(a); hint.setTextSize(12); hint.setAlpha(0.6f);
        hint.setText("Incognito and Separate are always app only: Home and Recents stay inside the app until you disconnect.");
        col.addView(hint);
        final boolean[] done = {false};
        AlertDialog dlg = new AlertDialog.Builder(a, android.R.style.Theme_DeviceDefault_Dialog_Alert).setTitle(name == null || name.isEmpty() ? "Open app" : "Open " + name).setView(col)
                .setPositiveButton("Open", (di, w) -> {
                    done[0] = true;
                    int i = Math.max(0, Math.min(opts.length - 1, g.getCheckedRadioButtonId() - 1000));
                    Cfg.p(a).edit().putBoolean("inst_pin_" + pkg, pin.isChecked()).apply();
                    onPick.accept(new String[]{opts[i][0], pin.isChecked() ? "1" : "0"});
                })
                .setNegativeButton("Cancel", null).create();
        dlg.setOnDismissListener(di -> { if (!done[0]) { done[0] = true; onPick.accept(null); } });
        dlg.show();
    }
}
