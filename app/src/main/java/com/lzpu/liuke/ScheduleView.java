package com.lzpu.liuke;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.Typeface;
import android.graphics.RectF;
import android.text.Layout;
import android.text.StaticLayout;
import android.text.TextPaint;
import android.view.MotionEvent;
import android.view.ScaleGestureDetector;
import android.view.View;
import android.view.ViewConfiguration;

import java.util.ArrayList;
import java.util.List;

/** 柳课自绘周课表：7×12 一屏、节次时间轴、今日列与“现在线”、自适应字号课程块、考试块、双指缩放。 */
public class ScheduleView extends View {
    public interface Listener {
        void onCourseTap(PortalClient.Course c);

        void onExamTap(Logic.ExamSlot slot);
    }

    private static class Block {
        RectF r;
        PortalClient.Course course;
        Logic.ExamSlot exam;
    }

    private List<PortalClient.Course> courses = new ArrayList<>();
    private List<Logic.ExamSlot> exams = new ArrayList<>();
    private boolean compact;
    private boolean showTeacher = true, showExam = true, currentWeek = true;
    private int todayDay = 0; // 1..7，0 表示本周无今日
    private int nowMin = -1;
    private String[] dayDates = {"", "", "", "", "", "", ""};
    private Listener listener;

    private final List<Block> blocks = new ArrayList<>();
    private float downX, downY, maxMove;
    private final float slop;
    private final ScaleGestureDetector scaleDetector;
    private static float savedZoom = 1f, savedPanX = 0f, savedPanY = 0f;
    private float zoom = 1f, panX = 0f, panY = 0f;
    private boolean pinching = false;
    private long lastTapMs = 0;
    private float lastTapX = 0, lastTapY = 0;

    public ScheduleView(Context context) {
        super(context);
        slop = ViewConfiguration.get(context).getScaledTouchSlop();
        zoom = savedZoom;
        panX = savedPanX;
        panY = savedPanY;
        scaleDetector = new ScaleGestureDetector(context, new ScaleGestureDetector.SimpleOnScaleGestureListener() {
            @Override
            public boolean onScaleBegin(ScaleGestureDetector d) {
                pinching = true;
                return true;
            }

            @Override
            public boolean onScale(ScaleGestureDetector d) {
                float old = zoom;
                float target = Math.max(1f, Math.min(3.5f, old * d.getScaleFactor()));
                if (Math.abs(target - old) < 0.0005f) return true;
                float fx = d.getFocusX(), fy = d.getFocusY();
                float ratio = target / old;
                panX = fx - (fx - panX) * ratio;
                panY = fy - (fy - panY) * ratio;
                zoom = target;
                clampPan();
                saveZoom();
                invalidate();
                return true;
            }

            @Override
            public void onScaleEnd(ScaleGestureDetector d) {
                pinching = false;
                if (zoom <= 1.01f) {
                    zoom = 1f;
                    panX = 0;
                    panY = 0;
                    saveZoom();
                    invalidate();
                }
            }
        });
    }

    private void saveZoom() {
        savedZoom = zoom;
        savedPanX = panX;
        savedPanY = panY;
    }

    private void clampPan() {
        float w = getWidth(), h = getHeight();
        panX = Math.min(0f, Math.max(w * (1f - zoom), panX));
        panY = Math.min(0f, Math.max(h * (1f - zoom), panY));
    }

    @Override
    protected void onSizeChanged(int w, int h, int oldw, int oldh) {
        super.onSizeChanged(w, h, oldw, oldh);
        clampPan();
    }

    private void toggleZoom(float fx, float fy) {
        float target = zoom > 1.05f ? 1f : 2.2f;
        float ratio = target / zoom;
        panX = fx - (fx - panX) * ratio;
        panY = fy - (fy - panY) * ratio;
        zoom = target;
        if (zoom == 1f) {
            panX = 0;
            panY = 0;
        }
        clampPan();
        saveZoom();
        invalidate();
    }

    boolean isZoomed() {
        return zoom > 1.01f;
    }

    public void setListener(Listener l) {
        this.listener = l;
    }

    public void setCompact(boolean compact) {
        this.compact = compact;
        invalidate();
    }

    public void setData(List<PortalClient.Course> courses, List<Logic.ExamSlot> exams,
                        boolean showTeacher, boolean showExam, boolean currentWeek,
                        int todayDay, int nowMin, String[] dayDates) {
        this.courses = courses == null ? new ArrayList<PortalClient.Course>() : courses;
        this.exams = exams == null ? new ArrayList<Logic.ExamSlot>() : exams;
        this.showTeacher = showTeacher;
        this.showExam = showExam;
        this.currentWeek = currentWeek;
        this.todayDay = todayDay;
        this.nowMin = nowMin;
        if (dayDates != null && dayDates.length == 7) this.dayDates = dayDates;
        invalidate();
    }

    @Override
    protected void onDraw(Canvas canvas) {
        super.onDraw(canvas);
        int w = getWidth(), h = getHeight();
        if (w <= 0 || h <= 0) return;
        canvas.save();
        canvas.translate(panX, panY);
        canvas.scale(zoom, zoom);
        Context ctx = getContext();
        float sp = getResources().getDisplayMetrics().scaledDensity;

        float headH = Theme.dp(ctx, 42);
        // 给最后一节下方的 21:40 留出半个标签和底部间距。
        boolean inlineEnd = compact && h - headH < Theme.dp(ctx, 12 * 21 + 11);
        float bottom = Theme.dp(ctx, compact && !inlineEnd ? 11 : 2);
        float rowH = (h - headH - bottom) / 12f;
        float left = Theme.dp(ctx, compact ? (inlineEnd ? 68 : 34) : 40);
        float colW = (w - left) / 7f;
        blocks.clear();

        Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);

        boolean classic = !Theme.isGlass() && !Theme.isLine();
        boolean lineStyle = Theme.isLine();

        // 今日列浅色底
        if (currentWeek && todayDay >= 1 && todayDay <= 7) {
            p.setStyle(Paint.Style.FILL);
            p.setColor(Theme.todayTint);
            if (classic) {
                canvas.drawRect(left + (todayDay - 1) * colW, headH, left + todayDay * colW, h - bottom, p);
            } else {
                RectF todayCol = new RectF(left + (todayDay - 1) * colW + Theme.dp(ctx, 1), headH,
                        left + todayDay * colW - Theme.dp(ctx, 1), h - bottom);
                canvas.drawRoundRect(todayCol, Theme.dp(ctx, 8), Theme.dp(ctx, 8), p);
            }
        }

        // 表头：星期 + 日期（周日红色，还原参考图）
        TextPaint hp = new TextPaint(Paint.ANTI_ALIAS_FLAG);
        hp.setTextAlign(Paint.Align.CENTER);
        for (int day = 1; day <= 7; day++) {
            boolean today = currentWeek && day == todayDay;
            float cx = left + (day - 0.5f) * colW;
            if (today) {
                p.setStyle(Paint.Style.FILL);
                p.setColor(Theme.accent);
                RectF pill = new RectF(cx - colW * 0.42f, Theme.dp(ctx, 4), cx + colW * 0.42f, headH - Theme.dp(ctx, 4));
                canvas.drawRoundRect(pill, Theme.dp(ctx, 12), Theme.dp(ctx, 12), p);
            }
            hp.setColor(today ? Theme.onAccent : (day == 7 ? Theme.danger : Theme.ink2));
            hp.setTextSize(sp * 10.5f);
            hp.setFakeBoldText(today || day == 7);
            canvas.drawText(Logic.WEEKDAYS[day - 1], cx, Theme.dp(ctx, 18), hp);
            hp.setColor(today ? Theme.onAccent : (day == 7 ? Theme.danger : Theme.ink3));
            hp.setTextSize(sp * 8f);
            hp.setFakeBoldText(today || day == 7);
            canvas.drawText(dayDates[day - 1], cx, Theme.dp(ctx, 32), hp);
        }

        // 底层网格：横向逐节细线 + 每天之间的竖直列分割线
        p.setStyle(Paint.Style.STROKE);
        p.setColor(Theme.line);
        p.setStrokeWidth(Math.max(1f, Theme.dp(ctx, 0.6f)));
        if (classic) {
            for (int i = 0; i <= 7; i++) {
                float x = left + i * colW;
                canvas.drawLine(x, headH, x, h - bottom, p);
            }
            for (int i = 0; i <= 12; i++) {
                float y = headH + i * rowH;
                boolean sep = (i == (compact ? 5 : 4) || i == 9);
                int color = sep ? Theme.ink3 : Theme.line;
                p.setColor(compact ? Theme.withAlpha(color, 140) : color);
                p.setStrokeWidth(sep ? Theme.dp(ctx, 1f) : Math.max(1f, Theme.dp(ctx, 0.6f)));
                canvas.drawLine(left, y, w, y, p);
            }
        } else {
            // 表头底线
            p.setColor(Theme.line);
            p.setStrokeWidth(Math.max(1f, Theme.dp(ctx, 0.7f)));
            canvas.drawLine(0, headH, w, headH, p);
            // 每天一列的竖向分隔框
            p.setStrokeWidth(Math.max(1f, Theme.dp(ctx, 0.6f)));
            for (int i = 0; i <= 7; i++) {
                float x = left + i * colW;
                p.setColor(i == 0 || i == 7 ? Theme.line : Theme.withAlpha(Theme.line, 0xA8));
                canvas.drawLine(x, headH, x, h - bottom, p);
            }
            // 逐节次横向细线（午休 / 晚间分隔带在课程块之后绘制，保证贯通）
            for (int i = 0; i <= 12; i++) {
                if (i == 5 || i == 9) continue;
                float y = headH + i * rowH;
                p.setColor(lineStyle ? Theme.line : Theme.withAlpha(Theme.line, 0xC0));
                p.setStrokeWidth(Math.max(1f, Theme.dp(ctx, 0.55f)));
                canvas.drawLine(left, y, w, y, p);
            }
        }

        // 课程块
        int n = courses.size();
        for (int i = 0; i < n; i++) {
            PortalClient.Course c = courses.get(i);
            if (c.day < 1 || c.day > 7 || c.startSec < 1 || c.endSec > 12 || c.endSec < c.startSec) continue;
            int count = 0, index = 0;
            for (int j = 0; j < n; j++) {
                PortalClient.Course o = courses.get(j);
                if (o.day != c.day) continue;
                boolean overlap = o.startSec <= c.endSec && o.endSec >= c.startSec;
                if (!overlap) continue;
                count++;
                if (o.startSec < c.startSec || (o.startSec == c.startSec && j < i)) index++;
            }
            if (count < 1) count = 1;
            if (index >= count) index = count - 1;
            float gap = Theme.dp(ctx, classic ? 1.6f : 3f);
            float bw = (colW - 2 * gap) / count;
            float bx = left + (c.day - 1) * colW + gap + index * bw;
            float by = headH + (c.startSec - 1) * rowH + gap;
            float bh = (c.endSec - c.startSec + 1) * rowH - 2 * gap;
            if (!classic) {
                float halfBand = Theme.dp(ctx, 13f);
                if (c.startSec == 6 || c.startSec == 10
                        || (c.startSec <= 5 && c.endSec >= 6)
                        || (c.startSec <= 9 && c.endSec >= 10)) {
                    by += halfBand;
                    bh -= halfBand;
                }
                if (c.endSec == 5 || c.endSec == 9) bh -= halfBand;
                if (bh < Theme.dp(ctx, 12)) bh = Theme.dp(ctx, 12);
            }
            RectF r = new RectF(bx, by, bx + bw, by + bh);
            int ci = Logic.colorIndex(c.name);
            float rad = Theme.dp(ctx, classic ? 8 : (Theme.isGlass() ? 9 : 2.5f));
            if (Theme.isGlass()) {
                android.graphics.drawable.Drawable d = Glass.course(Theme.courseBg[ci], 9, ctx);
                d.setBounds((int) r.left, (int) r.top, (int) r.right, (int) r.bottom);
                d.draw(canvas);
            } else {
                p.setStyle(Paint.Style.FILL);
                p.setColor(Theme.courseBg[ci]);
                canvas.drawRoundRect(r, rad, rad, p);
                if (Theme.isLine()) {
                    p.setStyle(Paint.Style.STROKE);
                    p.setColor(Theme.withAlpha(Theme.courseFg, 0x14));
                    p.setStrokeWidth(Math.max(1f, Theme.dp(ctx, 0.5f)));
                    canvas.drawRoundRect(r, rad, rad, p);
                }
            }
            drawCourseText(canvas, c, r, sp);
            Block b = new Block();
            b.r = r;
            b.course = c;
            blocks.add(b);
        }

        // 考试块（可选）
        if (showExam) {
            for (Logic.ExamSlot s : exams) {
                if (s.day < 1 || s.day > 7) continue;
                float gap = Theme.dp(ctx, classic ? 1.6f : 3f);
                float bx = left + (s.day - 1) * colW + gap;
                float by = headH + (s.startSec - 1) * rowH + gap;
                float bw = colW - 2 * gap;
                float bh = (s.endSec - s.startSec + 1) * rowH - 2 * gap;
                if (!classic) {
                    float halfBand = Theme.dp(ctx, 13f);
                    if (s.startSec == 6 || s.startSec == 10
                            || (s.startSec <= 5 && s.endSec >= 6)
                            || (s.startSec <= 9 && s.endSec >= 10)) {
                        by += halfBand;
                        bh -= halfBand;
                    }
                    if (s.endSec == 5 || s.endSec == 9) bh -= halfBand;
                    if (bh < Theme.dp(ctx, 12)) bh = Theme.dp(ctx, 12);
                }
                RectF r = new RectF(bx, by, bx + bw, by + bh);
                float rad = Theme.dp(ctx, 8);
                p.setStyle(Paint.Style.FILL);
                p.setColor(Theme.accentSoft);
                canvas.drawRoundRect(r, rad, rad, p);
                p.setStyle(Paint.Style.STROKE);
                p.setColor(Theme.accent);
                p.setStrokeWidth(Theme.dp(ctx, 1.2f));
                canvas.drawRoundRect(r, rad, rad, p);
                drawExamText(canvas, s, r, sp);
                Block b = new Block();
                b.r = r;
                b.exam = s;
                blocks.add(b);
            }
        }

        // 午休 / 晚间分隔带：绘制在最上层，横贯全宽，课程块绝不盖过它
        if (!classic) {
            float bandH = Theme.dp(ctx, 20f);
            for (int i : new int[]{5, 9}) {
                float y = headH + i * rowH;
                p.setStyle(Paint.Style.FILL);
                p.setColor(Theme.band);
                canvas.drawRect(0, y - bandH / 2, w, y + bandH / 2, p);
                p.setStyle(Paint.Style.STROKE);
                p.setColor(Theme.line);
                p.setStrokeWidth(Math.max(1f, Theme.dp(ctx, 0.6f)));
                canvas.drawLine(0, y - bandH / 2, w, y - bandH / 2, p);
                canvas.drawLine(0, y + bandH / 2, w, y + bandH / 2, p);

                TextPaint bp = new TextPaint(Paint.ANTI_ALIAS_FLAG);
                bp.setColor(Theme.withAlpha(Theme.ink3, 210));
                bp.setTextSize(sp * 8.5f);
                bp.setTextAlign(Paint.Align.CENTER);
                String label = i == 5 ? "午休" : "晚间";
                float pillW = bp.measureText(label) + Theme.dp(ctx, 18);
                float pillH = bandH - Theme.dp(ctx, 3);
                float midX = left + (w - left) * 0.5f;
                RectF pill = new RectF(midX - pillW / 2, y - pillH / 2,
                        midX + pillW / 2, y + pillH / 2);
                p.setStyle(Paint.Style.FILL);
                p.setColor(Theme.withAlpha(Theme.ink3, Theme.dark ? 0x2A : 0x1C));
                canvas.drawRoundRect(pill, Theme.dp(ctx, 7), Theme.dp(ctx, 7), p);
                android.graphics.Paint.FontMetrics fm = bp.getFontMetrics();
                canvas.drawText(label, midX, y - (fm.ascent + fm.descent) / 2, bp);
            }
        }

        // 节次时间轴（画在分隔带之上，保证清晰）
        TextPaint tp = new TextPaint(Paint.ANTI_ALIAS_FLAG);
        tp.setTextAlign(Paint.Align.RIGHT);
        for (int i = 0; i < 12; i++) {
            float top = headH + i * rowH;
            if (compact) {
                boolean active = currentWeek && nowMin >= Logic.bellStartMin(i + 1)
                        && nowMin < Logic.bellEndMin(i + 1);
                tp.setColor(active ? Theme.accentInk : Theme.ink2);
                tp.setFakeBoldText(active);
                tp.setTextAlign(Paint.Align.CENTER);
                boolean dismissal = i == 4 || i == 8 || i == 11; // 午、晚、夜间放学
                boolean afterBreak = i == 5 || i == 9;
                float slot = inlineEnd ? left / 2f : left;
                float size = Math.min(Math.min(sp * 9f, slot * 0.28f), Math.max(1f, rowH * (inlineEnd ? 0.72f : 0.42f)));
                tp.setTextSize(size);
                float center = top + rowH / 2f;
                float shift = inlineEnd ? 0 : rowH * 0.14f;
                float startY = center + (dismissal ? -shift : afterBreak ? shift : 0);
                float startX = inlineEnd && dismissal ? slot / 2f : left / 2f;
                canvas.drawText(Logic.BELL[i][0], startX, startY - (tp.ascent() + tp.descent()) / 2f, tp);
                if (dismissal) {
                    float endY = inlineEnd ? center : top + rowH;
                    float endX = inlineEnd ? left - slot / 2f : left / 2f;
                    float radius = Math.min(size * 0.78f, rowH * (inlineEnd ? 0.46f : 0.31f));
                    float halfWidth = slot / 2f - Theme.dp(ctx, 1);
                    p.setStyle(Paint.Style.FILL);
                    p.setColor(Theme.accentSoft);
                    canvas.drawRoundRect(endX - halfWidth, endY - radius, endX + halfWidth, endY + radius,
                            radius, radius, p);
                    tp.setColor(Theme.accentInk);
                    tp.setFakeBoldText(true);
                    canvas.drawText(Logic.BELL[i][1], endX, endY - (tp.ascent() + tp.descent()) / 2f, tp);
                }
                continue;
            }
            tp.setColor(Theme.ink3);
            tp.setTextSize(sp * 8.5f);
            canvas.drawText(Logic.BELL[i][0], left - Theme.dp(ctx, 4), top + Theme.dp(ctx, 11), tp);
            tp.setColor(Theme.ink3);
            tp.setTextSize(sp * 7.5f);
            canvas.drawText(Logic.BELL[i][1], left - Theme.dp(ctx, 4), top + rowH - Theme.dp(ctx, 3), tp);
        }

        // “现在线”
        if (currentWeek && todayDay >= 1 && todayDay <= 7 && nowMin >= 0
                && nowMin >= Logic.bellStartMin(1) && nowMin <= Logic.bellEndMin(12)) {
            float y = yFor(nowMin, headH, rowH);
            float x0 = left + (todayDay - 1) * colW;
            float x1 = x0 + colW;
            p.setStyle(Paint.Style.STROKE);
            p.setColor(Theme.accent);
            p.setStrokeWidth(Theme.dp(ctx, 1.8f));
            canvas.drawLine(x0, y, x1, y, p);
            p.setStyle(Paint.Style.FILL);
            canvas.drawCircle(x0 + Theme.dp(ctx, 2), y, Theme.dp(ctx, 3.2f), p);
        }
        canvas.restore();
    }

    private float yFor(int min, float headH, float rowH) {
        if (min <= Logic.bellStartMin(1)) return headH;
        for (int i = 1; i <= 12; i++) {
            int s = Logic.bellStartMin(i), e = Logic.bellEndMin(i);
            if (min <= e) {
                if (min < s) min = s;
                float f = e > s ? (min - s) / (float) (e - s) : 0f;
                if (f < 0) f = 0;
                if (f > 1) f = 1;
                return headH + (i - 1 + f) * rowH;
            }
        }
        return headH + 12 * rowH;
    }

    private float measureHeight(float sizePx, boolean bold, String text, int width) {
        TextPaint tp = new TextPaint(Paint.ANTI_ALIAS_FLAG);
        tp.setTextSize(sizePx);
        tp.setFakeBoldText(bold);
        return build(tp, text, width).getHeight();
    }

    private static StaticLayout build(TextPaint tp, String text, int width) {
        if (width < 8) width = 8;
        return StaticLayout.Builder.obtain(text, 0, text.length(), tp, width)
                .setAlignment(Layout.Alignment.ALIGN_NORMAL)
                .setIncludePad(false)
                .setLineSpacing(0, 1.0f)
                .setBreakStrategy(Layout.BREAK_STRATEGY_SIMPLE)
                .setHyphenationFrequency(Layout.HYPHENATION_FREQUENCY_NONE)
                .build();
    }

    // 只缩短显示文本，详情页、调课比较和数据库保留教务原文。
    static String shortRoom(String room) {
        String label = room.replaceFirst("[（(][^()（）]*?\\d+人[）)]$", "").trim();
        int building = label.lastIndexOf('楼');
        if (building >= 0) {
            String code = label.substring(building + 1).trim();
            if (code.matches("[A-Za-z]+\\d+[-－][A-Za-z0-9-]+")) return code;
        }
        return label.isEmpty() ? room : label;
    }

    private void drawCourseText(Canvas canvas, PortalClient.Course c, RectF r, float sp) {
        Context ctx = getContext();
        float padX = Theme.dp(ctx, 3.5f), padY = Theme.dp(ctx, 3f);
        float availW = r.width() - 2 * padX;
        float availH = r.height() - 2 * padY;
        if (availW <= 8 || availH <= 8) return;
        String title = c.name == null ? "" : c.name;
        String room = c.room == null ? "" : (compact ? shortRoom(c.room) : c.room);
        String teacher = showTeacher && c.teacher != null ? c.teacher : "";
        String weeks = compact || (!Theme.isGlass() && !Theme.isLine()) || c.weekRaw == null ? "" : c.weekRaw;

        float gapY = Theme.dp(ctx, 1.5f);
        float[] sizes = {10.5f, 9.5f, 8.5f, 7.5f, 6.5f, 5.8f};
        float chosen = sizes[sizes.length - 1];
        for (float size : sizes) {
            float th = measureHeight(sp * size, true, title, (int) availW);
            float rh = room.isEmpty() ? 0 : gapY + measureHeight(sp * (size - 0.8f), false, room, (int) availW);
            float eh = teacher.isEmpty() ? 0 : gapY + measureHeight(sp * (size - 0.8f), false, teacher, (int) availW);
            float wh = weeks.isEmpty() ? 0 : gapY + measureHeight(sp * Math.max(5.4f, size - 1.8f), false, weeks, (int) availW);
            if (th + rh + eh + wh <= availH) {
                chosen = size;
                break;
            }
        }

        TextPaint tp = new TextPaint(Paint.ANTI_ALIAS_FLAG);
        tp.setTypeface(Typeface.DEFAULT);
        tp.setColor(Theme.courseFg);
        tp.setTextSize(sp * chosen);
        tp.setFakeBoldText(true);
        StaticLayout tl = build(compact ? new TextPaint(tp) : tp, title, (int) availW);
        tp.setFakeBoldText(Theme.fontWeight >= 1);
        tp.setTypeface(Theme.fontWeight >= 2 ? Typeface.DEFAULT_BOLD : Typeface.DEFAULT);
        tp.setTextSize(sp * (chosen - 0.8f));
        tp.setColor(withAlpha(Theme.courseFg, 235));
        TextPaint roomPaint = tp;
        if (compact && !room.isEmpty() && room.matches("[A-Za-z0-9－-]+")) {
            roomPaint = new TextPaint(tp);
            float fit = (availW - 1f) / Math.max(1f, roomPaint.measureText(room));
            if (fit < 1f && fit >= 0.67f) roomPaint.setTextSize(roomPaint.getTextSize() * fit);
        }
        StaticLayout rl = room.isEmpty() ? null : build(roomPaint, room, (int) availW);
        StaticLayout el = teacher.isEmpty() ? null : build(tp, teacher, (int) availW);
        if (compact) tp = new TextPaint(tp);
        tp.setTextSize(sp * Math.max(5.4f, chosen - 1.8f));
        tp.setColor(withAlpha(Theme.courseFg, 210));
        StaticLayout wl = weeks.isEmpty() ? null : build(tp, weeks, (int) availW);

        canvas.save();
        canvas.clipRect(r.left + Theme.dp(ctx, 1), r.top + Theme.dp(ctx, 1), r.right - Theme.dp(ctx, 1), r.bottom - Theme.dp(ctx, 1));
        canvas.translate(r.left + padX, r.top + padY);
        tl.draw(canvas);
        float lastH = tl.getHeight();
        float used = lastH;
        if (rl != null) {
            canvas.translate(0, lastH + gapY);
            rl.draw(canvas);
            lastH = rl.getHeight();
            used += gapY + lastH;
        }
        if (el != null) {
            canvas.translate(0, lastH + gapY);
            el.draw(canvas);
            lastH = el.getHeight();
            used += gapY + lastH;
        }
        if (wl != null && used + gapY + wl.getHeight() <= availH) {
            canvas.translate(0, lastH + gapY);
            wl.draw(canvas);
        }
        canvas.restore();
    }

    private void drawExamText(Canvas canvas, Logic.ExamSlot s, RectF r, float sp) {
        Context ctx = getContext();
        float padX = Theme.dp(ctx, 3.5f), padY = Theme.dp(ctx, 3f);
        float availW = r.width() - 2 * padX;
        if (availW <= 8) return;
        String title = "考试 " + s.courseName;
        String time = s.time == null ? "" : s.time;
        TextPaint tp = new TextPaint(Paint.ANTI_ALIAS_FLAG);
        tp.setColor(Theme.accentInk);
        tp.setFakeBoldText(true);
        float size = 9.5f;
        if (measureHeight(sp * size, true, title, (int) availW) > r.height() * 0.6f) size = 8f;
        tp.setTextSize(sp * size);
        StaticLayout tl = build(tp, title, (int) availW);
        tp.setFakeBoldText(false);
        tp.setTextSize(sp * 7.5f);
        StaticLayout timeL = time.isEmpty() ? null : build(tp, time, (int) availW);

        canvas.save();
        canvas.clipRect(r.left + Theme.dp(ctx, 1), r.top + Theme.dp(ctx, 1), r.right - Theme.dp(ctx, 1), r.bottom - Theme.dp(ctx, 1));
        canvas.translate(r.left + padX, r.top + padY);
        tl.draw(canvas);
        if (timeL != null) {
            canvas.translate(0, tl.getHeight() + Theme.dp(ctx, 1));
            timeL.draw(canvas);
        }
        canvas.restore();
    }

    private static int withAlpha(int color, int alpha) {
        return (color & 0x00FFFFFF) | (alpha << 24);
    }

    @Override
    public boolean onTouchEvent(MotionEvent ev) {
        scaleDetector.onTouchEvent(ev);
        int act = ev.getActionMasked();
        switch (act) {
            case MotionEvent.ACTION_DOWN:
                downX = ev.getX();
                downY = ev.getY();
                maxMove = 0;
                return true;
            case MotionEvent.ACTION_POINTER_DOWN:
                downX = ev.getX();
                downY = ev.getY();
                maxMove = slop * 2;
                return true;
            case MotionEvent.ACTION_POINTER_UP: {
                int idx = ev.getActionIndex();
                int other = idx == 0 ? 1 : 0;
                downX = ev.getX(other);
                downY = ev.getY(other);
                maxMove = slop * 2;
                return true;
            }
            case MotionEvent.ACTION_MOVE:
                if (pinching || ev.getPointerCount() > 1) return true;
                float rawDx = ev.getX() - downX, rawDy = ev.getY() - downY;
                maxMove = Math.max(maxMove, (float) Math.hypot(rawDx, rawDy));
                if (zoom > 1.01f && maxMove > slop * 0.5f) {
                    panX += rawDx;
                    panY += rawDy;
                    downX = ev.getX();
                    downY = ev.getY();
                    clampPan();
                    saveZoom();
                    invalidate();
                }
                return true;
            case MotionEvent.ACTION_UP: {
                if (pinching) return true;
                if (maxMove < slop) {
                    long now = System.currentTimeMillis();
                    boolean doubleTap = now - lastTapMs < 280
                            && Math.hypot(ev.getX() - lastTapX, ev.getY() - lastTapY) < Theme.dp(getContext(), 36);
                    if (doubleTap) {
                        lastTapMs = 0;
                        toggleZoom(ev.getX(), ev.getY());
                        return true;
                    }
                    lastTapMs = now;
                    lastTapX = ev.getX();
                    lastTapY = ev.getY();
                    float cx = (ev.getX() - panX) / zoom;
                    float cy = (ev.getY() - panY) / zoom;
                    for (int i = blocks.size() - 1; i >= 0; i--) {
                        Block b = blocks.get(i);
                        if (b.r.contains(cx, cy)) {
                            if (listener != null) {
                                if (b.course != null) listener.onCourseTap(b.course);
                                else if (b.exam != null) listener.onExamTap(b.exam);
                            }
                            return true;
                        }
                    }
                    return true;
                }
                return true;
            }
            case MotionEvent.ACTION_CANCEL:
                lastTapMs = 0;
                pinching = false;
                return true;
            default:
                return super.onTouchEvent(ev);
        }
    }
}
