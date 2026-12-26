package com.zepala.app.ui;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.LinearGradient;
import android.graphics.Paint;
import android.graphics.RectF;
import android.graphics.Shader;
import android.view.View;

/**
 * High-craft animated radial Link Purity Score gauge (0..100).
 * Combines jitter, retry ratio, RSSI, and goodput efficiency into a single
 * calm, confidence-building visual instrument.
 */
public final class PurityGaugeView extends View {

    private final ThemePalette p;
    private final Paint trackPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint arcPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint tickPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint valPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint labelPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final RectF oval = new RectF();
    private final float density;

    private float displayedScore = 96f;
    private float targetScore = 96f;
    private String statusText = "Pure Link";

    public PurityGaugeView(Context ctx, ThemePalette palette) {
        super(ctx);
        this.p = palette;
        this.density = ctx.getResources().getDisplayMetrics().density;

        trackPaint.setStyle(Paint.Style.STROKE);
        trackPaint.setStrokeCap(Paint.Cap.ROUND);
        trackPaint.setStrokeWidth(7f * density);
        trackPaint.setColor(ThemePalette.withAlpha(p.border, 190));

        arcPaint.setStyle(Paint.Style.STROKE);
        arcPaint.setStrokeCap(Paint.Cap.ROUND);
        arcPaint.setStrokeWidth(7f * density);

        tickPaint.setStyle(Paint.Style.STROKE);
        tickPaint.setStrokeWidth(1.2f * density);
        tickPaint.setColor(ThemePalette.withAlpha(p.textMuted, 80));

        valPaint.setColor(p.text);
        valPaint.setTypeface(p.fontBold);
        valPaint.setTextAlign(Paint.Align.CENTER);
        valPaint.setTextSize(20f * density);
        valPaint.setFontFeatureSettings("tnum");

        labelPaint.setTypeface(p.fontMedium);
        labelPaint.setTextAlign(Paint.Align.CENTER);
        labelPaint.setTextSize(10f * density);
    }

    public void setPurity(int score, String label) {
        this.targetScore = Math.max(0f, Math.min(100f, score));
        this.statusText = label == null ? "" : label;
        invalidate();
    }

    @Override
    protected void onDraw(Canvas canvas) {
        displayedScore += (targetScore - displayedScore) * 0.22f;
        if (Math.abs(targetScore - displayedScore) > 0.3f) {
            postInvalidateOnAnimation();
        } else {
            displayedScore = targetScore;
        }

        int w = getWidth();
        int h = getHeight();
        float cx = w * 0.5f;
        float cy = h * 0.5f;
        float r = Math.min(w, h) * 0.40f;

        // Subtle instrument ticks around perimeter
        for (int i = 0; i <= 20; i++) {
            double ang = Math.toRadians(135.0 + (270.0 * i / 20.0));
            float outer = r + 7f * density;
            float inner = r + (i % 5 == 0 ? 2.5f : 4.5f) * density;
            canvas.drawLine(
                    cx + (float) Math.cos(ang) * inner,
                    cy + (float) Math.sin(ang) * inner,
                    cx + (float) Math.cos(ang) * outer,
                    cy + (float) Math.sin(ang) * outer,
                    tickPaint
            );
        }

        oval.set(cx - r, cy - r, cx + r, cy + r);
        canvas.drawArc(oval, 135f, 270f, false, trackPaint);

        int accent = displayedScore >= 85 ? p.success : (displayedScore >= 60 ? p.primary : p.warning);
        arcPaint.setShader(new LinearGradient(cx - r, cy, cx + r, cy, ThemePalette.withAlpha(accent, 195), accent, Shader.TileMode.CLAMP));
        float sweep = 270f * (displayedScore / 100f);
        if (sweep > 0.5f) {
            canvas.drawArc(oval, 135f, sweep, false, arcPaint);
        }

        canvas.drawText(String.valueOf(Math.round(displayedScore)), cx, cy + 4f * density, valPaint);
        labelPaint.setColor(accent);
        canvas.drawText(statusText, cx, cy + 20f * density, labelPaint);
    }
}
