package com.lyu323.algocompute.shared;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.Path;
import android.view.View;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/** 历史成绩折线图（最近 N 次综合分）。 */
public final class TrendChart extends View {

    private final List<Long> values = new ArrayList<>();
    private final Paint grid = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint line = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint fill = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint dot = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint text = new Paint(Paint.ANTI_ALIAS_FLAG);

    public TrendChart(Context c) {
        super(c);
        grid.setColor(Ui.LINE);
        line.setColor(Ui.ACCENT);
        line.setStrokeWidth(Ui.dp(c, 2));
        line.setStyle(Paint.Style.STROKE);
        fill.setColor(0x3322D3EE);
        fill.setStyle(Paint.Style.FILL);
        dot.setColor(Ui.GREEN);
        text.setColor(Ui.MUTED);
        text.setTextSize(Ui.dp(c, 9));
    }

    public void setData(List<Long> v) {
        values.clear();
        for (Long x : v) values.add(x);
        invalidate();
    }

    @Override
    protected void onDraw(Canvas c) {
        super.onDraw(c);
        int w = getWidth(), h = getHeight();
        float left = Ui.dp(getContext(), 4);
        float right = w - Ui.dp(getContext(), 40);
        float top = Ui.dp(getContext(), 12);
        float bottom = h - Ui.dp(getContext(), 6);
        float span = bottom - top;
        if (span <= 0 || right <= left) return;
        c.drawLine(left, top, right, top, grid);
        c.drawLine(left, bottom, right, bottom, grid);
        if (values.isEmpty()) {
            c.drawText("暂无历史成绩", left + Ui.dp(getContext(), 4), top + Ui.dp(getContext(), 12), text);
            return;
        }
        long max = 1, min = Long.MAX_VALUE;
        for (long v : values) { max = Math.max(max, v); min = Math.min(min, v); }
        if (min == max) { max = min + 1; }
        float step = values.size() > 1 ? (right - left) / (values.size() - 1) : 0;
        Path p = new Path();
        float x0 = left;
        for (int i = 0; i < values.size(); i++) {
            float x = left + i * step;
            float y = bottom - span * (values.get(i) - min) / (float) (max - min);
            if (i == 0) { p.moveTo(x, y); x0 = x; } else p.lineTo(x, y);
        }
        if (values.size() > 1) {
            Path area = new Path(p);
            float lastX = left + (values.size() - 1) * step;
            area.lineTo(lastX, bottom);
            area.lineTo(x0, bottom);
            area.close();
            c.drawPath(area, fill);
            c.drawPath(p, line);
        }
        for (int i = 0; i < values.size(); i++) {
            float x = left + i * step;
            float y = bottom - span * (values.get(i) - min) / (float) (max - min);
            c.drawCircle(x, y, Ui.dp(getContext(), 3), dot);
            if (i == values.size() - 1)
                c.drawText(String.format(Locale.US, "%,d", values.get(i)),
                        right + Ui.dp(getContext(), 4), y + Ui.dp(getContext(), 3), text);
        }
    }
}
