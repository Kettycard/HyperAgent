package com.dsh.rearscreen.reareye;

import android.app.Notification;
import android.app.PendingIntent;
import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.os.Bundle;
import android.os.Looper;
import android.util.Log;

import com.dsh.rearscreen.MainActivity;
import com.dsh.rearscreen.data.AgentState;
import com.dsh.rearscreen.data.StateStore;
import com.dsh.rearscreen.shizuku.Shell;
import com.dsh.rearscreen.ui.PixelCrabRenderer;

import org.json.JSONObject;

import java.io.File;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;

import hk.uwu.reareye.widgetapi.IRearWidgetApiConnection;
import hk.uwu.reareye.widgetapi.IRearWidgetApiService;

/**
 * REAREye 公开背屏卡片 API 客户端桥接（三卡常驻 + 4 套可切换 Agent UI + 彻底无图标）。
 *
 * 三张独立常驻卡（支持背屏滑动切换）：
 *  1. Agent 状态卡（cardId = pc_agent_live）：支持方案 A(极简) / B(胶囊) / C(双子玻璃) / D(流光进度)
 *  2. 额度与重置卡（cardId = pc_quota_live）：左卡 Codex 剩余与重置时间，右卡 Antigravity 额度状态
 *  3. 电脑硬件卡（cardId = pc_hw_live）：左卡 CPU·RAM，右卡 GPU·温度
 *
 * 所有卡片使用虚拟子包名 CARD_TARGET_PACKAGE，使 MAML ApplicationIcon 留空，不显示背屏应用图标。
 */
public final class RearEyeBridge {

    private static final String TAG = "RearEyeBridge";
    public static final String REAREYE_PACKAGE = "hk.uwu.reareye";
    public static final String HOOK_HOST_PACKAGE = "com.xiaomi.subscreencenter";
    public static final String PERMISSION_ACCESS_API = "hk.uwu.reareye.permission.ACCESS_REAR_WIDGET_API";
    private static final String ACTION_REQUEST_HOOK_SERVICE = "hk.uwu.reareye.widgetapi.REQUEST_HOOK_SERVICE";

    private static final String EXTRA_BUNDLE = "bundle";
    private static final String EXTRA_BINDER = "binder";
    private static final String EXTRA_FORCE_SYNC = "forceSync";

    /** 虚拟目标包名：不对应已安装实体包，确保背屏模板 ApplicationIcon 不显示应用图标。 */
    private static final String CARD_TARGET_PACKAGE = "com.dsh.rearscreen.card";

    private static final String CARD_ID_AGENT = "pc_agent_live";
    private static final String CARD_ID_QUOTA = "pc_quota_live";
    private static final String CARD_ID_HARDWARE = "pc_hw_live";

    private static final String BIZ_AGENT_PET = "hyper_agent_pet";
    private static final String BIZ_QUOTA_ENERGY = "hyper_agent_quota";
    private static final String BIZ_AGENT_A = "pc_agent_minimal";
    private static final String BIZ_AGENT_B = "pc_agent_capsule";
    private static final String BIZ_LAYOUT2 = "bike_sharing";
    private static final String BIZ_AGENT_D = "pc_agent_progress";

    private static final String ASSET_TPL_PET = "reareye/hyper_agent_pet.zip";
    private static final String ASSET_TPL_QUOTA = "reareye/hyper_agent_quota.zip";
    private static final String SMART_ASSISTANT_DIR =
            "/data/system/theme_magic/users/0/subscreencenter/smart_assistant";

    private static final String TEMPLATE_LAYOUT =
            SMART_ASSISTANT_DIR + "/template_layout";
    private static final String TEMPLATE_LAYOUT3 =
            SMART_ASSISTANT_DIR + "/template_layout3";
    private static final String TEMPLATE_PROGRESS =
            SMART_ASSISTANT_DIR + "/live_update_progress";

    private static final int PRIORITY_ALERT = 720;
    private static final int PRIORITY_PRIMARY = 660;
    private static final int PRIORITY_QUOTA_ALERT = 680;
    private static final int PRIORITY_QUOTA = 620;
    private static final int PRIORITY_SECONDARY = 600;

    private static final long BIND_TIMEOUT_MS = 2500L;
    private static final long FAIL_BACKOFF_MS = 15_000L;

    private static final ExecutorService WORKER = Executors.newSingleThreadExecutor(r -> {
        Thread t = new Thread(r, "reareye-bridge");
        t.setDaemon(true);
        return t;
    });

    private static volatile IRearWidgetApiService remote;
    private static volatile boolean bizPetRegistered = false;
    private static volatile boolean bizQuotaRegistered = false;
    private static volatile boolean bizARegistered = false;
    private static volatile boolean bizBRegistered = false;
    private static volatile boolean bizCRegistered = false;
    private static volatile boolean bizDRegistered = false;

    private static volatile String lastAgentSig = "";
    private static volatile String lastQuotaSig = "";
    private static volatile String lastHwSig = "";
    private static volatile String lastActiveStyle = "";
    private static volatile int lastPriorityMode = -1; // -1=未知, 2=告警, 1=Agent优先, 0=硬件优先
    private static volatile String lastError = "";
    private static volatile long lastFailMs = 0L;
    private static volatile boolean cardsActive = false;

    private RearEyeBridge() { }

    public static boolean isInstalled(Context ctx) {
        if (ctx == null) return false;
        try {
            ctx.getPackageManager().getPackageInfo(REAREYE_PACKAGE, 0);
            return true;
        } catch (Throwable t) {
            return false;
        }
    }

    public static boolean hasPermission(Context ctx) {
        if (ctx == null) return false;
        try {
            return ctx.checkSelfPermission(PERMISSION_ACCESS_API) == PackageManager.PERMISSION_GRANTED;
        } catch (Throwable t) {
            return false;
        }
    }

    public static boolean isConnected() {
        IRearWidgetApiService svc = remote;
        return svc != null && svc.asBinder().isBinderAlive();
    }

    public static String activeBusiness() {
        int cnt = (bizPetRegistered ? 1 : 0) + (bizQuotaRegistered ? 1 : 0)
                + (bizARegistered ? 1 : 0) + (bizBRegistered ? 1 : 0)
                + (bizCRegistered ? 1 : 0) + (bizDRegistered ? 1 : 0);
        return cnt == 0 ? "" : (cnt + " 模板已注册");
    }

    public static String lastError() {
        return lastError;
    }

    public static String styleLabel(String style) {
        if (StateStore.STYLE_PET.equals(style)) return "像素小螃蟹";
        if (StateStore.STYLE_A.equals(style)) return "澎湃极简";
        if (StateStore.STYLE_C.equals(style)) return "双子玻璃";
        if (StateStore.STYLE_D.equals(style)) return "流光进度";
        return "行动胶囊";
    }

    public static String statusSummary(Context ctx) {
        if (!isInstalled(ctx)) return "未安装 REAREye";
        if (!hasPermission(ctx)) return "缺少 ACCESS_REAR_WIDGET_API 权限";
        String styleName = styleLabel(StateStore.reareyeStyle(ctx));
        if (isConnected()) {
            return "已连接 · 三卡常驻（" + styleName + (cardsActive ? " · 已推送" : " · 待推送") + "）";
        }
        if (!lastError.isEmpty()) return "未连接：" + lastError;
        return "已就绪（当前风格：" + styleName + "）";
    }

    public static void push(Context ctx, AgentState state, boolean popupOnce, boolean forceNow, Runnable onDone) {
        if (ctx == null) {
            runCallback(onDone);
            return;
        }
        final Context app = ctx.getApplicationContext();
        final AgentState snapshot = state == null ? AgentState.offline("还没取过") : state;
        WORKER.execute(() -> {
            try {
                pushSync(app, snapshot, popupOnce, forceNow);
            } catch (Throwable t) {
                lastError = briefErr(t);
                Log.w(TAG, "push failed: " + lastError, t);
            } finally {
                runCallback(onDone);
            }
        });
    }

    public static void clear(Context ctx, Runnable onDone) {
        if (ctx == null) {
            runCallback(onDone);
            return;
        }
        final Context app = ctx.getApplicationContext();
        WORKER.execute(() -> {
            try {
                clearSync(app);
            } catch (Throwable t) {
                lastError = briefErr(t);
                Log.w(TAG, "clear failed: " + lastError, t);
            } finally {
                runCallback(onDone);
            }
        });
    }

    public static void probe(Context ctx, Runnable onDone) {
        if (ctx == null) {
            runCallback(onDone);
            return;
        }
        final Context app = ctx.getApplicationContext();
        WORKER.execute(() -> {
            try {
                boolean installed = isInstalled(app);
                boolean perm = hasPermission(app);
                boolean connected = false;
                if (installed && perm) {
                    connected = connectIfNeeded(app, true) != null;
                    if (connected) ensureRegistered(app);
                }
                Log.i("RearStatus", "REAREYE_STATUS installed=" + installed
                        + " perm=" + perm
                        + " connected=" + connected
                        + " style=" + StateStore.reareyeStyle(app)
                        + " cardsActive=" + cardsActive
                        + " err=" + lastError);
            } catch (Throwable t) {
                lastError = briefErr(t);
                Log.w("RearStatus", "REAREYE_STATUS probe error=" + lastError, t);
            } finally {
                runCallback(onDone);
            }
        });
    }

    private static void pushSync(Context app, AgentState s, boolean popupOnce, boolean forceNow) throws Exception {
        if (!isInstalled(app)) {
            lastError = "未安装 REAREye";
            return;
        }
        if (!hasPermission(app)) {
            lastError = "缺少权限";
            return;
        }
        IRearWidgetApiService svc = connectIfNeeded(app, forceNow);
        if (svc == null) return;

        if (!ensureRegistered(app)) return;

        final String style = resolveSupportedStyle(StateStore.reareyeStyle(app));
        final String agentBiz = businessForStyle(style);
        final String quotaBiz = bizQuotaRegistered ? BIZ_QUOTA_ENERGY : BIZ_LAYOUT2;
        final String skin = StateStore.petSkin(app);
        final boolean hasAlert = s.alert.isActive();
        final boolean agentPrimary = hasAlert || (s.ok && AgentState.DEV.equals(s.status));
        final int nextMode = hasAlert ? 2 : (agentPrimary ? 1 : 0);

        final boolean styleChanged = !lastActiveStyle.isEmpty() && !lastActiveStyle.equals(style);
        final boolean orderChanged = (lastPriorityMode != nextMode);

        final int agentPriority = hasAlert ? PRIORITY_ALERT : (agentPrimary ? PRIORITY_PRIMARY : PRIORITY_SECONDARY);
        final int quotaPriority = (hasAlert && s.alert.isRateLimit()) ? PRIORITY_QUOTA_ALERT : PRIORITY_QUOTA;
        final int hwPriority = agentPrimary ? PRIORITY_SECONDARY : PRIORITY_PRIMARY;

        final int agentIndex = agentPrimary ? 0 : 2;
        final int quotaIndex = 1;
        final int hwIndex = agentPrimary ? 2 : 0;

        final CardPayload agentCard = buildAgentCard(app, s, style, agentBiz);
        final String quotaJson = bizQuotaRegistered
                ? buildQuotaEnergyJson(app, s, quotaBiz)
                : buildQuotaCardJson(s);
        final String hwJson = buildHardwareCardJson(s);

        final String agentSig = style + "|" + skin + "|" + nextMode + "|" + agentCard.sig();
        final String quotaSig = quotaBiz + "|" + skin + "|" + nextMode + "|" + quotaJson;
        final String hwSig = nextMode + "|" + hwJson;

        if (!styleChanged && !orderChanged && !forceNow && !popupOnce && cardsActive
                && agentSig.equals(lastAgentSig) && quotaSig.equals(lastQuotaSig) && hwSig.equals(lastHwSig)) {
            return;
        }

        try {
            // 首次激活时清理旧包名遗留的带图标卡片及旧版模板卡
            if (!cardsActive) {
                clearPackageCards(svc, app.getPackageName());
                if (bizQuotaRegistered) {
                    disableQuietly(svc, CARD_TARGET_PACKAGE, BIZ_LAYOUT2, CARD_ID_QUOTA);
                }
            }
            // 切换 Agent UI 风格时清理旧风格的 Agent 卡片，确保只有 1 张 Agent 卡
            if (styleChanged) {
                String oldBiz = businessForStyle(lastActiveStyle);
                if (!oldBiz.equals(agentBiz)) {
                    disableQuietly(svc, CARD_TARGET_PACKAGE, oldBiz, CARD_ID_AGENT);
                }
            }

            final boolean forcePopupAgent = hasAlert && popupOnce;
            final boolean hasQuotaSlot = bizQuotaRegistered || bizCRegistered;
            if (orderChanged || !cardsActive || forceNow || styleChanged) {
                if (agentPrimary) {
                    postAgentCard(svc, agentBiz, buildAgentNoticeTitle(s), agentCard, agentIndex, agentPriority, forcePopupAgent);
                    if (hasQuotaSlot) {
                        postFocusCard(svc, quotaBiz, CARD_ID_QUOTA, "AI 能量舱", quotaJson, quotaIndex, quotaPriority, false);
                    }
                    if (bizCRegistered) {
                        postFocusCard(svc, BIZ_LAYOUT2, CARD_ID_HARDWARE, buildHardwareNoticeTitle(s), hwJson, hwIndex, hwPriority, false);
                    }
                } else {
                    if (bizCRegistered) {
                        postFocusCard(svc, BIZ_LAYOUT2, CARD_ID_HARDWARE, buildHardwareNoticeTitle(s), hwJson, hwIndex, hwPriority, false);
                    }
                    if (hasQuotaSlot) {
                        postFocusCard(svc, quotaBiz, CARD_ID_QUOTA, "AI 能量舱", quotaJson, quotaIndex, quotaPriority, false);
                    }
                    postAgentCard(svc, agentBiz, buildAgentNoticeTitle(s), agentCard, agentIndex, agentPriority, false);
                }
                lastActiveStyle = style;
                lastPriorityMode = nextMode;
                lastAgentSig = agentSig;
                lastQuotaSig = quotaSig;
                lastHwSig = hwSig;
                cardsActive = true;
                lastError = "";
                Log.i(TAG, "postTripleCards ok style=" + style + " mode=" + nextMode + " popup=" + forcePopupAgent);
            } else {
                if (forcePopupAgent || !agentSig.equals(lastAgentSig)) {
                    postAgentCard(svc, agentBiz, buildAgentNoticeTitle(s), agentCard, agentIndex, agentPriority, forcePopupAgent);
                    lastAgentSig = agentSig;
                }
                if (hasQuotaSlot && !quotaSig.equals(lastQuotaSig)) {
                    postFocusCard(svc, quotaBiz, CARD_ID_QUOTA, "AI 能量舱", quotaJson, quotaIndex, quotaPriority, false);
                    lastQuotaSig = quotaSig;
                }
                if (bizCRegistered && !hwSig.equals(lastHwSig)) {
                    postFocusCard(svc, BIZ_LAYOUT2, CARD_ID_HARDWARE, buildHardwareNoticeTitle(s), hwJson, hwIndex, hwPriority, false);
                    lastHwSig = hwSig;
                }
                lastError = "";
            }
        } catch (Throwable t) {
            invalidateConnection(briefErr(t));
            throw t;
        }
    }

    private static void postAgentCard(
            IRearWidgetApiService svc,
            String business,
            String title,
            CardPayload card,
            int index,
            int priority,
            boolean forcePopup
    ) throws Exception {
        Bundle payload = new Bundle();
        payload.putString("__rear_card_id__", CARD_ID_AGENT);
        payload.putString("title", title);
        payload.putString("business", business);
        if (card.isLiveUpdate) {
            payload.putString("miui.liveupdate.param", card.paramJson);
        } else {
            payload.putString("miui.focus.param", card.paramJson);
        }
        if (card.actionTitle != null && !card.actionTitle.isEmpty()) {
            payload.putString("action_title", card.actionTitle);
            if (card.actionObj != null) {
                Bundle actions = new Bundle();
                actions.putParcelable("rear_status_btn", card.actionObj);
                payload.putBundle("miui.focus.actions", actions);
            }
        }

        Bundle options = buildOptions(index, priority, forcePopup);
        svc.postNotice(CARD_TARGET_PACKAGE, business, payload, options);
    }

    private static void postFocusCard(
            IRearWidgetApiService svc,
            String business,
            String cardId,
            String title,
            String focusJson,
            int index,
            int priority,
            boolean forcePopup
    ) throws Exception {
        Bundle payload = new Bundle();
        payload.putString("__rear_card_id__", cardId);
        payload.putString("title", title);
        payload.putString("business", business);
        payload.putString("miui.focus.param", focusJson);

        svc.postNotice(CARD_TARGET_PACKAGE, business, payload, buildOptions(index, priority, forcePopup));
    }

    private static Bundle buildOptions(int index, int priority, boolean forcePopup) {
        Bundle options = new Bundle();
        options.putBoolean("sticky", true);
        options.putBoolean("disablePopup", !forcePopup);
        options.putBoolean("forcePopup", forcePopup);
        options.putBoolean("enableFloat", false);
        options.putBoolean("showTimeTip", false);
        options.putInt("index", index);
        options.putInt("priority", priority);
        return options;
    }

    private static void clearSync(Context app) {
        lastAgentSig = "";
        lastQuotaSig = "";
        lastHwSig = "";
        lastActiveStyle = "";
        lastPriorityMode = -1;
        boolean wasActive = cardsActive;
        cardsActive = false;
        if (!isInstalled(app) || !hasPermission(app)) return;

        IRearWidgetApiService svc = remote;
        if ((svc == null || !svc.asBinder().isBinderAlive()) && wasActive) {
            svc = connectIfNeeded(app, true);
        }
        if (svc == null || !svc.asBinder().isBinderAlive()) return;

        clearPackageCards(svc, CARD_TARGET_PACKAGE);
        clearPackageCards(svc, app.getPackageName());
        Log.i(TAG, "clearSync triple cards ok");
    }

    private static void clearPackageCards(IRearWidgetApiService svc, String pkg) {
        disableQuietly(svc, pkg, BIZ_AGENT_PET, CARD_ID_AGENT);
        disableQuietly(svc, pkg, BIZ_AGENT_A, CARD_ID_AGENT);
        disableQuietly(svc, pkg, BIZ_AGENT_B, CARD_ID_AGENT);
        disableQuietly(svc, pkg, BIZ_LAYOUT2, CARD_ID_AGENT);
        disableQuietly(svc, pkg, BIZ_AGENT_D, CARD_ID_AGENT);
        disableQuietly(svc, pkg, BIZ_QUOTA_ENERGY, CARD_ID_QUOTA);
        disableQuietly(svc, pkg, BIZ_LAYOUT2, CARD_ID_QUOTA);
        disableQuietly(svc, pkg, BIZ_LAYOUT2, CARD_ID_HARDWARE);
        // 清理旧版本可能使用的 business
        disableQuietly(svc, pkg, "pc_agent_status", CARD_ID_AGENT);
    }

    private static void disableQuietly(IRearWidgetApiService svc, String pkg, String business, String cardId) {
        try {
            svc.disableCardDisplay(pkg, business, cardId);
        } catch (Throwable t) {
            Log.w(TAG, "disableCardDisplay failed (" + business + "): " + briefErr(t));
        }
    }

    private static IRearWidgetApiService connectIfNeeded(Context app, boolean forceNow) {
        IRearWidgetApiService cur = remote;
        if (cur != null && cur.asBinder().isBinderAlive()) {
            return cur;
        }
        long now = System.currentTimeMillis();
        if (!forceNow && lastFailMs > 0 && now - lastFailMs < FAIL_BACKOFF_MS) {
            return null;
        }

        final CountDownLatch latch = new CountDownLatch(1);
        final AtomicReference<IRearWidgetApiService> ref = new AtomicReference<>();

        IRearWidgetApiConnection.Stub conn = new IRearWidgetApiConnection.Stub() {
            @Override
            public void onServiceConnected(IRearWidgetApiService service) {
                ref.set(service);
                latch.countDown();
            }
        };

        try {
            Bundle bundle = new Bundle();
            bundle.putBinder(EXTRA_BINDER, conn.asBinder());
            Intent intent = new Intent(ACTION_REQUEST_HOOK_SERVICE)
                    .setPackage(HOOK_HOST_PACKAGE)
                    .putExtra(EXTRA_BUNDLE, bundle)
                    .putExtra(EXTRA_FORCE_SYNC, true);
            app.sendBroadcast(intent);
        } catch (Throwable t) {
            lastFailMs = System.currentTimeMillis();
            lastError = "广播请求失败：" + briefErr(t);
            Log.w(TAG, lastError, t);
            return null;
        }

        boolean ok = false;
        try {
            ok = latch.await(BIND_TIMEOUT_MS, TimeUnit.MILLISECONDS);
        } catch (InterruptedException ignored) {
            Thread.currentThread().interrupt();
        }

        IRearWidgetApiService bound = ref.get();
        if (!ok || bound == null || !bound.asBinder().isBinderAlive()) {
            lastFailMs = System.currentTimeMillis();
            lastError = "绑定超时（请确认 REAREye 已激活且背屏服务正在运行）";
            Log.w(TAG, lastError);
            return null;
        }

        try {
            bound.asBinder().linkToDeath(() -> invalidateConnection("宿主服务已重启"), 0);
        } catch (Throwable ignored) { }

        remote = bound;
        bizPetRegistered = false;
        bizQuotaRegistered = false;
        bizARegistered = false;
        bizBRegistered = false;
        bizCRegistered = false;
        bizDRegistered = false;
        lastFailMs = 0L;
        lastError = "";
        Log.i(TAG, "connected to IRearWidgetApiService");
        return bound;
    }

    private static boolean ensureRegistered(Context app) {
        IRearWidgetApiService svc = remote;
        if (svc == null || !svc.asBinder().isBinderAlive()) return false;

        if (!bizPetRegistered) {
            bizPetRegistered = extractAndRegisterTemplate(
                    app, svc, ASSET_TPL_PET, "hyper_agent_pet.zip",
                    BIZ_AGENT_PET, 0, PRIORITY_PRIMARY);
        }
        if (!bizQuotaRegistered) {
            bizQuotaRegistered = extractAndRegisterTemplate(
                    app, svc, ASSET_TPL_QUOTA, "hyper_agent_quota.zip",
                    BIZ_QUOTA_ENERGY, 1, PRIORITY_QUOTA);
        }
        if (!bizBRegistered) {
            try {
                svc.registerBusiness(CARD_TARGET_PACKAGE, BIZ_AGENT_B, TEMPLATE_LAYOUT3, 0, PRIORITY_PRIMARY);
                bizBRegistered = true;
            } catch (Throwable t) {
                Log.w(TAG, "register B failed: " + briefErr(t));
            }
        }
        if (!bizARegistered) {
            try {
                svc.registerBusiness(CARD_TARGET_PACKAGE, BIZ_AGENT_A, TEMPLATE_LAYOUT, 0, PRIORITY_PRIMARY);
                bizARegistered = true;
            } catch (Throwable t) {
                Log.w(TAG, "register A failed: " + briefErr(t));
            }
        }
        if (!bizCRegistered) {
            try {
                svc.registerBusiness(CARD_TARGET_PACKAGE, BIZ_LAYOUT2, TEMPLATE_LAYOUT, 1, PRIORITY_SECONDARY);
                bizCRegistered = true;
            } catch (Throwable t) {
                Log.w(TAG, "register C/Layout2 failed: " + briefErr(t));
            }
        }
        if (!bizDRegistered) {
            try {
                svc.registerBusiness(CARD_TARGET_PACKAGE, BIZ_AGENT_D, TEMPLATE_PROGRESS, 0, PRIORITY_PRIMARY);
                bizDRegistered = true;
            } catch (Throwable t) {
                Log.w(TAG, "register D failed: " + briefErr(t));
            }
        }
        return bizPetRegistered || bizARegistered || bizBRegistered || bizCRegistered || bizDRegistered;
    }

    private static boolean extractAndRegisterTemplate(
            Context app,
            IRearWidgetApiService svc,
            String assetPath,
            String fileName,
            String business,
            int index,
            int priority
    ) {
        List<String> candidates = new ArrayList<>();
        try {
            File internalDir = new File(app.getFilesDir(), "reareye_tpl");
            if (!internalDir.exists()) internalDir.mkdirs();
            internalDir.setExecutable(true, false);
            internalDir.setReadable(true, false);
            File outFile = new File(internalDir, fileName);
            if (copyAssetToFile(app, assetPath, outFile)) {
                outFile.setReadable(true, false);
                candidates.add(outFile.getAbsolutePath());
            }
        } catch (Throwable t) {
            Log.w(TAG, "extract internal template failed: " + briefErr(t));
        }

        try {
            File[] mediaDirs = app.getExternalMediaDirs();
            if (mediaDirs != null) {
                for (File dir : mediaDirs) {
                    if (dir == null) continue;
                    File extTplDir = new File(dir, "reareye_tpl");
                    if (!extTplDir.exists()) extTplDir.mkdirs();
                    File extFile = new File(extTplDir, fileName);
                    if (copyAssetToFile(app, assetPath, extFile)) {
                        candidates.add(extFile.getAbsolutePath());
                    }
                    break;
                }
            }
        } catch (Throwable t) {
            Log.w(TAG, "extract media template failed: " + briefErr(t));
        }

        for (String path : candidates) {
            try {
                svc.registerBusiness(CARD_TARGET_PACKAGE, business, path, index, priority);
                Log.i("RearStatus", "REAREYE_TPL_REG ok biz=" + business + " path=" + path);
                return true;
            } catch (Throwable t) {
                Log.w("RearStatus", "REAREYE_TPL_REG fail biz=" + business + " path=" + path + " err=" + briefErr(t));
            }
        }

        // 若 SELinux 禁止 subscreencenter 读取应用私有路径且 Shizuku 可用，复制一份到系统模板目录再注册
        if (!candidates.isEmpty() && Shell.available() && Shell.granted()) {
            String dst = SMART_ASSISTANT_DIR + "/src_" + fileName;
            String cmd = "cp " + candidates.get(0) + " " + dst + " && chmod 644 " + dst;
            Shell.Result res = Shell.exec(5000L, "sh", "-c", cmd);
            Log.i("RearStatus", "REAREYE_TPL_SHELL_CP res=" + res);
            try {
                svc.registerBusiness(CARD_TARGET_PACKAGE, business, dst, index, priority);
                Log.i("RearStatus", "REAREYE_TPL_REG ok via shell biz=" + business);
                return true;
            } catch (Throwable t) {
                Log.w("RearStatus", "REAREYE_TPL_REG shell fail biz=" + business + " err=" + briefErr(t));
            }
        }
        return false;
    }

    private static boolean copyAssetToFile(Context app, String assetPath, File dst) {
        try (InputStream in = app.getAssets().open(assetPath);
             FileOutputStream out = new FileOutputStream(dst, false)) {
            byte[] buf = new byte[8192];
            int n;
            while ((n = in.read(buf)) > 0) {
                out.write(buf, 0, n);
            }
            out.flush();
            return dst.isFile() && dst.length() > 0;
        } catch (Throwable t) {
            Log.w(TAG, "copyAssetToFile failed " + assetPath + ": " + briefErr(t));
            return false;
        }
    }

    private static String resolveSupportedStyle(String wanted) {
        if (StateStore.STYLE_PET.equals(wanted) && bizPetRegistered) return StateStore.STYLE_PET;
        if (StateStore.STYLE_A.equals(wanted) && bizARegistered) return StateStore.STYLE_A;
        if (StateStore.STYLE_C.equals(wanted) && bizCRegistered) return StateStore.STYLE_C;
        if (StateStore.STYLE_D.equals(wanted) && bizDRegistered) return StateStore.STYLE_D;
        if (StateStore.STYLE_B.equals(wanted) && bizBRegistered) return StateStore.STYLE_B;
        if (bizPetRegistered) return StateStore.STYLE_PET;
        if (bizBRegistered) return StateStore.STYLE_B;
        if (bizARegistered) return StateStore.STYLE_A;
        if (bizCRegistered) return StateStore.STYLE_C;
        if (bizDRegistered) return StateStore.STYLE_D;
        return StateStore.STYLE_PET;
    }

    private static String businessForStyle(String style) {
        if (StateStore.STYLE_PET.equals(style)) return BIZ_AGENT_PET;
        if (StateStore.STYLE_A.equals(style)) return BIZ_AGENT_A;
        if (StateStore.STYLE_C.equals(style)) return BIZ_LAYOUT2;
        if (StateStore.STYLE_D.equals(style)) return BIZ_AGENT_D;
        return BIZ_AGENT_B;
    }

    private static void invalidateConnection(String reason) {
        remote = null;
        bizPetRegistered = false;
        bizQuotaRegistered = false;
        bizARegistered = false;
        bizBRegistered = false;
        bizCRegistered = false;
        bizDRegistered = false;
        lastAgentSig = "";
        lastQuotaSig = "";
        lastHwSig = "";
        lastActiveStyle = "";
        lastPriorityMode = -1;
        cardsActive = false;
        lastError = reason == null ? "" : reason;
    }

    // ── Agent 四态文案统一提取（绝不出现 rear-screen-status） ────────────────────────

    private static final class AgentDisplay {
        final String mode; // dev | idle | offline | approval | limit
        final String title;
        final String subtitle;
        final String focusHint;
        final String pillText;
        final String accentHex;
        final String subAccentHex;
        final String pillBgHex;
        final String pillTextHex;
        final String leftLabel;
        final String leftVal;
        final String rightLabel;
        final String rightVal;
        final String tag;
        final int progress;

        AgentDisplay(String mode, String title, String subtitle, String focusHint, String pillText,
                     String accentHex, String subAccentHex, String pillBgHex, String pillTextHex,
                     String leftLabel, String leftVal, String rightLabel, String rightVal,
                     String tag, int progress) {
            this.mode = mode;
            this.title = title;
            this.subtitle = subtitle;
            this.focusHint = focusHint;
            this.pillText = pillText;
            this.accentHex = accentHex;
            this.subAccentHex = subAccentHex;
            this.pillBgHex = pillBgHex;
            this.pillTextHex = pillTextHex;
            this.leftLabel = leftLabel;
            this.leftVal = leftVal;
            this.rightLabel = rightLabel;
            this.rightVal = rightVal;
            this.tag = tag;
            this.progress = progress;
        }
    }

    private static AgentDisplay buildAgentDisplay(AgentState s) {
        if (s.alert.isActive()) {
            String who = agentNameByKey(s.alert.agent);
            if (s.alert.isRateLimit()) {
                String resetClock = AgentState.QuotaInfo.formatResetClock(s.alert.resetAtSec);
                String tip = !s.alert.message.isEmpty()
                        ? clip(s.alert.message, 18)
                        : (resetClock.isEmpty() ? "等待恢复" : (resetClock + " 恢复"));
                return new AgentDisplay(
                        "limit",
                        who + " 充电中",
                        "额度已满",
                        tip,
                        "等待恢复",
                        "#FB7185", "#FECACA", "#66FB7185", "#FFE4E6",
                        "受限", who,
                        "恢复", resetClock.isEmpty() ? "稍后" : resetClock,
                        "限流", 100
                );
            }
            if (s.alert.isAborted()) {
                String tip = s.alert.message.isEmpty() ? "回电脑排查" : clip(s.alert.message, 18);
                return new AgentDisplay(
                        "limit",
                        who + " 断了",
                        "突然停止",
                        tip,
                        "异常中断",
                        "#F87171", "#FCA5A5", "#66F87171", "#FEE2E2",
                        "来源", who,
                        "状态", "已停止",
                        "中断", 100
                );
            }
            String q = s.alert.message.isEmpty() ? "回电脑确认" : clip(s.alert.message, 18);
            String title = "question".equals(s.alert.type) ? "请回答" : "等你批";
            return new AgentDisplay(
                    "approval",
                    title,
                    who,
                    q,
                    "待确认",
                    "#FBBF24", "#FDE68A", "#66F59E0B", "#FEF3C7",
                    "来源", who,
                    "操作", "去确认",
                    "待批", 55
            );
        }

        if (!s.ok) {
            String err = s.error.isEmpty() ? "等待电脑重连" : clip(s.error, 18);
            return new AgentDisplay(
                    "offline",
                    "未连接",
                    "电脑状态服务未响应",
                    err,
                    "等待重连",
                    "#F87171", "#FCA5A5", "#33EF4444", "#FECACA",
                    "状态", "离线",
                    "提示", "检查网络",
                    "离线", 0
            );
        }

        if (AgentState.DEV.equals(s.status)) {
            boolean onlyAg = s.agents.size() == 1 && s.agents.contains("antigravity");
            String accent = onlyAg ? "#38BDF8" : "#34D399";
            String subAccent = onlyAg ? "#BAE6FD" : "#A7F3D0";
            String pillBg = onlyAg ? "#3838BDF8" : "#3834D399";
            String name = formatAgentTitle(s);
            String sub = s.active > 1 ? ("开发中 · " + s.active + " 个会话") : (onlyAg ? "思考与工具执行中" : "正在执行开发任务");
            String cleanDetail = AgentState.cleanTaskDetail(s.detail);
            String hostFallback = (s.pc.hasPc && !s.pc.host.isEmpty()) ? s.pc.host : "活跃开发任务";
            String hint = cleanDetail.isEmpty() ? hostFallback : clip(cleanDetail, 20);
            String pill = onlyAg ? "AI 推进中" : "正在执行任务";
            return new AgentDisplay(
                    "dev",
                    name,
                    sub,
                    hint,
                    pill,
                    accent, subAccent, pillBg, accent,
                    "状态", onlyAg ? "工具执行" : "编码中",
                    "会话", Math.max(1, s.active) + " 个活跃",
                    "运行中", 68
            );
        }

        String host = (s.pc.hasPc && !s.pc.host.isEmpty()) ? clip(s.pc.host, 12) : "电脑在线";
        return new AgentDisplay(
                "idle",
                "已就绪",
                "Agent 空闲 · " + host,
                "随时待命",
                "随时待命",
                "#FFFFFF", "#94A3B8", "#26FFFFFF", "#E2E8F0",
                "Codex", s.quota.codexLimited ? "已受限" : "待机",
                "Antigravity", s.quota.agLimited ? "已受限" : "待机",
                "空闲", 100
        );
    }

    private static final class CardPayload {
        final boolean isLiveUpdate;
        final String paramJson;
        final String actionTitle;
        final Notification.Action actionObj;

        CardPayload(boolean isLiveUpdate, String paramJson, String actionTitle, Notification.Action actionObj) {
            this.isLiveUpdate = isLiveUpdate;
            this.paramJson = paramJson;
            this.actionTitle = actionTitle;
            this.actionObj = actionObj;
        }

        String sig() {
            return isLiveUpdate + "|" + paramJson + "|" + (actionTitle == null ? "" : actionTitle);
        }
    }

    private static CardPayload buildAgentCard(Context app, AgentState s, String style, String business) {
        AgentDisplay d = buildAgentDisplay(s);
        if (StateStore.STYLE_PET.equals(style)) {
            return new CardPayload(false, buildAgentPetJson(app, s, d, business), null, null);
        }
        if (StateStore.STYLE_A.equals(style)) {
            return new CardPayload(false, buildAgentAJson(d, business), null, null);
        }
        if (StateStore.STYLE_C.equals(style)) {
            return new CardPayload(false, buildAgentCJson(d, business), null, null);
        }
        if (StateStore.STYLE_D.equals(style)) {
            return new CardPayload(true, buildAgentDJson(d), null, null);
        }
        // 默认：方案 B（template_layout3 高亮行动胶囊）
        PendingIntent pi = PendingIntent.getActivity(app, 201,
                new Intent(app, MainActivity.class),
                PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
        Notification.Action btn = new Notification.Action.Builder(null, d.pillText, pi).build();
        return new CardPayload(false, buildAgentBJson(d, business), d.pillText, btn);
    }

    private static String buildAgentPetJson(Context app, AgentState s, AgentDisplay d, String business) {
        try {
            String mood = PixelCrabRenderer.resolveMood(s);
            String skin = StateStore.petSkin(app);
            String badge;
            String bubble;
            if ("working".equals(mood)) {
                badge = "开发中";
                bubble = s.active > 1 ? (s.active + " 会话") : "CODING";
            } else if ("approval".equals(mood)) {
                badge = "等你批";
                bubble = "!";
            } else if ("stopped".equals(mood)) {
                badge = s.ok ? "突然停止" : "离线";
                bubble = "×_×";
            } else if ("quota_low".equals(mood)) {
                badge = "充电中";
                bubble = "⚡";
            } else if ("completed".equals(mood)) {
                badge = "已完成";
                bubble = "✨";
            } else {
                badge = "待命中";
                bubble = "Zzz";
            }

            JSONObject petInfo = new JSONObject()
                    .put("mood", mood)
                    .put("skin", skin)
                    .put("badge", badge)
                    .put("title", clip(d.title, 10))
                    .put("sub", clip(d.focusHint.isEmpty() ? d.subtitle : d.focusHint, 18))
                    .put("accent", d.accentHex)
                    .put("subAccent", d.subAccentHex)
                    .put("pillBg", d.pillBgHex)
                    .put("bubble", bubble);

            JSONObject baseInfo = new JSONObject()
                    .put("title", d.title)
                    .put("content", d.subtitle);

            JSONObject paramV2 = new JSONObject()
                    .put("protocol", 1)
                    .put("business", business)
                    .put("updatable", true)
                    .put("petInfo", petInfo)
                    .put("baseInfo", baseInfo);
            return new JSONObject().put("param_v2", paramV2).toString();
        } catch (Throwable t) {
            return "{}";
        }
    }

    private static String buildQuotaEnergyJson(Context app, AgentState s, String business) {
        try {
            AgentState.QuotaInfo q = s.quota;
            String skin = StateStore.petSkin(app);
            boolean anyLimit = q.codexLimited || q.agLimited;

            int codexPct = !s.ok ? 0 : (!q.hasCodex ? 0 : (q.codexLimited ? 0 : Math.max(0, Math.min(100, q.codexRemainingPct))));
            String codexPctText = !s.ok ? "离线"
                    : (!q.hasCodex ? "待同步"
                    : (q.codexLimited ? "充电中" : ("剩 " + codexPct + "%")));
            String codexBarColor = !s.ok || q.codexLimited ? "#FB7185"
                    : (codexPct <= 20 ? "#FBBF24" : "#34D399");

            String cxReset = AgentState.QuotaInfo.formatResetClock(q.codexResetsAtSec);
            String codexResetText = !s.ok ? "等待电脑重连"
                    : (cxReset.isEmpty() ? "5h 窗口同步中" : ("5h 恢复 " + cxReset));
            String codexPlan = q.codexPlan.isEmpty() ? "Codex" : ("Codex · " + q.codexPlan.toUpperCase(Locale.ROOT));
            String codexWeeklyText = q.hasCodex ? ("周用 " + q.codexWeeklyUsedPct + "%") : "";

            String agReset = AgentState.QuotaInfo.formatResetClock(q.agResetsAtSec);
            String agStatusText = !s.ok ? "离线" : (q.agLimited ? "已受限" : "正常可用");
            String agSubText = !s.ok ? "未连接"
                    : (q.agLimited && !agReset.isEmpty() ? ("预计 " + agReset + " 恢复")
                    : (q.agStatusText.isEmpty() ? "本地统计正常" : clip(q.agStatusText, 18)));
            String agBadgeBg = !s.ok || q.agLimited ? "#38FB7185" : "#3034D399";
            String agBadgeColor = !s.ok || q.agLimited ? "#FB7185" : "#34D399";

            JSONObject quotaInfo = new JSONObject()
                    .put("skin", skin)
                    .put("warnMode", (!s.ok || anyLimit) ? 1 : 0)
                    .put("codexPct", codexPct)
                    .put("codexLimited", q.codexLimited ? 1 : 0)
                    .put("codexPctText", codexPctText)
                    .put("codexBarColor", codexBarColor)
                    .put("codexResetText", codexResetText)
                    .put("codexPlan", codexPlan)
                    .put("codexWeeklyText", codexWeeklyText)
                    .put("agLimited", q.agLimited ? 1 : 0)
                    .put("agStatusText", agStatusText)
                    .put("agSubText", agSubText)
                    .put("agBadgeBg", agBadgeBg)
                    .put("agBadgeColor", agBadgeColor);

            JSONObject paramV2 = new JSONObject()
                    .put("protocol", 1)
                    .put("business", business)
                    .put("updatable", true)
                    .put("quotaInfo", quotaInfo);
            return new JSONObject().put("param_v2", paramV2).toString();
        } catch (Throwable t) {
            return "{}";
        }
    }

    private static String buildAgentAJson(AgentDisplay d, String business) {
        try {
            JSONObject baseInfo = new JSONObject()
                    .put("title", d.title)
                    .put("colorTitleDark", d.accentHex)
                    .put("content", d.subtitle)
                    .put("colorContentDark", d.subAccentHex);
            JSONObject hintInfo = new JSONObject()
                    .put("title", d.focusHint)
                    .put("colorTitleDark", "#F8FAFC");
            JSONObject paramV2 = new JSONObject()
                    .put("protocol", 1)
                    .put("business", business)
                    .put("updatable", true)
                    .put("baseInfo", baseInfo)
                    .put("hintInfo", hintInfo);
            return new JSONObject().put("param_v2", paramV2).toString();
        } catch (Throwable t) {
            return "{}";
        }
    }

    private static String buildAgentBJson(AgentDisplay d, String business) {
        try {
            JSONObject baseInfo = new JSONObject()
                    .put("title", d.title)
                    .put("colorTitleDark", d.accentHex)
                    .put("content", d.subtitle)
                    .put("colorContentDark", "#B8C0CC");
            JSONObject actionInfo = new JSONObject()
                    .put("action", "rear_status_btn")
                    .put("actionTitleColorDark", d.pillTextHex)
                    .put("actionBgColorDark", d.pillBgHex);
            JSONObject hintInfo = new JSONObject()
                    .put("title", d.focusHint)
                    .put("colorTitleDark", d.subAccentHex)
                    .put("actionInfo", actionInfo);
            JSONObject paramV2 = new JSONObject()
                    .put("protocol", 1)
                    .put("business", business)
                    .put("updatable", true)
                    .put("baseInfo", baseInfo)
                    .put("hintInfo", hintInfo);
            return new JSONObject().put("param_v2", paramV2).toString();
        } catch (Throwable t) {
            return "{}";
        }
    }

    private static String buildAgentCJson(AgentDisplay d, String business) {
        try {
            JSONObject highlightInfo = new JSONObject()
                    .put("title", d.title)
                    .put("colorTitleDark", d.accentHex)
                    .put("content", d.tag)
                    .put("colorContentDark", d.subAccentHex)
                    .put("subContent", d.focusHint)
                    .put("colorSubContentDark", "#CBD5E1");
            JSONObject hintInfo = new JSONObject()
                    .put("content", d.leftLabel)
                    .put("colorContentDark", "#D1D5DB")
                    .put("title", d.leftVal)
                    .put("colorTitleDark", "#FFFFFF")
                    .put("subContent", d.rightLabel)
                    .put("colorSubContentDark", "#D1D5DB")
                    .put("subTitle", d.rightVal)
                    .put("colorSubTitleDark", d.accentHex);
            JSONObject baseInfo = new JSONObject()
                    .put("title", d.title)
                    .put("colorTitleDark", d.accentHex)
                    .put("content", d.subtitle)
                    .put("colorContentDark", "#B8B8C4");
            JSONObject paramV2 = new JSONObject()
                    .put("protocol", 1)
                    .put("business", business)
                    .put("updatable", true)
                    .put("highlightInfo", highlightInfo)
                    .put("hintInfo", hintInfo)
                    .put("baseInfo", baseInfo);
            return new JSONObject().put("param_v2", paramV2).toString();
        } catch (Throwable t) {
            return "{}";
        }
    }

    private static String buildAgentDJson(AgentDisplay d) {
        try {
            int seg0Color;
            int seg1Color;
            int seg2Color;
            int ptColor;
            int ptPos;
            if ("limit".equals(d.mode)) {
                seg0Color = 0xFFEF4444;
                seg1Color = 0xFFEF4444;
                seg2Color = 0xFFEF4444;
                ptColor = 0xFFFCA5A5;
                ptPos = 96;
            } else if ("approval".equals(d.mode)) {
                seg0Color = 0xFFFBBF24;
                seg1Color = 0xFFFBBF24;
                seg2Color = 0x33FFFFFF;
                ptColor = 0xFFFDE047;
                ptPos = 55;
            } else if ("dev".equals(d.mode)) {
                int c = "#38BDF8".equals(d.accentHex) ? 0xFF38BDF8 : 0xFF34D399;
                seg0Color = c;
                seg1Color = c;
                seg2Color = 0x33FFFFFF;
                ptColor = 0xFFFFFFFF;
                ptPos = 68;
            } else if ("offline".equals(d.mode)) {
                seg0Color = 0x44EF4444;
                seg1Color = 0x22FFFFFF;
                seg2Color = 0x22FFFFFF;
                ptColor = 0xFFFCA5A5;
                ptPos = 10;
            } else {
                seg0Color = 0x66FFFFFF;
                seg1Color = 0x66FFFFFF;
                seg2Color = 0x66FFFFFF;
                ptColor = 0xFFE2E8F0;
                ptPos = 100;
            }

            JSONObject o = new JSONObject()
                    .put("lu_package_name", "")
                    .put("lu_pic_keys", "")
                    .put("lu_title", d.title + ("dev".equals(d.mode) ? " · 开发中" : ""))
                    .put("lu_text", d.focusHint)
                    .put("lu_sub_text", d.subtitle)
                    .put("lu_progress", d.progress)
                    .put("lu_progress_max", 100)
                    .put("lu_progress_indeterminate", false)
                    .put("lu_styled_by_progress", true)
                    .put("lu_progress_segments_count", 3)
                    .put("lu_progress_segments_0_length", 34)
                    .put("lu_progress_segments_0_color_int", String.valueOf(seg0Color))
                    .put("lu_progress_segments_1_length", 33)
                    .put("lu_progress_segments_1_color_int", String.valueOf(seg1Color))
                    .put("lu_progress_segments_2_length", 33)
                    .put("lu_progress_segments_2_color_int", String.valueOf(seg2Color))
                    .put("lu_progress_points_count", 1)
                    .put("lu_progress_points_0_position", ptPos)
                    .put("lu_progress_points_0_color_int", String.valueOf(ptColor));
            return o.toString();
        } catch (Throwable t) {
            return "{}";
        }
    }

    // ── 卡片 2：独立常驻「额度与重置时间」 ────────────────────────────────────────────

    static String buildQuotaCardJson(AgentState s) {
        try {
            final AgentState.QuotaInfo q = s.quota;
            final boolean anyLimit = q.codexLimited || q.agLimited;
            final boolean tight = q.hasCodex && q.codexRemainingPct <= 20;

            final String statusText = !s.ok ? "离线" : (anyLimit ? "已受限" : (tight ? "偏紧" : "正常"));
            final String statusColor = !s.ok ? "#F87171" : (anyLimit ? "#F87171" : (tight ? "#FBBF24" : "#60A5FA"));

            String sub = "Codex · Antigravity";
            if (q.hasCodex) {
                StringBuilder sb = new StringBuilder("Codex 周用 ").append(q.codexWeeklyUsedPct).append('%');
                if (!q.codexPlan.isEmpty()) sb.append(" · ").append(q.codexPlan.toUpperCase(Locale.ROOT));
                sub = sb.toString();
            }

            JSONObject highlightInfo = new JSONObject()
                    .put("title", "额度监控")
                    .put("colorTitleDark", "#FFFFFF")
                    .put("content", statusText)
                    .put("colorContentDark", statusColor)
                    .put("subContent", clip(sub, 24))
                    .put("colorSubContentDark", "#CBD5E1");

            String cxReset = AgentState.QuotaInfo.formatResetClock(q.codexResetsAtSec);
            String cxLabel = cxReset.isEmpty() ? "Codex · 5h" : ("Codex · " + cxReset);
            String cxVal;
            String cxColor;
            if (!s.ok) {
                cxVal = "离线";
                cxColor = "#F87171";
            } else if (!q.hasCodex) {
                cxVal = "待同步";
                cxColor = "#94A3B8";
            } else if (q.codexLimited) {
                cxVal = "已满 · 限流";
                cxColor = "#F87171";
            } else {
                cxVal = "剩 " + q.codexRemainingPct + "%";
                cxColor = q.codexRemainingPct <= 20 ? "#FBBF24" : "#FFFFFF";
            }

            String agReset = AgentState.QuotaInfo.formatResetClock(q.agResetsAtSec);
            String agLabel = (q.agLimited && !agReset.isEmpty()) ? ("AG · " + agReset) : "Antigravity";
            String agVal = !s.ok ? "离线" : (q.agLimited ? "已受限" : (q.agStatusText.isEmpty() ? "正常可用" : q.agStatusText));
            String agColor = !s.ok ? "#F87171" : (q.agLimited ? "#F87171" : "#34D399");

            JSONObject hintInfo = new JSONObject()
                    .put("content", cxLabel)
                    .put("colorContentDark", "#D1D5DB")
                    .put("title", cxVal)
                    .put("colorTitleDark", cxColor)
                    .put("subContent", agLabel)
                    .put("colorSubContentDark", "#D1D5DB")
                    .put("subTitle", agVal)
                    .put("colorSubTitleDark", agColor);

            JSONObject baseInfo = new JSONObject()
                    .put("title", "额度监控 · " + statusText)
                    .put("colorTitleDark", "#FFFFFF")
                    .put("content", sub)
                    .put("colorContentDark", "#B8B8C4");

            JSONObject paramV2 = new JSONObject()
                    .put("protocol", 1)
                    .put("business", BIZ_LAYOUT2)
                    .put("updatable", true)
                    .put("highlightInfo", highlightInfo)
                    .put("hintInfo", hintInfo)
                    .put("baseInfo", baseInfo);
            return new JSONObject().put("param_v2", paramV2).toString();
        } catch (Throwable t) {
            return "{}";
        }
    }

    // ── 卡片 3：纯净电脑硬件状态 ────────────────────────────────────────────────────────

    static String buildHardwareCardJson(AgentState s) {
        try {
            final AgentState.PcMetrics pc = s.pc;
            final String mainTitle;
            final String mainTitleColor;
            final String mainContent;
            final String mainContentColor;
            final String subContent;

            if (!s.ok) {
                mainTitle = "硬件离线";
                mainTitleColor = "#F87171";
                mainContent = "未连接";
                mainContentColor = "#FCA5A5";
                subContent = s.error.isEmpty() ? "等待电脑端响应" : clip(s.error, 22);
            } else if (!pc.hasPc) {
                mainTitle = "电脑硬件";
                mainTitleColor = "#FFFFFF";
                mainContent = "无指标";
                mainContentColor = "#94A3B8";
                subContent = "请确认 PC 端启用硬件采集";
            } else {
                mainTitle = pc.host.isEmpty() ? "电脑硬件" : clip(pc.host, 12);
                mainTitleColor = "#FFFFFF";
                boolean busy = pc.cpuPercent >= 85 || (pc.gpuAvailable && pc.gpuPercent >= 85);
                mainContent = busy ? "高负载" : "在线";
                mainContentColor = busy ? "#FBBF24" : "#60A5FA";

                StringBuilder sub = new StringBuilder();
                if (pc.gpuAvailable && !pc.gpuName.isEmpty()) sub.append(pc.gpuName);
                if (pc.memTotalGb > 0.0) {
                    if (sub.length() > 0) sub.append(" · ");
                    sub.append(String.format(Locale.US, "%.0fGB", pc.memTotalGb));
                }
                subContent = sub.length() > 0 ? clip(sub.toString(), 22) : "性能监控中";
            }

            JSONObject highlightInfo = new JSONObject()
                    .put("title", mainTitle)
                    .put("colorTitleDark", mainTitleColor)
                    .put("content", mainContent)
                    .put("colorContentDark", mainContentColor)
                    .put("subContent", subContent)
                    .put("colorSubContentDark", "#CBD5E1");

            JSONObject hintInfo = new JSONObject();
            if (s.ok && pc.hasPc) {
                String cpuLabel = pc.gpuAvailable
                        ? "CPU · RAM"
                        : (pc.memTotalGb > 0.0
                        ? String.format(Locale.US, "RAM %.1f/%.0fG", pc.memUsedGb, pc.memTotalGb)
                        : ("RAM " + pc.memPercent + "%"));
                String cpuVal = pc.gpuAvailable
                        ? (pc.cpuPercent + "% · " + pc.memPercent + "%")
                        : ("CPU " + pc.cpuPercent + "% · RAM " + pc.memPercent + "%");

                hintInfo.put("content", cpuLabel)
                        .put("colorContentDark", "#D1D5DB")
                        .put("title", cpuVal)
                        .put("colorTitleDark", loadColorHex(pc.cpuPercent, "#FFFFFF"));

                if (pc.gpuAvailable) {
                    String gpuLabel = pc.gpuTempC >= 0 ? ("GPU · " + pc.gpuTempC + "°C") : "GPU";
                    String gpuVal = pc.vramTotalGb > 0.0
                            ? String.format(Locale.US, "%d%% · %.1fG", pc.gpuPercent, pc.vramUsedGb)
                            : (pc.gpuPercent + "%");
                    hintInfo.put("subContent", gpuLabel)
                            .put("colorSubContentDark", "#D1D5DB")
                            .put("subTitle", gpuVal)
                            .put("colorSubTitleDark", loadColorHex(pc.gpuPercent, "#FFFFFF"));
                }
            } else {
                hintInfo.put("content", "连接状态")
                        .put("colorContentDark", s.ok ? "#CBD5E1" : "#FCA5A5")
                        .put("title", s.ok ? "等待数据" : "点击检查网络")
                        .put("colorTitleDark", s.ok ? "#FFFFFF" : "#F87171");
            }

            JSONObject baseInfo = new JSONObject()
                    .put("title", mainTitle + " · " + mainContent)
                    .put("colorTitleDark", mainTitleColor)
                    .put("content", subContent)
                    .put("colorContentDark", "#B8B8C4");

            JSONObject paramV2 = new JSONObject()
                    .put("protocol", 1)
                    .put("business", BIZ_LAYOUT2)
                    .put("updatable", true)
                    .put("highlightInfo", highlightInfo)
                    .put("hintInfo", hintInfo)
                    .put("baseInfo", baseInfo);
            return new JSONObject().put("param_v2", paramV2).toString();
        } catch (Throwable t) {
            return "{}";
        }
    }

    private static String buildAgentNoticeTitle(AgentState s) {
        if (s.alert.isActive()) return s.alert.title.isEmpty() ? "Agent 提醒" : s.alert.title;
        if (!s.ok) return "Agent 离线";
        if (AgentState.DEV.equals(s.status)) return formatAgentTitle(s) + " · 开发中";
        return "Agent 已就绪";
    }

    private static String buildHardwareNoticeTitle(AgentState s) {
        if (!s.ok) return "电脑离线";
        return s.pc.hasPc && !s.pc.host.isEmpty() ? (s.pc.host + " 硬件") : "电脑硬件";
    }

    private static String agentNameByKey(String raw) {
        if ("codex".equalsIgnoreCase(raw)) return "Codex";
        if ("antigravity".equalsIgnoreCase(raw)) return "Antigravity";
        if ("claude".equalsIgnoreCase(raw)) return "Claude";
        if ("dsh".equalsIgnoreCase(raw)) return "DSH";
        return raw == null || raw.trim().isEmpty() ? "AI Agent" : raw.trim();
    }

    private static String formatAgentTitle(AgentState s) {
        if (s.agents == null || s.agents.isEmpty()) return "AI 开发中";
        List<String> names = new ArrayList<>();
        for (String a : s.agents) {
            if ("codex".equals(a)) names.add("Codex");
            else if ("antigravity".equals(a)) names.add("Antigravity");
            else if ("claude".equals(a)) names.add("Claude");
            else if ("dsh".equals(a)) names.add("DSH");
            else if (a != null && !a.trim().isEmpty()) names.add(a.trim());
        }
        if (names.isEmpty()) return "AI 开发中";
        if (names.size() == 1) return names.get(0);
        if (names.size() == 2) {
            String a = "Antigravity".equals(names.get(0)) ? "AG" : names.get(0);
            String b = "Antigravity".equals(names.get(1)) ? "AG" : names.get(1);
            String joined = a + " · " + b;
            return joined.length() <= 13 ? joined : "AI 协作中";
        }
        return "AI 协作 · " + names.size();
    }

    private static String loadColorHex(int pct, String normal) {
        if (pct >= 85) return "#F87171";
        if (pct >= 65) return "#FBBF24";
        return normal;
    }

    private static String clip(String s, int maxLen) {
        if (s == null) return "";
        String t = s.trim();
        if (t.length() <= maxLen) return t;
        return t.substring(0, Math.max(0, maxLen - 1)) + "…";
    }

    private static String briefErr(Throwable t) {
        if (t == null) return "unknown";
        String m = t.getMessage();
        return (m == null || m.trim().isEmpty()) ? t.getClass().getSimpleName() : m.trim();
    }

    private static void runCallback(Runnable r) {
        if (r == null) return;
        if (Looper.myLooper() == Looper.getMainLooper()) {
            r.run();
        } else {
            new android.os.Handler(Looper.getMainLooper()).post(r);
        }
    }
}
