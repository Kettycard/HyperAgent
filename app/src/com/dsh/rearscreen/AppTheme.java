package com.dsh.rearscreen;

import android.content.Context;
import android.content.res.Configuration;
import android.os.Build;

import com.dsh.rearscreen.data.StateStore;

/**
 * Dual-theme design tokens:
 *  - HyperOS ("hyperos"): Xiaomi HyperOS glass/radiant aesthetic (deep/light adaptive)
 *  - Material You ("material"): Android 12+ dynamic wallpaper tonal palette + Expressive shapes
 */
public final class AppTheme {

    public final boolean isMaterial;
    public final boolean isNight;

    public final int bg;
    public final int card;
    public final int cardElevated;
    public final int cardStroke;
    public final int divider;
    public final int ink;
    public final int ink2;
    public final int ink3;
    public final int accent;
    public final int accentSoft;
    public final int accentOnPrimary;
    public final int good;
    public final int warn;
    public final int bad;
    public final int chipIdleBg;
    public final int heroStart;
    public final int heroEnd;
    public final int trackBg;

    public final int cardRadiusDp;
    public final int buttonRadiusDp;

    private AppTheme(boolean isMaterial, boolean isNight,
                     int bg, int card, int cardElevated, int cardStroke, int divider,
                     int ink, int ink2, int ink3,
                     int accent, int accentSoft, int accentOnPrimary,
                     int good, int warn, int bad, int chipIdleBg,
                     int heroStart, int heroEnd, int trackBg,
                     int cardRadiusDp, int buttonRadiusDp) {
        this.isMaterial = isMaterial;
        this.isNight = isNight;
        this.bg = bg;
        this.card = card;
        this.cardElevated = cardElevated;
        this.cardStroke = cardStroke;
        this.divider = divider;
        this.ink = ink;
        this.ink2 = ink2;
        this.ink3 = ink3;
        this.accent = accent;
        this.accentSoft = accentSoft;
        this.accentOnPrimary = accentOnPrimary;
        this.good = good;
        this.warn = warn;
        this.bad = bad;
        this.chipIdleBg = chipIdleBg;
        this.heroStart = heroStart;
        this.heroEnd = heroEnd;
        this.trackBg = trackBg;
        this.cardRadiusDp = cardRadiusDp;
        this.buttonRadiusDp = buttonRadiusDp;
    }

    public static AppTheme of(Context ctx) {
        boolean night = isNightMode(ctx);
        if (StateStore.isMaterialTheme(ctx)) {
            return material(ctx, night);
        }
        return hyperos(night);
    }

    public static boolean isNightMode(Context ctx) {
        int mask = ctx.getResources().getConfiguration().uiMode & Configuration.UI_MODE_NIGHT_MASK;
        return mask != Configuration.UI_MODE_NIGHT_NO;
    }

    private static AppTheme hyperos(boolean night) {
        if (night) {
            return new AppTheme(
                    false, true,
                    0xFF0B0C10, // bg
                    0xFF151821, // card
                    0xFF1D2230, // cardElevated
                    0x22FFFFFF, // cardStroke
                    0x1AFFFFFF, // divider
                    0xFFF5F6FA, // ink
                    0xFFB4BAC8, // ink2
                    0xFF7B8396, // ink3
                    0xFF3482FF, // accent (HyperOS blue)
                    0x2A3482FF, // accentSoft
                    0xFFFFFFFF, // accentOnPrimary
                    0xFF34D399, // good
                    0xFFFBBF24, // warn
                    0xFFF87171, // bad
                    0xFF1F2430, // chipIdleBg
                    0xFF182438, // heroStart
                    0xFF131722, // heroEnd
                    0x22FFFFFF, // trackBg
                    24, 16
            );
        }
        return new AppTheme(
                false, false,
                0xFFF3F5F9, // bg
                0xFFFFFFFF, // card
                0xFFEEF2F9, // cardElevated
                0x10000000, // cardStroke
                0x12000000, // divider
                0xFF12151C, // ink
                0xFF535B6E, // ink2
                0xFF8A92A6, // ink3
                0xFF0D84FF, // accent
                0x1A0D84FF, // accentSoft
                0xFFFFFFFF, // accentOnPrimary
                0xFF10B981, // good
                0xFFD97706, // warn
                0xFFEF4444, // bad
                0xFFE9EEF7, // chipIdleBg
                0xFFEAF2FF, // heroStart
                0xFFFFFFFF, // heroEnd
                0x14000000, // trackBg
                24, 16
        );
    }

    private static AppTheme material(Context ctx, boolean night) {
        int accent = night ? 0xFFB8C4FF : 0xFF4355B9;
        int accentSoft = night ? 0xFF2D3B7E : 0xFFDDE1FF;
        int onPrimary = night ? 0xFF102068 : 0xFFFFFFFF;
        int bg = night ? 0xFF111318 : 0xFFFAF8FF;
        int card = night ? 0xFF1D2026 : 0xFFF1EFF7;
        int cardHigh = night ? 0xFF282B33 : 0xFFE6E4EE;
        int ink = night ? 0xFFE3E2E9 : 0xFF1A1B21;
        int ink2 = night ? 0xFFC5C6D0 : 0xFF45464F;
        int ink3 = night ? 0xFF8F909A : 0xFF757680;
        int heroStart = night ? 0xFF242B3E : 0xFFE3E7FF;
        int heroEnd = cardHigh;

        if (Build.VERSION.SDK_INT >= 31) {
            try {
                if (night) {
                    accent = ctx.getColor(android.R.color.system_accent1_200);
                    accentSoft = ctx.getColor(android.R.color.system_accent1_700);
                    onPrimary = ctx.getColor(android.R.color.system_accent1_900);
                    bg = ctx.getColor(android.R.color.system_neutral1_900);
                    card = ctx.getColor(android.R.color.system_neutral1_800);
                    cardHigh = ctx.getColor(android.R.color.system_neutral2_800);
                    ink = ctx.getColor(android.R.color.system_neutral1_50);
                    ink2 = ctx.getColor(android.R.color.system_neutral2_200);
                    ink3 = ctx.getColor(android.R.color.system_neutral2_400);
                    heroStart = ctx.getColor(android.R.color.system_accent2_800);
                    heroEnd = card;
                } else {
                    accent = ctx.getColor(android.R.color.system_accent1_600);
                    accentSoft = ctx.getColor(android.R.color.system_accent1_100);
                    onPrimary = 0xFFFFFFFF;
                    bg = ctx.getColor(android.R.color.system_neutral1_10);
                    card = ctx.getColor(android.R.color.system_neutral1_50);
                    cardHigh = ctx.getColor(android.R.color.system_neutral2_100);
                    ink = ctx.getColor(android.R.color.system_neutral1_900);
                    ink2 = ctx.getColor(android.R.color.system_neutral2_700);
                    ink3 = ctx.getColor(android.R.color.system_neutral2_500);
                    heroStart = ctx.getColor(android.R.color.system_accent1_50);
                    heroEnd = card;
                }
            } catch (Throwable ignored) { }
        }

        return new AppTheme(
                true, night,
                bg, card, cardHigh,
                0x00000000, // Material 3 tonal surfaces do not use hard borders
                night ? 0x18FFFFFF : 0x12000000,
                ink, ink2, ink3,
                accent, accentSoft, onPrimary,
                night ? 0xFF6EE7B7 : 0xFF0F9D58,
                night ? 0xFFFCD34D : 0xFFD97706,
                night ? 0xFFFCA5A5 : 0xFFD93025,
                cardHigh,
                heroStart, heroEnd,
                night ? 0x26FFFFFF : 0x18000000,
                28, 26
        );
    }
}
