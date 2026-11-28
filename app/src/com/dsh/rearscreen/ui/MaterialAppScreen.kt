package com.dsh.rearscreen.ui

import android.os.Build
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Home
import androidx.compose.material.icons.rounded.Settings
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.ElevatedCard
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.LargeTopAppBar
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.ListItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.dynamicDarkColorScheme
import androidx.compose.material3.dynamicLightColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.dsh.rearscreen.R
import com.dsh.rearscreen.Version
import com.dsh.rearscreen.data.AgentState
import com.dsh.rearscreen.data.StateStore
import java.util.Locale

private val MD_STYLE_KEYS = listOf(StateStore.STYLE_PET, StateStore.STYLE_B, StateStore.STYLE_A, StateStore.STYLE_C, StateStore.STYLE_D)
private val MD_STYLE_LABELS = listOf("小螃蟹", "胶囊", "极简", "玻璃", "流光")
private val MD_SKIN_KEYS = listOf(StateStore.SKIN_CORAL, StateStore.SKIN_EMERALD, StateStore.SKIN_AURORA)
private val MD_SKIN_LABELS = listOf("珊瑚蟹", "翡翠蟹", "极光蟹")
private val MD_ICON_ITEMS = listOf(
    Triple(StateStore.ICON_CRAB, "像素小螃蟹", R.drawable.ic_preview_crab),
    Triple(StateStore.ICON_TERMINAL, "终端星芒", R.drawable.ic_preview_terminal),
    Triple(StateStore.ICON_AURORA, "极光能量", R.drawable.ic_preview_aurora),
)

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun MaterialAppScreen(
    state: AppUiState,
    controller: AppController,
) {
    val ctx = LocalContext.current
    val dark = isSystemInDarkTheme()
    val scheme = remember(dark, ctx) {
        if (Build.VERSION.SDK_INT >= 31) {
            if (dark) dynamicDarkColorScheme(ctx) else dynamicLightColorScheme(ctx)
        } else {
            if (dark) darkColorScheme() else lightColorScheme()
        }
    }
    var selectedTab by rememberSaveable { mutableIntStateOf(0) }

    MaterialTheme(colorScheme = scheme) {
        val scrollBehavior = TopAppBarDefaults.exitUntilCollapsedScrollBehavior()
        Scaffold(
            modifier = Modifier.nestedScroll(scrollBehavior.nestedScrollConnection),
            topBar = {
                LargeTopAppBar(
                    title = {
                        Column {
                            Text(
                                text = if (selectedTab == 0) "HyperAgent" else "设置",
                                fontWeight = FontWeight.Bold,
                            )
                            Text(
                                text = if (selectedTab == 0) "Material Design 3 · 动态取色"
                                else "HyperAgent v${Version.NAME} (${Version.CODE})",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    },
                    scrollBehavior = scrollBehavior,
                )
            },
            bottomBar = {
                NavigationBar {
                    NavigationBarItem(
                        selected = selectedTab == 0,
                        onClick = { selectedTab = 0 },
                        icon = { Icon(Icons.Rounded.Home, contentDescription = "仪表盘") },
                        label = { Text("仪表盘") },
                    )
                    NavigationBarItem(
                        selected = selectedTab == 1,
                        onClick = { selectedTab = 1 },
                        icon = { Icon(Icons.Rounded.Settings, contentDescription = "设置") },
                        label = { Text("设置") },
                    )
                }
            },
        ) { innerPadding ->
            if (selectedTab == 0) {
                MaterialDashboardPage(
                    state = state,
                    controller = controller,
                    innerPadding = innerPadding,
                )
            } else {
                MaterialSettingsPage(
                    state = state,
                    controller = controller,
                    innerPadding = innerPadding,
                )
            }
        }
    }
}

@Composable
private fun MaterialDashboardPage(
    state: AppUiState,
    controller: AppController,
    innerPadding: PaddingValues,
) {
    val s = state.agentState
    val isDev = s.ok && AgentState.DEV == s.status
    val goodColor = Color(0xFF10B981)
    val warnColor = Color(0xFFD97706)
    val badColor = MaterialTheme.colorScheme.error
    val statusColor = when {
        !s.ok -> badColor
        isDev -> goodColor
        else -> MaterialTheme.colorScheme.primary
    }

    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(
            start = 16.dp,
            end = 16.dp,
            top = innerPadding.calculateTopPadding() + 8.dp,
            bottom = innerPadding.calculateBottomPadding() + 20.dp,
        ),
        verticalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        item(key = "hero") {
            ElevatedCard(
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(24.dp),
            ) {
                Column(modifier = Modifier.padding(18.dp)) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Box(
                            modifier = Modifier
                                .size(10.dp)
                                .clip(CircleShape)
                                .background(statusColor),
                        )
                        Spacer(Modifier.width(10.dp))
                        Text(
                            text = s.word(),
                            style = MaterialTheme.typography.headlineSmall,
                            fontWeight = FontWeight.Bold,
                            color = if (!s.ok) badColor else MaterialTheme.colorScheme.onSurface,
                            modifier = Modifier.weight(1f),
                        )
                        val badge = when {
                            isDev && s.agentsSummary().isNotEmpty() -> s.agentsSummary()
                            s.ok && s.pc.hasPc && s.pc.host.isNotEmpty() -> s.pc.host
                            else -> ""
                        }
                        if (badge.isNotEmpty()) {
                            Box(
                                modifier = Modifier
                                    .clip(RoundedCornerShape(12.dp))
                                    .background(MaterialTheme.colorScheme.primaryContainer)
                                    .padding(horizontal = 10.dp, vertical = 4.dp),
                            ) {
                                Text(
                                    text = badge,
                                    style = MaterialTheme.typography.labelMedium,
                                    color = MaterialTheme.colorScheme.onPrimaryContainer,
                                )
                            }
                        }
                    }

                    Spacer(Modifier.height(6.dp))
                    val meta = if (!s.ok) {
                        s.error.ifEmpty { "状态源没有响应" }
                    } else {
                        "${s.active} 会话" + if (s.detail.isNotEmpty()) " · ${s.detail}" else ""
                    }
                    Text(
                        text = meta,
                        style = MaterialTheme.typography.bodyMedium,
                        color = if (s.ok) MaterialTheme.colorScheme.onSurfaceVariant else badColor,
                    )

                    if (s.alert.isActive()) {
                        Spacer(Modifier.height(10.dp))
                        val alertColor = if (s.alert.isRateLimit()) badColor else warnColor
                        Box(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(12.dp))
                                .background(alertColor.copy(alpha = 0.14f))
                                .padding(horizontal = 12.dp, vertical = 8.dp),
                        ) {
                            Text(
                                text = "${s.alert.title.ifEmpty { "提醒" }} · ${s.alert.message.ifEmpty { "请前往电脑确认" }}",
                                style = MaterialTheme.typography.bodySmall,
                                color = alertColor,
                                fontWeight = FontWeight.Medium,
                            )
                        }
                    }

                    Spacer(Modifier.height(14.dp))
                    val reareyeReady = state.reareyeEnabled && state.reareyeInstalled && state.reareyeHasPermission
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        MdStatusChip(
                            active = reareyeReady,
                            label = if (reareyeReady) (if (state.reareyeConnected) "REAREye 已连" else "REAREye 就绪") else "标准通知",
                            modifier = Modifier.weight(1f),
                        )
                        MdStatusChip(
                            active = state.serviceRunning,
                            label = if (state.serviceRunning) "实况运行中" else "实况未开启",
                            modifier = Modifier.weight(1f),
                        )
                        MdStatusChip(
                            active = s.ok,
                            label = if (s.ok) "电脑在线" else "电脑离线",
                            modifier = Modifier.weight(1f),
                        )
                    }

                    Spacer(Modifier.height(14.dp))
                    Button(
                        onClick = { controller.toggleLiveService() },
                        modifier = Modifier.fillMaxWidth(),
                        colors = if (state.serviceRunning) {
                            ButtonDefaults.buttonColors(
                                containerColor = badColor,
                                contentColor = MaterialTheme.colorScheme.onError,
                            )
                        } else {
                            ButtonDefaults.buttonColors()
                        },
                    ) {
                        Text(if (state.serviceRunning) "停止实况通知与监控" else "开启实况通知与监控")
                    }
                }
            }
        }

        item(key = "pc") {
            ElevatedCard(
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(24.dp),
            ) {
                Column(modifier = Modifier.padding(18.dp)) {
                    Text(
                        text = "电脑硬件",
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.SemiBold,
                    )
                    Spacer(Modifier.height(10.dp))
                    if (!s.ok || !s.pc.hasPc) {
                        Text(
                            text = if (s.ok) "等待电脑端同步硬件指标…" else "离线中，暂无硬件读数",
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    } else {
                        val pc = s.pc
                        Row(modifier = Modifier.fillMaxWidth()) {
                            Text("CPU ${pc.cpuPercent}%", fontWeight = FontWeight.Medium, modifier = Modifier.weight(1f))
                            Text(
                                text = if (pc.memTotalGb > 0.0) {
                                    String.format(Locale.US, "RAM %d%% · %.1f/%.0fG", pc.memPercent, pc.memUsedGb, pc.memTotalGb)
                                } else {
                                    "RAM ${pc.memPercent}%"
                                },
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                        Spacer(Modifier.height(6.dp))
                        LinearProgressIndicator(
                            progress = { pc.cpuPercent / 100f },
                            modifier = Modifier.fillMaxWidth(),
                            color = mdLoadColor(pc.cpuPercent, goodColor, warnColor, badColor),
                        )

                        if (pc.gpuAvailable) {
                            Spacer(Modifier.height(12.dp))
                            Row(modifier = Modifier.fillMaxWidth()) {
                                Text("GPU ${pc.gpuPercent}%", fontWeight = FontWeight.Medium, modifier = Modifier.weight(1f))
                                val gText = buildString {
                                    if (pc.gpuName.isNotEmpty()) append(pc.gpuName)
                                    if (pc.vramTotalGb > 0.0) {
                                        if (isNotEmpty()) append(" · ")
                                        append(String.format(Locale.US, "%.1f/%.0fG", pc.vramUsedGb, pc.vramTotalGb))
                                    }
                                    if (pc.gpuTempC >= 0) {
                                        if (isNotEmpty()) append(" · ")
                                        append("${pc.gpuTempC}°C")
                                    }
                                }
                                Text(
                                    text = gText,
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            }
                            Spacer(Modifier.height(6.dp))
                            LinearProgressIndicator(
                                progress = { pc.gpuPercent / 100f },
                                modifier = Modifier.fillMaxWidth(),
                                color = mdLoadColor(pc.gpuPercent, MaterialTheme.colorScheme.primary, warnColor, badColor),
                            )
                        }
                    }
                }
            }
        }

        item(key = "quota") {
            ElevatedCard(
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(24.dp),
            ) {
                Column(modifier = Modifier.padding(18.dp)) {
                    Text(
                        text = "AI 额度与重置",
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.SemiBold,
                    )
                    Spacer(Modifier.height(10.dp))
                    val q = s.quota
                    val cxReset = AgentState.QuotaInfo.formatResetClock(q.codexResetsAtSec)
                    Row(modifier = Modifier.fillMaxWidth()) {
                        Text(
                            text = "Codex" + if (q.codexPlan.isNotEmpty()) " · ${q.codexPlan.uppercase(Locale.ROOT)}" else "",
                            fontWeight = FontWeight.Medium,
                            modifier = Modifier.weight(1f),
                        )
                        Text(
                            text = when {
                                !s.ok -> "离线"
                                !q.hasCodex -> "待同步"
                                q.codexLimited -> "已满 · 限流"
                                else -> "剩 ${q.codexRemainingPct}%"
                            },
                            fontWeight = FontWeight.Bold,
                            color = when {
                                !s.ok || q.codexLimited -> badColor
                                q.hasCodex && q.codexRemainingPct <= 20 -> warnColor
                                else -> MaterialTheme.colorScheme.onSurface
                            },
                        )
                    }
                    if (s.ok && q.hasCodex) {
                        Spacer(Modifier.height(6.dp))
                        LinearProgressIndicator(
                            progress = { q.codexRemainingPct / 100f },
                            modifier = Modifier.fillMaxWidth(),
                            color = when {
                                q.codexLimited -> badColor
                                q.codexRemainingPct <= 20 -> warnColor
                                else -> MaterialTheme.colorScheme.primary
                            },
                        )
                        Spacer(Modifier.height(6.dp))
                        Text(
                            text = "5h 恢复：${cxReset.ifEmpty { "未知" }} · 周用量 ${q.codexWeeklyUsedPct}%",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }

                    HorizontalDivider(modifier = Modifier.padding(vertical = 10.dp))
                    val agReset = AgentState.QuotaInfo.formatResetClock(q.agResetsAtSec)
                    Row(modifier = Modifier.fillMaxWidth()) {
                        Text(
                            text = "Antigravity" + if (q.agLimited && agReset.isNotEmpty()) " · $agReset 恢复" else "",
                            fontWeight = FontWeight.Medium,
                            modifier = Modifier.weight(1f),
                        )
                        Text(
                            text = when {
                                !s.ok -> "离线"
                                q.agLimited -> "已受限"
                                else -> q.agStatusText.ifEmpty { "正常可用" }
                            },
                            fontWeight = FontWeight.Bold,
                            color = if (!s.ok || q.agLimited) badColor else goodColor,
                        )
                    }
                }
            }
        }

        item(key = "quick") {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                FilledTonalButton(onClick = { controller.refreshNow() }, modifier = Modifier.weight(1f)) {
                    Text("立即刷新")
                }
                FilledTonalButton(onClick = { controller.sendTestNotification() }, modifier = Modifier.weight(1f)) {
                    Text("测试通知")
                }
                FilledTonalButton(onClick = { controller.sendTestRearEyeCard() }, modifier = Modifier.weight(1f)) {
                    Text("推背屏卡")
                }
            }
        }
    }
}

@Composable
private fun MaterialSettingsPage(
    state: AppUiState,
    controller: AppController,
    innerPadding: PaddingValues,
) {
    var sourceInput by remember(state.sourceUrl) { mutableStateOf(state.sourceUrl) }
    var legacyExpanded by rememberSaveable { mutableStateOf(false) }

    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(
            start = 16.dp,
            end = 16.dp,
            top = innerPadding.calculateTopPadding() + 8.dp,
            bottom = innerPadding.calculateBottomPadding() + 24.dp,
        ),
        verticalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        // 1. 界面风格切换
        item(key = "theme") {
            ElevatedCard(modifier = Modifier.fillMaxWidth(), shape = RoundedCornerShape(24.dp)) {
                Column(modifier = Modifier.padding(16.dp)) {
                    Text("外观与主题", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
                    Spacer(Modifier.height(4.dp))
                    Text(
                        text = "切换 Miuix 澎湃原生或 Material Design 3 动态取色",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    Spacer(Modifier.height(12.dp))
                    SingleChoiceSegmentedButtonRow(modifier = Modifier.fillMaxWidth()) {
                        val isMat = state.uiTheme == StateStore.THEME_MATERIAL
                        SegmentedButton(
                            selected = !isMat,
                            onClick = { controller.selectUiTheme(StateStore.THEME_HYPEROS) },
                            shape = SegmentedButtonDefaults.itemShape(index = 0, count = 2),
                        ) { Text("Miuix 澎湃") }
                        SegmentedButton(
                            selected = isMat,
                            onClick = { controller.selectUiTheme(StateStore.THEME_MATERIAL) },
                            shape = SegmentedButtonDefaults.itemShape(index = 1, count = 2),
                        ) { Text("Material 3") }
                    }
                    Spacer(Modifier.height(14.dp))
                    Text("小螃蟹宠物皮肤", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    Spacer(Modifier.height(8.dp))
                    SingleChoiceSegmentedButtonRow(modifier = Modifier.fillMaxWidth()) {
                        MD_SKIN_KEYS.forEachIndexed { idx, key ->
                            SegmentedButton(
                                selected = state.petSkin == key,
                                onClick = { controller.selectPetSkin(key) },
                                shape = SegmentedButtonDefaults.itemShape(index = idx, count = MD_SKIN_KEYS.size),
                            ) { Text(MD_SKIN_LABELS[idx]) }
                        }
                    }
                    Spacer(Modifier.height(14.dp))
                    Text("应用图标", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    Spacer(Modifier.height(8.dp))
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        MD_ICON_ITEMS.forEach { (key, label, previewRes) ->
                            val selected = state.appIcon == key
                            Column(
                                horizontalAlignment = Alignment.CenterHorizontally,
                                modifier = Modifier
                                    .weight(1f)
                                    .clip(RoundedCornerShape(16.dp))
                                    .background(
                                        if (selected) MaterialTheme.colorScheme.primaryContainer
                                        else MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.45f),
                                    )
                                    .border(
                                        width = if (selected) 2.dp else 1.dp,
                                        color = if (selected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outlineVariant,
                                        shape = RoundedCornerShape(16.dp),
                                    )
                                    .clickable { controller.selectAppIcon(key) }
                                    .padding(vertical = 10.dp, horizontal = 6.dp),
                            ) {
                                Image(
                                    painter = painterResource(previewRes),
                                    contentDescription = label,
                                    modifier = Modifier
                                        .size(56.dp)
                                        .clip(RoundedCornerShape(14.dp)),
                                )
                                Spacer(Modifier.height(6.dp))
                                Text(
                                    text = label,
                                    style = MaterialTheme.typography.labelMedium,
                                    fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium,
                                    color = if (selected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            }
                        }
                    }
                }
            }
        }

        // 2. REAREye 背屏设置
        item(key = "reareye") {
            ElevatedCard(modifier = Modifier.fillMaxWidth(), shape = RoundedCornerShape(24.dp)) {
                Column(modifier = Modifier.padding(vertical = 8.dp)) {
                    ListItem(
                        headlineContent = { Text("REAREye 背屏三卡常驻") },
                        supportingContent = { Text(state.reareyeStatusSummary) },
                        trailingContent = {
                            Switch(checked = state.reareyeEnabled, onCheckedChange = { controller.toggleRearEye(it) })
                        },
                    )
                    Column(modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp)) {
                        Text("Agent 背屏 UI 风格", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        Spacer(Modifier.height(8.dp))
                        SingleChoiceSegmentedButtonRow(modifier = Modifier.fillMaxWidth()) {
                            MD_STYLE_KEYS.forEachIndexed { index, key ->
                                SegmentedButton(
                                    selected = state.reareyeStyle == key,
                                    onClick = { controller.selectRearEyeStyle(key) },
                                    shape = SegmentedButtonDefaults.itemShape(index = index, count = MD_STYLE_KEYS.size),
                                ) { Text(MD_STYLE_LABELS[index], maxLines = 1) }
                            }
                        }
                    }
                    ListItem(
                        headlineContent = { Text("审批 / 限额轻震动提醒") },
                        trailingContent = {
                            Switch(checked = state.alertVibrate, onCheckedChange = { controller.toggleAlertVibrate(it) })
                        },
                    )
                    ListItem(
                        headlineContent = { Text("推送背屏测试卡片") },
                        supportingContent = { Text("立即推送一组示例三卡到背屏") },
                        modifier = Modifier.clickable { controller.sendTestRearEyeCard() },
                    )
                }
            }
        }

        // 3. 通知与超级岛
        item(key = "notif") {
            ElevatedCard(modifier = Modifier.fillMaxWidth(), shape = RoundedCornerShape(24.dp)) {
                Column(modifier = Modifier.padding(16.dp)) {
                    Text("通知与超级岛", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
                    Spacer(Modifier.height(6.dp))
                    ListItem(
                        headlineContent = { Text("锁屏仅关键事件提醒") },
                        supportingContent = { Text("仅审批、突然停止、完成或额度恢复时锁屏提醒") },
                        trailingContent = {
                            Switch(checked = state.lockEventsOnly, onCheckedChange = { controller.toggleLockEventsOnly(it) })
                        },
                    )
                    ListItem(
                        headlineContent = { Text("超级岛显示电脑 CPU / GPU") },
                        supportingContent = { Text(if (state.islandShowPc) "展示 PC 处理器与显卡占用" else "已关闭，仅显示 Agent 与额度") },
                        trailingContent = {
                            Switch(checked = state.islandShowPc, onCheckedChange = { controller.toggleIslandShowPc(it) })
                        },
                    )
                    Spacer(Modifier.height(8.dp))
                    val modes = listOf(StateStore.MODE_ROTATE, StateStore.MODE_CPU, StateStore.MODE_GPU)
                    val modeLabels = listOf("轮流显示", "仅 CPU", "仅 GPU")
                    SingleChoiceSegmentedButtonRow(modifier = Modifier.fillMaxWidth()) {
                        modes.forEachIndexed { idx, mode ->
                            SegmentedButton(
                                selected = state.metricMode == mode,
                                enabled = state.islandShowPc,
                                onClick = { controller.selectMetricMode(mode) },
                                shape = SegmentedButtonDefaults.itemShape(index = idx, count = modes.size),
                            ) { Text(modeLabels[idx]) }
                        }
                    }
                    Spacer(Modifier.height(12.dp))
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        FilledTonalButton(onClick = { controller.sendTestNotification() }, modifier = Modifier.weight(1f)) {
                            Text("发送测试通知")
                        }
                        OutlinedButton(onClick = { controller.openNotificationSettings() }, modifier = Modifier.weight(1f)) {
                            Text("系统通知设置")
                        }
                    }
                }
            }
        }

        // 4. 电脑状态源
        item(key = "source") {
            ElevatedCard(modifier = Modifier.fillMaxWidth(), shape = RoundedCornerShape(24.dp)) {
                Column(modifier = Modifier.padding(16.dp)) {
                    Text("电脑状态源", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
                    Spacer(Modifier.height(10.dp))
                    OutlinedTextField(
                        value = sourceInput,
                        onValueChange = { sourceInput = it },
                        label = { Text("statusd.py / RearStatusDaemon 地址") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth(),
                    )
                    Spacer(Modifier.height(12.dp))
                    Button(
                        onClick = { controller.saveAndTestSource(sourceInput) },
                        enabled = !state.testingSource,
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Text(if (state.testingSource) "正在测试连接…" else "保存并测试连接")
                    }
                }
            }
        }

        // 5. 传统背屏面板与日志
        item(key = "legacy") {
            ElevatedCard(modifier = Modifier.fillMaxWidth(), shape = RoundedCornerShape(24.dp)) {
                Column(modifier = Modifier.padding(vertical = 8.dp)) {
                    ListItem(
                        headlineContent = { Text("传统背屏面板与日志（Shizuku）") },
                        supportingContent = { Text("传统背屏面板：${if (state.panelEnabled) "已开启" else "已关闭"}") },
                        trailingContent = {
                            Switch(checked = legacyExpanded, onCheckedChange = { legacyExpanded = it })
                        },
                    )
                    AnimatedVisibility(visible = legacyExpanded) {
                        Column(modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp)) {
                            ListItem(
                                headlineContent = { Text("开启传统背屏面板") },
                                supportingContent = { Text(state.displaySummary) },
                                trailingContent = {
                                    Switch(checked = state.panelEnabled, onCheckedChange = { controller.toggleLegacyPanel(it) })
                                },
                            )
                            state.displays.forEach { d ->
                                ListItem(
                                    headlineContent = { Text("display ${d.id} · ${if (d.isRear) "背屏" else "主屏"}") },
                                    trailingContent = { if (d.selected) Text("✓", color = MaterialTheme.colorScheme.primary) },
                                    modifier = Modifier.clickable { controller.selectDisplay(d.id) },
                                )
                            }
                            Spacer(Modifier.height(8.dp))
                            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                OutlinedButton(onClick = { controller.requestShizuku() }, modifier = Modifier.weight(1f)) { Text("授权 Shizuku") }
                                OutlinedButton(onClick = { controller.placeRearNow() }, modifier = Modifier.weight(1f)) { Text("立即上屏") }
                            }
                            Spacer(Modifier.height(6.dp))
                            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                OutlinedButton(onClick = { controller.wakeRearNow() }, modifier = Modifier.weight(1f)) { Text("点亮背屏") }
                                OutlinedButton(onClick = { controller.probeDisplays() }, modifier = Modifier.weight(1f)) { Text("读取信息") }
                            }
                            Spacer(Modifier.height(10.dp))
                            Text(
                                text = if (state.logs.isEmpty()) "还没有记录" else state.logs.joinToString("\n"),
                                fontSize = 11.sp,
                                fontFamily = FontFamily.Monospace,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun MdStatusChip(
    active: Boolean,
    label: String,
    modifier: Modifier = Modifier,
) {
    Box(
        modifier = modifier
            .clip(RoundedCornerShape(10.dp))
            .background(
                if (active) MaterialTheme.colorScheme.primaryContainer
                else MaterialTheme.colorScheme.surfaceVariant,
            )
            .padding(horizontal = 6.dp, vertical = 7.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text = (if (active) "● " else "○ ") + label,
            fontSize = 11.sp,
            color = if (active) MaterialTheme.colorScheme.onPrimaryContainer else MaterialTheme.colorScheme.onSurfaceVariant,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

private fun mdLoadColor(pct: Int, normal: Color, warn: Color, bad: Color): Color {
    return when {
        pct >= 85 -> bad
        pct >= 65 -> warn
        else -> normal
    }
}
