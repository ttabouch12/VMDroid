package com.vmdroid.nav;

import android.animation.ValueAnimator;
import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Matrix;
import android.graphics.Paint;
import android.graphics.RectF;
import android.graphics.SweepGradient;
import android.graphics.Typeface;
import android.view.View;
import android.view.animation.DecelerateInterpolator;
import android.view.animation.LinearInterpolator;

/** Speed-test gauge: a 270° ring that fills smoothly, a live number in the middle and a caption, drawn on a Canvas. */
final class UiGauge extends View {
    static final float START = 135f, SWEEP = 270f;
    final Paint track = new Paint(Paint.ANTI_ALIAS_FLAG), arc = new Paint(Paint.ANTI_ALIAS_FLAG), knob = new Paint(Paint.ANTI_ALIAS_FLAG),
            glow = new Paint(Paint.ANTI_ALIAS_FLAG), big = new Paint(Paint.ANTI_ALIAS_FLAG), small = new Paint(Paint.ANTI_ALIAS_FLAG),
            cap = new Paint(Paint.ANTI_ALIAS_FLAG);
    final RectF r = new RectF();
    int c1, c2; float frac, number; String unit = "", caption = "", text = "–"; boolean showNumber;
    float pulse; ValueAnimator fracAnim, numAnim, pulseAnim;

    UiGauge(Context c, int trackColor, int fg, int dim, int accent) {
        super(c);
        track.setStyle(Paint.Style.STROKE); track.setStrokeCap(Paint.Cap.ROUND); track.setColor(trackColor);
        arc.setStyle(Paint.Style.STROKE); arc.setStrokeCap(Paint.Cap.ROUND);
        glow.setStyle(Paint.Style.FILL); knob.setStyle(Paint.Style.FILL); knob.setColor(Color.WHITE);
        big.setColor(fg); big.setTextAlign(Paint.Align.CENTER); big.setTypeface(Typeface.create("sans-serif-light", Typeface.NORMAL));
        small.setColor(dim); small.setTextAlign(Paint.Align.CENTER);
        cap.setColor(accent); cap.setTextAlign(Paint.Align.CENTER); cap.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL)); cap.setLetterSpacing(0.1f);
        setColors(accent, Color.rgb(64, 214, 255));
    }

    void setColors(int a, int b) { c1 = a; c2 = b; arc.setShader(null); invalidate(); }

    /** Animate the ring to f (0..1). */
    void setFraction(float f, long ms) {
        if (fracAnim != null) fracAnim.cancel();
        fracAnim = ValueAnimator.ofFloat(frac, Math.max(0f, Math.min(1f, f))); fracAnim.setDuration(ms);
        fracAnim.setInterpolator(new DecelerateInterpolator());
        fracAnim.addUpdateListener(an -> { frac = (float) an.getAnimatedValue(); invalidate(); });
        fracAnim.start();
    }
    /** Animate the centre number to v. */
    void setNumber(float v, String unit, String caption) {
        this.unit = unit; this.caption = caption; showNumber = true;
        if (numAnim != null) numAnim.cancel();
        numAnim = ValueAnimator.ofFloat(number, v); numAnim.setDuration(350);
        numAnim.setInterpolator(new DecelerateInterpolator());
        numAnim.addUpdateListener(an -> { number = (float) an.getAnimatedValue(); invalidate(); });
        numAnim.start();
    }
    void setText(String t, String unit, String caption) { text = t; this.unit = unit; this.caption = caption; showNumber = false; invalidate(); }

    /** A soft pulsing glow at the ring's tip while something is being measured. */
    void setBusy(boolean on) {
        if (pulseAnim != null) { pulseAnim.cancel(); pulseAnim = null; }
        pulse = 0; invalidate();
        if (!on) return;
        pulseAnim = ValueAnimator.ofFloat(0f, 1f); pulseAnim.setDuration(900); pulseAnim.setRepeatCount(ValueAnimator.INFINITE);
        pulseAnim.setRepeatMode(ValueAnimator.REVERSE); pulseAnim.setInterpolator(new LinearInterpolator());
        pulseAnim.addUpdateListener(an -> { pulse = (float) an.getAnimatedValue(); invalidate(); });
        pulseAnim.start();
    }
    @Override protected void onDetachedFromWindow() {
        super.onDetachedFromWindow();
        if (pulseAnim != null) pulseAnim.cancel();
        if (fracAnim != null) fracAnim.cancel();
        if (numAnim != null) numAnim.cancel();
    }

    @Override protected void onMeasure(int w, int h) {
        int s = MeasureSpec.getSize(w);
        setMeasuredDimension(s, Math.round(s * 0.9f));
    }

    @Override protected void onDraw(Canvas c) {
        float w = getWidth(), size = Math.min(w, getHeight() / 0.9f), stroke = size * 0.075f;
        float cx = w / 2f, cy = size / 2f + stroke / 2f, rad = size / 2f - stroke * 1.2f;
        r.set(cx - rad, cy - rad, cx + rad, cy + rad);
        track.setStrokeWidth(stroke); arc.setStrokeWidth(stroke);
        if (arc.getShader() == null) {
            SweepGradient g = new SweepGradient(cx, cy, new int[]{c1, c2, c2}, new float[]{0f, SWEEP / 360f, 1f});
            Matrix mx = new Matrix(); mx.setRotate(START, cx, cy); g.setLocalMatrix(mx); arc.setShader(g);
        }
        c.drawArc(r, START, SWEEP, false, track);
        if (frac > 0.002f) {
            c.drawArc(r, START, SWEEP * frac, false, arc);
            double a = Math.toRadians(START + SWEEP * frac);
            float kx = cx + (float) Math.cos(a) * rad, ky = cy + (float) Math.sin(a) * rad;
            if (pulse > 0) { glow.setColor(Color.argb((int) (90 * (1 - pulse)), Color.red(c2), Color.green(c2), Color.blue(c2))); c.drawCircle(kx, ky, stroke * (0.7f + pulse * 0.9f), glow); }
            c.drawCircle(kx, ky, stroke * 0.28f, knob);
        }
        big.setTextSize(size * 0.22f); small.setTextSize(size * 0.065f); cap.setTextSize(size * 0.055f);
        String t = showNumber ? (number >= 100 || unit.equals("ms") ? String.valueOf(Math.round(number)) : String.format(java.util.Locale.US, "%.1f", number)) : text;
        c.drawText(t, cx, cy + size * 0.07f, big);
        c.drawText(unit, cx, cy + size * 0.16f, small);
        c.drawText(caption.toUpperCase(), cx, cy - size * 0.17f, cap);
    }
}
