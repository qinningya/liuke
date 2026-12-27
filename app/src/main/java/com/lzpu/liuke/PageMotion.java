package com.lzpu.liuke;

import android.view.View;

/** 周课表和底部页签共用同一份动效设置。offset 是相对屏幕中心的有符号页数。 */
enum PageMotion {
    SLIDE("平移"), SOFT("轻推"), CARD("卡片"), FADE("淡入淡出"), ZOOM("缩放"), NONE("无动画");

    final String label;

    PageMotion(String label) {
        this.label = label;
    }

    static PageMotion selected(Store store) {
        String fallback = store.prefBool("page_anim", true) ? SLIDE.name() : NONE.name();
        try {
            return valueOf(store.prefStr("page_motion", fallback));
        } catch (IllegalArgumentException ignored) {
            return SLIDE;
        }
    }

    void apply(View page, float offset, int width) {
        float distance = Math.abs(offset);
        float translation = offset * width;
        float alpha = 1f;
        float scale = 1f;
        switch (this) {
            case SOFT:
                translation *= 0.23f;
                alpha = fade(distance);
                break;
            case CARD:
                scale = 1f - 0.14f * distance;
                alpha = 1f - 0.48f * distance;
                break;
            case FADE:
                translation = 0;
                alpha = fade(distance);
                break;
            case ZOOM:
                translation = 0;
                alpha = fade(distance);
                scale = 1f - 0.16f * offset;
                break;
            default:
                break;
        }
        page.setTranslationX(translation);
        page.setAlpha(alpha);
        page.setScaleX(scale);
        page.setScaleY(scale);
    }

    private static float fade(float distance) {
        // 缩短两页文字重叠的时间，避免密集课表在半程出现重影。
        float t = Math.min(1f, distance * 1.65f);
        return 1f - t * t * (3f - 2f * t);
    }
}
