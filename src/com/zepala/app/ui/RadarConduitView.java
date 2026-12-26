package com.zepala.app.ui;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.LinearGradient;
import android.graphics.Paint;
import android.graphics.RectF;
import android.graphics.Shader;
import android.view.View;

/**
 * Dual-purpose hardware visualization:
 * - RADAR mode: clean sweeping concentric proximity rings with pulsing self node
 * - CONDUIT mode: physical device-to-device transfer pipe with encrypted packet
 *   capsules moving at velocity scaled logarithmically with real transfer speed
 */
public final class RadarConduitView extends View {

    public enum Mode { RADAR, CONDUIT }

    private final ThemePalette p;
    private final float density;
    private Mode mode = Mode.RADAR;

    private final Paint ringPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint sweepPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint nodePaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint nodeStroke = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint textPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint subPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint pipePaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint pktPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final RectF oval = new RectF();

    private float angleDeg = 0f;
    private float pulsePhase = 0f;
    private boolean active = true;
    private boolean isBluetooth = false;
    private boolean isSealed = false;
    private boolean isPaused = false;
    private double speedBps = 0;
    private String leftLabel = "You";
    private String rightLabel = "Pixel 9";
    private String badgeText = "5 GHz · 4 streams";
    private final float[] packetPos = {0f, 0.17f, 0.34f, 0.51f, 0.68f, 0.85f};

    public RadarConduitView(Context ctx, ThemePalette palette) {
        super(ctx);
        this.p = palette;
        this.density = ctx.getResources().getDisplayMetrics().density;

        ringPaint.setStyle(Paint.Style.STROKE);
        ringPaint.setStrokeWidth(1.2f * density);

        nodeStroke.setStyle(Paint.Style.STROKE);
        nodeStroke.setStrokeWidth(2f * density);

        textPaint.setTypeface(p.fontBold);
        textPaint.setTextAlign(Paint.Align.CENTER);
        textPaint.setTextSize(12f * density);

        subPaint.setTypeface(p.fontMono);
        subPaint.setTextAlign(Paint.Align.CENTER);
        subPaint.setTextSize(10.5f * density);

        pipePaint.setStyle(Paint.Style.STROKE);
        pipePaint.setStrokeCap(Paint.Cap.ROUND);
        pipePaint.setStrokeWidth(3f * density);
    }

    public void setMode(Mode mode) {
        this.mode = mode;
        invalidate();
    }

    public void setConduitState(String rightLabel, String badgeText, double speedBps, boolean isBluetooth, boolean isPaused, boolean isSealed) {
        this.rightLabel = rightLabel == null ? "Peer" : rightLabel;
        this.badgeText = badgeText == null ? "" : badgeText;
        this.speedBps = speedBps;
        this.isBluetooth = isBluetooth;
        this.isPaused = isPaused;
        this.isSealed = isSealed;
        invalidate();
    }

    public void setAnimating(boolean active) {
        this.active = active;
        if (active) invalidate();
    }

    @Override
    protected void onDraw(Canvas canvas) {
        if (mode == Mode.RADAR) {
            drawRadar(canvas);
        } else {
            drawConduit(canvas);
        }
        if (active) {
            postInvalidateOnAnimation();
        }
    }

    private void drawRadar(Canvas canvas) {
        float w = getWidth();
        float h = getHeight();
        float cx = w * 0.5f;
        float cy = h * 0.5f;
        float maxR = Math.min(w * 0.42f, h * 0.46f);

        angleDeg = (angleDeg + 1.6f) % 360f;
        pulsePhase = (pulsePhase + 0.02f) % 1f;

        // Concentric rings
        for (int i = 1; i <= 3; i++) {
            float r = maxR * (i / 3f);
            ringPaint.setColor(ThemePalette.withAlpha(i == 3 ? p.border : p.primary, i == 3 ? 190 : 75));
            canvas.drawCircle(cx, cy, r, ringPaint);
        }

        // Expanding sonar ring
        ringPaint.setColor(ThemePalette.withAlpha(p.success, (int) ((1f - pulsePhase) * 120)));
        canvas.drawCircle(cx, cy, 18f * density + pulsePhase * maxR * 0.85f, ringPaint);

        // Soft sweep wedge
        oval.set(cx - maxR, cy - maxR, cx + maxR, cy + maxR);
        sweepPaint.setStyle(Paint.Style.FILL);
        sweepPaint.setColor(ThemePalette.withAlpha(p.primary, 28));
        canvas.drawArc(oval, angleDeg, 58f, true, sweepPaint);

        // Signal crosshair ticks
        ringPaint.setColor(ThemePalette.withAlpha(p.border, 120));
        canvas.drawLine(cx - maxR, cy, cx + maxR, cy, ringPaint);
        canvas.drawLine(cx, cy - maxR, cx, cy + maxR, ringPaint);

        // Center self phone node
        nodePaint.setColor(p.primary);
        canvas.drawCircle(cx, cy, 20f * density, nodePaint);
        textPaint.setColor(p.onPrimary);
        canvas.drawText("YOU", cx, cy + 4.5f * density, textPaint);

        // Peer dots hinting active discovery
        drawPeerBlip(canvas, cx - maxR * 0.62f, cy - maxR * 0.34f, "P9", p.success);
        drawPeerBlip(canvas, cx + maxR * 0.56f, cy + maxR * 0.28f, "S25", p.primary);
        drawPeerBlip(canvas, cx + maxR * 0.68f, cy - maxR * 0.38f, "OP", p.warning);
    }

    private void drawPeerBlip(Canvas canvas, float x, float y, String tag, int col) {
        nodePaint.setColor(p.card);
        canvas.drawCircle(x, y, 14f * density, nodePaint);
        nodeStroke.setColor(col);
        canvas.drawCircle(x, y, 14f * density, nodeStroke);
        subPaint.setColor(p.text);
        canvas.drawText(tag, x, y + 3.8f * density, subPaint);
    }

    private void drawConduit(Canvas canvas) {
        float w = getWidth();
        float h = getHeight();
        float cy = h * 0.46f;
        float leftX = 36f * density;
        float rightX = w - 36f * density;
        float pw = 36f * density;
        float ph = 48f * density;

        int accent = isSealed ? p.success : (isBluetooth ? p.warning : p.primary);

        // Channel rail
        float startX = leftX + pw * 0.5f + 8f * density;
        float endX = rightX - pw * 0.5f - 8f * density;
        pipePaint.setShader(null);
        pipePaint.setColor(isSealed ? ThemePalette.withAlpha(p.success, 180) : p.border);
        canvas.drawLine(startX, cy, endX, cy, pipePaint);

        // Flowing speed-scaled encrypted packet capsules
        if (!isPaused && !isSealed && speedBps > 0) {
            float step = (float) Math.max(0.008, Math.min(0.028, Math.log1p(speedBps / 1024.0) / 420.0));
            for (int i = 0; i < packetPos.length; i++) {
                packetPos[i] = (packetPos[i] + step) % 1f;
                float t = packetPos[i];
                float px = startX + t * (endX - startX);
                float alpha = (float) Math.sin(t * Math.PI);
                pktPaint.setColor(ThemePalette.withAlpha(accent, (int) (alpha * 245)));
                float capW = (isBluetooth ? 8f : 14f) * density;
                float capH = 7f * density;
                oval.set(px - capW / 2f, cy - capH / 2f, px + capW / 2f, cy + capH / 2f);
                canvas.drawRoundRect(oval, 3.5f * density, 3.5f * density, pktPaint);
            }
        } else if (isSealed) {
            pipePaint.setShader(new LinearGradient(startX, cy, endX, cy, p.primary, p.success, Shader.TileMode.CLAMP));
            canvas.drawLine(startX, cy, endX, cy, pipePaint);
        }

        // Sender phone icon
        drawPhoneGlyph(canvas, leftX, cy, pw, ph, p.text, leftLabel);
        // Receiver phone icon
        drawPhoneGlyph(canvas, rightX, cy, pw, ph, accent, rightLabel);

        // Link badge under conduit
        subPaint.setColor(accent);
        canvas.drawText(badgeText, (startX + endX) * 0.5f, cy + 26f * density, subPaint);
    }

    private void drawPhoneGlyph(Canvas canvas, float cx, float cy, float pw, float ph, int strokeColor, String label) {
        oval.set(cx - pw / 2f, cy - ph / 2f, cx + pw / 2f, cy + ph / 2f);
        nodePaint.setColor(p.bg);
        canvas.drawRoundRect(oval, 9f * density, 9f * density, nodePaint);
        nodeStroke.setColor(strokeColor);
        canvas.drawRoundRect(oval, 9f * density, 9f * density, nodeStroke);

        // Screen bar inside phone
        nodePaint.setColor(ThemePalette.withAlpha(strokeColor, 40));
        oval.set(cx - pw * 0.30f, cy - ph * 0.30f, cx + pw * 0.30f, cy + ph * 0.16f);
        canvas.drawRoundRect(oval, 3f * density, 3f * density, nodePaint);

        // Bottom pill indicator
        nodePaint.setColor(strokeColor);
        oval.set(cx - 7f * density, cy + ph * 0.30f, cx + 7f * density, cy + ph * 0.36f);
        canvas.drawRoundRect(oval, 2f * density, 2f * density, nodePaint);

        textPaint.setColor(p.text);
        canvas.drawText(label, cx, cy + ph * 0.85f, textPaint);
    }
}
