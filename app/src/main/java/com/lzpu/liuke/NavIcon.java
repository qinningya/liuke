package com.lzpu.liuke;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.RectF;
import android.view.View;

/** 底部 / 侧边导航的矢量小图标，零依赖，API 24+。 */
public final class NavIcon extends View {
    private final int index;
    private final float d;
    private final Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Path path = new Path();

    public static NavIcon make(Context c, int index, int color) {
        return new NavIcon(c, index, color);
    }

    private NavIcon(Context c, int index, int color) {
        super(c);
        this.index = index;
        this.d = c.getResources().getDisplayMetrics().density;
        p.setColor(color);
        p.setStyle(Paint.Style.STROKE);
        p.setStrokeWidth(1.9f * d);
        p.setStrokeCap(Paint.Cap.ROUND);
        p.setStrokeJoin(Paint.Join.ROUND);
    }

    public void setIconColor(int color) {
        p.setColor(color);
        invalidate();
    }

    @Override
    protected void onDraw(Canvas canvas) {
        super.onDraw(canvas);
        float x = getPaddingLeft(), y = getPaddingTop();
        float w = getWidth() - x - getPaddingRight(), h = getHeight() - y - getPaddingBottom();
        if (w <= 1 || h <= 1) return;
        canvas.save();
        switch (index) {
            case 0:
                drawCalendar(canvas, x, y, w, h);
                break;
            case 1:
                drawSwap(canvas, x, y, w, h);
                break;
            case 2:
                drawExam(canvas, x, y, w, h);
                break;
            case 3:
                drawChart(canvas, x, y, w, h);
                break;
            default:
                drawUser(canvas, x, y, w, h);
                break;
        }
        canvas.restore();
    }

    /** 课表：日历方框 + 顶部装订 + 格子点 */
    private void drawCalendar(Canvas c, float x, float y, float w, float h) {
        float pad = w * 0.12f;
        RectF r = new RectF(x + pad, y + h * 0.16f, x + w - pad, y + h * 0.9f);
        float rad = w * 0.14f;
        c.drawRoundRect(r, rad, rad, p);
        float topY = r.top + h * 0.22f;
        c.drawLine(r.left, topY, r.right, topY, p);
        c.drawLine(r.left + w * 0.2f, y + h * 0.07f, r.left + w * 0.2f, y + h * 0.24f, p);
        c.drawLine(r.right - w * 0.2f, y + h * 0.07f, r.right - w * 0.2f, y + h * 0.24f, p);
        p.setStyle(Paint.Style.FILL);
        float dot = w * 0.075f;
        for (int row = 0; row < 2; row++) {
            for (int col = 0; col < 3; col++) {
                float cx = r.left + w * (0.19f + col * 0.21f);
                float cy = topY + h * (0.18f + row * 0.19f);
                c.drawCircle(cx, cy, dot * 0.5f, p);
            }
        }
        p.setStyle(Paint.Style.STROKE);
    }

    /** 调课：上下双向循环箭头 */
    private void drawSwap(Canvas c, float x, float y, float w, float h) {
        float l = x + w * 0.14f, r = x + w * 0.86f;
        float y1 = y + h * 0.34f, y2 = y + h * 0.68f;
        path.reset();
        path.moveTo(l, y1);
        path.lineTo(r, y1);
        c.drawPath(path, p);
        path.reset();
        path.moveTo(r - w * 0.15f, y1 - h * 0.12f);
        path.lineTo(r, y1);
        path.lineTo(r - w * 0.15f, y1 + h * 0.12f);
        c.drawPath(path, p);

        path.reset();
        path.moveTo(r, y2);
        path.lineTo(l, y2);
        c.drawPath(path, p);
        path.reset();
        path.moveTo(l + w * 0.15f, y2 - h * 0.12f);
        path.lineTo(l, y2);
        path.lineTo(l + w * 0.15f, y2 + h * 0.12f);
        c.drawPath(path, p);
    }

    /** 考试：试卷 + 勾选 */
    private void drawExam(Canvas c, float x, float y, float w, float h) {
        float pad = w * 0.16f;
        RectF r = new RectF(x + pad, y + h * 0.1f, x + w - pad, y + h * 0.9f);
        float rad = w * 0.1f;
        c.drawRoundRect(r, rad, rad, p);
        c.drawLine(r.left + w * 0.16f, y + h * 0.36f, r.right - w * 0.16f, y + h * 0.36f, p);
        c.drawLine(r.left + w * 0.16f, y + h * 0.53f, r.right - w * 0.3f, y + h * 0.53f, p);
        path.reset();
        path.moveTo(r.left + w * 0.16f, y + h * 0.7f);
        path.lineTo(r.left + w * 0.28f, y + h * 0.81f);
        path.lineTo(r.left + w * 0.48f, y + h * 0.62f);
        c.drawPath(path, p);
    }

    /** 成绩：柱状图 */
    private void drawChart(Canvas c, float x, float y, float w, float h) {
        float base = y + h * 0.88f;
        c.drawLine(x + w * 0.1f, base, x + w * 0.9f, base, p);
        float bw = w * 0.14f;
        float[] tops = {0.62f, 0.42f, 0.22f};
        float[] xs = {0.2f, 0.43f, 0.66f};
        for (int i = 0; i < 3; i++) {
            RectF bar = new RectF(x + w * xs[i], y + h * tops[i],
                    x + w * xs[i] + bw, base - h * 0.03f);
            c.drawRoundRect(bar, bw * 0.35f, bw * 0.35f, p);
        }
    }

    /** 我的：人像轮廓 */
    private void drawUser(Canvas c, float x, float y, float w, float h) {
        float cx = x + w * 0.5f;
        float cr = w * 0.17f;
        c.drawCircle(cx, y + h * 0.32f, cr, p);
        path.reset();
        path.moveTo(x + w * 0.16f, y + h * 0.9f);
        path.quadTo(cx, y + h * 0.48f, x + w * 0.84f, y + h * 0.9f);
        c.drawPath(path, p);
    }
}
