package com.dsh.rearscreen.ui

import android.content.Context
import android.content.Intent
import android.hardware.display.DisplayManager
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import android.view.Display
import android.widget.Toast
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.dsh.rearscreen.AppIconManager
import com.dsh.rearscreen.HyperFocusNotification
import com.dsh.rearscreen.RearActivity
import com.dsh.rearscreen.StatusService
import com.dsh.rearscreen.data.AgentState
import com.dsh.rearscreen.data.StateStore
import com.dsh.rearscreen.data.StatusSource
import com.dsh.rearscreen.reareye.RearEyeBridge
import com.dsh.rearscreen.shizuku.RearController
import com.dsh.rearscreen.shizuku.Shell
import rikka.shizuku.Shizuku
import java.util.concurrent.Executors

data class DisplayItem(
    val id: Int,
    val isRear: Boolean,
    val selected: Boolean,
)

data class AppUiState(
    val agentState: AgentState = AgentState.offline("还没取过"),
    val uiTheme: String = StateStore.THEME_HYPEROS,
    val petSkin: String = StateStore.SKIN_CORAL,
    val appIcon: String = StateStore.ICON_CRAB,
    val islandShowPc: Boolean = false,
    val lockEventsOnly: Boolean = true,
    val serviceRunning: Boolean = false,
    val metricMode: String = StateStore.MODE_ROTATE,
    val focusHasPermission: Boolean = false,
    val promotedSupported: Boolean = false,
    val reareyeInstalled: Boolean = false,
    val reareyeHasPermission: Boolean = false,
    val reareyeEnabled: Boolean = true,
    val reareyeConnected: Boolean = false,
    val reareyeStatusSummary: String = "",
    val reareyeStyle: String = StateStore.STYLE_PET,
    val alertVibrate: Boolean = true,
    val sourceUrl: String = StatusSource.DEFAULT_URL,
    val testingSource: Boolean = false,
    val panelEnabled: Boolean = false,
    val shizukuAvailable: Boolean = false,
    val shizukuGranted: Boolean = false,
    val shizukuUid: String = "?",
    val displays: List<DisplayItem> = emptyList(),
    val displaySummary: String = "",
    val logs: List<String> = emptyList(),
)

class AppController(
    private val context: Context,
    private val onRequestNotificationPermission: () -> Unit,
) : StateStore.Listener {

    private val mainHandler = Handler(Looper.getMainLooper())
    private val executor = Executors.newSingleThreadExecutor()

    var uiState by mutableStateOf(buildInitialState())
        private set

    private fun buildInitialState(): AppUiState {
        return AppUiState(
            agentState = StateStore.current(),
            uiTheme = StateStore.uiTheme(context),
            petSkin = StateStore.petSkin(context),
            appIcon = AppIconManager.currentIcon(context),
            islandShowPc = StateStore.islandShowPc(context),
            lockEventsOnly = StateStore.lockEventsOnly(context),
            serviceRunning = StatusService.isRunning(),
            metricMode = StateStore.metricMode(context),
            focusHasPermission = HyperFocusNotification.hasFocusPermission(context),
            promotedSupported = HyperFocusNotification.canPostPromoted(context),
            reareyeInstalled = RearEyeBridge.isInstalled(context),
            reareyeHasPermission = RearEyeBridge.hasPermission(context),
            reareyeEnabled = StateStore.reareyeEnabled(context),
            reareyeConnected = RearEyeBridge.isConnected(),
            reareyeStatusSummary = RearEyeBridge.statusSummary(context),
            reareyeStyle = StateStore.reareyeStyle(context),
            alertVibrate = StateStore.alertVibrate(context),
            sourceUrl = StateStore.source(context),
            panelEnabled = StateStore.enabled(context),
        )
    }

    fun attach() {
        StateStore.addListener(this)
        refreshAll()
    }

    fun detach() {
        StateStore.removeListener(this)
    }

    override fun onState(s: AgentState) {
        mainHandler.post {
            uiState = uiState.copy(
                agentState = s,
                serviceRunning = StatusService.isRunning(),
                reareyeConnected = RearEyeBridge.isConnected(),
                reareyeStatusSummary = RearEyeBridge.statusSummary(context),
            )
        }
    }

    fun refreshAll() {
        val shizukuAvail = Shell.available()
        val shizukuGrant = shizukuAvail && Shell.granted()
        val uid = if (shizukuGrant) safeUid() else "?"

        val dm = context.getSystemService(Context.DISPLAY_SERVICE) as? DisplayManager
        val chosen = StateStore.displayId(context)
        val rear = RearController.findRearDisplay(context)
        val items = mutableListOf<DisplayItem>()
        if (dm != null) {
            for (d in dm.displays) {
                val id = d.displayId
                items.add(DisplayItem(id = id, isRear = id == rear, selected = id == chosen))
            }
        }
        val descId = if (chosen >= 0) chosen else rear
        val desc = RearController.describe(context, descId)

        uiState = uiState.copy(
            agentState = StateStore.current(),
            uiTheme = StateStore.uiTheme(context),
            petSkin = StateStore.petSkin(context),
            appIcon = AppIconManager.currentIcon(context),
            islandShowPc = StateStore.islandShowPc(context),
            lockEventsOnly = StateStore.lockEventsOnly(context),
            serviceRunning = StatusService.isRunning(),
            metricMode = StateStore.metricMode(context),
            focusHasPermission = HyperFocusNotification.hasFocusPermission(context),
            promotedSupported = HyperFocusNotification.canPostPromoted(context),
            reareyeInstalled = RearEyeBridge.isInstalled(context),
            reareyeHasPermission = RearEyeBridge.hasPermission(context),
            reareyeEnabled = StateStore.reareyeEnabled(context),
            reareyeConnected = RearEyeBridge.isConnected(),
            reareyeStatusSummary = RearEyeBridge.statusSummary(context),
            reareyeStyle = StateStore.reareyeStyle(context),
            alertVibrate = StateStore.alertVibrate(context),
            panelEnabled = StateStore.enabled(context),
            shizukuAvailable = shizukuAvail,
            shizukuGranted = shizukuGrant,
            shizukuUid = uid,
            displays = items,
            displaySummary = desc,
        )
    }

    fun selectUiTheme(theme: String) {
        if (theme == StateStore.uiTheme(context)) return
        StateStore.setUiTheme(context, theme)
        if (StatusService.isRunning()) {
            StatusService.updateNotificationStatic(context, StateStore.current(), false)
        }
        refreshAll()
        val label = if (theme == StateStore.THEME_MATERIAL) "Material Design 3" else "Miuix 澎湃风格"
        toast("已切换为 $label")
    }

    fun selectPetSkin(skin: String) {
        if (skin == StateStore.petSkin(context)) return
        StateStore.setPetSkin(context, skin)
        if (StatusService.isRunning()) {
            StatusService.updateNotificationStatic(context, StateStore.current(), false)
        }
        val cur = StateStore.current()
        RearActivity.push(cur)
        if (StateStore.reareyeEnabled(context) && RearEyeBridge.isInstalled(context)) {
            RearEyeBridge.push(context, cur, false, true, null)
        }
        refreshAll()
        val label = when (skin) {
            StateStore.SKIN_EMERALD -> "翡翠蟹"
            StateStore.SKIN_AURORA -> "极光蟹"
            else -> "珊瑚蟹"
        }
        toast("小螃蟹皮肤：$label")
    }

    fun selectAppIcon(iconKey: String) {
        if (iconKey == AppIconManager.currentIcon(context)) return
        AppIconManager.applyIcon(context, iconKey)
        refreshAll()
        toast("桌面图标已切换为「${AppIconManager.labelFor(iconKey)}」，稍后桌面自动刷新")
    }

    fun toggleIslandShowPc(enabled: Boolean) {
        StateStore.setIslandShowPc(context, enabled)
        if (StatusService.isRunning()) {
            StatusService.updateNotificationStatic(context, StateStore.current(), false)
        }
        refreshAll()
        toast(if (enabled) "超级岛已开启 CPU/GPU 显示" else "超级岛已隐藏 CPU/GPU")
    }

    fun toggleLockEventsOnly(enabled: Boolean) {
        StateStore.setLockEventsOnly(context, enabled)
        if (StatusService.isRunning()) {
            StatusService.updateNotificationStatic(context, StateStore.current(), false)
        }
        refreshAll()
        toast(if (enabled) "锁屏仅在审批/停止/完成/恢复时提醒" else "锁屏允许显示实时状态")
    }

    fun toggleLiveService() {
        if (StatusService.isRunning()) {
            StatusService.stop(context)
            toast("已停止实况通知服务")
        } else {
            onRequestNotificationPermission()
            StateStore.setFocusEnabled(context, true)
            StatusService.start(context)
            toast("已开启实时监控与通知")
        }
        mainHandler.postDelayed({ refreshAll() }, 250L)
    }

    fun selectMetricMode(mode: String) {
        StateStore.setMetricMode(context, mode)
        StatusService.updateNotificationStatic(context, StateStore.current(), false)
        refreshAll()
    }

    fun sendTestNotification() {
        onRequestNotificationPermission()
        StatusService.sendTestNotification(context)
        toast("已按当前外观发送测试通知")
        appendLog("TEST notification (${StateStore.uiTheme(context)})")
    }

    fun openNotificationSettings() {
        try {
            val i = Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS)
                .putExtra(Settings.EXTRA_APP_PACKAGE, context.packageName)
            context.startActivity(i)
        } catch (_: Throwable) {
            toast("请在系统设置中管理通知权限")
        }
    }

    fun toggleRearEye(enabled: Boolean) {
        StateStore.setReareyeEnabled(context, enabled)
        if (enabled) {
            if (!RearEyeBridge.isInstalled(context)) {
                toast("已开启开关，但尚未安装 REAREye")
            } else {
                RearEyeBridge.push(context, StateStore.current(), true, true) { refreshAll() }
                toast("已开启 REAREye 背屏卡片同步")
            }
        } else {
            RearEyeBridge.clear(context) { refreshAll() }
            toast("已关闭 REAREye 背屏卡片")
        }
        refreshAll()
    }

    fun selectRearEyeStyle(style: String) {
        if (style == StateStore.reareyeStyle(context)) return
        StateStore.setReareyeStyle(context, style)
        refreshAll()
        if (StateStore.reareyeEnabled(context) && RearEyeBridge.isInstalled(context)) {
            val cur = StateStore.current()
            val target = if (cur.ok) cur else StatusService.sampleDevState()
            RearEyeBridge.push(context, target, false, true) {
                refreshAll()
                toast("已切换为「${RearEyeBridge.styleLabel(style)}」")
            }
        } else {
            toast("已选择「${RearEyeBridge.styleLabel(style)}」")
        }
    }

    fun toggleAlertVibrate(enabled: Boolean) {
        StateStore.setAlertVibrate(context, enabled)
        refreshAll()
        toast(if (enabled) "已开启审批/限额轻震动提醒" else "已关闭告警震动（仅弹窗通知）")
    }

    fun sendTestRearEyeCard() {
        if (!RearEyeBridge.isInstalled(context)) {
            toast("未检测到 REAREye，请先安装并激活")
            return
        }
        StatusService.sendTestRearEyeCard(context, true) {
            refreshAll()
            val err = RearEyeBridge.lastError()
            if (err.isEmpty()) {
                toast("已推送背屏三卡（${RearEyeBridge.styleLabel(StateStore.reareyeStyle(context))}）")
                appendLog("REAREYE test card ok (${RearEyeBridge.activeBusiness()})")
            } else {
                toast("推送失败：$err")
                appendLog("REAREYE err: $err")
            }
        }
    }

    fun saveAndTestSource(rawUrl: String) {
        val url = rawUrl.trim()
        if (url.isEmpty()) {
            toast("状态源不能为空")
            return
        }
        StateStore.setSource(context, url)
        uiState = uiState.copy(sourceUrl = url, testingSource = true)
        executor.execute {
            val s = StatusSource.fetch(url, 4000)
            mainHandler.post {
                uiState = uiState.copy(testingSource = false)
                StateStore.publish(context, s)
                toast(if (s.ok) "连接成功：${s.word()}" else "连接失败：${s.error}")
                appendLog((if (s.ok) "OK  " else "ERR ") + url + if (s.ok) "" else " — ${s.error}")
            }
        }
    }

    fun refreshNow() {
        val url = StateStore.source(context)
        executor.execute {
            val s = StatusSource.fetch(url, 4000, 0, null)
            mainHandler.post {
                StateStore.publish(context, s)
                toast(if (s.ok) "已刷新：${s.word()}" else "刷新失败：${s.error}")
            }
        }
    }

    fun toggleLegacyPanel(on: Boolean) {
        StateStore.setEnabled(context, on)
        if (on) {
            var d = StateStore.displayId(context)
            if (d < 0) d = RearController.findRearDisplay(context)
            if (d >= 0) StateStore.setDisplayId(context, d)
            StatusService.start(context)
            val dd = d
            executor.execute {
                val msg = RearController.place(context, dd)
                mainHandler.post {
                    toast(msg)
                    appendLog(msg)
                    refreshAll()
                }
            }
        } else {
            StatusService.stop(context)
            val close = Intent(RearActivity.ACTION_CLOSE).setPackage(context.packageName)
            context.sendBroadcast(close)
            toast("已关闭背屏面板")
        }
        refreshAll()
    }

    fun requestShizuku() {
        if (!Shell.available()) {
            toast("先安装并启动 Shizuku")
            return
        }
        Shell.request()
        mainHandler.postDelayed({ refreshAll() }, 800L)
    }

    fun placeRearNow() {
        val d = StateStore.displayId(context)
        executor.execute {
            val msg = RearController.place(context, d)
            mainHandler.post {
                toast(msg)
                appendLog(msg)
            }
        }
    }

    fun wakeRearNow() {
        val d = StateStore.displayId(context)
        executor.execute {
            RearController.wake(context, d)
            mainHandler.post { toast("已发送点亮") }
        }
    }

    fun probeDisplays() {
        executor.execute {
            val sb = StringBuilder()
            sb.append("display list: ").append(Shell.displays().joinToString(" | ")).append("\n")
            sb.append("rear timeout: ").append(RearController.rearTimeout()).append("\n")
            sb.append("strategy: ").append(StateStore.strategy(context))
            val out = sb.toString()
            mainHandler.post { appendLog(out) }
        }
    }

    fun selectDisplay(id: Int) {
        if (id == Display.DEFAULT_DISPLAY) {
            toast("背屏面板不能放在主屏；请选择背屏那一条")
            return
        }
        StateStore.setDisplayId(context, id)
        refreshAll()
    }

    private fun safeUid(): String {
        return try {
            Shizuku.getUid().toString()
        } catch (_: Throwable) {
            "?"
        }
    }

    private fun appendLog(entry: String) {
        val next = (listOf(entry) + uiState.logs).take(10)
        uiState = uiState.copy(logs = next)
    }

    private fun toast(msg: String) {
        Toast.makeText(context, msg, Toast.LENGTH_SHORT).show()
    }
}
