package com.zepala.app.ui;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.DashPathEffect;
import android.graphics.LinearGradient;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.Shader;
import android.view.View;
import com.zepala.app.core.TransferModels;
import java.util.ArrayList;
import java.util.List;

/**
 * Real-time smooth Bezier throughput spline with:
 * - Translucent +/- 1 sigma confidence ribbon
 * - Dashed raw socket rate line
 * - Crisp smoothed EWMA goodput curve + gradient area fill
 * - Labeled horizontal gridlines
 */
public final class SpeedSplineView extends View {

    private static final int MAX_POINTS = 48;

    private static final class Pt {
        final double raw;
        final double ewma;
        final double sigma;

        Pt(double raw, double ewma, double sigma) {
            this.raw = raw;
            this.ewma = ewma;
            this.sigma = sigma;
        }
    }

    private final ThemePalette p;
    private final List<Pt> points = new ArrayList<>();
    private final float density;

    private final Paint gridPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint axisPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint rawPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint bandPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint areaPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint linePaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint dotPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint dotHalo = new Paint(Paint.ANTI_ALIAS_FLAG);

    private boolean isBluetooth = false;
    private final Path linePath = new Path();
    private final Path areaPath = new Path();
    private final Path bandPath = new Path();
    private final Path rawPath = new Path();

    public SpeedSplineView(Context ctx, ThemePalette palette) {
        super(ctx);
        this.p = palette;
        this.density = ctx.getResources().getDisplayMetrics().density;

        gridPaint.setColor(p.border);
        gridPaint.setStrokeWidth(1f * density);

        axisPaint.setColor(p.textMuted);
        axisPaint.setTypeface(p.fontMono);
        axisPaint.setTextSize(10.5f * density);
        axisPaint.setTextAlign(Paint.Align.RIGHT);

        rawPaint.setStyle(Paint.Style.STROKE);
        rawPaint.setStrokeWidth(1.4f * density);
        rawPaint.setColor(ThemePalette.withAlpha(p.textMuted, 170));
        rawPaint.setPathEffect(new DashPathEffect(new float[]{5f * density, 4f * density}, 0f));

        bandPaint.setStyle(Paint.Style.FILL);
        areaPaint.setStyle(Paint.Style.FILL);

        linePaint.setStyle(Paint.Style.STROKE);
        linePaint.setStrokeWidth(2.6f * density);
        linePaint.setStrokeCap(Paint.Cap.ROUND);
        linePaint.setStrokeJoin(Paint.Join.ROUND);

        dotPaint.setStyle(Paint.Style.FILL);
        dotHalo.setStyle(Paint.Style.FILL);
    }

    public void clear(boolean btMode) {
        points.clear();
        this.isBluetooth = btMode;
        invalidate();
    }

    public void addSample(double rawBps, double ewmaBps, double sigmaBps, boolean btMode) {
        this.isBluetooth = btMode;
        double cappedSigma = Math.min(sigmaBps, ewmaBps * 0.45);
        points.add(new Pt(rawBps, ewmaBps, cappedSigma));
        if (points.size() > MAX_POINTS) {
            points.remove(0);
        }
        invalidate();
    }

    @Override
    protected void onDraw(Canvas canvas) {
        int w = getWidth();
        int h = getHeight();
        float padL = 54f * density;
        float padR = 10f * density;
        float padT = 10f * density;
        float padB = 18f * density;
        float cw = Math.max(10f, w - padL - padR);
        float ch = Math.max(10f, h - padT - padB);

        int accent = isBluetooth ? p.warning : p.primary;

        double maxV = isBluetooth ? 900.0 * 1024.0 : 12.0 * 1024.0 * 1024.0;
        for (Pt pt : points) {
            maxV = Math.max(maxV, Math.max(pt.raw, pt.ewma + pt.sigma));
        }
        maxV *= 1.15;

        // Horizontal gridlines & crisp monospace labels
        for (int i = 0; i <= 3; i++) {
            float frac = i / 3f;
            float y = padT + ch * (1f - frac);
            gridPaint.setAlpha(i == 0 ? 220 : 115);
            canvas.drawLine(padL, y, w - padR, y, gridPaint);

            double val = maxV * frac;
            String lbl = val >= 1024.0 * 1024.0
                    ? String.format(java.util.Locale.US, "%.0f MB", val / (1024.0 * 1024.0))
                    : String.format(java.util.Locale.US, "%.0f KB", val / 1024.0);
            canvas.drawText(lbl, padL - 7f * density, y + 3.5f * density, axisPaint);
        }

        if (points.size() < 2) {
            axisPaint.setTextAlign(Paint.Align.CENTER);
            canvas.drawText("Awaiting live samples…", padL + cw * 0.5f, padT + ch * 0.5f, axisPaint);
            axisPaint.setTextAlign(Paint.Align.RIGHT);
            return;
        }

        float denom = Math.max(1f, points.size() - 1f);
        bandPath.reset();
        areaPath.reset();
        linePath.reset();
        rawPath.reset();

        for (int i = 0; i < points.size(); i++) {
            Pt pt = points.get(i);
            float x = padL + (i / denom) * cw;
            float yHi = padT + ch * (1f - (float) Math.min(1.0, (pt.ewma + pt.sigma) / maxV));
            float yEw = padT + ch * (1f - (float) Math.min(1.0, pt.ewma / maxV));
            float yRaw = padT + ch * (1f - (float) Math.min(1.0, pt.raw / maxV));

            if (i == 0) {
                bandPath.moveTo(x, yHi);
                areaPath.moveTo(x, padT + ch);
                areaPath.lineTo(x, yEw);
                linePath.moveTo(x, yEw);
                rawPath.moveTo(x, yRaw);
            } else {
                Pt prev = points.get(i - 1);
                float px = padL + ((i - 1) / denom) * cw;
                float pEw = padT + ch * (1f - (float) Math.min(1.0, prev.ewma / maxV));
                float mx = (px + x) * 0.5f;
                bandPath.lineTo(x, yHi);
                areaPath.cubicTo(mx, pEw, mx, yEw, x, yEw);
                linePath.cubicTo(mx, pEw, mx, yEw, x, yEw);
                rawPath.lineTo(x, yRaw);
            }
        }

        for (int i = points.size() - 1; i >= 0; i--) {
            Pt pt = points.get(i);
            float x = padL + (i / denom) * cw;
            float yLo = padT + ch * (1f - (float) Math.min(1.0, Math.max(0.0, pt.ewma - pt.sigma) / maxV));
            bandPath.lineTo(x, yLo);
        }
        bandPath.close();

        float lastX = padL + cw;
        areaPath.lineTo(lastX, padT + ch);
        areaPath.close();

        areaPaint.setShader(new LinearGradient(0, padT, 0, padT + ch,
                ThemePalette.withAlpha(accent, 68),
                ThemePalette.withAlpha(accent, 4),
                Shader.TileMode.CLAMP));
        canvas.drawPath(areaPath, areaPaint);

        bandPaint.setColor(ThemePalette.withAlpha(accent, 34));
        canvas.drawPath(bandPath, bandPaint);

        canvas.drawPath(rawPath, rawPaint);

        linePaint.setColor(accent);
        canvas.drawPath(linePath, linePaint);

        // Latest sample glowing anchor dot
        Pt last = points.get(points.size() - 1);
        float ly = padT + ch * (1f - (float) Math.min(1.0, last.ewma / maxV));
        dotHalo.setColor(ThemePalette.withAlpha(accent, 65));
        canvas.drawCircle(lastX, ly, 7f * density, dotHalo);
        dotPaint.setColor(accent);
        canvas.drawCircle(lastX, ly, 3.6f * density, dotPaint);

        // Bottom caption
        axisPaint.setTextAlign(Paint.Align.RIGHT);
        canvas.drawText("Last 12s · " + TransferModels.formatRate(last.ewma), w - padR, h - 3f * density, axisPaint);
    }
}
