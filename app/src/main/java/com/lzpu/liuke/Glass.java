package com.lzpu.liuke;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.ColorFilter;
import android.graphics.LinearGradient;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.PixelFormat;
import android.graphics.RadialGradient;
import android.graphics.RectF;
import android.graphics.Shader;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.GradientDrawable;

/** 液态玻璃绘制引擎：环境光晕背景、半透明折射卡片、高光描边与镜面反射。零第三方依赖，API 24+。 */
public final class Glass {
    private Glass() {
    }

    /** 页面背景：Theme.bg 底色 + 柔和环境光斑，供半透明玻璃卡片透出层次。 */
    public static Drawable backdrop(Context c) {
        if (!Theme.isGlass()) return new GradientDrawable(GradientDrawable.Orientation.TOP_BOTTOM,
                new int[]{Theme.bg, Theme.bg});
        return new Backdrop(c);
    }

    /** 通用玻璃卡片 / 按钮背景；非玻璃模式回退为纯色圆角。 */
    public static Drawable surface(int baseFill, float radiusDp, Context c) {
        if (!Theme.isGlass()) {
            GradientDrawable g = new GradientDrawable();
            g.setColor(baseFill);
            g.setCornerRadius(Theme.dp(c, radiusDp));
            return g;
        }
        return new GlassSurface(baseFill, radiusDp, c, true);
    }

    /** 课表课程块：玻璃模式下为半透明着色玻璃 + 顶部高光；线稿模式为淡色方角块。 */
    public static Drawable course(int tint, float radiusDp, Context c) {
        if (!Theme.isGlass()) {
            GradientDrawable g = new GradientDrawable();
            g.setColor(tint);
            g.setCornerRadius(Theme.dp(c, radiusDp));
            if (Theme.isLine()) g.setStroke(Math.max(1, Theme.dp(c, 0.5f)), Theme.withAlpha(tint, 0x60));
            return g;
        }
        return new GlassSurface(tint, radiusDp, c, false);
    }

    /** 弹窗专用玻璃：高不透明度保证文字对比度，保留镜面高光与折射描边。 */
    public static Drawable dialog(Context c) {
        if (!Theme.isGlass()) {
            GradientDrawable g = new GradientDrawable();
            g.setColor(Theme.surface);
            g.setCornerRadius(Theme.dp(c, 20));
            return g;
        }
        return new DialogSurface(c);
    }

    /** 底部 / 侧边磨砂导航条背景。 */
    public static Drawable nav(boolean rail, Context c) {
        if (!Theme.isGlass()) {
            GradientDrawable g = new GradientDrawable();
            g.setColor(Theme.surface);
            return g;
        }
        return new NavSurface(rail, c);
    }

    private static class Backdrop extends Drawable {
        private final float d;
        private final Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);

        Backdrop(Context c) {
            d = c.getResources().getDisplayMetrics().density;
        }

        @Override
        public void draw(Canvas canvas) {
            RectF b = new RectF(getBounds());
            p.setShader(null);
            p.setColor(Theme.bg);
            canvas.drawRect(b, p);

            // 顶部主色光晕
            float r1 = Math.max(b.width(), b.height()) * 0.72f;
            p.setShader(new RadialGradient(b.width() * 0.08f, -b.height() * 0.06f, r1,
                    Theme.glowA, Theme.withAlpha(Theme.glowA, 0), Shader.TileMode.CLAMP));
            canvas.drawRect(b, p);

            // 右下冷色光晕
            float r2 = Math.max(b.width(), b.height()) * 0.68f;
            p.setShader(new RadialGradient(b.width() * 0.95f, b.height() * 0.92f, r2,
                    Theme.glowB, Theme.withAlpha(Theme.glowB, 0), Shader.TileMode.CLAMP));
            canvas.drawRect(b, p);

            // 中部微弱高光，让半透明面板有「浮起」感
            float r3 = Math.max(b.width(), b.height()) * 0.48f;
            int mid = Theme.dark ? 0x14000000 : 0x1EFFFFFF;
            p.setShader(new RadialGradient(b.width() * 0.55f, b.height() * 0.35f, r3,
                    mid, Theme.withAlpha(mid, 0), Shader.TileMode.CLAMP));
            canvas.drawRect(b, p);
        }

        @Override
        public void setAlpha(int alpha) { }

        @Override
        public void setColorFilter(ColorFilter colorFilter) { }

        @Override
        public int getOpacity() {
            return PixelFormat.OPAQUE;
        }
    }

    private static class GlassSurface extends Drawable {
        private final float radius, d;
        private final int tint;
        private final boolean card;
        private final Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Path clip = new Path();

        GlassSurface(int baseFill, float radiusDp, Context c, boolean isCard) {
            d = c.getResources().getDisplayMetrics().density;
            radius = radiusDp * d;
            tint = baseFill;
            card = isCard;
        }

        @Override
        public void draw(Canvas canvas) {
            RectF b = new RectF(getBounds());
            if (b.width() <= 1 || b.height() <= 1) return;
            float r = Math.min(radius, Math.min(b.width(), b.height()) * 0.5f);
            boolean accentTint = tint == Theme.accent || tint == Theme.accentSoft;
            boolean filled = tint != Theme.surface && tint != Theme.surfaceAlt && tint != Theme.accentSoft;

            // 柔和投影（略微下移，避免大面积压暗卡片主体）
            p.setStyle(Paint.Style.FILL);
            if (card && r >= 8 * d) {
                p.setShader(null);
                p.setColor(Theme.glassShadow);
                canvas.drawRoundRect(b.left + 0.5f * d, b.top + 3.5f * d,
                        b.right + 0.5f * d, b.bottom + 5 * d, r, r, p);
            }
            // 关键：Paint 的 alpha 会调制后续 Shader，必须先恢复不透明，否则整块玻璃变淡
            p.setAlpha(255);

            // 主体：半透明玻璃折射渐变
            int top, bottom;
            if (!card) {
                top = Theme.withAlpha(tint, Theme.dark ? 0xDE : 0xDC);
                bottom = Theme.withAlpha(Theme.mix(tint, Theme.glassFill2, 0.22f), Theme.dark ? 0xC0 : 0xC6);
            } else if (accentTint) {
                top = Theme.withAlpha(Theme.mix(Theme.accent, Theme.glassFill, 0.16f), 0xEE);
                bottom = Theme.withAlpha(Theme.mix(Theme.accent, Theme.glassFill2, 0.24f), 0xDE);
            } else {
                top = Theme.glassFill;
                bottom = Theme.glassFill2;
            }
            p.setShader(new LinearGradient(b.left, b.top, b.right, b.bottom, top, bottom, Shader.TileMode.CLAMP));
            canvas.drawRoundRect(b, r, r, p);

            // 玻璃内部：顶部镜面高光 + 角落折射彩光
            clip.reset();
            clip.addRoundRect(b, r, r, Path.Direction.CW);
            canvas.save();
            canvas.clipPath(clip);

            float glossH = Math.min(b.height() * (card ? 0.45f : 0.6f), 44 * d);
            int gloss = Theme.dark ? 0x28FFFFFF : 0x70FFFFFF;
            p.setShader(new LinearGradient(b.left, b.top, b.left, b.top + glossH,
                    gloss, Theme.withAlpha(gloss, 0), Shader.TileMode.CLAMP));
            canvas.drawRect(b.left, b.top, b.right, b.top + glossH, p);

            float gR = Math.max(b.width(), b.height()) * 0.85f;
            int refract = Theme.dark ? 0x1EFFFFFF : 0x36FFFFFF;
            p.setShader(new RadialGradient(b.left + b.width() * 0.08f, b.top + b.height() * 0.02f, gR,
                    refract, Theme.withAlpha(refract, 0), Shader.TileMode.CLAMP));
            canvas.drawRect(b, p);

            if (card) {
                int glow = Theme.withAlpha(Theme.accent, Theme.dark ? 0x18 : 0x0E);
                float glowR = Math.min(b.width(), b.height()) * 0.7f;
                p.setShader(new RadialGradient(b.right - b.width() * 0.04f, b.bottom - b.height() * 0.02f, glowR,
                        glow, Theme.withAlpha(glow, 0), Shader.TileMode.CLAMP));
                canvas.drawRect(b, p);
            }
            canvas.restore();

            // 高光描边：上亮下柔，模拟液态玻璃边缘折射
            int strokeTop = Theme.dark ? 0x4AFFFFFF : 0xB8FFFFFF;
            int strokeBot = Theme.dark ? 0x1EFFFFFF : Theme.withAlpha(Theme.accent, 0x2A);
            float inset = 0.6f * d;
            RectF sb = new RectF(b.left + inset, b.top + inset, b.right - inset, b.bottom - inset);
            p.setStyle(Paint.Style.STROKE);
            p.setStrokeWidth(Math.max(1f, 0.9f * d));
            p.setAlpha(255);
            p.setShader(new LinearGradient(sb.left, sb.top, sb.right, sb.bottom,
                    strokeTop, strokeBot, Shader.TileMode.CLAMP));
            canvas.drawRoundRect(sb, Math.max(0, r - inset), Math.max(0, r - inset), p);

            // 顶部细亮线
            if (r >= 8 * d) {
                p.setShader(null);
                p.setColor(Theme.dark ? 0x30FFFFFF : 0x8CFFFFFF);
                p.setStrokeWidth(Math.max(1f, 0.7f * d));
                canvas.drawLine(b.left + r * 0.55f, b.top + inset, b.right - r * 0.55f, b.top + inset, p);
            }
            p.setStyle(Paint.Style.FILL);
            p.setShader(null);
        }

        @Override
        public void setAlpha(int alpha) { }

        @Override
        public void setColorFilter(ColorFilter colorFilter) { }

        @Override
        public int getOpacity() {
            return PixelFormat.TRANSLUCENT;
        }
    }

    /** 高对比度液态玻璃弹窗：底色接近实色，文字始终清晰，边缘仍有玻璃质感。 */
    private static class DialogSurface extends Drawable {
        private final float d, r;
        private final Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Path clip = new Path();

        DialogSurface(Context c) {
            d = c.getResources().getDisplayMetrics().density;
            r = 20 * d;
        }

        @Override
        public void draw(Canvas canvas) {
            RectF b = new RectF(getBounds());
            if (b.width() <= 1 || b.height() <= 1) return;

            // 外投影，让弹窗从背景浮起
            p.setStyle(Paint.Style.FILL);
            p.setShader(null);
            p.setColor(Theme.dark ? 0x66000000 : 0x26000000);
            canvas.drawRoundRect(b.left + d, b.top + 4 * d, b.right + d, b.bottom + 7 * d, r, r, p);
            // 恢复不透明，避免投影 alpha 调制后续渐变
            p.setAlpha(255);

            int top = Theme.dark ? 0xF61F2925 : 0xFCFFFFFF;
            int bottom = Theme.dark ? 0xF218211D : 0xF5F9F8;
            p.setShader(new LinearGradient(b.left, b.top, b.right, b.bottom, top, bottom, Shader.TileMode.CLAMP));
            canvas.drawRoundRect(b, r, r, p);

            clip.reset();
            clip.addRoundRect(b, r, r, Path.Direction.CW);
            canvas.save();
            canvas.clipPath(clip);
            float glossH = Math.min(b.height() * 0.42f, 48 * d);
            int gloss = Theme.dark ? 0x14FFFFFF : 0x4AFFFFFF;
            p.setShader(new LinearGradient(b.left, b.top, b.left, b.top + glossH,
                    gloss, Theme.withAlpha(gloss, 0), Shader.TileMode.CLAMP));
            canvas.drawRect(b.left, b.top, b.right, b.top + glossH, p);
            float gR = Math.max(b.width(), b.height()) * 0.7f;
            int refract = Theme.dark ? 0x0EFFFFFF : 0x20FFFFFF;
            p.setShader(new RadialGradient(b.left + b.width() * 0.04f, b.top, gR,
                    refract, Theme.withAlpha(refract, 0), Shader.TileMode.CLAMP));
            canvas.drawRect(b, p);
            canvas.restore();

            float inset = 0.6f * d;
            RectF sb = new RectF(b.left + inset, b.top + inset, b.right - inset, b.bottom - inset);
            p.setStyle(Paint.Style.STROKE);
            p.setStrokeWidth(Math.max(1f, 0.9f * d));
            p.setAlpha(255);
            p.setShader(new LinearGradient(sb.left, sb.top, sb.right, sb.bottom,
                    Theme.dark ? 0x4AFFFFFF : 0xC8FFFFFF,
                    Theme.dark ? 0x22FFFFFF : Theme.withAlpha(Theme.accent, 0x38),
                    Shader.TileMode.CLAMP));
            canvas.drawRoundRect(sb, r - inset, r - inset, p);
            p.setStyle(Paint.Style.FILL);
            p.setShader(null);
        }

        @Override
        public void setAlpha(int alpha) { }

        @Override
        public void setColorFilter(ColorFilter colorFilter) { }

        @Override
        public int getOpacity() {
            return PixelFormat.TRANSLUCENT;
        }
    }

    private static class NavSurface extends Drawable {
        private final boolean rail;
        private final float d;
        private final Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);

        NavSurface(boolean isRail, Context c) {
            rail = isRail;
            d = c.getResources().getDisplayMetrics().density;
        }

        @Override
        public void draw(Canvas canvas) {
            RectF b = new RectF(getBounds());
            if (b.width() <= 1 || b.height() <= 1) return;
            p.setShader(new LinearGradient(b.left, b.top, b.right, b.bottom,
                    Theme.glassNav, Theme.withAlpha(Theme.glassNav, 0xC8), Shader.TileMode.CLAMP));
            canvas.drawRect(b, p);
            // 边缘高光分隔线
            p.setShader(null);
            p.setColor(Theme.dark ? 0x2EFFFFFF : 0x99FFFFFF);
            p.setStrokeWidth(Math.max(1f, 0.7f * d));
            if (rail) canvas.drawLine(b.right - 0.5f * d, b.top, b.right - 0.5f * d, b.bottom, p);
            else canvas.drawLine(b.left, b.top + 0.5f * d, b.right, b.top + 0.5f * d, p);
        }

        @Override
        public void setAlpha(int alpha) { }

        @Override
        public void setColorFilter(ColorFilter colorFilter) { }

        @Override
        public int getOpacity() {
            return PixelFormat.TRANSLUCENT;
        }
    }
}
