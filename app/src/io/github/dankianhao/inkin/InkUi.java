package io.github.dankianhao.inkin;

import android.content.Context;
import android.content.res.ColorStateList;
import android.graphics.Color;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.RippleDrawable;
import android.view.Gravity;
import android.view.View;
import android.widget.TextView;

/** 墨入的轻量视觉规范，不依赖任何 UI 框架。 */
public final class InkUi {

    public static final int PAPER = Color.rgb(245, 243, 237);
    public static final int SURFACE = Color.WHITE;
    public static final int INK = Color.rgb(31, 37, 35);
    public static final int MUTED = Color.rgb(99, 108, 105);
    public static final int FAINT = Color.rgb(137, 145, 142);
    public static final int LINE = Color.rgb(220, 224, 219);
    public static final int ACCENT = Color.rgb(30, 105, 109);
    public static final int ACCENT_DARK = Color.rgb(20, 82, 86);
    public static final int ACCENT_SOFT = Color.rgb(224, 238, 238);
    public static final int DANGER = Color.rgb(177, 59, 55);
    public static final int DANGER_SOFT = Color.rgb(249, 231, 229);

    private InkUi() {
    }

    public static int dp(Context c, float value) {
        return Math.round(value * c.getResources().getDisplayMetrics().density);
    }

    public static GradientDrawable shape(int color, float radiusDp, Context c) {
        GradientDrawable d = new GradientDrawable();
        d.setColor(color);
        d.setCornerRadius(dp(c, radiusDp));
        return d;
    }

    public static GradientDrawable shape(int color, float radiusDp, int strokeColor,
                                         float strokeDp, Context c) {
        GradientDrawable d = shape(color, radiusDp, c);
        d.setStroke(dp(c, strokeDp), strokeColor);
        return d;
    }

    public static RippleDrawable ripple(GradientDrawable content, int rippleColor) {
        return new RippleDrawable(ColorStateList.valueOf(rippleColor), content, null);
    }

    public static TextView text(Context c, String value, float sp, int color) {
        TextView v = new TextView(c);
        v.setText(value);
        v.setTextSize(sp);
        v.setTextColor(color);
        v.setGravity(Gravity.CENTER_VERTICAL);
        return v;
    }

    public static void margin(View v, int left, int top, int right, int bottom) {
        android.view.ViewGroup.LayoutParams raw = v.getLayoutParams();
        if (raw instanceof android.view.ViewGroup.MarginLayoutParams) {
            ((android.view.ViewGroup.MarginLayoutParams) raw)
                    .setMargins(left, top, right, bottom);
            v.setLayoutParams(raw);
        }
    }
}
