package com.zepala.app.ui;

import android.content.Context;
import android.content.res.Configuration;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.util.TypedValue;
import com.zepala.app.R;

/**
 * Semantic Day/Night palette + density helpers + rounded card drawable builders
 * for crisp architectural native Android UI without external libraries.
 */
public final class ThemePalette {

    public final int bg;
    public final int card;
    public final int surfaceAlt;
    public final int border;
    public final int text;
    public final int textMuted;
    public final int primary;
    public final int primarySoft;
    public final int onPrimary;
    public final int success;
    public final int successSoft;
    public final int warning;
    public final int warningSoft;
    public final int iconBg;
    public final boolean isDark;

    public final Typeface fontBold = Typeface.create("sans-serif-medium", Typeface.BOLD);
    public final Typeface fontMedium = Typeface.create("sans-serif-medium", Typeface.NORMAL);
    public final Typeface fontRegular = Typeface.create("sans-serif", Typeface.NORMAL);
    public final Typeface fontMono = Typeface.MONOSPACE;

    public ThemePalette(Context ctx) {
        this.bg = ctx.getColor(R.color.zep_bg);
        this.card = ctx.getColor(R.color.zep_card);
        this.surfaceAlt = ctx.getColor(R.color.zep_surface_alt);
        this.border = ctx.getColor(R.color.zep_border);
        this.text = ctx.getColor(R.color.zep_text);
        this.textMuted = ctx.getColor(R.color.zep_text_muted);
        this.primary = ctx.getColor(R.color.zep_primary);
        this.primarySoft = ctx.getColor(R.color.zep_primary_soft);
        this.onPrimary = ctx.getColor(R.color.zep_on_primary);
        this.success = ctx.getColor(R.color.zep_success);
        this.successSoft = ctx.getColor(R.color.zep_success_soft);
        this.warning = ctx.getColor(R.color.zep_warning);
        this.warningSoft = ctx.getColor(R.color.zep_warning_soft);
        this.iconBg = ctx.getColor(R.color.zep_icon_bg);
        int night = ctx.getResources().getConfiguration().uiMode & Configuration.UI_MODE_NIGHT_MASK;
        this.isDark = night == Configuration.UI_MODE_NIGHT_YES;
    }

    public int dp(Context ctx, float value) {
        return Math.round(TypedValue.applyDimension(
                TypedValue.COMPLEX_UNIT_DIP, value, ctx.getResources().getDisplayMetrics()
        ));
    }

    public float dpf(Context ctx, float value) {
        return TypedValue.applyDimension(
                TypedValue.COMPLEX_UNIT_DIP, value, ctx.getResources().getDisplayMetrics()
        );
    }

    public GradientDrawable rounded(Context ctx, int fillColor, float radiusDp, int strokeColor, float strokeDp) {
        GradientDrawable gd = new GradientDrawable();
        gd.setShape(GradientDrawable.RECTANGLE);
        gd.setColor(fillColor);
        gd.setCornerRadius(dpf(ctx, radiusDp));
        if (strokeDp > 0f) {
            gd.setStroke(Math.max(1, dp(ctx, strokeDp)), strokeColor);
        }
        return gd;
    }

    public GradientDrawable topRoundedSheet(Context ctx, int fillColor, float radiusDp) {
        GradientDrawable gd = new GradientDrawable();
        gd.setShape(GradientDrawable.RECTANGLE);
        gd.setColor(fillColor);
        float r = dpf(ctx, radiusDp);
        gd.setCornerRadii(new float[]{r, r, r, r, 0, 0, 0, 0});
        gd.setStroke(Math.max(1, dp(ctx, 1)), border);
        return gd;
    }

    public static int withAlpha(int color, int alpha) {
        return (color & 0x00FFFFFF) | ((Math.max(0, Math.min(255, alpha))) << 24);
    }
}
