package com.dsh.rearscreen

import android.Manifest
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Color
import android.os.Build
import android.os.Bundle
import android.util.Log
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import com.dsh.rearscreen.data.AgentState
import com.dsh.rearscreen.data.StateStore
import com.dsh.rearscreen.reareye.RearEyeBridge
import com.dsh.rearscreen.shizuku.RearController
import com.dsh.rearscreen.shizuku.RearService
import com.dsh.rearscreen.shizuku.Shell
import com.dsh.rearscreen.ui.AppController
import com.dsh.rearscreen.ui.MaterialAppScreen
import com.dsh.rearscreen.ui.MiuixAppScreen
import java.util.regex.Pattern

/**
 * Main settings & live dashboard activity backed by Jetpack Compose:
 *  - Miuix (compose-miuix-ui/miuix) HyperOS native look
 *  - Material Design 3 dynamic color look (switchable in Settings)
 */
class MainActivity : ComponentActivity() {

    companion object {
        @JvmField val ACTION_PLACE = "com.dsh.rearscreen.PLACE"
        @JvmField val ACTION_ENABLE = "com.dsh.rearscreen.ENABLE"
        @JvmField val ACTION_PROBE = "com.dsh.rearscreen.PROBE"
        @JvmField val ACTION_PREVIEW = RearActivity.ACTION_PREVIEW
        @JvmField val ACTION_REAREYE_TEST = "com.dsh.rearscreen.REAREYE_TEST"
        @JvmField val ACTION_REAREYE_CLEAR = "com.dsh.rearscreen.REAREYE_CLEAR"
        @JvmField val ACTION_REAREYE_STATUS = "com.dsh.rearscreen.REAREYE_STATUS"
    }

    class DebugReceiver : BroadcastReceiver() {
        override fun onReceive(ctx: Context, intent: Intent?) {
            val a = if (intent == null) "" else intent.action.toString()
            Log.i(
                "RearStatus",
                "debug action: $a display=${StateStore.displayId(ctx)} enabled=${StateStore.enabled(ctx)}",
            )
            if (ACTION_REAREYE_TEST == a) {
                val popup = intent == null || intent.getBooleanExtra("popup", true)
                val style = if (intent == null) "" else intent.getStringExtra("style").toString()
                if (StateStore.STYLE_A == style || StateStore.STYLE_B == style ||
                    StateStore.STYLE_C == style || StateStore.STYLE_D == style
                ) {
                    StateStore.setReareyeStyle(ctx, style)
                }
                val mode = if (intent == null) "" else intent.getStringExtra("mode").toString()
                when {
                    "live".equals(mode, ignoreCase = true) -> {
                        RearEyeBridge.push(ctx, StateStore.current(), popup, true, null)
                    }
                    "idle".equals(mode, ignoreCase = true) -> {
                        val pc = AgentState.PcMetrics(
                            true, "Mio", 12, 36, 11.5, 32.0,
                            true, "RX 9070 GRE", 4, 1.8, 11.9, 35,
                        )
                        val resetSec = System.currentTimeMillis() / 1000L + 7200L
                        val q = AgentState.QuotaInfo(
                            true, 45, 55, resetSec, 10, "plus", false,
                            true, false, 0L, "正常可用",
                        )
                        val idle = AgentState(
                            true, "", 0, AgentState.IDLE, null, "",
                            System.currentTimeMillis(), System.currentTimeMillis(), "test", pc,
                            AgentState.AlertInfo.EMPTY, q,
                        )
                        RearEyeBridge.push(ctx, idle, popup, true, null)
                    }
                    "approval".equals(mode, ignoreCase = true) -> {
                        val ap = StatusService.sampleApprovalState()
                        RearEyeBridge.push(ctx, ap, true, true, null)
                        HyperFocusNotification.notifyAlert(ctx, ap)
                    }
                    "limit".equals(mode, ignoreCase = true) -> {
                        val lim = StatusService.sampleRateLimitState()
                        RearEyeBridge.push(ctx, lim, true, true, null)
                        HyperFocusNotification.notifyAlert(ctx, lim)
                    }
                    "offline".equals(mode, ignoreCase = true) -> {
                        RearEyeBridge.push(ctx, AgentState.offline("连接超时"), popup, true, null)
                    }
                    else -> {
                        StatusService.sendTestRearEyeCard(ctx, popup, null)
                    }
                }
                return
            }
            if (ACTION_REAREYE_CLEAR == a) {
                RearEyeBridge.clear(ctx, null)
                return
            }
            if (ACTION_REAREYE_STATUS == a) {
                RearEyeBridge.probe(ctx, null)
                return
            }
            if (ACTION_ENABLE == a) {
                StateStore.setEnabled(ctx, true)
                StatusService.start(ctx)
            }
            if (ACTION_PREVIEW == a) {
                val kind = intent?.getStringExtra("kind")
                RearActivity.showPreview(kind)
                Log.i("RearStatus", "preview: ${if (kind.isNullOrEmpty()) "(live)" else kind}")
            }
            if (ACTION_PROBE == a) {
                val app0 = ctx.applicationContext
                Thread({
                    val raw = Shell.exec(6000, "/system/bin/am", "stack", "list")
                    val tid = RearActivity.taskId
                    Log.i(
                        "RearStatus",
                        "PROBE taskId=$tid viaService=${RearService.taskDisplay(tid)} " +
                            "panelDisplay=${RearController.panelDisplay(app0)} " +
                            "taskDisplay=${RearService.taskDisplay(tid)}",
                    )
                    var display = -1
                    val pLine = Pattern.compile("taskId=(\\d+):\\s*([^/\\s]+)/([^\\s]+)")
                    for (line in raw.out.split("\n")) {
                        val t = line.trim()
                        val rd = Pattern.compile("^RootTask id=\\d+.*displayId=(\\d+)").matcher(t)
                        if (rd.find()) {
                            display = rd.group(1)!!.toInt()
                            if (display == 1) Log.i("RearStatus", "PROBE hdr1 $t")
                            continue
                        }
                        val m = pLine.matcher(t)
                        if (m.find()) {
                            Log.i(
                                "RearStatus",
                                "PROBE hit disp=$display pkg=${m.group(2)} act=${m.group(3)} id=${m.group(1)}",
                            )
                        }
                    }
                }, "probe").start()
            }
            val app = ctx.applicationContext
            Thread({
                var d = StateStore.displayId(app)
                if (d < 0) {
                    d = RearController.findRearDisplay(app)
                    if (d >= 0) StateStore.setDisplayId(app, d)
                }
                val msg = RearController.place(app, d)
                Log.i(
                    "RearStatus",
                    "debug place($d): $msg -> task on display ${RearService.taskDisplay(RearActivity.taskId)}",
                )
            }, "debug-place").start()
        }
    }

    private lateinit var controller: AppController

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge(
            statusBarStyle = SystemBarStyle.auto(Color.TRANSPARENT, Color.TRANSPARENT),
            navigationBarStyle = SystemBarStyle.auto(Color.TRANSPARENT, Color.TRANSPARENT),
        )
        controller = AppController(this) { ensureNotificationPermission() }
        controller.attach()

        setContent {
            val uiState = controller.uiState
            if (uiState.uiTheme == StateStore.THEME_MATERIAL) {
                MaterialAppScreen(state = uiState, controller = controller)
            } else {
                MiuixAppScreen(state = uiState, controller = controller)
            }
        }
    }

    override fun onResume() {
        super.onResume()
        controller.refreshAll()
    }

    override fun onDestroy() {
        controller.detach()
        super.onDestroy()
    }

    private fun ensureNotificationPermission() {
        if (Build.VERSION.SDK_INT >= 33) {
            if (checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) {
                requestPermissions(arrayOf(Manifest.permission.POST_NOTIFICATIONS), 1001)
            }
        }
    }
}
