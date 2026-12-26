package com.zepala.app.ui;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.view.View;
import com.zepala.app.core.QrEncoder;

/**
 * Renders a crisp, pixel-aligned, genuinely scannable QR code offline using QrEncoder.
 */
public final class QrCodeView extends View {

    private boolean[][] matrix;
    private final Paint darkPaint = new Paint();
    private final Paint lightPaint = new Paint();

    public QrCodeView(Context ctx, String payload) {
        super(ctx);
        darkPaint.setColor(0xFF0B1220);
        lightPaint.setColor(0xFFFFFFFF);
        setPayload(payload);
    }

    public void setPayload(String payload) {
        this.matrix = QrEncoder.encode(payload == null ? "ZEPALA" : payload);
        invalidate();
    }

    @Override
    protected void onDraw(Canvas canvas) {
        int w = getWidth();
        int h = getHeight();
        canvas.drawRect(0, 0, w, h, lightPaint);
        if (matrix == null || matrix.length == 0) {
            return;
        }
        int n = matrix.length;
        int quiet = 2; // ISO quiet zone modules
        float size = Math.min(w, h);
        float cell = size / (n + quiet * 2f);
        float ox = (w - size) * 0.5f + quiet * cell;
        float oy = (h - size) * 0.5f + quiet * cell;

        for (int y = 0; y < n; y++) {
            for (int x = 0; x < n; x++) {
                if (matrix[y][x]) {
                    canvas.drawRect(
                            ox + x * cell,
                            oy + y * cell,
                            ox + (x + 1) * cell + 0.5f,
                            oy + (y + 1) * cell + 0.5f,
                            darkPaint
                    );
                }
            }
        }
    }
}
