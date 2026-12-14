package com.lyu323.algocompute.shared;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.Path;
import android.view.View;

/** 最近 60 秒 CPU / 内存占用双曲线。 */
public final class MetricChart extends View {

    private static final int N = 60;
    private final float[] cpu = new float[N];
    private final float[] mem = new float[N];
    private int head = 0, size = 0;
    private final Paint grid = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint cpuPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint memPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint fill = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint text = new Paint(Paint.ANTI_ALIAS_FLAG);

    public MetricChart(Context c) {
        super(c);
        grid.setColor(Ui.LINE);
        grid.setStrokeWidth(1);
        cpuPaint.setColor(Ui.ACCENT);
        cpuPaint.setStrokeWidth(Ui.dp(c, 2));
        cpuPaint.setStyle(Paint.Style.STROKE);
        memPaint.setColor(Ui.PURPLE);
        memPaint.setStrokeWidth(Ui.dp(c, 2));
        memPaint.setStyle(Paint.Style.STROKE);
        fill.setColor(0x3322D3EE);
        fill.setStyle(Paint.Style.FILL);
        text.setColor(Ui.MUTED);
        text.setTextSize(Ui.dp(c, 9));
    }

    public void push(float c, float m) {
        cpu[head] = c;
        mem[head] = m;
        head = (head + 1) % N;
        size = Math.min(size + 1, N);
        invalidate();
    }

    private int idx(int k) { return (head - size + k + N) % N; }

    @Override
    protected void onDraw(Canvas c) {
        super.onDraw(c);
        int w = getWidth(), h = getHeight();
        float left = Ui.dp(getContext(), 4);
        float right = w - Ui.dp(getContext(), 26);
        float top = Ui.dp(getContext(), 6);
        float bottom = h - Ui.dp(getContext(), 6);
        float span = bottom - top;
        if (span <= 0 || right <= left) return;

        for (int i = 0; i <= 4; i++) {
            float y = top + span * i / 4f;
            c.drawLine(left, y, right, y, grid);
        }
        c.drawText("100%", right + Ui.dp(getContext(), 3), top + Ui.dp(getContext(), 9), text);
        c.drawText("0", right + Ui.dp(getContext(), 3), bottom, text);

        if (size < 2) return;
        float step = (right - left) / (N - 1);

        Path p = new Path();
        float x0 = left;
        for (int k = 0; k < size; k++) {
            float x = left + k * step;
            float y = bottom - span * Math.max(0, Math.min(100, cpu[idx(k)])) / 100f;
            if (k == 0) { p.moveTo(x, y); x0 = x; } else p.lineTo(x, y);
        }
        Path area = new Path(p);
        float lastX = left + (size - 1) * step;
        area.lineTo(lastX, bottom);
        area.lineTo(x0, bottom);
        area.close();
        c.drawPath(area, fill);
        c.drawPath(p, cpuPaint);

        Path p2 = new Path();
        for (int k = 0; k < size; k++) {
            float x = left + k * step;
            float y = bottom - span * Math.max(0, Math.min(100, mem[idx(k)])) / 100f;
            if (k == 0) p2.moveTo(x, y); else p2.lineTo(x, y);
        }
        c.drawPath(p2, memPaint);
    }
}
