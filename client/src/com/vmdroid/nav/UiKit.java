package com.vmdroid.nav;

import android.animation.ValueAnimator;
import android.app.Dialog;
import android.content.Context;
import android.content.res.ColorStateList;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.RectF;
import android.graphics.Typeface;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.RippleDrawable;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.view.Window;
import android.view.WindowManager;
import android.view.animation.DecelerateInterpolator;
import android.widget.LinearLayout;
import android.widget.TextView;

/** Small shared UI pieces for Main's screens: ripples, status dots, fade-ins, inline expand/collapse, full-screen sheets. */
final class UiKit {
    private UiKit() {}

    static final int GREEN = Color.rgb(52, 199, 89), AMBER = Color.rgb(255, 159, 10), RED = Color.rgb(255, 69, 58);

    static GradientDrawable rounded(int color, float radius) {
        GradientDrawable g = new GradientDrawable(); g.setColor(color); g.setCornerRadius(radius); return g;
    }
    static GradientDrawable oval(int color) {
        GradientDrawable g = new GradientDrawable(); g.setShape(GradientDrawable.OVAL); g.setColor(color); return g;
    }
    /** Touch feedback: a ripple clipped to a rounded shape, optionally over a solid base colour. */
    static Drawable ripple(int base, float radius, int rippleColor) {
        Drawable content = Color.alpha(base) == 0 ? null : rounded(base, radius);
        return new RippleDrawable(ColorStateList.valueOf(rippleColor), content, rounded(Color.WHITE, radius));
    }
    static int rippleColor(Main m) { return Color.argb(m.dark ? 60 : 36, 92, 140, 255); }

    /** A coloured status dot. */
    static View dot(Context c, int color, int sizePx) {
        View v = new View(c); v.setBackground(oval(color));
        LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(sizePx, sizePx); p.setMargins(0, 0, sizePx, 0); v.setLayoutParams(p);
        return v;
    }

    /** Subtle staggered fade + slide in (index = position in the list). */
    static void fadeIn(View v, int index) {
        v.setAlpha(0f); v.setTranslationY(v.getResources().getDisplayMetrics().density * 14);
        v.animate().alpha(1f).translationY(0).setStartDelay(Math.min(index, 12) * 40L).setDuration(280)
                .setInterpolator(new DecelerateInterpolator(1.6f)).start();
    }
    static void fadeInChildren(ViewGroup g) { for (int i = 0; i < g.getChildCount(); i++) fadeIn(g.getChildAt(i), i); }

    /** Inline expand: grows the view from 0 to its natural height. */
    static void expand(View v) {
        View parent = (View) v.getParent();
        int w = parent.getWidth() - parent.getPaddingLeft() - parent.getPaddingRight();
        v.measure(View.MeasureSpec.makeMeasureSpec(Math.max(w, 1), View.MeasureSpec.EXACTLY), View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED));
        final int target = v.getMeasuredHeight();
        v.getLayoutParams().height = 0; v.setAlpha(0f); v.setVisibility(View.VISIBLE); v.requestLayout();
        ValueAnimator a = ValueAnimator.ofInt(0, target); a.setDuration(220); a.setInterpolator(new DecelerateInterpolator());
        a.addUpdateListener(an -> {
            float f = an.getAnimatedFraction();
            v.getLayoutParams().height = f >= 1f ? ViewGroup.LayoutParams.WRAP_CONTENT : (int) an.getAnimatedValue();
            v.setAlpha(f); v.requestLayout();
        });
        a.start();
    }
    static void collapse(View v) {
        final int from = v.getHeight();
        ValueAnimator a = ValueAnimator.ofInt(from, 0); a.setDuration(180); a.setInterpolator(new DecelerateInterpolator());
        a.addUpdateListener(an -> {
            float f = an.getAnimatedFraction();
            if (f >= 1f) { v.setVisibility(View.GONE); v.getLayoutParams().height = ViewGroup.LayoutParams.WRAP_CONTENT; }
            else v.getLayoutParams().height = (int) an.getAnimatedValue();
            v.setAlpha(1f - f); v.requestLayout();
        });
        a.start();
    }

    /** Thin rounded progress bar that animates to its value. */
    static final class Bar extends View {
        final Paint track = new Paint(Paint.ANTI_ALIAS_FLAG), fill = new Paint(Paint.ANTI_ALIAS_FLAG);
        final RectF r = new RectF(); float shown;
        Bar(Context c, int trackColor) { super(c); track.setColor(trackColor); }
        void set(float frac, int color) {
            fill.setColor(color);
            ValueAnimator a = ValueAnimator.ofFloat(shown, Math.max(0f, Math.min(1f, frac))); a.setDuration(700);
            a.setInterpolator(new DecelerateInterpolator(1.5f));
            a.addUpdateListener(an -> { shown = (float) an.getAnimatedValue(); invalidate(); });
            a.start();
        }
        @Override protected void onDraw(Canvas c) {
            float h = getHeight(), rad = h / 2f;
            r.set(0, 0, getWidth(), h); c.drawRoundRect(r, rad, rad, track);
            if (shown > 0) { r.set(0, 0, Math.max(h, getWidth() * shown), h); c.drawRoundRect(r, rad, rad, fill); }
        }
    }

    /** A full-screen sheet in the app's colours: header with close button, title and actions, then the body. */
    static Dialog sheet(Main m, String title, View body, View... actions) {
        Dialog d = new Dialog(m, android.R.style.Theme_DeviceDefault_NoActionBar);
        LinearLayout root = new LinearLayout(m); root.setOrientation(LinearLayout.VERTICAL); root.setBackgroundColor(m.bg);
        LinearLayout head = new LinearLayout(m); head.setGravity(Gravity.CENTER_VERTICAL); head.setPadding(m.dp(8), m.dp(8), m.dp(12), m.dp(8));
        head.setBackgroundColor(m.card);
        TextView close = iconButton(m, "✕"); close.setOnClickListener(v -> d.dismiss()); head.addView(close);
        TextView t = m.label(title, 19, m.fg); t.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL)); t.setPadding(m.dp(6), 0, 0, 0);
        t.setSingleLine(); t.setEllipsize(android.text.TextUtils.TruncateAt.END);
        head.addView(t, new LinearLayout.LayoutParams(0, -2, 1));
        for (View a : actions) head.addView(a);
        root.addView(head, new LinearLayout.LayoutParams(-1, -2));
        root.addView(body, new LinearLayout.LayoutParams(-1, 0, 1));
        d.setContentView(root);
        Window w = d.getWindow();
        if (w != null) {
            w.setLayout(-1, -1); w.setStatusBarColor(m.card); w.setNavigationBarColor(m.bg);
            w.setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE | WindowManager.LayoutParams.SOFT_INPUT_STATE_HIDDEN);
            if (!m.dark) w.getDecorView().setSystemUiVisibility(View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR | View.SYSTEM_UI_FLAG_LIGHT_NAVIGATION_BAR);
        }
        root.setAlpha(0f); root.setTranslationY(m.dp(28));
        d.setOnShowListener(x -> root.animate().alpha(1f).translationY(0).setDuration(240).setInterpolator(new DecelerateInterpolator(1.6f)).start());
        d.show();
        return d;
    }

    /** Stat tile: small caps caption, big value, optional sub line; tile colour background. */
    static LinearLayout tile(Main m, String caption, String value, String sub, int valueColor) {
        LinearLayout t = new LinearLayout(m); t.setOrientation(LinearLayout.VERTICAL); t.setPadding(m.dp(14), m.dp(12), m.dp(14), m.dp(12));
        t.setBackground(rounded(m.tileC, m.dp(16)));
        TextView c = m.label(caption.toUpperCase(), 11, m.dim); c.setLetterSpacing(0.08f); t.addView(c);
        TextView v = m.label(value, 22, valueColor); v.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL)); v.setPadding(0, m.dp(4), 0, 0);
        v.setSingleLine(); v.setEllipsize(android.text.TextUtils.TruncateAt.END); t.addView(v);
        if (sub != null && !sub.isEmpty()) { TextView s = m.label(sub, 12, m.dim); s.setSingleLine(); s.setEllipsize(android.text.TextUtils.TruncateAt.END); t.addView(s); }
        return t;
    }
    /** Lay tiles out side by side with even widths. */
    static LinearLayout tileRow(Main m, View... tiles) {
        LinearLayout r = new LinearLayout(m);
        for (int i = 0; i < tiles.length; i++) {
            LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(0, -1, 1); p.setMargins(i == 0 ? 0 : m.dp(5), 0, i == tiles.length - 1 ? 0 : m.dp(5), 0);
            r.addView(tiles[i], p);
        }
        return r;
    }

    /** Round header button with a text glyph. */
    static TextView iconButton(Main m, String glyph) {
        TextView b = m.label(glyph, 20, m.fg); b.setGravity(Gravity.CENTER);
        b.setBackground(ripple(Color.TRANSPARENT, m.dp(22), rippleColor(m))); b.setClickable(true);
        b.setLayoutParams(new LinearLayout.LayoutParams(m.dp(44), m.dp(44)));
        return b;
    }
    /** Small pill text button for headers. */
    static TextView pill(Main m, String text) {
        TextView b = m.label(text, 14, m.accent); b.setGravity(Gravity.CENTER); b.setPadding(m.dp(14), m.dp(8), m.dp(14), m.dp(8));
        b.setBackground(ripple(Color.argb(m.dark ? 40 : 24, 92, 140, 255), m.dp(18), rippleColor(m))); b.setClickable(true);
        LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(-2, -2); p.setMargins(m.dp(6), 0, 0, 0); b.setLayoutParams(p);
        return b;
    }
}
