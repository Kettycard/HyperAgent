package com.dsh.rearscreen;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.content.Context;
import android.content.Intent;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.RectF;
import android.graphics.Typeface;
import android.graphics.drawable.Icon;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.VibrationEffect;
import android.os.Vibrator;
import android.provider.Settings;
import android.view.View;
import android.widget.RemoteViews;

import com.dsh.rearscreen.data.AgentState;
import com.dsh.rearscreen.data.StateStore;
import com.dsh.rearscreen.ui.PixelCrabRenderer;

import org.json.JSONArray;
import org.json.JSONObject;

import java.lang.reflect.Method;
import java.nio.charset.StandardCharsets;
import java.util.HashMap;
import java.util.Locale;
import java.util.Map;

/**
 * Dual-look notification & HyperOS Super Island builder:
 *  - HyperOS theme: Xiaomi HyperOS styled Super Island (pixel crab mascot + optional PC toggle)
 *  - Material You theme: Android 16 ProgressStyle / Live Updates + dynamic wallpaper accent
 *  - Lock-screen event alerts: on-demand only (approval, aborted, completed, quota restored)
 */
public final class HyperFocusNotification {

    public static final String CHANNEL_ID = "hyper_focus_island_v2";
    public static final String KEEPALIVE_CHANNEL_ID = "hyper_keepalive_silent_v1";
    public static final String ALERT_CHANNEL_ID = "hyper_agent_alert_v1";
    private static final int ALERT_ID_APPROVAL = 42;
    private static final int ALERT_ID_ABORTED = 43;
    private static final int ALERT_ID_COMPLETED = 44;
    private static final int ALERT_ID_QUOTA_RESTORED = 45;
    private static final int ALERT_ID_RATE_LIMIT = 46;
    private static final String CHANNEL_NAME = "HyperAgent 实时状态";
    private static final String PIC_STATUS = "miui.focus.pic_status";
    private static final String PIC_TILE = "miui.focus.pic_tile";
    private static final String PIC_TILE_DARK = "miui.focus.pic_tile_dark";
    private static final String ACTION_TOGGLE_KEY = "miui.focus.action_toggle";
    private static final String ACTION_REFRESH_KEY = "miui.focus.action_refresh";
    private static final int MAX_PARAM_BYTES = 2800;

    private static final Map<String, Icon> ICON_CACHE = new HashMap<>();

    private HyperFocusNotification() { }

    public static void createChannel(Context ctx) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return;
        NotificationManager nm = ctx.getSystemService(NotificationManager.class);
        if (nm == null) return;
        NotificationChannel ch = new NotificationChannel(
                CHANNEL_ID, CHANNEL_NAME, NotificationManager.IMPORTANCE_HIGH);
        ch.setDescription("实时显示 AI Agent 与超级岛状态（高优先级静音）");
        ch.setShowBadge(false);
        ch.setSound(null, null);
        ch.enableVibration(false);
        ch.enableLights(false);
        ch.setLockscreenVisibility(Notification.VISIBILITY_SECRET);
        ch.setBypassDnd(false);
        nm.createNotificationChannel(ch);

        NotificationChannel keepCh = new NotificationChannel(
                KEEPALIVE_CHANNEL_ID, "HyperAgent 后台守护", NotificationManager.IMPORTANCE_MIN);
        keepCh.setDescription("Agent 待机时静默保持连接，不打扰下拉通知与超级岛");
        keepCh.setShowBadge(false);
        keepCh.setSound(null, null);
        keepCh.enableVibration(false);
        keepCh.enableLights(false);
        keepCh.setLockscreenVisibility(Notification.VISIBILITY_SECRET);
        nm.createNotificationChannel(keepCh);

        NotificationChannel alertCh = new NotificationChannel(
                ALERT_CHANNEL_ID, "Agent 关键事件与额度恢复提醒", NotificationManager.IMPORTANCE_HIGH);
        alertCh.setDescription("仅在需要审批、突然停止、任务完成或额度恢复可用时在锁屏提醒");
        alertCh.setShowBadge(true);
        alertCh.setSound(null, null);
        alertCh.enableVibration(false);
        alertCh.enableLights(true);
        alertCh.setLockscreenVisibility(Notification.VISIBILITY_PUBLIC);
        nm.createNotificationChannel(alertCh);
    }

    public static void notifyAlert(Context ctx, AgentState s) {
        if (ctx == null || s == null || !s.alert.isActive()) return;
        if (s.alert.isRateLimit()) {
            String msg = s.alert.message.isEmpty() ? "模型额度已用尽" : s.alert.message;
            String rst = AgentState.QuotaInfo.formatResetClock(s.alert.resetAtSec);
            notifyLockEvent(ctx, "rate_limit", s.alert.agent,
                    s.alert.title.isEmpty() ? "额度已满" : s.alert.title,
                    msg, rst.isEmpty() ? "充电中" : (rst + "恢复"), 0xFFEF4444);
        } else if (s.alert.isAborted()) {
            String msg = s.alert.message.isEmpty() ? "会话意外中断，请回电脑查看" : s.alert.message;
            notifyLockEvent(ctx, "aborted", s.alert.agent,
                    s.alert.title.isEmpty() ? "任务突然停止" : s.alert.title,
                    msg, "需排查", 0xFFF87171);
        } else {
            String msg = s.alert.message.isEmpty() ? "请前往电脑确认处理" : s.alert.message;
            String shortTxt = "去确认";
            notifyLockEvent(ctx, "approval", s.alert.agent,
                    s.alert.title.isEmpty() ? "等待你审批确认" : s.alert.title,
                    msg, shortTxt, 0xFFF59E0B);
        }
    }

    public static void notifyLockEvent(
            Context ctx,
            String eventType,
            String agent,
            String title,
            String message,
            String shortText,
            int colorInt
    ) {
        if (ctx == null) return;
        try {
            createChannel(ctx);
            NotificationManager nm = ctx.getSystemService(NotificationManager.class);
            if (nm == null) return;

            PendingIntent openPi = PendingIntent.getActivity(ctx, 202,
                    new Intent(ctx, MainActivity.class),
                    PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);

            String mood = moodForEvent(eventType);
            String skin = StateStore.petSkin(ctx);
            Icon crabIcon = PixelCrabRenderer.createBadgeIcon(mood, skin, 100, colorInt);

            Notification.Builder b = Build.VERSION.SDK_INT >= Build.VERSION_CODES.O
                    ? new Notification.Builder(ctx, ALERT_CHANNEL_ID)
                    : new Notification.Builder(ctx);
            b.setSmallIcon(StateStore.isMaterialTheme(ctx) ? R.drawable.ic_stat_material : R.drawable.ic_stat_hyper)
                    .setLargeIcon(crabIcon)
                    .setColor(colorInt)
                    .setContentTitle(title)
                    .setContentText(message)
                    .setStyle(new Notification.BigTextStyle().bigText(message))
                    .setAutoCancel(true)
                    .setOnlyAlertOnce(false)
                    .setVisibility(Notification.VISIBILITY_PUBLIC)
                    .setPriority(Notification.PRIORITY_HIGH)
                    .setGroup("hyper_event_" + eventType)
                    .setContentIntent(openPi);

            if ("completed".equals(eventType) || "quota_restored".equals(eventType)) {
                b.setTimeoutAfter(90_000L);
            }

            if (Build.VERSION.SDK_INT >= 36) {
                b.setShortCriticalText(shortText.length() > 7 ? shortText.substring(0, 7) : shortText);
            }

            if (!StateStore.isMaterialTheme(ctx) && StateStore.focusEnabled(ctx)) {
                String accentHex = toHex(colorInt);
                String accentEndHex = eventAccentEndHex(eventType, accentHex);
                int accentEndInt = Color.parseColor(accentEndHex);
                String islandTitle = eventIslandTitle(eventType, title);
                String extraTitle = eventExtraTitle(eventType);
                String sub = (agent == null || agent.trim().isEmpty()) ? "HyperAgent" : clip(agent, 14);
                int prog = eventProgress(eventType);
                if ("rate_limit".equals(eventType) && prog <= 0) prog = 12;

                String picStatusKey = picKey(PIC_STATUS, mood, skin);
                String picTileKey = picKey(PIC_TILE, mood, skin);
                String picTileDarkKey = picKey(PIC_TILE_DARK, mood, skin);

                Icon tileLight = Icon.createWithBitmap(
                        PixelCrabRenderer.createRoundedTileBitmap(mood, skin, colorInt, false, 112));
                Icon tileDark = Icon.createWithBitmap(
                        PixelCrabRenderer.createRoundedTileBitmap(mood, skin, colorInt, true, 112));

                Bundle extras = new Bundle();
                Bundle pics = new Bundle();
                pics.putParcelable(picStatusKey, crabIcon);
                pics.putParcelable(picTileKey, tileLight);
                pics.putParcelable(picTileDarkKey, tileDark);
                extras.putBundle("miui.focus.pics", pics);

                String focusJson = buildAdvancedParamV2Json(
                        ctx, "rear_agent_event", false, true,
                        title, clip(message, 28), sub + " · " + extraTitle,
                        accentHex, accentEndHex, prog,
                        islandTitle, shortText, 1,
                        false, 0, accentHex, false,
                        picStatusKey, picTileKey, picTileDarkKey);
                extras.putString("miui.focus.param", focusJson);
                b.addExtras(extras);
            }

            nm.notify(noteIdForEvent(eventType), b.build());

            if (StateStore.alertVibrate(ctx)) {
                vibrateOnce(ctx);
            }
        } catch (Throwable ignored) { }
    }

    private static String moodForEvent(String eventType) {
        if ("completed".equals(eventType)) return PixelCrabRenderer.MOOD_COMPLETED;
        if ("quota_restored".equals(eventType)) return PixelCrabRenderer.MOOD_QUOTA_RESTORED;
        if ("aborted".equals(eventType)) return PixelCrabRenderer.MOOD_STOPPED;
        if ("rate_limit".equals(eventType)) return PixelCrabRenderer.MOOD_QUOTA_LOW;
        return PixelCrabRenderer.MOOD_APPROVAL;
    }

    private static int noteIdForEvent(String eventType) {
        if ("aborted".equals(eventType)) return ALERT_ID_ABORTED;
        if ("completed".equals(eventType)) return ALERT_ID_COMPLETED;
        if ("quota_restored".equals(eventType)) return ALERT_ID_QUOTA_RESTORED;
        if ("rate_limit".equals(eventType)) return ALERT_ID_RATE_LIMIT;
        return ALERT_ID_APPROVAL;
    }

    private static String eventIslandTitle(String eventType, String title) {
        if ("completed".equals(eventType)) return "任务完成";
        if ("quota_restored".equals(eventType)) return "额度已恢复";
        if ("aborted".equals(eventType)) return "突然停止";
        if ("rate_limit".equals(eventType)) return "额度已满";
        if (title != null && title.contains("回答")) return "等待回答";
        return "需要审批";
    }

    private static String eventExtraTitle(String eventType) {
        if ("completed".equals(eventType)) return "已完成";
        if ("quota_restored".equals(eventType)) return "满血复活";
        if ("aborted".equals(eventType)) return "已中断";
        if ("rate_limit".equals(eventType)) return "充电中";
        return "待处理";
    }

    private static int eventProgress(String eventType) {
        if ("approval".equals(eventType)) return 55;
        if ("rate_limit".equals(eventType)) return 0;
        return 100;
    }

    private static String eventAccentEndHex(String eventType, String fallback) {
        if ("completed".equals(eventType) || "quota_restored".equals(eventType)) return "#34D399";
        if ("aborted".equals(eventType)) return "#FB7185";
        if ("rate_limit".equals(eventType)) return "#F59E0B";
        if ("approval".equals(eventType)) return "#F97316";
        return fallback;
    }

    private static String buildEventFocusJson(
            Context ctx, String eventType, String agent,
            String title, String message, String shortText, String accentHex) {
        try {
            String islandTitle = eventIslandTitle(eventType, title);
            String extraTitle = eventExtraTitle(eventType);
            String sub = (agent == null || agent.trim().isEmpty()) ? "HyperAgent" : clip(agent, 14);
            String accentEnd = eventAccentEndHex(eventType, accentHex);

            JSONObject baseInfo = new JSONObject()
                    .put("type", 1)
                    .put("title", title)
                    .put("extraTitle", extraTitle)
                    .put("content", clip(message, 40))
                    .put("subContent", sub)
                    .put("picFunction", PIC_STATUS)
                    .put("colorTitle", accentHex)
                    .put("colorTitleDark", accentHex)
                    .put("colorContent", "#18181F")
                    .put("colorContentDark", "#F3F3F6")
                    .put("colorSubContent", "#6B7280")
                    .put("colorSubContentDark", "#A1A1AA");

            JSONObject progressInfo = new JSONObject()
                    .put("progress", eventProgress(eventType))
                    .put("colorProgress", accentHex)
                    .put("colorProgressEnd", accentEnd);

            JSONObject paramIsland = new JSONObject()
                    .put("islandProperty", 1)
                    .put("islandPriority", 1)
                    .put("dismissIsland", false)
                    .put("needCloseAnimation", true)
                    .put("highlightColor", accentHex)
                    .put("smallIslandArea", new JSONObject()
                            .put("picInfo", new JSONObject().put("type", 1).put("pic", PIC_STATUS)))
                    .put("bigIslandArea", new JSONObject()
                            .put("imageTextInfoLeft", new JSONObject()
                                    .put("type", 1)
                                    .put("picInfo", new JSONObject().put("type", 1).put("pic", PIC_STATUS))
                                    .put("textInfo", new JSONObject()
                                            .put("title", islandTitle)
                                            .put("content", sub)
                                            .put("showHighlightColor", true)))
                            .put("imageTextInfoRight", new JSONObject()
                                    .put("type", 2)
                                    .put("textInfo", new JSONObject()
                                            .put("title", shortText)
                                            .put("showHighlightColor", true))));

            JSONObject paramV2 = new JSONObject()
                    .put("protocol", 3)
                    .put("business", "rear_agent_event")
                    .put("updatable", false)
                    .put("ticker", title)
                    .put("tickerPic", PIC_STATUS)
                    .put("enableFloat", true)
                    .put("isShowNotification", true)
                    .put("islandFirstFloat", true)
                    .put("smallWindowInfo", new JSONObject()
                            .put("targetPage", ctx.getPackageName() + ".MainActivity"))
                    .put("baseInfo", baseInfo)
                    .put("progressInfo", progressInfo)
                    .put("param_island", paramIsland);

            return new JSONObject()
                    .put("param_v2", paramV2)
                    .put("isShowNotification", true)
                    .toString();
        } catch (Throwable t) {
            return "{}";
        }
    }

    public static void clearAlert(Context ctx) {
        try {
            NotificationManager nm = ctx.getSystemService(NotificationManager.class);
            if (nm != null) {
                nm.cancel(ALERT_ID_APPROVAL);
                nm.cancel(ALERT_ID_ABORTED);
                nm.cancel(ALERT_ID_RATE_LIMIT);
            }
        } catch (Throwable ignored) { }
    }

    public static void clearCompletedAndRestored(Context ctx) {
        try {
            NotificationManager nm = ctx.getSystemService(NotificationManager.class);
            if (nm != null) {
                nm.cancel(ALERT_ID_COMPLETED);
                nm.cancel(ALERT_ID_QUOTA_RESTORED);
            }
        } catch (Throwable ignored) { }
    }

    private static void vibrateOnce(Context ctx) {
        try {
            Vibrator vib = (Vibrator) ctx.getSystemService(Context.VIBRATOR_SERVICE);
            if (vib == null || !vib.hasVibrator()) return;
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                vib.vibrate(VibrationEffect.createOneShot(180L, 140));
            } else {
                vib.vibrate(180L);
            }
        } catch (Throwable ignored) { }
    }

    public static boolean hasFocusPermission(Context ctx) {
        try {
            Bundle extras = new Bundle();
            extras.putString("package", ctx.getPackageName());
            Bundle res = ctx.getContentResolver().call(
                    Uri.parse("content://miui.statusbar.notification.public"),
                    "canShowFocus", null, extras);
            return res != null && res.getBoolean("canShowFocus", false);
        } catch (Throwable t) {
            return false;
        }
    }

    public static boolean isIslandSupported() {
        try {
            Class<?> sp = Class.forName("android.os.SystemProperties");
            Method m = sp.getDeclaredMethod("getBoolean", String.class, boolean.class);
            Object v = m.invoke(null, "persist.sys.feature.island", false);
            return v instanceof Boolean && (Boolean) v;
        } catch (Throwable t) {
            return false;
        }
    }

    public static int focusProtocolVersion(Context ctx) {
        try {
            return Settings.System.getInt(ctx.getContentResolver(), "notification_focus_protocol", 0);
        } catch (Throwable t) {
            return 0;
        }
    }

    public static boolean canPostPromoted(Context ctx) {
        if (Build.VERSION.SDK_INT < 36) return false;
        try {
            NotificationManager nm = ctx.getSystemService(NotificationManager.class);
            if (nm == null) return false;
            Method m = NotificationManager.class.getMethod("canPostPromotedNotifications");
            Object res = m.invoke(nm);
            return res instanceof Boolean && (Boolean) res;
        } catch (Throwable t) {
            return false;
        }
    }

    public static Notification build(Context ctx, AgentState s, boolean showGpuPhase, boolean floatOnce) {
        if (s == null) s = AgentState.offline("还没取过");
        final boolean material = StateStore.isMaterialTheme(ctx);
        final boolean lockSilent = StateStore.lockEventsOnly(ctx);
        final boolean showPc = StateStore.islandShowPc(ctx);
        final AppTheme theme = AppTheme.of(ctx);
        final AgentState.PcMetrics pc = s.pc;
        final String mode = StateStore.metricMode(ctx);
        final boolean useGpu = showPc && s.ok && pc.hasPc && pc.gpuAvailable
                && (StateStore.MODE_GPU.equals(mode) || (StateStore.MODE_ROTATE.equals(mode) && showGpuPhase));

        final String mood = PixelCrabRenderer.resolveMood(s);
        final String skin = StateStore.petSkin(ctx);

        final int quotaPct = !s.ok ? 0 : (s.quota.hasCodex
                ? (s.quota.codexLimited ? 0 : s.quota.codexRemainingPct)
                : (AgentState.DEV.equals(s.status) ? 68 : 100));
        final int metricPct = showPc
                ? (!s.ok || !pc.hasPc ? 0 : (useGpu ? pc.gpuPercent : pc.cpuPercent))
                : quotaPct;

        final String accentHex = material ? toHex(theme.accent) : statusColorHex(s);
        final String accentEndHex = material ? toHex(theme.accent) : statusColorEndHex(s);
        final String loadHex = showPc && s.ok && pc.hasPc
                ? loadColorHex(metricPct, accentHex)
                : accentHex;

        final String titleText = buildTitle(s, showPc);
        final String subTitleText = buildSubTitle(s, showPc);
        final String extraTitleText = showPc ? buildExtraTitle(s, mode, useGpu) : "";
        final String primaryMetricLine = showPc ? buildPrimaryMetricLine(s, useGpu) : buildQuotaSummaryLine(s);
        final String secondaryMetricLine = showPc ? buildSecondaryMetricLine(s, useGpu) : "";
        final String shortRightTitle = buildShortRightTitle(s, showPc, useGpu);
        final String shortRightSub = buildShortRightSub(s, showPc, useGpu);
        final String ticker = buildTicker(s, primaryMetricLine, showPc);
        final String contentText = buildStandardContent(s, primaryMetricLine, secondaryMetricLine, showPc);

        PendingIntent openPi = PendingIntent.getActivity(ctx, 0,
                new Intent(ctx, MainActivity.class),
                PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);

        PendingIntent togglePi = PendingIntent.getBroadcast(ctx, 101,
                new Intent(StatusService.ACTION_CYCLE_METRIC).setPackage(ctx.getPackageName()),
                PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);

        PendingIntent refreshPi = PendingIntent.getBroadcast(ctx, 102,
                new Intent(StatusService.ACTION_REFRESH).setPackage(ctx.getPackageName()),
                PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);

        Notification.Builder b = Build.VERSION.SDK_INT >= Build.VERSION_CODES.O
                ? new Notification.Builder(ctx, CHANNEL_ID)
                : new Notification.Builder(ctx);

        Icon statusIcon = material
                ? getBadgeIcon(s, useGpu, metricPct, loadHex)
                : PixelCrabRenderer.createBadgeIcon(mood, skin, metricPct, Color.parseColor(loadHex));

        b.setSmallIcon(material ? R.drawable.ic_stat_material : R.drawable.ic_stat_hyper)
                .setColor(Color.parseColor(accentHex))
                .setContentTitle(titleText)
                .setContentText(contentText)
                .setShowWhen(false)
                .setOngoing(true)
                .setOnlyAlertOnce(!floatOnce)
                .setVisibility(lockSilent ? Notification.VISIBILITY_SECRET : Notification.VISIBILITY_PUBLIC)
                .setPriority(Notification.PRIORITY_HIGH)
                .setGroup("hyper_island_live")
                .setGroupAlertBehavior(Notification.GROUP_ALERT_SUMMARY)
                .setContentIntent(openPi);

        String toggleLabel = useGpu ? "切CPU" : "切GPU";
        Bundle extras = new Bundle();

        if (material) {
            if (!extraTitleText.isEmpty()) b.setSubText(extraTitleText);
            b.setCategory(Notification.CATEGORY_PROGRESS);
            if (showPc) {
                b.addAction(new Notification.Action.Builder(null, toggleLabel, togglePi).build());
            }
            b.addAction(new Notification.Action.Builder(null, "刷新", refreshPi).build());
            extras.putBoolean("android.requestPromotedOngoing", true);
            b.setLargeIcon(statusIcon);
            if (Build.VERSION.SDK_INT >= 36) {
                String chip = shortChipText(s, showPc, useGpu);
                b.setShortCriticalText(chip.length() > 7 ? chip.substring(0, 7) : chip);
                if (s.ok && (showPc ? pc.hasPc : s.quota.hasCodex)) {
                    Notification.ProgressStyle ps = new Notification.ProgressStyle()
                            .setProgress(metricPct)
                            .setStyledByProgress(true)
                            .addProgressSegment(new Notification.ProgressStyle.Segment(65).setColor(theme.accent))
                            .addProgressSegment(new Notification.ProgressStyle.Segment(20).setColor(0xFFF59E0B))
                            .addProgressSegment(new Notification.ProgressStyle.Segment(15).setColor(0xFFEF4444));
                    b.setStyle(ps);
                } else {
                    applyBigTextStyle(b, titleText, subTitleText, primaryMetricLine, secondaryMetricLine);
                }
            } else {
                applyBigTextStyle(b, titleText, subTitleText, primaryMetricLine, secondaryMetricLine);
            }
        } else {
            // HyperOS 3 原生磨砂光晕焦点卡片：不设 requestPromotedOngoing 与底部大按钮
            final boolean focusEnabled = StateStore.focusEnabled(ctx);
            final boolean focusReady = focusEnabled && hasFocusPermission(ctx);

            String hyperTitle = buildHyperCardTitle(s, showPc, useGpu);
            String hyperBody = buildHyperCardContent(s, showPc, useGpu);
            String hyperExtra = buildHyperExtraTitle(s, showPc);
            String hyperSubContent = buildHyperSubContent(s, showPc, useGpu);

            if (!focusReady) {
                RemoteViews collapsed = buildHyperCollapsedView(ctx, s, titleText, contentText, showPc, useGpu);
                RemoteViews expanded = buildHyperExpandedView(ctx, s, titleText, subTitleText, showPc, useGpu);
                b.setStyle(new Notification.DecoratedCustomViewStyle())
                        .setCustomContentView(collapsed)
                        .setCustomBigContentView(expanded);
            } else {
                b.setLargeIcon(statusIcon);
                b.setContentTitle(hyperTitle)
                        .setContentText(hyperBody)
                        .setStyle(new Notification.BigTextStyle()
                                .setBigContentTitle(hyperTitle)
                                .bigText(hyperBody));
            }

            if (Build.VERSION.SDK_INT >= 36) {
                String chip = shortChipText(s, showPc, useGpu);
                b.setShortCriticalText(chip.length() > 7 ? chip.substring(0, 7) : chip);
            }

            if (focusEnabled) {
                int accentInt = Color.parseColor(accentHex);
                boolean charging = s.ok && !showPc && s.quota.hasCodex && s.quota.codexLimited;
                int cardProg = charging && metricPct <= 0 ? 12 : metricPct;
                String hyperFoot = buildHyperFootLine(s, showPc, useGpu);
                final boolean isDev = s.ok && AgentState.DEV.equals(s.status);
                String leftTitle = !s.ok ? "未连接"
                        : (s.alert.isActive() ? shortAlertWord(s.alert)
                        : (isDev ? "开发中" : (s.quota.codexLimited ? "充电中" : "已就绪")));
                boolean showRing = s.ok && metricPct > 0 && ((showPc && s.pc.hasPc) || (!showPc && s.quota.hasCodex));
                String ringHex = showPc ? loadHex : accentHex;
                String progStartHex = showPc ? loadHex : accentHex;
                String progEndHex = showPc ? loadHex : accentEndHex;

                String picStatusKey = picKey(PIC_STATUS, mood, skin);
                String picTileKey = picKey(PIC_TILE, mood, skin);
                String picTileDarkKey = picKey(PIC_TILE_DARK, mood, skin);

                Icon tileLight = Icon.createWithBitmap(
                        PixelCrabRenderer.createRoundedTileBitmap(mood, skin, accentInt, false, 112));
                Icon tileDark = Icon.createWithBitmap(
                        PixelCrabRenderer.createRoundedTileBitmap(mood, skin, accentInt, true, 112));

                Bundle pics = new Bundle();
                pics.putParcelable(picStatusKey, statusIcon);
                pics.putParcelable(picTileKey, tileLight);
                pics.putParcelable(picTileDarkKey, tileDark);
                extras.putBundle("miui.focus.pics", pics);

                Bundle actionsBundle = new Bundle();
                Icon refreshIcon = Icon.createWithBitmap(
                        Bitmap.createBitmap(1, 1, Bitmap.Config.ARGB_8888));
                actionsBundle.putParcelable(ACTION_REFRESH_KEY,
                        new Notification.Action.Builder(refreshIcon, "刷新", refreshPi).build());
                extras.putBundle("miui.focus.actions", actionsBundle);

                String focusJson = buildAdvancedParamV2Json(
                        ctx, "rear_agent_status", floatOnce && !lockSilent, true,
                        hyperTitle, hyperBody, hyperFoot,
                        progStartHex, progEndHex, cardProg,
                        leftTitle, shortRightTitle, 2,
                        showRing, metricPct, ringHex, true,
                        picStatusKey, picTileKey, picTileDarkKey);
                extras.putString("miui.focus.param", focusJson);
            }
        }

        b.addExtras(extras);
        return b.build();
    }

    private static void applyBigTextStyle(Notification.Builder b, String titleText,
                                          String subTitleText, String primary, String secondary) {
        String body = secondary.isEmpty() ? primary : (primary + "\n" + secondary);
        b.setStyle(new Notification.BigTextStyle()
                .setBigContentTitle(titleText + (subTitleText.isEmpty() ? "" : " · " + subTitleText))
                .bigText(body));
    }

    private static RemoteViews buildHyperCollapsedView(Context ctx, AgentState s,
                                                       String title, String subtitle, boolean showPc, boolean useGpu) {
        RemoteViews rv = new RemoteViews(ctx.getPackageName(), R.layout.notification_hyper_collapsed);
        rv.setTextViewText(R.id.notif_title, title);
        rv.setTextViewText(R.id.notif_badge, shortChipText(s, showPc, useGpu));
        rv.setTextViewText(R.id.notif_subtitle, subtitle);
        return rv;
    }

    private static RemoteViews buildHyperExpandedView(Context ctx, AgentState s,
                                                      String title, String subTitle, boolean showPc, boolean useGpu) {
        RemoteViews rv = new RemoteViews(ctx.getPackageName(), R.layout.notification_hyper_expanded);
        rv.setTextViewText(R.id.notif_title, title);
        rv.setTextViewText(R.id.notif_badge, shortChipText(s, showPc, useGpu));
        String sub = !s.ok ? (s.error.isEmpty() ? "状态源未响应" : s.error)
                : (subTitle.isEmpty() ? (s.pc.hasPc ? s.pc.host : "运行正常") : subTitle);
        rv.setTextViewText(R.id.notif_subtitle, sub);

        if (showPc && s.ok && s.pc.hasPc) {
            AgentState.PcMetrics pc = s.pc;
            rv.setViewVisibility(R.id.notif_cpu_group, View.VISIBLE);
            rv.setTextViewText(R.id.notif_cpu_left, "CPU " + pc.cpuPercent + "%");
            String ramText = pc.memTotalGb > 0.0
                    ? String.format(Locale.US, "RAM %d%% · %.1f/%.0fG", pc.memPercent, pc.memUsedGb, pc.memTotalGb)
                    : ("RAM " + pc.memPercent + "%");
            rv.setTextViewText(R.id.notif_cpu_right, ramText);
            rv.setProgressBar(R.id.notif_cpu_bar, 100, pc.cpuPercent, false);

            if (pc.gpuAvailable) {
                rv.setViewVisibility(R.id.notif_gpu_group, View.VISIBLE);
                rv.setTextViewText(R.id.notif_gpu_left, "GPU " + pc.gpuPercent + "%");
                StringBuilder gRight = new StringBuilder();
                if (!pc.gpuName.isEmpty()) gRight.append(pc.gpuName).append(" · ");
                if (pc.vramTotalGb > 0.0) {
                    gRight.append(String.format(Locale.US, "%.1f/%.0fG", pc.vramUsedGb, pc.vramTotalGb));
                }
                if (pc.gpuTempC >= 0) {
                    if (gRight.length() > 0) gRight.append(" · ");
                    gRight.append(pc.gpuTempC).append("°C");
                }
                rv.setTextViewText(R.id.notif_gpu_right, gRight.toString());
                rv.setProgressBar(R.id.notif_gpu_bar, 100, pc.gpuPercent, false);
            } else {
                rv.setViewVisibility(R.id.notif_gpu_group, View.GONE);
            }
        } else {
            rv.setViewVisibility(R.id.notif_cpu_group, View.GONE);
            rv.setViewVisibility(R.id.notif_gpu_group, View.GONE);
        }
        return rv;
    }

    private static String toHex(int color) {
        return String.format(Locale.US, "#%06X", (0xFFFFFF & color));
    }

    private static String buildFocusJson(
            Context ctx, AgentState s, boolean showPc, boolean useGpu, int metricPct,
            String accentHex, String accentEndHex, String loadHex,
            String title, String subTitle, String extraTitle,
            String primaryLine, String secondaryLine,
            String shortRightTitle, String shortRightSub,
            String ticker, String toggleLabel, boolean floatOnce) {
        try {
            JSONObject paramV2 = buildParamV2Object(
                    ctx, s, showPc, useGpu, metricPct, accentHex, accentEndHex, loadHex,
                    title, subTitle, extraTitle,
                    primaryLine, secondaryLine,
                    shortRightTitle, shortRightSub,
                    ticker, toggleLabel, floatOnce, true);
            String json = new JSONObject()
                    .put("param_v2", paramV2)
                    .put("isShowNotification", true)
                    .toString();
            if (json.getBytes(StandardCharsets.UTF_8).length > MAX_PARAM_BYTES) {
                paramV2 = buildParamV2Object(
                        ctx, s, showPc, useGpu, metricPct, accentHex, accentEndHex, loadHex,
                        title, clip(subTitle, 24), clip(extraTitle, 20),
                        clip(primaryLine, 36), clip(secondaryLine, 36),
                        shortRightTitle, shortRightSub,
                        clip(ticker, 36), toggleLabel, floatOnce, false);
                json = new JSONObject()
                        .put("param_v2", paramV2)
                        .put("isShowNotification", true)
                        .toString();
            }
            return json;
        } catch (Throwable t) {
            return "{}";
        }
    }

    private static JSONObject buildParamV2Object(
            Context ctx, AgentState s, boolean showPc, boolean useGpu, int metricPct,
            String accentHex, String accentEndHex, String loadHex,
            String title, String subTitle, String extraTitle,
            String primaryLine, String secondaryLine,
            String shortRightTitle, String shortRightSub,
            String ticker, String toggleLabel, boolean floatOnce,
            boolean includeButtons) throws Exception {

        JSONObject paramV2 = new JSONObject();
        paramV2.put("protocol", 3);
        paramV2.put("business", "rear_agent_status");
        paramV2.put("updatable", true);
        paramV2.put("ticker", ticker);
        paramV2.put("tickerPic", PIC_STATUS);
        paramV2.put("enableFloat", floatOnce);
        paramV2.put("isShowNotification", true);
        paramV2.put("islandFirstFloat", floatOnce);
        paramV2.put("smallWindowInfo", new JSONObject()
                .put("targetPage", ctx.getPackageName() + ".MainActivity"));
        paramV2.put("aodTitle", ticker);
        paramV2.put("aodPic", PIC_STATUS);

        JSONObject baseInfo = new JSONObject();
        baseInfo.put("type", 1);
        baseInfo.put("title", title);
        if (!extraTitle.isEmpty()) baseInfo.put("extraTitle", extraTitle);
        baseInfo.put("content", primaryLine);
        if (!secondaryLine.isEmpty()) baseInfo.put("subContent", secondaryLine);
        baseInfo.put("picFunction", PIC_STATUS);
        baseInfo.put("colorTitle", accentHex);
        baseInfo.put("colorTitleDark", accentHex);
        baseInfo.put("colorContent", "#18181F");
        baseInfo.put("colorContentDark", "#F3F3F6");
        baseInfo.put("colorSubContent", "#6B7280");
        baseInfo.put("colorSubContentDark", "#A1A1AA");
        paramV2.put("baseInfo", baseInfo);

        if (s.ok) {
            JSONObject progressInfo = new JSONObject();
            progressInfo.put("progress", metricPct);
            progressInfo.put("colorProgress", showPc ? loadHex : accentHex);
            progressInfo.put("colorProgressEnd", showPc ? loadHex : accentEndHex);
            paramV2.put("progressInfo", progressInfo);
        }

        JSONObject paramIsland = new JSONObject();
        paramIsland.put("islandProperty", 1);
        paramIsland.put("islandPriority", 2);
        paramIsland.put("dismissIsland", false);
        paramIsland.put("needCloseAnimation", true);
        paramIsland.put("highlightColor", accentHex);

        JSONObject smallIsland = new JSONObject();
        JSONObject smallPic = new JSONObject().put("type", 1).put("pic", PIC_STATUS);
        if (s.ok && metricPct > 0 && ((showPc && s.pc.hasPc) || (!showPc && s.quota.hasCodex))) {
            smallIsland.put("combinePicInfo", new JSONObject()
                    .put("picInfo", smallPic)
                    .put("progressInfo", new JSONObject()
                            .put("progress", metricPct)
                            .put("colorReach", showPc ? loadHex : accentHex)
                            .put("colorUnReach", "#28FFFFFF")
                            .put("isCCW", false)));
        } else {
            smallIsland.put("picInfo", smallPic);
        }
        paramIsland.put("smallIslandArea", smallIsland);

        JSONObject bigIsland = new JSONObject();
        final boolean isDev = s.ok && AgentState.DEV.equals(s.status);
        String leftTitle = !s.ok ? "未连接"
                : (s.alert.isActive() ? shortAlertWord(s.alert)
                : (isDev ? "开发中" : (s.quota.codexLimited ? "充电中" : "已就绪")));
        String leftSub = !s.ok ? "待重连"
                : (s.alert.isActive() ? clip(s.alert.message, 16)
                : (!s.agentsSummary().isEmpty() ? clip(s.agentsSummary(), 16)
                : (showPc && s.pc.hasPc && !s.pc.host.isEmpty() ? s.pc.host : "待命中")));
        bigIsland.put("imageTextInfoLeft", new JSONObject()
                .put("type", 1)
                .put("picInfo", new JSONObject().put("type", 1).put("pic", PIC_STATUS))
                .put("textInfo", new JSONObject()
                        .put("title", leftTitle)
                        .put("content", clip(leftSub, 16))
                        .put("showHighlightColor", true)));

        JSONObject rightText = new JSONObject()
                .put("title", shortRightTitle)
                .put("showHighlightColor", true);
        bigIsland.put("imageTextInfoRight", new JSONObject()
                .put("type", 2)
                .put("textInfo", rightText));

        paramIsland.put("bigIslandArea", bigIsland);
        paramV2.put("param_island", paramIsland);
        return paramV2;
    }

    private static String shortAlertWord(AgentState.AlertInfo a) {
        if (a.isRateLimit()) return "额度已满";
        if (a.isAborted()) return "突然停止";
        return "question".equals(a.type) ? "等待回答" : "需要审批";
    }

    private static String picKey(String base, String mood, String skin) {
        String m = (mood == null || mood.isEmpty()) ? "idle" : mood;
        String sk = (skin == null || skin.isEmpty()) ? "coral" : skin;
        return base + "_" + m + "_" + sk;
    }

    private static String buildAdvancedParamV2Json(
            Context ctx,
            String business,
            boolean floatOnce,
            boolean updatable,
            String title,
            String subTitle,
            String footText,
            String accentHex,
            String accentEndHex,
            int progress,
            String leftTitle,
            String rightTitle,
            int islandPriority,
            boolean showRing,
            int ringPct,
            String ringHex,
            boolean includeRefreshHintAction,
            String picStatusKey,
            String picTileKey,
            String picTileDarkKey) {
        try {
            JSONObject iconTextInfo = new JSONObject()
                    .put("animIconInfo", new JSONObject()
                            .put("type", 0)
                            .put("src", picTileKey)
                            .put("srcDark", picTileDarkKey)
                            .put("loop", false)
                            .put("autoplay", false))
                    .put("title", title)
                    .put("content", subTitle)
                    .put("colorTitle", accentHex)
                    .put("colorTitleDark", accentHex)
                    .put("colorContent", "#52525E")
                    .put("colorContentDark", "#CBD5E1");

            JSONObject progressInfo = new JSONObject()
                    .put("progress", Math.max(0, Math.min(100, progress)))
                    .put("colorProgress", accentHex)
                    .put("colorProgressEnd", accentEndHex);

            JSONObject hintInfo = new JSONObject()
                    .put("type", 1)
                    .put("title", footText);
            if (includeRefreshHintAction) {
                hintInfo.put("actionInfo", new JSONObject()
                        .put("type", 1)
                        .put("actionTitle", "刷新")
                        .put("actionIntentType", 2)
                        .put("actionIntent", ACTION_REFRESH_KEY)
                        .put("action", ACTION_REFRESH_KEY)
                        .put("actionBgColor", "#14000000")
                        .put("actionBgColorDark", "#24FFFFFF")
                        .put("actionTitleColor", "#18181F")
                        .put("actionTitleColorDark", "#F3F3F6"));
            }

            JSONObject smallPic = new JSONObject().put("type", 1).put("pic", picStatusKey);
            JSONObject smallIsland = new JSONObject().put("picInfo", smallPic);

            JSONObject bigIsland = new JSONObject()
                    .put("imageTextInfoLeft", new JSONObject()
                            .put("type", 1)
                            .put("picInfo", new JSONObject().put("type", 1).put("pic", picStatusKey))
                            .put("textInfo", new JSONObject()
                                    .put("title", leftTitle)
                                    .put("showHighlightColor", true)))
                    .put("imageTextInfoRight", new JSONObject()
                            .put("type", 2)
                            .put("textInfo", new JSONObject()
                                    .put("title", rightTitle)
                                    .put("showHighlightColor", true)));

            JSONObject paramIsland = new JSONObject()
                    .put("islandProperty", 1)
                    .put("islandPriority", islandPriority)
                    .put("dismissIsland", false)
                    .put("needCloseAnimation", true)
                    .put("highlightColor", accentHex)
                    .put("smallIslandArea", smallIsland)
                    .put("bigIslandArea", bigIsland);

            JSONObject paramV2 = new JSONObject()
                    .put("protocol", 3)
                    .put("business", business)
                    .put("updatable", updatable)
                    .put("ticker", clip(title, 28))
                    .put("tickerPic", picStatusKey)
                    .put("enableFloat", floatOnce)
                    .put("isShowNotification", true)
                    .put("islandFirstFloat", floatOnce)
                    .put("showSmallIcon", false)
                    .put("hideDeco", true)
                    .put("smallWindowInfo", new JSONObject()
                            .put("targetPage", ctx.getPackageName() + ".MainActivity"))
                    .put("aodTitle", clip(title, 28))
                    .put("aodPic", picStatusKey)
                    .put("iconTextInfo", iconTextInfo)
                    .put("progressInfo", progressInfo)
                    .put("hintInfo", hintInfo)
                    .put("param_island", paramIsland);

            return new JSONObject()
                    .put("param_v2", paramV2)
                    .put("isShowNotification", true)
                    .toString();
        } catch (Throwable t) {
            return "{}";
        }
    }

    private static String buildHyperCardTitle(AgentState s, boolean showPc, boolean useGpu) {
        if (!s.ok) return "未连接电脑";
        if (s.alert.isActive()) {
            return s.alert.title.isEmpty() ? shortAlertWord(s.alert) : clip(s.alert.title, 20);
        }
        if (AgentState.DEV.equals(s.status)) {
            String agents = s.agentsSummary();
            if (!agents.isEmpty() && s.agents.size() == 1) {
                return agents + " · 开发中";
            }
            return "HyperAgent · 开发中";
        }
        if (showPc && s.pc.hasPc) {
            return s.pc.gpuAvailable
                    ? ("CPU " + s.pc.cpuPercent + "% · GPU " + s.pc.gpuPercent + "%")
                    : ("CPU " + s.pc.cpuPercent + "% · RAM " + s.pc.memPercent + "%");
        }
        if (s.quota.hasCodex && s.quota.codexLimited) {
            return "Codex 额度已用尽";
        }
        return "HyperAgent · 已就绪";
    }

    private static String buildHyperCardContent(AgentState s, boolean showPc, boolean useGpu) {
        if (!s.ok) return s.error.isEmpty() ? "等待网络恢复重连" : clip(s.error, 20);
        if (s.alert.isActive()) {
            return s.alert.message.isEmpty() ? "请前往电脑确认处理" : clip(s.alert.message, 24);
        }
        if (AgentState.DEV.equals(s.status)) {
            if (showPc && s.pc.hasPc) {
                return useGpu ? s.pc.gpuShortTitle() : s.pc.cpuShortTitle();
            }
            String d = AgentState.cleanTaskDetail(s.detail);
            if (!d.isEmpty()) return clip(d, 22);
            String agents = s.agentsSummary();
            return agents.isEmpty() ? "Agent 正在推进任务" : (agents + " 正在推进任务");
        }
        if (showPc && s.pc.hasPc) {
            return s.pc.host.isEmpty() ? "PC 硬件实时监控" : clip(s.pc.host, 18);
        }
        if (s.quota.hasCodex && s.quota.codexLimited) {
            String rst = AgentState.QuotaInfo.formatResetClock(s.quota.codexResetsAtSec);
            return rst.isEmpty() ? "等待冷却恢复 · 到点自动提醒" : ("预计 " + rst + " 恢复 · 到点自动提醒");
        }
        return "没有运行中的任务";
    }

    private static String buildHyperExtraTitle(AgentState s, boolean showPc) {
        if (!s.ok) return "离线";
        if (s.alert.isActive()) {
            if (s.alert.isRateLimit()) return "充电中";
            if (s.alert.isAborted()) return "已中断";
            return "待处理";
        }
        if (AgentState.DEV.equals(s.status)) {
            return "活跃 " + Math.max(1, s.active) + " 会话";
        }
        if (showPc && s.pc.hasPc) {
            return "在线";
        }
        if (s.quota.hasCodex && s.quota.codexLimited) return "充电中";
        return "静默待命";
    }

    private static String buildHyperFootLine(AgentState s, boolean showPc, boolean useGpu) {
        if (!s.ok) return "请检查 PC 托盘服务";
        if (showPc && s.pc.hasPc) {
            return useGpu ? clip(s.pc.gpuLine(), 34) : clip(s.pc.cpuLine(), 34);
        }
        if (s.quota.hasCodex && s.quota.codexLimited && !AgentState.DEV.equals(s.status)) {
            return s.quota.codexWeeklyUsedPct > 0
                    ? ("Codex 5h 冷却中 · 周用 " + s.quota.codexWeeklyUsedPct + "%")
                    : "Codex 5h 窗口冷却中";
        }
        return clip(buildQuotaSummaryLine(s), 34);
    }

    private static String buildHyperSubContent(AgentState s, boolean showPc, boolean useGpu) {
        return buildHyperFootLine(s, showPc, useGpu);
    }

    private static String buildTitle(AgentState s, boolean showPc) {
        if (!s.ok) return "未连接电脑";
        if (s.alert.isActive()) {
            return s.alert.title.isEmpty() ? shortAlertWord(s.alert) : s.alert.title;
        }
        if (AgentState.DEV.equals(s.status)) {
            if (!showPc) return "开发中";
            String agents = s.agentsSummary();
            if (!agents.isEmpty()) {
                return s.active > 1 ? ("开发中 · " + agents + " (" + s.active + ")") : ("开发中 · " + agents);
            }
            return "开发中 · " + Math.max(1, s.active) + " 会话";
        }
        if (showPc && s.pc.hasPc && !s.pc.host.isEmpty()) {
            return s.pc.host + " · 空闲";
        }
        return "已就绪";
    }

    private static String buildSubTitle(AgentState s, boolean showPc) {
        if (!s.ok) return s.error.isEmpty() ? "等待重连" : clip(s.error, 28);
        if (!showPc) {
            String ag = s.agentsSummary();
            if (!ag.isEmpty()) return ag;
            String d = AgentState.cleanTaskDetail(s.detail);
            if (!d.isEmpty()) return clip(d, 22);
            return "Agent 待命中";
        }
        String d = s.detail == null ? "" : s.detail.trim();
        if (!d.isEmpty()) return clip(d, 28);
        return s.pc.hasPc ? s.pc.host : "";
    }

    private static String buildExtraTitle(AgentState s, String mode, boolean useGpu) {
        if (!s.ok) return "";
        String agents = s.agentsSummary();
        String modeTag = StateStore.MODE_ROTATE.equals(mode)
                ? (useGpu ? "轮播·GPU" : "轮播·CPU")
                : (StateStore.MODE_GPU.equals(mode) ? "GPU视图" : "CPU视图");
        if (!agents.isEmpty()) return agents + " · " + modeTag;
        return modeTag;
    }

    private static String buildQuotaSummaryLine(AgentState s) {
        if (!s.ok) return "电脑状态服务未响应";
        AgentState.QuotaInfo q = s.quota;
        StringBuilder sb = new StringBuilder();
        if (q.hasCodex) {
            if (q.codexLimited) {
                String rst = AgentState.QuotaInfo.formatResetClock(q.codexResetsAtSec);
                sb.append("Codex 充电中").append(rst.isEmpty() ? "" : (" · " + rst + " 恢复"));
            } else {
                sb.append("Codex 剩 ").append(q.codexRemainingPct).append("%");
            }
        }
        return sb.length() > 0 ? sb.toString() : s.detailLine();
    }

    private static String buildShortRightTitle(AgentState s, boolean showPc, boolean useGpu) {
        if (!s.ok) return "离线";
        if (showPc && s.pc.hasPc) {
            return useGpu ? s.pc.gpuShortTitle() : s.pc.cpuShortTitle();
        }
        if (s.alert.isActive()) {
            if (s.alert.isRateLimit()) {
                String rst = AgentState.QuotaInfo.formatResetClock(s.alert.resetAtSec);
                return rst.isEmpty() ? "充电中" : (rst + "恢复");
            }
            if (s.alert.isAborted()) return "需排查";
            return "去确认";
        }
        if (s.quota.hasCodex) {
            if (s.quota.codexLimited) {
                String rst = AgentState.QuotaInfo.formatResetClock(s.quota.codexResetsAtSec);
                return rst.isEmpty() ? "充电中" : (rst + "恢复");
            }
            return "剩 " + s.quota.codexRemainingPct + "%";
        }
        return s.word();
    }

    private static String buildShortRightSub(AgentState s, boolean showPc, boolean useGpu) {
        if (!s.ok) return "重连";
        if (showPc && s.pc.hasPc) {
            return useGpu ? s.pc.gpuShortSub() : s.pc.cpuShortSub();
        }
        if (s.quota.hasCodex) {
            return s.quota.codexLimited ? "恢复" : "Codex";
        }
        return "";
    }

    private static String buildPrimaryMetricLine(AgentState s, boolean useGpu) {
        if (!s.ok) return "状态源未响应，点击刷新或检查网络";
        if (!s.pc.hasPc) return s.detailLine();
        return useGpu ? s.pc.gpuLine() : s.pc.cpuLine();
    }

    private static String buildSecondaryMetricLine(AgentState s, boolean useGpu) {
        if (!s.ok || !s.pc.hasPc) return "";
        if (useGpu) return s.pc.cpuLine();
        return s.pc.gpuAvailable ? s.pc.gpuLine() : "";
    }

    private static String buildTicker(AgentState s, String primaryLine, boolean showPc) {
        if (!s.ok) return "未连接 · " + clip(s.error, 20);
        if (!showPc) {
            return buildTitle(s, false) + " · " + clip(primaryLine, 28);
        }
        if (AgentState.DEV.equals(s.status)) {
            String head = buildTitle(s, true);
            return s.pc.hasPc ? (head + " · " + s.pc.compactSummary()) : head;
        }
        if (s.pc.hasPc) {
            return s.word() + " · " + s.pc.compactSummary();
        }
        return s.word() + " · " + primaryLine;
    }

    private static String buildStandardContent(AgentState s, String primary, String secondary, boolean showPc) {
        if (!s.ok || !showPc) return primary;
        if (AgentState.DEV.equals(s.status)) {
            String d = s.detail == null ? "" : s.detail.trim();
            if (!s.pc.hasPc) return d.isEmpty() ? s.detailLine() : d;
            return d.isEmpty() ? (primary + (secondary.isEmpty() ? "" : " | " + secondary)) : (d + " · " + primary);
        }
        if (!s.pc.hasPc) return primary;
        if (secondary.isEmpty()) return primary;
        return primary + " | " + secondary;
    }

    private static String shortChipText(AgentState s, boolean showPc, boolean useGpu) {
        if (!s.ok) return "离线";
        if (s.alert.isActive()) {
            return shortAlertWord(s.alert);
        }
        if (AgentState.DEV.equals(s.status)) {
            if (s.agents.size() == 1) {
                String only = s.agents.iterator().next();
                if ("codex".equals(only)) return "Codex";
                if ("claude".equals(only)) return "Claude";
                if ("dsh".equals(only)) return "DSH";
                if ("antigravity".equals(only)) return "AG开发";
            }
            return "开发·" + Math.max(1, s.active);
        }
        if (showPc && s.pc.hasPc) {
            return useGpu ? ("G " + s.pc.gpuPercent + "%") : ("C " + s.pc.cpuPercent + "%");
        }
        if (s.quota.hasCodex) {
            return s.quota.codexLimited ? "充电中" : ("剩" + s.quota.codexRemainingPct + "%");
        }
        return "就绪";
    }

    private static String badgeLabel(AgentState s, boolean useGpu) {
        if (!s.ok) return "!";
        if (AgentState.DEV.equals(s.status)) {
            if (s.agents.size() == 1) {
                String only = s.agents.iterator().next();
                if ("codex".equals(only)) return "CDX";
                if ("antigravity".equals(only)) return "AG";
                if ("claude".equals(only)) return "CLD";
                if ("dsh".equals(only)) return "DSH";
            }
            return "AI";
        }
        if (s.pc.hasPc) return useGpu ? "GPU" : "CPU";
        return "OK";
    }

    private static String statusColorHex(AgentState s) {
        if (!s.ok) return "#F87171";
        if (s.alert.isActive()) {
            if (s.alert.isRateLimit()) return "#FB7185";
            if (s.alert.isAborted()) return "#F87171";
            return "#FBBF24";
        }
        if (AgentState.DEV.equals(s.status)) return "#34D399";
        if (s.quota.codexLimited) return "#FB7185";
        return "#60A5FA";
    }

    private static String statusColorEndHex(AgentState s) {
        if (!s.ok) return "#FB7185";
        if (s.alert.isActive()) {
            if (s.alert.isRateLimit()) return "#F59E0B";
            if (s.alert.isAborted()) return "#FB7185";
            return "#F97316";
        }
        if (AgentState.DEV.equals(s.status)) return "#38BDF8";
        if (s.quota.codexLimited) return "#F59E0B";
        return "#818CF8";
    }

    private static String loadColorHex(int pct, String fallback) {
        if (pct >= 85) return "#EF4444";
        if (pct >= 65) return "#F59E0B";
        return fallback;
    }

    private static String clip(String s, int maxLen) {
        if (s == null) return "";
        String t = s.trim();
        if (t.length() <= maxLen) return t;
        return t.substring(0, Math.max(0, maxLen - 1)) + "…";
    }

    private static synchronized Icon getBadgeIcon(AgentState s, boolean useGpu, int metricPct, String ringHex) {
        String label = badgeLabel(s, useGpu);
        int bucket = !s.ok ? 100 : (s.pc.hasPc ? Math.max(5, ((metricPct + 2) / 5) * 5) : 100);
        String key = label + "|" + bucket + "|" + ringHex;
        Icon cached = ICON_CACHE.get(key);
        if (cached != null) return cached;

        final int size = 96;
        Bitmap bmp = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888);
        Canvas c = new Canvas(bmp);
        Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);

        p.setColor(0xFF14161D);
        c.drawCircle(size / 2f, size / 2f, size / 2f - 2f, p);

        p.setStyle(Paint.Style.STROKE);
        p.setStrokeCap(Paint.Cap.ROUND);
        p.setStrokeWidth(7.5f);
        RectF oval = new RectF(8f, 8f, size - 8f, size - 8f);
        p.setColor(0x33FFFFFF);
        c.drawOval(oval, p);

        p.setColor(Color.parseColor(ringHex));
        float sweep = 360f * Math.max(0, Math.min(100, bucket)) / 100f;
        c.drawArc(oval, -90f, sweep, false, p);

        p.setStyle(Paint.Style.FILL);
        p.setColor(0xFFF3F3F6);
        p.setTextAlign(Paint.Align.CENTER);
        p.setTypeface(Typeface.create("sans-serif-black", Typeface.BOLD));
        p.setTextSize(label.length() >= 3 ? 27f : 34f);
        c.drawText(label, size / 2f, size / 2f - (p.ascent() + p.descent()) / 2f, p);

        Icon icon = Icon.createWithBitmap(bmp);
        if (ICON_CACHE.size() > 24) ICON_CACHE.clear();
        ICON_CACHE.put(key, icon);
        return icon;
    }
}
