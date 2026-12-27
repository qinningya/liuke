package com.lzpu.liuke;

import android.animation.Animator;
import android.animation.AnimatorListenerAdapter;
import android.animation.ValueAnimator;
import android.content.Context;
import android.view.MotionEvent;
import android.view.VelocityTracker;
import android.view.View;
import android.view.ViewConfiguration;
import android.view.animation.DecelerateInterpolator;
import android.widget.FrameLayout;

/** 固定标题下的翻周区域。拖动只改变预览进度，落定后才提交周次。 */
final class WeekPager extends FrameLayout {
    interface Pages {
        ScheduleView create(int week);
        void selected(int week);
        void reminderFolded(boolean folded);
    }

    private final Pages pages;
    private final PageMotion motion;
    private final int thisWeek, lastWeek, slop;
    private final View reminder;
    private ScheduleView current, preview;
    private int week, target, reminderHeight;
    private float expansion;
    private float progress, startX, startY, peak;
    private boolean tracking, dragging;
    private VelocityTracker velocity;
    private ValueAnimator settling;

    WeekPager(Context context, int week, int thisWeek, int lastWeek, View reminder, boolean folded,
              PageMotion motion, Pages pages) {
        super(context);
        this.week = week;
        this.thisWeek = thisWeek;
        this.lastWeek = lastWeek;
        this.reminder = reminder;
        expansion = folded ? 0f : 1f;
        this.motion = motion;
        this.pages = pages;
        slop = ViewConfiguration.get(context).getScaledTouchSlop();
        if (reminder != null) addView(reminder, new LayoutParams((MarginLayoutParams) reminder.getLayoutParams()));
        current = pages.create(week);
        addView(current);
    }

    // 两张课表各自按最终尺寸排版。拖动中只改显示属性，避免每帧重新排版课程文字。
    @Override
    protected void onMeasure(int widthSpec, int heightSpec) {
        if (reminder != null) {
            measureChildWithMargins(reminder, widthSpec, 0, heightSpec, 0);
            LayoutParams lp = (LayoutParams) reminder.getLayoutParams();
            reminderHeight = reminder.getMeasuredHeight() + lp.topMargin + lp.bottomMargin;
        }
        ((LayoutParams) current.getLayoutParams()).topMargin = inset(week);
        if (preview != null) ((LayoutParams) preview.getLayoutParams()).topMargin = inset(target);
        super.onMeasure(widthSpec, heightSpec);
    }

    private int inset(int number) {
        return number == thisWeek ? Math.round(reminderHeight * expansion) : 0;
    }

    @Override
    protected void onLayout(boolean changed, int l, int t, int r, int b) {
        super.onLayout(changed, l, t, r, b);
        showProgress(progress);
    }

    private void transform(ScheduleView grid, float offset, float top) {
        motion.apply(grid, offset, getWidth());
        // 保持两页的星期栏与底边对齐，提醒随手势向上收起或向下展开。
        float dy = top - grid.getTop();
        grid.setTranslationY(dy / 2f);
        if (grid.getHeight() > 0) grid.setScaleY(grid.getScaleX() * (1f - dy / grid.getHeight()));
    }

    private void showProgress(float value) {
        progress = value;
        float p = motion == PageMotion.NONE ? 0f : value;
        float visible = (week == thisWeek ? 1f - p : 0f) + (target == thisWeek ? p : 0f);
        visible *= expansion;
        float top = reminderHeight * visible;
        if (reminder != null) {
            reminder.setVisibility(visible > 0f ? VISIBLE : INVISIBLE);
            reminder.setTranslationY(top - reminderHeight);
            reminder.setAlpha(visible * visible);
        }
        int direction = Integer.compare(target, week);
        transform(current, -direction * p, top);
        if (preview != null) transform(preview, direction * (1f - p), top);
    }

    void toggleReminder() {
        if (tracking || settling != null || week != thisWeek || reminder == null) return;
        float end = expansion == 0f ? 1f : 0f;
        // 动画过程中复用已有课表，落定后再按可用空间重新排版一次。
        settling = ValueAnimator.ofFloat(expansion, end);
        settling.setDuration(motion == PageMotion.NONE ? 0 : 230);
        settling.setInterpolator(new DecelerateInterpolator(1.25f));
        settling.addUpdateListener(a -> {
            expansion = (float) a.getAnimatedValue();
            showProgress(0);
        });
        settling.addListener(new AnimatorListenerAdapter() {
            @Override public void onAnimationEnd(Animator animation) {
                settling = null;
                expansion = end;
                pages.reminderFolded(end == 0f);
                requestLayout();
            }
        });
        settling.start();
    }

    private void prepare(int number) {
        if (target == number) return;
        current.animate().cancel();
        if (preview != null) removeView(preview);
        target = number;
        peak = 0;
        preview = pages.create(number);
        preview.setImportantForAccessibility(IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS);
        addView(preview);
        showProgress(0f);
    }

    void goTo(int number) {
        if (tracking || number < 1 || number > lastWeek) return;
        if (settling != null) settling.end();
        if (number == week) return;
        prepare(number);
        settle(true, 0f);
    }

    @Override
    public boolean onInterceptTouchEvent(MotionEvent e) {
        if (settling != null) return true;
        switch (e.getActionMasked()) {
            case MotionEvent.ACTION_DOWN:
                stopTracking();
                startX = e.getX();
                startY = e.getY();
                tracking = !current.isZoomed() && startY >= current.getTop();
                if (tracking) {
                    velocity = VelocityTracker.obtain();
                    velocity.addMovement(e);
                }
                break;
            case MotionEvent.ACTION_POINTER_DOWN:
            case MotionEvent.ACTION_UP:
            case MotionEvent.ACTION_CANCEL:
                stopTracking();
                break;
            case MotionEvent.ACTION_MOVE:
                if (!tracking) break;
                velocity.addMovement(e);
                float dx = e.getX() - startX, dy = e.getY() - startY;
                if (Math.abs(dy) > slop && Math.abs(dy) >= Math.abs(dx)) {
                    stopTracking();
                } else if (Math.abs(dx) > slop && Math.abs(dx) > Math.abs(dy) * 1.2f) {
                    dragging = true;
                    drag(dx);
                    return true;
                }
                break;
        }
        return false;
    }

    private void drag(float dx) {
        int number = week + (dx < 0 ? 1 : -1);
        if (number < 1 || number > lastWeek) {
            if (preview != null) finish(false);
            if (motion != PageMotion.NONE) current.setTranslationX(dx * 0.12f);
            return;
        }
        prepare(number);
        float fraction = Math.max(0, Math.abs(dx) - slop) / Math.max(1, getWidth() - slop);
        showProgress(Math.min(1f, fraction));
        peak = Math.max(peak, progress);
    }

    @Override
    public boolean onTouchEvent(MotionEvent e) {
        if (!dragging) return true;
        velocity.addMovement(e);
        switch (e.getActionMasked()) {
            case MotionEvent.ACTION_MOVE:
                drag(e.getX() - startX);
                break;
            case MotionEvent.ACTION_UP:
                drag(e.getX() - startX);
                velocity.computeCurrentVelocity(1000);
                float speed = -Integer.compare(target, week) * velocity.getXVelocity();
                float fling = Theme.dp(getContext(), 650);
                // 回拉时优先取消，即使曾经拖过半屏，也不会因为早先的速度误翻。
                boolean retreat = peak - progress > 0.065f || speed < -fling;
                boolean advance = progress > 0.36f || (progress > 0.05f && speed > fling);
                stopTracking();
                settle(!retreat && advance, Math.abs(speed));
                break;
            case MotionEvent.ACTION_POINTER_DOWN:
            case MotionEvent.ACTION_CANCEL:
                stopTracking();
                settle(false, 0f);
                break;
        }
        return true;
    }

    private void stopTracking() {
        tracking = dragging = false;
        if (velocity != null) velocity.recycle();
        velocity = null;
    }

    private void settle(boolean commit, float speed) {
        if (preview == null) {
            current.animate().translationX(0f).setDuration(150).start();
            return;
        }
        float end = commit ? 1f : 0f;
        float remaining = Math.abs(end - progress);
        if (motion == PageMotion.NONE || remaining < 0.001f) {
            finish(commit);
            return;
        }
        long duration = (long) (110 + 210 * remaining);
        if (speed > 0) duration = Math.min(duration, (long) (1600 * remaining * getWidth() / speed));
        settling = ValueAnimator.ofFloat(progress, end);
        settling.setDuration(Math.max(100, duration));
        settling.setInterpolator(new DecelerateInterpolator(1.45f));
        settling.addUpdateListener(a -> showProgress((float) a.getAnimatedValue()));
        settling.addListener(new AnimatorListenerAdapter() {
            @Override public void onAnimationEnd(Animator animation) {
                settling = null;
                finish(commit);
            }
        });
        settling.start();
    }

    private void finish(boolean commit) {
        if (commit) {
            removeView(current);
            current = preview;
            current.setImportantForAccessibility(IMPORTANT_FOR_ACCESSIBILITY_AUTO);
            week = target;
        } else {
            removeView(preview);
        }
        preview = null;
        target = 0;
        showProgress(0f);
        if (commit) pages.selected(week);
    }

    @Override
    protected void onDetachedFromWindow() {
        stopTracking();
        if (settling != null) {
            settling.removeAllListeners();
            settling.cancel();
            settling = null;
        }
        super.onDetachedFromWindow();
    }
}
