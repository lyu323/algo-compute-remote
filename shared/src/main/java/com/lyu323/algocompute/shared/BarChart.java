package com.lyu323.algocompute.shared;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.view.View;

import java.util.ArrayList;
import java.util.List;

/** 最近一次任务各内核得分的横向柱状图（自动缩放，带名称与分值）。 */
public final class BarChart extends View {

    private final List<String> names = new ArrayList<>();
    private final List<Double> values = new ArrayList<>();
    private final Paint bar = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint track = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint text = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint value = new Paint(Paint.ANTI_ALIAS_FLAG);

    public BarChart(Context c) {
        super(c);
        track.setColor(Ui.LINE);
        text.setColor(Ui.TEXT);
        text.setTextSize(Ui.dp(c, 10));
        value.setColor(Ui.ACCENT);
        value.setTextSize(Ui.dp(c, 10));
        value.setTypeface(android.graphics.Typeface.DEFAULT_BOLD);
    }

    public void setData(List<String> n, List<Double> v) {
        names.clear();
        values.clear();
        int lim = Math.min(10, Math.min(n.size(), v.size()));
        for (int i = 0; i < lim; i++) { names.add(n.get(i)); values.add(v.get(i)); }
        invalidate();
        requestLayout();
    }

    public void clear() {
        names.clear();
        values.clear();
        invalidate();
    }

    @Override
    protected void onMeasure(int wSpec, int hSpec) {
        int w = MeasureSpec.getSize(wSpec);
        int h = Math.max(Ui.dp(getContext(), 60),
                names.size() * Ui.dp(getContext(), 24) + Ui.dp(getContext(), 8));
        setMeasuredDimension(w, h);
    }

    @Override
    protected void onDraw(Canvas c) {
        super.onDraw(c);
        if (names.isEmpty()) {
            c.drawText("暂无分项数据", Ui.dp(getContext(), 6), Ui.dp(getContext(), 20), text);
            return;
        }
        int w = getWidth();
        double max = 1;
        for (double v : values) max = Math.max(max, v);
        float rowH = Ui.dp(getContext(), 24);
        float labelW = Ui.dp(getContext(), 96);
        float valueW = Ui.dp(getContext(), 58);
        float barLeft = labelW;
        float barRight = w - valueW - Ui.dp(getContext(), 6);
        if (barRight <= barLeft) barRight = barLeft + Ui.dp(getContext(), 20);
        float barW = barRight - barLeft;
        float barH = Ui.dp(getContext(), 9);

        for (int i = 0; i < names.size(); i++) {
            float y = Ui.dp(getContext(), 8) + i * rowH;
            String name = names.get(i);
            if (name.length() > 8) name = name.substring(0, 8);
            c.drawText(name, Ui.dp(getContext(), 4), y + Ui.dp(getContext(), 11), text);
            float cy = y + Ui.dp(getContext(), 7);
            c.drawRect(barLeft, cy, barRight, cy + barH, track);
            float len = (float) (barW * values.get(i) / max);
            bar.setColor(i % 3 == 0 ? Ui.ACCENT : (i % 3 == 1 ? Ui.PURPLE : Ui.GREEN));
            c.drawRect(barLeft, cy, barLeft + Math.max(1, len), cy + barH, bar);
            c.drawText(String.format(java.util.Locale.US, "%.0f", values.get(i)),
                    barRight + Ui.dp(getContext(), 4), y + Ui.dp(getContext(), 11), value);
        }
    }
}
