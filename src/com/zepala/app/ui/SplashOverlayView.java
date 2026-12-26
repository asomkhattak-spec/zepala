package com.zepala.app.ui;

import android.animation.Animator;
import android.animation.AnimatorListenerAdapter;
import android.animation.ValueAnimator;
import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.PathMeasure;
import android.graphics.RectF;
import android.view.View;
import android.view.animation.DecelerateInterpolator;
import android.view.animation.OvershootInterpolator;

/**
 * Hardware-accelerated native launch splash overlay: draws the interlocking
 * Zepala transfer bolt, pulses a calm radio ring, lifts the brand wordmark,
 * and reveals the live Share screen smoothly in under 1 second.
 */
public final class SplashOverlayView extends View {

    private final ThemePalette p;
    private final Paint bgPaint = new Paint();
    private final Paint ringPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint tilePaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint strokeWhite = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint strokeCyan = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint titlePaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint subPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Path path1 = new Path();
    private final Path path2 = new Path();
    private final Path seg1 = new Path();
    private final Path seg2 = new Path();
    private final PathMeasure pm1 = new PathMeasure();
    private final PathMeasure pm2 = new PathMeasure();
    private final RectF tileRect = new RectF();

    private float drawProgress = 0f;
    private float textProgress = 0f;
    private float ringProgress = 0f;
    private float tileScale = 0.85f;
    private float density;

    public SplashOverlayView(Context ctx, ThemePalette palette) {
        super(ctx);
        this.p = palette;
        this.density = ctx.getResources().getDisplayMetrics().density;

        bgPaint.setColor(p.bg);
        tilePaint.setColor(p.iconBg);

        ringPaint.setStyle(Paint.Style.STROKE);
        ringPaint.setStrokeWidth(2f * density);
        ringPaint.setColor(p.primary);

        strokeWhite.setStyle(Paint.Style.STROKE);
        strokeWhite.setColor(0xFFFFFFFF);
        strokeWhite.setStrokeWidth(4.5f * density);
        strokeWhite.setStrokeCap(Paint.Cap.ROUND);
        strokeWhite.setStrokeJoin(Paint.Join.ROUND);

        strokeCyan.setStyle(Paint.Style.STROKE);
        strokeCyan.setColor(0xFF38BDF8);
        strokeCyan.setStrokeWidth(4.5f * density);
        strokeCyan.setStrokeCap(Paint.Cap.ROUND);
        strokeCyan.setStrokeJoin(Paint.Join.ROUND);

        titlePaint.setColor(p.text);
        titlePaint.setTypeface(p.fontBold);
        titlePaint.setTextSize(26f * density);
        titlePaint.setTextAlign(Paint.Align.CENTER);

        subPaint.setColor(p.textMuted);
        subPaint.setTypeface(p.fontMono);
        subPaint.setTextSize(12f * density);
        subPaint.setTextAlign(Paint.Align.CENTER);
    }

    public void playAndDismiss(Runnable onRevealStart) {
        setVisibility(VISIBLE);
        setAlpha(1f);
        setScaleX(1f);
        setScaleY(1f);
        drawProgress = 0f;
        textProgress = 0f;
        ringProgress = 0f;
        tileScale = 0.84f;

        ValueAnimator tileAnim = ValueAnimator.ofFloat(0.84f, 1f);
        tileAnim.setDuration(420);
        tileAnim.setInterpolator(new OvershootInterpolator(1.3f));
        tileAnim.addUpdateListener(a -> {
            tileScale = (float) a.getAnimatedValue();
            invalidate();
        });
        tileAnim.start();

        ValueAnimator drawAnim = ValueAnimator.ofFloat(0f, 1f);
        drawAnim.setDuration(540);
        drawAnim.setStartDelay(60);
        drawAnim.setInterpolator(new DecelerateInterpolator(2f));
        drawAnim.addUpdateListener(a -> {
            drawProgress = (float) a.getAnimatedValue();
            ringProgress = drawProgress;
            invalidate();
        });
        drawAnim.start();

        ValueAnimator textAnim = ValueAnimator.ofFloat(0f, 1f);
        textAnim.setDuration(380);
        textAnim.setStartDelay(220);
        textAnim.setInterpolator(new DecelerateInterpolator());
        textAnim.addUpdateListener(a -> {
            textProgress = (float) a.getAnimatedValue();
            invalidate();
        });
        textAnim.start();

        postDelayed(() -> {
            if (onRevealStart != null) onRevealStart.run();
            animate()
                    .alpha(0f)
                    .scaleX(1.04f)
                    .scaleY(1.04f)
                    .setDuration(340)
                    .setInterpolator(new DecelerateInterpolator())
                    .setListener(new AnimatorListenerAdapter() {
                        @Override
                        public void onAnimationEnd(Animator animation) {
                            setVisibility(GONE);
                            setListenerNull();
                        }
                    })
                    .start();
        }, 820);
    }

    private void setListenerNull() {
        animate().setListener(null);
    }

    @Override
    protected void onDraw(Canvas canvas) {
        int w = getWidth();
        int h = getHeight();
        canvas.drawRect(0, 0, w, h, bgPaint);

        float cx = w * 0.5f;
        float cy = h * 0.45f;
        float box = 76f * density;

        // Expanding calm radio ring behind logo
        if (ringProgress > 0f) {
            float r = (box * 0.58f) + ringProgress * 56f * density;
            ringPaint.setAlpha((int) ((1f - ringProgress) * 140));
            canvas.drawCircle(cx, cy, r, ringPaint);
        }

        // Rounded icon tile
        canvas.save();
        canvas.scale(tileScale, tileScale, cx, cy);
        tileRect.set(cx - box / 2f, cy - box / 2f, cx + box / 2f, cy + box / 2f);
        canvas.drawRoundRect(tileRect, 20f * density, 20f * density, tilePaint);

        // Interlocking transfer strokes
        path1.reset();
        path1.moveTo(cx - 17f * density, cy + 10f * density);
        path1.lineTo(cx + 12f * density, cy - 15f * density);
        path1.lineTo(cx - 11f * density, cy - 15f * density);
        pm1.setPath(path1, false);
        seg1.reset();
        pm1.getSegment(0f, pm1.getLength() * drawProgress, seg1, true);
        canvas.drawPath(seg1, strokeWhite);

        path2.reset();
        path2.moveTo(cx + 17f * density, cy - 10f * density);
        path2.lineTo(cx - 12f * density, cy + 15f * density);
        path2.lineTo(cx + 11f * density, cy + 15f * density);
        pm2.setPath(path2, false);
        seg2.reset();
        pm2.getSegment(0f, pm2.getLength() * drawProgress, seg2, true);
        canvas.drawPath(seg2, strokeCyan);
        canvas.restore();

        // Wordmark + subtitle rise
        if (textProgress > 0f) {
            float offsetY = (1f - textProgress) * 14f * density;
            int a = (int) (textProgress * 255);
            titlePaint.setAlpha(a);
            subPaint.setAlpha((int) (textProgress * 220));
            canvas.drawText("Zepala", cx, cy + box * 0.88f + offsetY, titlePaint);
            canvas.drawText("OFFLINE WI-FI & BLUETOOTH", cx, cy + box * 1.18f + offsetY, subPaint);
        }
    }
}
