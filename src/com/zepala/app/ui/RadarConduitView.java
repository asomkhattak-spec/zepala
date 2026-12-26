package com.zepala.app.ui;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.LinearGradient;
import android.graphics.Paint;
import android.graphics.RectF;
import android.graphics.Shader;
import android.view.View;
import com.zepala.app.core.TransferModels.PeerDevice;
import com.zepala.app.core.TransferModels.TransportType;
import java.util.ArrayList;
import java.util.List;

/**
 * Dual-purpose REAL hardware visualization:
 * - RADAR mode: live proximity sweep rendering ONLY actual discovered devices
 *   (positioned deterministically from address hash & scaled radius from real RSSI dBm).
 *   Zero hardcoded fake blips!
 * - CONDUIT mode: physical device-to-device transfer pipe with encrypted packet
 *   capsules moving at velocity scaled logarithmically with real transfer speed.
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
    private boolean isScanning = false;
    private boolean isBluetooth = false;
    private boolean isSealed = false;
    private boolean isPaused = false;
    private double speedBps = 0;
    private String leftLabel = "YOU";
    private String rightLabel = "PEER";
    private String badgeText = "";
    private String selectedPeerId = "";
    private final List<PeerDevice> realPeers = new ArrayList<>();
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
        textPaint.setTextSize(11f * density);

        subPaint.setTypeface(p.fontMono);
        subPaint.setTextAlign(Paint.Align.CENTER);
        subPaint.setTextSize(9.5f * density);

        pipePaint.setStyle(Paint.Style.STROKE);
        pipePaint.setStrokeCap(Paint.Cap.ROUND);
        pipePaint.setStrokeWidth(3f * density);
    }

    public void setMode(Mode mode) {
        this.mode = mode;
        invalidate();
    }

    public void setRealPeers(List<PeerDevice> peers, String selectedId, boolean scanning) {
        this.realPeers.clear();
        if (peers != null) {
            this.realPeers.addAll(peers);
        }
        this.selectedPeerId = selectedId == null ? "" : selectedId;
        this.isScanning = scanning;
        invalidate();
    }

    public void setConduitState(String rightLabel, String badgeText, double speedBps, boolean isBluetooth, boolean isPaused, boolean isSealed) {
        this.rightLabel = rightLabel == null ? "PEER" : rightLabel;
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

        if (isScanning) {
            angleDeg = (angleDeg + 2.2f) % 360f;
            pulsePhase = (pulsePhase + 0.022f) % 1f;
        }

        // Concentric rings
        for (int i = 1; i <= 3; i++) {
            float r = maxR * (i / 3f);
            ringPaint.setColor(ThemePalette.withAlpha(i == 3 ? p.border : p.primary, i == 3 ? 190 : 75));
            canvas.drawCircle(cx, cy, r, ringPaint);
        }

        if (isScanning) {
            // Live expanding sonar ring while real radios scan
            ringPaint.setColor(ThemePalette.withAlpha(p.success, (int) ((1f - pulsePhase) * 145)));
            canvas.drawCircle(cx, cy, 18f * density + pulsePhase * maxR * 0.85f, ringPaint);

            // Live radar sweep arc
            oval.set(cx - maxR, cy - maxR, cx + maxR, cy + maxR);
            sweepPaint.setStyle(Paint.Style.FILL);
            sweepPaint.setColor(ThemePalette.withAlpha(p.primary, 32));
            canvas.drawArc(oval, angleDeg, 62f, true, sweepPaint);
        }

        // Crosshairs
        ringPaint.setColor(ThemePalette.withAlpha(p.border, 120));
        canvas.drawLine(cx - maxR, cy, cx + maxR, cy, ringPaint);
        canvas.drawLine(cx, cy - maxR, cx, cy + maxR, ringPaint);

        // Center self phone node
        nodePaint.setColor(p.primary);
        canvas.drawCircle(cx, cy, 19f * density, nodePaint);
        textPaint.setColor(p.onPrimary);
        canvas.drawText("YOU", cx, cy + 4f * density, textPaint);

        // Draw ONLY real discovered peers!
        if (realPeers.isEmpty()) {
            subPaint.setColor(p.textMuted);
            String msg = isScanning ? "Listening on Wi-Fi & Bluetooth…" : "No devices found · Tap Scan";
            canvas.drawText(msg, cx, h - 6f * density, subPaint);
        } else {
            int maxDraw = Math.min(realPeers.size(), 10);
            for (int i = 0; i < maxDraw; i++) {
                PeerDevice pd = realPeers.get(i);
                int hash = Math.abs(pd.id.hashCode());
                double angle = ((hash % 360) * Math.PI / 180.0);
                // Scale radius inversely with signal strength (-35 dBm close, -95 dBm outer ring)
                float normDist = Math.max(0.32f, Math.min(0.92f, (-pd.rssiDbm - 30f) / 65f));
                float px = cx + (float) Math.cos(angle) * (maxR * normDist);
                float py = cy + (float) Math.sin(angle) * (maxR * normDist);

                int ringCol = pd.transport == TransportType.BLUETOOTH_RFCOMM
                        ? p.warning
                        : (pd.transport == TransportType.LOCAL_HOTSPOT ? p.success : p.primary);
                boolean isSel = pd.id.equals(selectedPeerId);
                String tag = pd.name.length() >= 2 ? pd.name.substring(0, 2).toUpperCase() : pd.name.toUpperCase();

                nodePaint.setColor(isSel ? ThemePalette.withAlpha(ringCol, 55) : p.card);
                canvas.drawCircle(px, py, (isSel ? 16f : 13.5f) * density, nodePaint);
                nodeStroke.setColor(ringCol);
                nodeStroke.setStrokeWidth((isSel ? 2.6f : 1.8f) * density);
                canvas.drawCircle(px, py, (isSel ? 16f : 13.5f) * density, nodeStroke);
                subPaint.setColor(p.text);
                canvas.drawText(tag, px, py + 3.5f * density, subPaint);
            }
        }
    }

    private void drawConduit(Canvas canvas) {
        float w = getWidth();
        float h = getHeight();
        float cy = h * 0.45f;
        float leftX = 36f * density;
        float rightX = w - 36f * density;
        float pw = 36f * density;
        float ph = 48f * density;

        int accent = isSealed ? p.success : (isBluetooth ? p.warning : p.primary);

        float startX = leftX + pw * 0.5f + 8f * density;
        float endX = rightX - pw * 0.5f - 8f * density;
        pipePaint.setShader(null);
        pipePaint.setColor(isSealed ? ThemePalette.withAlpha(p.success, 180) : p.border);
        canvas.drawLine(startX, cy, endX, cy, pipePaint);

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

        drawPhoneGlyph(canvas, leftX, cy, pw, ph, p.text, leftLabel);
        drawPhoneGlyph(canvas, rightX, cy, pw, ph, accent, rightLabel);

        subPaint.setColor(accent);
        canvas.drawText(badgeText, (startX + endX) * 0.5f, cy + 25f * density, subPaint);
    }

    private void drawPhoneGlyph(Canvas canvas, float cx, float cy, float pw, float ph, int strokeColor, String label) {
        oval.set(cx - pw / 2f, cy - ph / 2f, cx + pw / 2f, cy + ph / 2f);
        nodePaint.setColor(p.bg);
        canvas.drawRoundRect(oval, 9f * density, 9f * density, nodePaint);
        nodeStroke.setColor(strokeColor);
        nodeStroke.setStrokeWidth(2f * density);
        canvas.drawRoundRect(oval, 9f * density, 9f * density, nodeStroke);

        nodePaint.setColor(ThemePalette.withAlpha(strokeColor, 40));
        oval.set(cx - pw * 0.30f, cy - ph * 0.30f, cx + pw * 0.30f, cy + ph * 0.16f);
        canvas.drawRoundRect(oval, 3f * density, 3f * density, nodePaint);

        nodePaint.setColor(strokeColor);
        oval.set(cx - 7f * density, cy + ph * 0.30f, cx + 7f * density, cy + ph * 0.36f);
        canvas.drawRoundRect(oval, 2f * density, 2f * density, nodePaint);

        textPaint.setColor(p.text);
        canvas.drawText(label, cx, cy + ph * 0.85f, textPaint);
    }
}
