package org.kleeui.gallery;

import android.content.Context;
import android.graphics.Color;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.RippleDrawable;
import android.content.res.ColorStateList;
import android.os.Build;
import android.view.Window;

final class GalleryTheme {
    final int background = Color.BLACK;
    final int text = 0xfff3f4f6;
    final int secondary = 0xffa7a8af;
    final int placeholder = 0xff17181c;
    final int accent;

    GalleryTheme(Context context) {
        accent = Build.VERSION.SDK_INT >= 31
                ? context.getColor(android.R.color.system_accent1_200) : 0xff91baff;
    }

    static void drawBehindSystemBars(Window window) {
        window.setDecorFitsSystemWindows(false);
        window.setStatusBarContrastEnforced(false);
        window.setNavigationBarContrastEnforced(false);
        window.setStatusBarColor(Color.TRANSPARENT);
        window.setNavigationBarColor(Color.TRANSPARENT);
    }

    static int dp(Context context, float value) {
        return Math.round(value * context.getResources().getDisplayMetrics().density);
    }

    static GradientDrawable shape(int color, float radius) {
        GradientDrawable shape = new GradientDrawable();
        shape.setColor(color);
        shape.setCornerRadius(radius);
        return shape;
    }

    static RippleDrawable ripple(int color, float radius) {
        return new RippleDrawable(ColorStateList.valueOf(0x32ffffff), shape(color, radius),
                shape(Color.WHITE, radius));
    }
}
