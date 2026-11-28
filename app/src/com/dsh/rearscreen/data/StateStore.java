package com.dsh.rearscreen.data;

import android.content.Context;
import android.content.SharedPreferences;

import java.util.concurrent.CopyOnWriteArrayList;

/**
 * The single reading the whole app shares: the poller writes it, the rear panel and the
 * settings screen read it. Persisted so a restarted panel paints the last known state before
 * the first poll comes back.
 */
public final class StateStore {

    public interface Listener { void onState(AgentState s); }

    private static final String PREFS = "rearscreen";
    private static final String K_STATE = "last_state";
    private static final String K_SOURCE = "source";
    private static final String K_INTERVAL = "interval_sec";
    private static final String K_ENABLED = "panel_enabled";
    private static final String K_REAREYE_ENABLED = "reareye_enabled";
    private static final String K_REAREYE_STYLE = "reareye_style_v2";
    private static final String K_ALERT_VIBRATE = "alert_vibrate";
    private static final String K_FOCUS_ENABLED = "focus_enabled";
    private static final String K_METRIC_MODE = "metric_mode";
    private static final String K_ROTATE_SEC = "rotate_sec";
    private static final String K_UI_THEME = "ui_theme";
    private static final String K_ISLAND_SHOW_PC = "island_show_pc";
    private static final String K_LOCK_EVENTS_ONLY = "lock_events_only";
    private static final String K_PET_SKIN = "pet_skin";
    private static final String K_APP_ICON = "app_icon";
    private static final String K_SCHEDULED_RESET_PREFIX = "scheduled_reset_";
    private static final String K_NOTIFIED_RESET_PREFIX = "notified_reset_";
    private static final String K_DISPLAY = "display_id";
    private static final String K_STRATEGY = "launch_strategy";
    private static final String SEP = "\u0001";

    public static final String MODE_ROTATE = "rotate";
    public static final String MODE_CPU = "cpu";
    public static final String MODE_GPU = "gpu";
    public static final String THEME_HYPEROS = "hyperos";
    public static final String THEME_MATERIAL = "material";

    public static final String SKIN_CORAL = "coral";
    public static final String SKIN_EMERALD = "emerald";
    public static final String SKIN_AURORA = "aurora";

    public static final String ICON_CRAB = "crab";
    public static final String ICON_TERMINAL = "terminal";
    public static final String ICON_AURORA = "aurora";

    public static final String STYLE_PET = "pet";
    public static final String STYLE_A = "minimal";
    public static final String STYLE_B = "capsule";
    public static final String STYLE_C = "glass";
    public static final String STYLE_D = "progress";

    /** Fields per record: fetched, ok, active, status, detail, updated. */
    private static final int FIELDS = 6;

    private static final CopyOnWriteArrayList<Listener> LISTENERS = new CopyOnWriteArrayList<>();
    private static volatile AgentState current = AgentState.offline("还没取过");

    private StateStore() { }

    public static AgentState current() { return current; }

    public static void addListener(Listener l) { if (!LISTENERS.contains(l)) LISTENERS.add(l); }
    public static void removeListener(Listener l) { LISTENERS.remove(l); }

    public static void publish(Context ctx, AgentState s) {
        current = s;
        if (ctx != null) prefs(ctx).edit().putString(K_STATE, encode(s)).apply();
        for (Listener l : LISTENERS) {
            try { l.onState(s); } catch (Throwable ignored) { }
        }
    }

    public static AgentState load(Context ctx) {
        String raw = prefs(ctx).getString(K_STATE, null);
        if (raw == null) return current;
        String[] p = raw.split(SEP, -1);
        if (p.length < FIELDS) return current;
        // A record written before the "waiting" state was removed has one extra field in the
        // middle. Reading by offset from the end keeps a live install from painting garbage on
        // its first frame after the update.
        final int s = p.length - 3;   // status, detail, updated are the last three
        try {
            boolean ok = Boolean.parseBoolean(p[1]);
            // Agents are not persisted: they describe what is running right now, and a stale
            // mark on the first frame would be a claim we cannot back. The first poll fills it.
            return new AgentState(ok, ok ? "" : "断线", Integer.parseInt(p[2]), p[s], null,
                    p[s + 1], Long.parseLong(p[s + 2]), Long.parseLong(p[0]), "");
        } catch (Throwable t) {
            return current;
        }
    }

    private static String encode(AgentState s) {
        return s.fetchedMs + SEP + s.ok + SEP + s.active + SEP
                + s.status + SEP + s.detail + SEP + s.updatedMs;
    }

    public static SharedPreferences prefs(Context ctx) {
        return ctx.getApplicationContext().getSharedPreferences(PREFS, Context.MODE_PRIVATE);
    }

    public static String source(Context c) {
        return prefs(c).getString(K_SOURCE, StatusSource.DEFAULT_URL);
    }
    public static void setSource(Context c, String v) {
        prefs(c).edit().putString(K_SOURCE, v).apply();
    }

    public static int intervalSec(Context c) {
        return prefs(c).getInt(K_INTERVAL, 4);
    }
    public static void setIntervalSec(Context c, int v) {
        prefs(c).edit().putInt(K_INTERVAL, Math.max(2, Math.min(60, v))).apply();
    }

    public static boolean enabled(Context c) {
        return prefs(c).getBoolean(K_ENABLED, false);
    }
    public static void setEnabled(Context c, boolean v) {
        prefs(c).edit().putBoolean(K_ENABLED, v).apply();
    }

    public static boolean focusEnabled(Context c) {
        return prefs(c).getBoolean(K_FOCUS_ENABLED, true);
    }
    public static void setFocusEnabled(Context c, boolean v) {
        prefs(c).edit().putBoolean(K_FOCUS_ENABLED, v).apply();
    }

    public static boolean reareyeEnabled(Context c) {
        return prefs(c).getBoolean(K_REAREYE_ENABLED, true);
    }
    public static void setReareyeEnabled(Context c, boolean v) {
        prefs(c).edit().putBoolean(K_REAREYE_ENABLED, v).apply();
    }

    public static String reareyeStyle(Context c) {
        String s = prefs(c).getString(K_REAREYE_STYLE, STYLE_PET);
        if (STYLE_PET.equals(s) || STYLE_A.equals(s) || STYLE_B.equals(s)
                || STYLE_C.equals(s) || STYLE_D.equals(s)) return s;
        return STYLE_PET;
    }
    public static void setReareyeStyle(Context c, String style) {
        String v = (STYLE_PET.equals(style) || STYLE_A.equals(style) || STYLE_B.equals(style)
                || STYLE_C.equals(style) || STYLE_D.equals(style))
                ? style : STYLE_PET;
        prefs(c).edit().putString(K_REAREYE_STYLE, v).apply();
    }

    public static boolean alertVibrate(Context c) {
        return prefs(c).getBoolean(K_ALERT_VIBRATE, true);
    }
    public static void setAlertVibrate(Context c, boolean v) {
        prefs(c).edit().putBoolean(K_ALERT_VIBRATE, v).apply();
    }

    public static String metricMode(Context c) {
        String m = prefs(c).getString(K_METRIC_MODE, MODE_ROTATE);
        if (MODE_CPU.equals(m) || MODE_GPU.equals(m)) return m;
        return MODE_ROTATE;
    }
    public static void setMetricMode(Context c, String mode) {
        String v = (MODE_CPU.equals(mode) || MODE_GPU.equals(mode)) ? mode : MODE_ROTATE;
        prefs(c).edit().putString(K_METRIC_MODE, v).apply();
    }
    public static String cycleMetricMode(Context c) {
        String cur = metricMode(c);
        String next = MODE_ROTATE.equals(cur) ? MODE_CPU : (MODE_CPU.equals(cur) ? MODE_GPU : MODE_ROTATE);
        setMetricMode(c, next);
        return next;
    }

    public static int rotateSec(Context c) {
        return prefs(c).getInt(K_ROTATE_SEC, 6);
    }
    public static void setRotateSec(Context c, int sec) {
        prefs(c).edit().putInt(K_ROTATE_SEC, Math.max(3, Math.min(30, sec))).apply();
    }

    public static String uiTheme(Context c) {
        String v = prefs(c).getString(K_UI_THEME, THEME_HYPEROS);
        return THEME_MATERIAL.equals(v) ? THEME_MATERIAL : THEME_HYPEROS;
    }
    public static void setUiTheme(Context c, String theme) {
        String v = THEME_MATERIAL.equals(theme) ? THEME_MATERIAL : THEME_HYPEROS;
        prefs(c).edit().putString(K_UI_THEME, v).apply();
    }
    public static boolean isMaterialTheme(Context c) {
        return THEME_MATERIAL.equals(uiTheme(c));
    }

    public static boolean islandShowPc(Context c) {
        return prefs(c).getBoolean(K_ISLAND_SHOW_PC, false);
    }
    public static void setIslandShowPc(Context c, boolean v) {
        prefs(c).edit().putBoolean(K_ISLAND_SHOW_PC, v).apply();
    }

    public static boolean lockEventsOnly(Context c) {
        return prefs(c).getBoolean(K_LOCK_EVENTS_ONLY, true);
    }
    public static void setLockEventsOnly(Context c, boolean v) {
        prefs(c).edit().putBoolean(K_LOCK_EVENTS_ONLY, v).apply();
    }

    public static String petSkin(Context c) {
        String s = prefs(c).getString(K_PET_SKIN, SKIN_CORAL);
        if (SKIN_EMERALD.equals(s) || SKIN_AURORA.equals(s)) return s;
        return SKIN_CORAL;
    }
    public static void setPetSkin(Context c, String skin) {
        String v = (SKIN_EMERALD.equals(skin) || SKIN_AURORA.equals(skin)) ? skin : SKIN_CORAL;
        prefs(c).edit().putString(K_PET_SKIN, v).apply();
    }

    public static String appIcon(Context c) {
        String s = prefs(c).getString(K_APP_ICON, ICON_CRAB);
        if (ICON_TERMINAL.equals(s) || ICON_AURORA.equals(s)) return s;
        return ICON_CRAB;
    }
    public static void setAppIcon(Context c, String icon) {
        String v = (ICON_TERMINAL.equals(icon) || ICON_AURORA.equals(icon)) ? icon : ICON_CRAB;
        prefs(c).edit().putString(K_APP_ICON, v).apply();
    }

    public static long scheduledResetSec(Context c, String agent) {
        return prefs(c).getLong(K_SCHEDULED_RESET_PREFIX + safeKey(agent), 0L);
    }
    public static void setScheduledResetSec(Context c, String agent, long sec) {
        prefs(c).edit().putLong(K_SCHEDULED_RESET_PREFIX + safeKey(agent), Math.max(0L, sec)).apply();
    }

    public static long notifiedResetSec(Context c, String agent) {
        return prefs(c).getLong(K_NOTIFIED_RESET_PREFIX + safeKey(agent), 0L);
    }
    public static void setNotifiedResetSec(Context c, String agent, long sec) {
        prefs(c).edit().putLong(K_NOTIFIED_RESET_PREFIX + safeKey(agent), Math.max(0L, sec)).apply();
    }

    private static String safeKey(String agent) {
        return agent == null ? "unknown" : agent.trim().toLowerCase(java.util.Locale.ROOT);
    }

    /**
     * The display the panel is meant for, or -1 when it has not been decided yet.
     *
     * {@link android.view.Display#DEFAULT_DISPLAY} is never a valid answer here. A plain
     * spinner set its adapter fires onItemSelected(0), which once stored "display 0" — and the
     * panel then drew across the front screen while reporting success. The main display is
     * filtered on both the way in and the way out, so a stale 0 in preferences cannot survive.
     */
    public static int displayId(Context c) {
        int v = prefs(c).getInt(K_DISPLAY, -1);
        return v == android.view.Display.DEFAULT_DISPLAY ? -1 : v;
    }

    public static void setDisplayId(Context c, int v) {
        if (v == android.view.Display.DEFAULT_DISPLAY) return;
        prefs(c).edit().putInt(K_DISPLAY, v).apply();
    }

    public static String strategy(Context c) {
        return prefs(c).getString(K_STRATEGY, "auto");
    }
    public static void setStrategy(Context c, String v) {
        prefs(c).edit().putString(K_STRATEGY, v).apply();
    }
}
