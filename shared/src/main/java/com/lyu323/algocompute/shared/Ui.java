package com.lyu323.algocompute.shared;

import android.content.Context;
import android.graphics.drawable.GradientDrawable;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.ViewGroup;
import android.widget.LinearLayout;
import android.widget.TextView;

/** 暗色科技风 UI 工具，全部用代码构建，零第三方依赖。 */
public final class Ui {
    public static final int BG = 0xFF0B1020;
    public static final int CARD = 0xFF151D33;
    public static final int CARD2 = 0xFF1B2942;
    public static final int ACCENT = 0xFF22D3EE;
    public static final int PURPLE = 0xFFA78BFA;
    public static final int GREEN = 0xFF34D399;
    public static final int RED = 0xFFFB7185;
    public static final int YELLOW = 0xFFFBBF24;
    public static final int BLUE = 0xFF3B82F6;
    public static final int TEXT = 0xFFE8EEF9;
    public static final int MUTED = 0xFF8B9AB8;
    public static final int LINE = 0xFF263352;

    private Ui() {}

    public static int dp(Context c, float v) {
        return (int) TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, v,
                c.getResources().getDisplayMetrics());
    }

    public static GradientDrawable round(int color, float radiusDp, Context c) {
        GradientDrawable d = new GradientDrawable();
        d.setColor(color);
        d.setCornerRadius(dp(c, radiusDp));
        return d;
    }

    public static LinearLayout column(Context c) {
        LinearLayout l = new LinearLayout(c);
        l.setOrientation(LinearLayout.VERTICAL);
        return l;
    }

    public static LinearLayout row(Context c) {
        LinearLayout l = new LinearLayout(c);
        l.setOrientation(LinearLayout.HORIZONTAL);
        l.setGravity(Gravity.CENTER_VERTICAL);
        return l;
    }

    public static LinearLayout card(Context c) {
        LinearLayout l = column(c);
        l.setLayoutParams(matchWidth(10, c));
        l.setBackground(round(CARD, 14, c));
        int pad = dp(c, 14);
        l.setPadding(pad, pad, pad, pad);
        return l;
    }

    public static TextView text(Context c, String s, float sp, int color, boolean bold) {
        TextView t = new TextView(c);
        t.setText(s);
        t.setTextSize(TypedValue.COMPLEX_UNIT_SP, sp);
        t.setTextColor(color);
        if (bold) t.setTypeface(android.graphics.Typeface.DEFAULT_BOLD);
        return t;
    }

    public static TextView label(Context c, String s) {
        return text(c, s, 11, MUTED, false);
    }

    public static TextView button(Context c, String s, int bg, int fg) {
        TextView t = text(c, s, 13, fg, true);
        t.setGravity(Gravity.CENTER);
        t.setBackground(round(bg, 10, c));
        t.setPadding(dp(c, 10), dp(c, 9), dp(c, 10), dp(c, 9));
        return t;
    }

    public static LinearLayout.LayoutParams matchWidth(int bottomDp, Context c) {
        LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        p.setMargins(0, 0, 0, dp(c, bottomDp));
        return p;
    }
}
