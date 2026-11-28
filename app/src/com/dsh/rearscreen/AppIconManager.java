package com.dsh.rearscreen;

import android.content.ComponentName;
import android.content.Context;
import android.content.pm.PackageManager;

import com.dsh.rearscreen.data.StateStore;

/**
 * 通过 activity-alias 动态切换桌面应用图标（内置 3 套：像素小螃蟹 / 终端星芒 / 极光能量）。
 */
public final class AppIconManager {

    private static final String ALIAS_CRAB = "com.dsh.rearscreen.LauncherCrab";
    private static final String ALIAS_TERMINAL = "com.dsh.rearscreen.LauncherTerminal";
    private static final String ALIAS_AURORA = "com.dsh.rearscreen.LauncherAurora";

    private static final String[] KEYS = {
            StateStore.ICON_CRAB,
            StateStore.ICON_TERMINAL,
            StateStore.ICON_AURORA,
    };

    private static final String[] ALIASES = {
            ALIAS_CRAB,
            ALIAS_TERMINAL,
            ALIAS_AURORA,
    };

    private AppIconManager() { }

    public static String currentIcon(Context ctx) {
        if (ctx == null) return StateStore.ICON_CRAB;
        PackageManager pm = ctx.getPackageManager();
        for (int i = 0; i < KEYS.length; i++) {
            int state = pm.getComponentEnabledSetting(new ComponentName(ctx, ALIASES[i]));
            if (state == PackageManager.COMPONENT_ENABLED_STATE_ENABLED) {
                return KEYS[i];
            }
        }
        return StateStore.appIcon(ctx);
    }

    public static String labelFor(String key) {
        if (StateStore.ICON_TERMINAL.equals(key)) return "终端星芒";
        if (StateStore.ICON_AURORA.equals(key)) return "极光能量";
        return "像素小螃蟹";
    }

    public static void applyIcon(Context ctx, String rawKey) {
        if (ctx == null) return;
        String targetKey = normalize(rawKey);
        PackageManager pm = ctx.getPackageManager();
        String targetAlias = aliasFor(targetKey);

        // 先启用目标 alias，再禁用其余两个，确保桌面入口始终存在且不断流
        pm.setComponentEnabledSetting(
                new ComponentName(ctx, targetAlias),
                PackageManager.COMPONENT_ENABLED_STATE_ENABLED,
                PackageManager.DONT_KILL_APP
        );
        for (int i = 0; i < KEYS.length; i++) {
            if (!KEYS[i].equals(targetKey)) {
                pm.setComponentEnabledSetting(
                        new ComponentName(ctx, ALIASES[i]),
                        PackageManager.COMPONENT_ENABLED_STATE_DISABLED,
                        PackageManager.DONT_KILL_APP
                );
            }
        }
        StateStore.setAppIcon(ctx, targetKey);
    }

    private static String normalize(String key) {
        if (StateStore.ICON_TERMINAL.equals(key)) return StateStore.ICON_TERMINAL;
        if (StateStore.ICON_AURORA.equals(key)) return StateStore.ICON_AURORA;
        return StateStore.ICON_CRAB;
    }

    private static String aliasFor(String key) {
        if (StateStore.ICON_TERMINAL.equals(key)) return ALIAS_TERMINAL;
        if (StateStore.ICON_AURORA.equals(key)) return ALIAS_AURORA;
        return ALIAS_CRAB;
    }
}
