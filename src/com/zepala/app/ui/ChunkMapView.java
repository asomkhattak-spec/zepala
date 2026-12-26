package com.zepala.app.ui;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.RectF;
import android.view.View;
import com.zepala.app.core.TransferModels.BlockState;
import java.util.Arrays;

/**
 * 60-block CRC32C integrity verification grid (15 x 4).
 * Shows real progress turning solid per chunk across Wi-Fi (cobalt),
 * Bluetooth fallback (amber), and final SHA-256 emerald seal wave.
 */
public final class ChunkMapView extends View {

    public static final int TOTAL_BLOCKS = 60;
    private static final int COLS = 15;
    private static final int ROWS = 4;

    private final ThemePalette p;
    private final BlockState[] states = new BlockState[TOTAL_BLOCKS];
    private final Paint cellPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint strokePaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final RectF rect = new RectF();
    private final float density;

    public ChunkMapView(Context ctx, ThemePalette palette) {
        super(ctx);
        this.p = palette;
        this.density = ctx.getResources().getDisplayMetrics().density;
        Arrays.fill(states, BlockState.QUEUED);
        strokePaint.setStyle(Paint.Style.STROKE);
        strokePaint.setStrokeWidth(1f * density);
    }

    public void reset() {
        Arrays.fill(states, BlockState.QUEUED);
        invalidate();
    }

    public void setBlockState(int index, BlockState state) {
        if (index >= 0 && index < TOTAL_BLOCKS) {
            states[index] = state;
            invalidate();
        }
    }

    public void updateProgress(int ackedCount, int sentCount, boolean isBluetooth) {
        for (int i = 0; i < TOTAL_BLOCKS; i++) {
            if (i < ackedCount) {
                if (states[i] != BlockState.VERIFIED_WIFI && states[i] != BlockState.VERIFIED_BT && states[i] != BlockState.SEALED) {
                    states[i] = isBluetooth ? BlockState.VERIFIED_BT : BlockState.VERIFIED_WIFI;
                }
            } else if (i < sentCount) {
                states[i] = BlockState.IN_FLIGHT;
            } else if (states[i] != BlockState.VERIFIED_WIFI && states[i] != BlockState.VERIFIED_BT && states[i] != BlockState.SEALED) {
                states[i] = BlockState.QUEUED;
            }
        }
        invalidate();
    }

    public int countVerified() {
        int c = 0;
        for (BlockState s : states) {
            if (s == BlockState.VERIFIED_WIFI || s == BlockState.VERIFIED_BT || s == BlockState.SEALED) {
                c++;
            }
        }
        return c;
    }

    @Override
    protected void onDraw(Canvas canvas) {
        float w = getWidth();
        float h = getHeight();
        float gap = 3.5f * density;
        float cw = (w - gap * (COLS - 1)) / COLS;
        float ch = (h - gap * (ROWS - 1)) / ROWS;
        float r = 3f * density;

        for (int row = 0; row < ROWS; row++) {
            for (int col = 0; col < COLS; col++) {
                int idx = row * COLS + col;
                float x = col * (cw + gap);
                float y = row * (ch + gap);
                rect.set(x, y, x + cw, y + ch);

                BlockState st = states[idx];
                int fill;
                int stroke;
                switch (st) {
                    case IN_FLIGHT:
                        fill = ThemePalette.withAlpha(p.primary, 92);
                        stroke = ThemePalette.withAlpha(p.primary, 190);
                        break;
                    case VERIFIED_WIFI:
                        fill = p.primary;
                        stroke = p.primary;
                        break;
                    case VERIFIED_BT:
                        fill = p.warning;
                        stroke = p.warning;
                        break;
                    case SEALED:
                        fill = p.success;
                        stroke = p.success;
                        break;
                    default:
                        fill = p.bg;
                        stroke = p.border;
                        break;
                }
                cellPaint.setColor(fill);
                canvas.drawRoundRect(rect, r, r, cellPaint);
                strokePaint.setColor(stroke);
                canvas.drawRoundRect(rect, r, r, strokePaint);
            }
        }
    }
}
