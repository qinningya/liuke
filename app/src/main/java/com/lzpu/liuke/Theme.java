package com.lzpu.liuke;

import android.graphics.Color;

/** 柳课的配色系统：三套界面风格（液态玻璃 / 经典 / 线稿）+ 三套主题色 + 浅色 / 深色。 */
public final class Theme {
    public static boolean dark;
    public static String accentId = "jade";
    public static String uiStyle = "classic"; // classic | glass | line（初次安装默认经典）
    public static int accent, accentSoft, accentInk, bg, surface, surfaceAlt, ink, ink2, ink3, line,
            todayTint, danger, ok, onAccent;
    public static int band, glassFill, glassFill2, glassStroke, glassNav, glowA, glowB, glassShadow;
    public static int[] courseBg = new int[6];
    public static int courseFg;
    public static int fontWeight = 0; // 0 标准 / 1 适中 / 2 加粗

    private Theme() {
    }

    public static boolean isGlass() {
        return "glass".equals(uiStyle);
    }

    public static boolean isLine() {
        return "line".equals(uiStyle);
    }

    public static int dp(android.content.Context c, float v) {
        return (int) (v * c.getResources().getDisplayMetrics().density + 0.5f);
    }

    public static void apply(String id, boolean isDark) {
        apply(id, isDark, "classic");
    }

    public static void apply(String id, boolean isDark, String style) {
        accentId = (id == null || id.isEmpty()) ? "jade" : id;
        uiStyle = (style == null || style.isEmpty()) ? "classic" : style;
        dark = isDark;

        if ("plum".equals(accentId)) {
            if (!dark) {
                accent = 0xFFA63D5F; accentSoft = 0xFFF8E7EE; accentInk = 0xFF8E2F4F;
            } else {
                accent = 0xFFF09DB8; accentSoft = 0xFF3A2029; accentInk = 0xFFF6B7CB;
            }
        } else if ("indigo".equals(accentId)) {
            if (!dark) {
                accent = 0xFF3B55B5; accentSoft = 0xFFE7EBFA; accentInk = 0xFF2F4699;
            } else {
                accent = 0xFF9DB1FF; accentSoft = 0xFF1E2540; accentInk = 0xFFB9C7FF;
            }
        } else {
            if (!dark) {
                accent = 0xFF167A63; accentSoft = 0xFFE3F2ED; accentInk = 0xFF11614F;
            } else {
                accent = 0xFF6FD3B4; accentSoft = 0xFF173029; accentInk = 0xFF8FE3CB;
            }
        }
        todayTint = accentSoft;
        onAccent = dark ? 0xFF101614 : 0xFFFFFFFF;

        if (!dark) {
            bg = 0xFFF8F6F2;
            surface = 0xFFFFFFFF;
            surfaceAlt = 0xFFF1EEE8;
            ink = 0xFF1D2320;
            ink2 = 0xFF4F5A54;
            ink3 = 0xFF8A938D;
            line = 0xFFE7E2DA;
            danger = 0xFFC0392B;
            ok = 0xFF1E8A5A;
            courseBg = new int[]{0xFFDCEFE6, 0xFFF6E3D5, 0xFFE4E6F4, 0xFFF3DFE6, 0xFFEDE8D4, 0xFFDDE8F2};
            courseFg = 0xFF22332E;
            band = 0xFFF2F1EE;
            glassFill = 0xF0FFFFFF;
            glassFill2 = 0xD8F2F5F2;
            glassStroke = 0x8FFFFFFF;
            glassNav = 0xEFF8F7F6;
            glowA = Theme.withAlpha(mix(accent, 0xFFFFFFFF, 0.72f), 0x38);
            glowB = Theme.withAlpha(mix(0xFF7CB8E8, 0xFFFFFFFF, 0.55f), 0x2C);
            glassShadow = 0x0C000000;
        } else {
            bg = 0xFF101412;
            surface = 0xFF171D1A;
            surfaceAlt = 0xFF1F2723;
            ink = 0xFFEAF1ED;
            ink2 = 0xFFADB9B2;
            ink3 = 0xFF7D8A83;
            line = 0xFF27312C;
            danger = 0xFFF08A84;
            ok = 0xFF7FD0A3;
            courseBg = new int[]{0xFF1C332C, 0xFF3A2B22, 0xFF252840, 0xFF3B2530, 0xFF353122, 0xFF23303E};
            courseFg = 0xFFEAF2EE;
            band = 0xFF1A201E;
            glassFill = 0xC0222C29;
            glassFill2 = 0xA41B2422;
            glassStroke = 0x3AFFFFFF;
            glassNav = 0xEE18201D;
            glowA = Theme.withAlpha(mix(accent, 0xFF000000, 0.55f), 0x4A);
            glowB = Theme.withAlpha(mix(0xFF4E7CA8, 0xFF000000, 0.55f), 0x38);
            glassShadow = 0x2A000000;
        }

        if (isLine()) {
            // 清爽线稿风格：接近参考图的白底与浅灰横线
            if (!dark) {
                bg = 0xFFF7F8F8;
                surface = 0xFFFFFFFF;
                surfaceAlt = 0xFFF1F3F4;
                line = 0xFFE4E7E9;
                todayTint = 0xFFF4FAF7;
                band = 0xFFF0F2F3;
            } else {
                bg = 0xFF111414;
                surface = 0xFF191E1E;
                surfaceAlt = 0xFF222929;
                line = 0xFF2A3232;
                todayTint = 0xFF162622;
                band = 0xFF171C1C;
            }
        } else if (isGlass()) {
            if (!dark) {
                bg = 0xFFEDF3F1;
                surfaceAlt = 0xFFE1EAE7;
                ink2 = 0xFF3D4842;
                ink3 = 0xFF647069;
                line = 0xFFDDE7E4;
                todayTint = mix(accentSoft, 0xFFFFFFFF, 0.45f);
                band = 0xE6E8EFEF;
                // 课程块与浅底拉开明显色差
                courseBg = new int[]{0xFFC6E6D7, 0xFFF5D5BC, 0xFFD2D9F4, 0xFFF2CBD9, 0xFFE8DEB8, 0xFFC8DDF2};
                courseFg = 0xFF1B2B26;
            } else {
                bg = 0xFF0D1312;
                surfaceAlt = 0xFF1C2623;
                ink2 = 0xFFBDCAC3;
                ink3 = 0xFF96A49C;
                line = 0xFF2B3834;
                todayTint = mix(accentSoft, 0xFF101412, 0.35f);
                band = 0x99202A28;
                courseBg = new int[]{0xFF1E4A3C, 0xFF4C3322, 0xFF2C3258, 0xFF4F2A3A, 0xFF453C1E, 0xFF1F3E57};
                courseFg = 0xFFF2F8F5;
            }
        }
    }

    public static int mix(int c1, int c2, float f) {
        int r = (int) (Color.red(c1) * (1 - f) + Color.red(c2) * f);
        int g = (int) (Color.green(c1) * (1 - f) + Color.green(c2) * f);
        int b = (int) (Color.blue(c1) * (1 - f) + Color.blue(c2) * f);
        return 0xFF000000 | (r << 16) | (g << 8) | b;
    }

    public static int withAlpha(int color, int alpha) {
        return (color & 0x00FFFFFF) | (alpha << 24);
    }
}
