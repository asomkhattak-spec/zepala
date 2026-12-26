package com.zepala.app.ui;

import android.animation.ValueAnimator;
import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.PathMeasure;
import android.view.View;
import android.view.animation.DecelerateInterpolator;
import android.view.animation.OvershootInterpolator;

/**
 * Self-drawing verified emerald checkmark seal providing clear emotional closure
 * once SHA-256 verification succeeds on both devices.
 */
public final class SealCheckView extends View {

    private final Paint circlePaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint checkPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Path checkPath = new Path();
    private final Path drawnPath = new Path();
    private final PathMeasure pm = new PathMeasure();
    private final float density;

    private float progress = 1f;
    private float circleScale = 1f;

    public SealCheckView(Context ctx, ThemePalette p) {
        super(ctx);
        this.density = ctx.getResources().getDisplayMetrics().density;
        circlePaint.setColor(p.success);
        checkPaint.setStyle(Paint.Style.STROKE);
        checkPaint.setColor(0xFFFFFFFF);
        checkPaint.setStrokeWidth(3.2f * density);
        checkPaint.setStrokeCap(Paint.Cap.ROUND);
        checkPaint.setStrokeJoin(Paint.Join.ROUND);
    }

    public void play() {
        progress = 0f;
        circleScale = 0.65f;
        ValueAnimator scale = ValueAnimator.ofFloat(0.65f, 1f);
        scale.setDuration(380);
        scale.setInterpolator(new OvershootInterpolator(1.6f));
        scale.addUpdateListener(a -> {
            circleScale = (float) a.getAnimatedValue();
            invalidate();
        });
        scale.start();

        ValueAnimator draw = ValueAnimator.ofFloat(0f, 1f);
        draw.setDuration(420);
        draw.setStartDelay(120);
        draw.setInterpolator(new DecelerateInterpolator(2f));
        draw.addUpdateListener(a -> {
            progress = (float) a.getAnimatedValue();
            invalidate();
        });
        draw.start();
    }

    @Override
    protected void onDraw(Canvas canvas) {
        float cx = getWidth() * 0.5f;
        float cy = getHeight() * 0.5f;
        float r = Math.min(getWidth(), getHeight()) * 0.45f;

        canvas.save();
        canvas.scale(circleScale, circleScale, cx, cy);
        canvas.drawCircle(cx, cy, r, circlePaint);

        checkPath.reset();
        checkPath.moveTo(cx - r * 0.42f, cy + r * 0.02f);
        checkPath.lineTo(cx - r * 0.12f, cy + r * 0.34f);
        checkPath.lineTo(cx + r * 0.44f, cy - r * 0.28f);
        pm.setPath(checkPath, false);
        drawnPath.reset();
        pm.getSegment(0f, pm.getLength() * progress, drawnPath, true);
        canvas.drawPath(drawnPath, checkPaint);
        canvas.restore();
    }
}
