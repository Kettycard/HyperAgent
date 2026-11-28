package com.dsh.rearscreen.ui

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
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
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.dsh.rearscreen.R
import com.dsh.rearscreen.Version
import com.dsh.rearscreen.data.AgentState
import com.dsh.rearscreen.data.StateStore
import top.yukonga.miuix.kmp.basic.ButtonDefaults
import top.yukonga.miuix.kmp.basic.Card
import top.yukonga.miuix.kmp.basic.HorizontalDivider
import top.yukonga.miuix.kmp.basic.LinearProgressIndicator
import top.yukonga.miuix.kmp.basic.MiuixScrollBehavior
import top.yukonga.miuix.kmp.basic.NavigationBar
import top.yukonga.miuix.kmp.basic.NavigationBarItem
import top.yukonga.miuix.kmp.basic.ProgressIndicatorDefaults
import top.yukonga.miuix.kmp.basic.Scaffold
import top.yukonga.miuix.kmp.basic.SmallTitle
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.basic.TextButton
import top.yukonga.miuix.kmp.basic.TextField
import top.yukonga.miuix.kmp.basic.TopAppBar
import top.yukonga.miuix.kmp.preference.ArrowPreference
import top.yukonga.miuix.kmp.preference.OverlayDropdownPreference
import top.yukonga.miuix.kmp.preference.SwitchPreference
import top.yukonga.miuix.kmp.theme.ColorSchemeMode
import top.yukonga.miuix.kmp.theme.MiuixTheme
import top.yukonga.miuix.kmp.theme.ThemeController
import java.util.Locale

private val THEME_ITEMS = listOf("Miuix（澎湃原生）", "Material Design 3（动态取色）")
private val SKIN_KEYS = listOf(StateStore.SKIN_CORAL, StateStore.SKIN_EMERALD, StateStore.SKIN_AURORA)
private val SKIN_ITEMS = listOf("珊瑚蟹（Claude 风）", "翡翠蟹（Codex 风）", "极光蟹（Antigravity 风）")
private val ICON_ITEMS = listOf(
    Triple(StateStore.ICON_CRAB, "像素小螃蟹", R.drawable.ic_preview_crab),
    Triple(StateStore.ICON_TERMINAL, "终端星芒", R.drawable.ic_preview_terminal),
    Triple(StateStore.ICON_AURORA, "极光能量", R.drawable.ic_preview_aurora),
)
private val METRIC_ITEMS = listOf("轮流显示", "仅 CPU", "仅 GPU")
private val STYLE_KEYS = listOf(StateStore.STYLE_PET, StateStore.STYLE_B, StateStore.STYLE_A, StateStore.STYLE_C, StateStore.STYLE_D)
private val STYLE_LABELS = listOf("像素小螃蟹（多彩动态）", "行动胶囊", "极简细线", "双子玻璃", "流光进度")

@Composable
fun MiuixAppScreen(
    state: AppUiState,
    controller: AppController,
) {
    val themeController = remember { ThemeController(ColorSchemeMode.System) }
    var selectedTab by rememberSaveable { mutableIntStateOf(0) }

    MiuixTheme(controller = themeController) {
        val scrollBehavior = MiuixScrollBehavior()
        val s = state.agentState
        val topSub = when {
            !s.ok -> "未连接电脑"
            s.pc.hasPc && s.pc.host.isNotEmpty() -> "${s.pc.host} · 在线"
            else -> "电脑在线"
        }

        Scaffold(
            topBar = {
                TopAppBar(
                    title = if (selectedTab == 0) "HyperAgent" else "设置",
                    subtitle = if (selectedTab == 0) topSub else "HyperAgent v${Version.NAME} (${Version.CODE})",
                    scrollBehavior = scrollBehavior,
                )
            },
            bottomBar = {
                NavigationBar {
                    NavigationBarItem(
                        selected = selectedTab == 0,
                        onClick = { selectedTab = 0 },
                        icon = Icons.Rounded.Home,
                        label = "仪表盘",
                    )
                    NavigationBarItem(
                        selected = selectedTab == 1,
                        onClick = { selectedTab = 1 },
                        icon = Icons.Rounded.Settings,
                        label = "设置",
                    )
                }
            },
        ) { innerPadding ->
            if (selectedTab == 0) {
                MiuixDashboardPage(
                    state = state,
                    controller = controller,
                    innerPadding = innerPadding,
                    modifier = Modifier.nestedScroll(scrollBehavior.nestedScrollConnection),
                )
            } else {
                MiuixSettingsPage(
                    state = state,
                    controller = controller,
                    innerPadding = innerPadding,
                    modifier = Modifier.nestedScroll(scrollBehavior.nestedScrollConnection),
                )
            }
        }
    }
}

@Composable
private fun MiuixDashboardPage(
    state: AppUiState,
    controller: AppController,
    innerPadding: PaddingValues,
    modifier: Modifier = Modifier,
) {
    val s = state.agentState
    val isDev = s.ok && AgentState.DEV == s.status
    val goodColor = Color(0xFF34D399)
    val warnColor = Color(0xFFF59E0B)
    val badColor = MiuixTheme.colorScheme.error
    val accent = MiuixTheme.colorScheme.primary
    val statusColor = when {
        !s.ok -> badColor
        isDev -> goodColor
        else -> accent
    }

    LazyColumn(
        modifier = modifier.fillMaxSize(),
        contentPadding = PaddingValues(
            start = 12.dp,
            end = 12.dp,
            top = innerPadding.calculateTopPadding() + 8.dp,
            bottom = innerPadding.calculateBottomPadding() + 20.dp,
        ),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        // 1. Hero 状态卡片
        item(key = "hero") {
            Card(
                modifier = Modifier.fillMaxWidth(),
                insideMargin = PaddingValues(16.dp),
            ) {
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
                        fontSize = 26.sp,
                        fontWeight = FontWeight.Bold,
                        color = if (!s.ok) badColor else MiuixTheme.colorScheme.onSurface,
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
                                .background(statusColor.copy(alpha = 0.14f))
                                .padding(horizontal = 10.dp, vertical = 4.dp),
                        ) {
                            Text(
                                text = badge,
                                fontSize = 12.sp,
                                fontWeight = FontWeight.SemiBold,
                                color = statusColor,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                    }
                }

                Spacer(Modifier.height(6.dp))
                val meta = if (!s.ok) {
                    s.error.ifEmpty { "状态源没有响应" }
                } else {
                    val ageText = if (s.fetchedMs > 0) {
                        val age = ((System.currentTimeMillis() - s.fetchedMs) / 1000L).coerceAtLeast(0L)
                        when {
                            age < 5 -> " · 刚刚"
                            age < 60 -> " · ${age} 秒前"
                            else -> " · ${age / 60} 分钟前"
                        }
                    } else ""
                    "${s.active} 会话" + (if (s.detail.isNotEmpty()) " · ${s.detail}" else "") + ageText
                }
                Text(
                    text = meta,
                    fontSize = 13.sp,
                    color = if (s.ok) MiuixTheme.colorScheme.onSurfaceVariantSummary else badColor,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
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
                        val title = s.alert.title.ifEmpty { if (s.alert.isRateLimit()) "额度已满" else "需要处理" }
                        val msg = s.alert.message.ifEmpty { "请前往电脑查看" }
                        Text(
                            text = "$title · $msg",
                            fontSize = 13.sp,
                            fontWeight = FontWeight.Medium,
                            color = alertColor,
                        )
                    }
                }

                Spacer(Modifier.height(14.dp))
                val reareyeReady = state.reareyeEnabled && state.reareyeInstalled && state.reareyeHasPermission
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    MiuixStatusChip(
                        active = reareyeReady || state.focusHasPermission,
                        label = when {
                            reareyeReady -> if (state.reareyeConnected) "REAREye 已连" else "REAREye 就绪"
                            state.focusHasPermission -> "焦点已解锁"
                            else -> "标准通知"
                        },
                        goodColor = goodColor,
                        modifier = Modifier.weight(1f),
                    )
                    MiuixStatusChip(
                        active = state.serviceRunning,
                        label = if (state.serviceRunning) "实况运行中" else "实况未开启",
                        goodColor = goodColor,
                        modifier = Modifier.weight(1f),
                    )
                    MiuixStatusChip(
                        active = s.ok,
                        label = if (s.ok) "电脑在线" else "电脑离线",
                        goodColor = goodColor,
                        modifier = Modifier.weight(1f),
                    )
                }

                Spacer(Modifier.height(14.dp))
                TextButton(
                    text = if (state.serviceRunning) "停止实况通知与监控" else "开启实况通知与监控",
                    onClick = { controller.toggleLiveService() },
                    modifier = Modifier.fillMaxWidth(),
                    colors = if (state.serviceRunning) {
                        ButtonDefaults.textButtonColors(
                            color = badColor.copy(alpha = 0.15f),
                            textColor = badColor,
                        )
                    } else {
                        ButtonDefaults.textButtonColorsPrimary()
                    },
                )
            }
        }

        // 2. 电脑硬件卡片
        item(key = "pc") {
            SmallTitle(text = "电脑硬件")
            Card(
                modifier = Modifier.fillMaxWidth(),
                insideMargin = PaddingValues(16.dp),
            ) {
                if (!s.ok || !s.pc.hasPc) {
                    Text(
                        text = if (s.ok) "等待电脑端同步硬件指标…" else "离线中，暂无硬件读数",
                        fontSize = 14.sp,
                        color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
                    )
                } else {
                    val pc = s.pc
                    val cpuColor = loadColorMiuix(pc.cpuPercent, goodColor, warnColor, badColor)
                    Row(modifier = Modifier.fillMaxWidth()) {
                        Text(
                            text = "CPU ${pc.cpuPercent}%",
                            fontSize = 14.sp,
                            fontWeight = FontWeight.SemiBold,
                            modifier = Modifier.weight(1f),
                        )
                        Text(
                            text = if (pc.memTotalGb > 0.0) {
                                String.format(Locale.US, "RAM %d%% · %.1f/%.0fG", pc.memPercent, pc.memUsedGb, pc.memTotalGb)
                            } else {
                                "RAM ${pc.memPercent}%"
                            },
                            fontSize = 13.sp,
                            color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
                        )
                    }
                    Spacer(Modifier.height(8.dp))
                    LinearProgressIndicator(
                        progress = pc.cpuPercent / 100f,
                        colors = ProgressIndicatorDefaults.progressIndicatorColors(foregroundColor = cpuColor),
                    )

                    if (pc.gpuAvailable) {
                        Spacer(Modifier.height(14.dp))
                        val gpuColor = loadColorMiuix(pc.gpuPercent, accent, warnColor, badColor)
                        val gRight = buildString {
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
                        Row(modifier = Modifier.fillMaxWidth()) {
                            Text(
                                text = "GPU ${pc.gpuPercent}%",
                                fontSize = 14.sp,
                                fontWeight = FontWeight.SemiBold,
                                modifier = Modifier.weight(1f),
                            )
                            Text(
                                text = gRight,
                                fontSize = 13.sp,
                                color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                        Spacer(Modifier.height(8.dp))
                        LinearProgressIndicator(
                            progress = pc.gpuPercent / 100f,
                            colors = ProgressIndicatorDefaults.progressIndicatorColors(foregroundColor = gpuColor),
                        )
                    }
                }
            }
        }

        // 3. AI 额度监控卡片
        item(key = "quota") {
            SmallTitle(text = "AI 额度与重置")
            Card(
                modifier = Modifier.fillMaxWidth(),
                insideMargin = PaddingValues(16.dp),
            ) {
                val q = s.quota
                val cxReset = AgentState.QuotaInfo.formatResetClock(q.codexResetsAtSec)
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        text = "Codex" + if (q.codexPlan.isNotEmpty()) " · ${q.codexPlan.uppercase(Locale.ROOT)}" else "",
                        fontSize = 14.sp,
                        fontWeight = FontWeight.SemiBold,
                        modifier = Modifier.weight(1f),
                    )
                    val cxVal = when {
                        !s.ok -> "离线"
                        !q.hasCodex -> "待同步"
                        q.codexLimited -> "已满 · 限流"
                        else -> "剩 ${q.codexRemainingPct}%"
                    }
                    Text(
                        text = cxVal,
                        fontSize = 14.sp,
                        fontWeight = FontWeight.Bold,
                        color = when {
                            !s.ok || q.codexLimited -> badColor
                            q.hasCodex && q.codexRemainingPct <= 20 -> warnColor
                            else -> MiuixTheme.colorScheme.onSurface
                        },
                    )
                }
                if (s.ok && q.hasCodex) {
                    Spacer(Modifier.height(8.dp))
                    val barColor = when {
                        q.codexLimited -> badColor
                        q.codexRemainingPct <= 20 -> warnColor
                        else -> accent
                    }
                    LinearProgressIndicator(
                        progress = q.codexRemainingPct / 100f,
                        colors = ProgressIndicatorDefaults.progressIndicatorColors(foregroundColor = barColor),
                    )
                    Spacer(Modifier.height(6.dp))
                    Text(
                        text = buildString {
                            append("5h 恢复：").append(cxReset.ifEmpty { "未知" })
                            append("  ·  周用量 ").append(q.codexWeeklyUsedPct).append("%")
                        },
                        fontSize = 12.sp,
                        color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
                    )
                }

                Spacer(Modifier.height(12.dp))
                HorizontalDivider()
                Spacer(Modifier.height(12.dp))

                val agReset = AgentState.QuotaInfo.formatResetClock(q.agResetsAtSec)
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        text = "Antigravity" + if (q.agLimited && agReset.isNotEmpty()) " · $agReset 恢复" else "",
                        fontSize = 14.sp,
                        fontWeight = FontWeight.SemiBold,
                        modifier = Modifier.weight(1f),
                    )
                    Text(
                        text = when {
                            !s.ok -> "离线"
                            q.agLimited -> "已受限"
                            else -> q.agStatusText.ifEmpty { "正常可用" }
                        },
                        fontSize = 14.sp,
                        fontWeight = FontWeight.Bold,
                        color = if (!s.ok || q.agLimited) badColor else goodColor,
                    )
                }
            }
        }

        // 4. 快捷操作
        item(key = "actions") {
            SmallTitle(text = "快捷操作")
            Card(
                modifier = Modifier.fillMaxWidth(),
                insideMargin = PaddingValues(12.dp),
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    TextButton(
                        text = "立即刷新",
                        onClick = { controller.refreshNow() },
                        modifier = Modifier.weight(1f),
                    )
                    TextButton(
                        text = "测试通知",
                        onClick = { controller.sendTestNotification() },
                        modifier = Modifier.weight(1f),
                    )
                    TextButton(
                        text = "推背屏卡",
                        onClick = { controller.sendTestRearEyeCard() },
                        modifier = Modifier.weight(1f),
                    )
                }
            }
        }
    }
}

@Composable
private fun MiuixSettingsPage(
    state: AppUiState,
    controller: AppController,
    innerPadding: PaddingValues,
    modifier: Modifier = Modifier,
) {
    var sourceField by remember(state.sourceUrl) { mutableStateOf(TextFieldValue(state.sourceUrl)) }
    var legacyExpanded by rememberSaveable { mutableStateOf(false) }

    LazyColumn(
        modifier = modifier.fillMaxSize(),
        contentPadding = PaddingValues(
            start = 12.dp,
            end = 12.dp,
            top = innerPadding.calculateTopPadding() + 8.dp,
            bottom = innerPadding.calculateBottomPadding() + 24.dp,
        ),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        // 1. 外观与主题
        item(key = "theme") {
            SmallTitle(text = "外观与主题")
            Card(modifier = Modifier.fillMaxWidth()) {
                val themeIdx = if (state.uiTheme == StateStore.THEME_MATERIAL) 1 else 0
                OverlayDropdownPreference(
                    items = THEME_ITEMS,
                    selectedIndex = themeIdx,
                    title = "界面风格",
                    summary = "支持在 Miuix 澎湃风格与 Material Design 3 之间实时切换",
                    onSelectedIndexChange = { idx ->
                        controller.selectUiTheme(
                            if (idx == 1) StateStore.THEME_MATERIAL else StateStore.THEME_HYPEROS,
                        )
                    },
                )
                HorizontalDivider()
                val skinIdx = SKIN_KEYS.indexOf(state.petSkin).coerceAtLeast(0)
                OverlayDropdownPreference(
                    items = SKIN_ITEMS,
                    selectedIndex = skinIdx,
                    title = "小螃蟹宠物皮肤",
                    summary = "同步应用于 HyperOS 超级岛徽章与背屏像素宠物",
                    onSelectedIndexChange = { idx ->
                        controller.selectPetSkin(SKIN_KEYS[idx])
                    },
                )
                HorizontalDivider()
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp, vertical = 14.dp),
                ) {
                    Text(
                        text = "应用图标",
                        fontSize = 16.sp,
                        fontWeight = FontWeight.Medium,
                    )
                    Spacer(Modifier.height(2.dp))
                    Text(
                        text = "内置 3 款图标，点击切换桌面应用图标",
                        fontSize = 13.sp,
                        color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
                    )
                    Spacer(Modifier.height(12.dp))
                    val primaryAccent = MiuixTheme.colorScheme.primary
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        ICON_ITEMS.forEach { (key, label, previewRes) ->
                            val selected = state.appIcon == key
                            Column(
                                horizontalAlignment = Alignment.CenterHorizontally,
                                modifier = Modifier
                                    .weight(1f)
                                    .clip(RoundedCornerShape(16.dp))
                                    .background(
                                        if (selected) primaryAccent.copy(alpha = 0.12f)
                                        else MiuixTheme.colorScheme.onSurface.copy(alpha = 0.04f),
                                    )
                                    .border(
                                        width = if (selected) 2.dp else 1.dp,
                                        color = if (selected) primaryAccent else MiuixTheme.colorScheme.outline.copy(alpha = 0.2f),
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
                                    fontSize = 12.sp,
                                    fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium,
                                    color = if (selected) primaryAccent else MiuixTheme.colorScheme.onSurface,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            }
                        }
                    }
                }
            }
        }

        // 2. REAREye 背屏卡片
        item(key = "reareye") {
            SmallTitle(text = "REAREye 背屏动态卡片")
            Card(modifier = Modifier.fillMaxWidth()) {
                SwitchPreference(
                    checked = state.reareyeEnabled,
                    onCheckedChange = { controller.toggleRearEye(it) },
                    title = "开启 REAREye 背屏三卡常驻",
                    summary = state.reareyeStatusSummary,
                )
                HorizontalDivider()
                val styleIdx = STYLE_KEYS.indexOf(state.reareyeStyle).coerceAtLeast(0)
                OverlayDropdownPreference(
                    items = STYLE_LABELS,
                    selectedIndex = styleIdx,
                    title = "Agent 背屏 UI 风格",
                    summary = "选择背屏第一张 Agent 卡片的视觉模板",
                    onSelectedIndexChange = { idx ->
                        controller.selectRearEyeStyle(STYLE_KEYS[idx])
                    },
                )
                HorizontalDivider()
                SwitchPreference(
                    checked = state.alertVibrate,
                    onCheckedChange = { controller.toggleAlertVibrate(it) },
                    title = "审批 / 限额轻震动提醒",
                    summary = "触发提问、审批或额度满时轻震提示",
                )
                HorizontalDivider()
                ArrowPreference(
                    title = "推送背屏测试卡片",
                    summary = "向 REAREye 推送一组示例三卡",
                    onClick = { controller.sendTestRearEyeCard() },
                )
            }
        }

        // 3. 通知与超级岛
        item(key = "notif") {
            SmallTitle(text = "通知与超级岛")
            Card(modifier = Modifier.fillMaxWidth()) {
                SwitchPreference(
                    checked = state.lockEventsOnly,
                    onCheckedChange = { controller.toggleLockEventsOnly(it) },
                    title = "锁屏仅关键事件提醒",
                    summary = "待机与开发中静默；仅审批、突然停止、完成或额度恢复时锁屏提醒",
                )
                HorizontalDivider()
                SwitchPreference(
                    checked = state.islandShowPc,
                    onCheckedChange = { controller.toggleIslandShowPc(it) },
                    title = "超级岛显示电脑 CPU / GPU",
                    summary = if (state.islandShowPc) "当前展示电脑处理器与显卡占用" else "已关闭，超级岛仅显示 Agent 与 AI 额度",
                )
                HorizontalDivider()
                val metricIdx = when (state.metricMode) {
                    StateStore.MODE_CPU -> 1
                    StateStore.MODE_GPU -> 2
                    else -> 0
                }
                OverlayDropdownPreference(
                    items = METRIC_ITEMS,
                    selectedIndex = metricIdx,
                    title = "PC 指标显示模式",
                    summary = "仅在开启「超级岛显示电脑 CPU / GPU」时生效",
                    enabled = state.islandShowPc,
                    onSelectedIndexChange = { idx ->
                        val next = when (idx) {
                            1 -> StateStore.MODE_CPU
                            2 -> StateStore.MODE_GPU
                            else -> StateStore.MODE_ROTATE
                        }
                        controller.selectMetricMode(next)
                    },
                )
                HorizontalDivider()
                ArrowPreference(
                    title = "发送测试通知",
                    summary = if (state.focusHasPermission) {
                        "小米焦点白名单已就绪（高优先级通道）"
                    } else {
                        "未检测到焦点白名单，可在系统设置开启悬浮通知"
                    },
                    onClick = { controller.sendTestNotification() },
                )
                HorizontalDivider()
                ArrowPreference(
                    title = "系统通知设置",
                    summary = "管理通知渠道、悬浮提醒与锁屏显示",
                    onClick = { controller.openNotificationSettings() },
                )
            }
        }

        // 4. 电脑状态源
        item(key = "source") {
            SmallTitle(text = "电脑状态源")
            Card(
                modifier = Modifier.fillMaxWidth(),
                insideMargin = PaddingValues(16.dp),
            ) {
                TextField(
                    value = sourceField,
                    onValueChange = { sourceField = it },
                    label = "PC 端 statusd.py / RearStatusDaemon 地址",
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
                Spacer(Modifier.height(10.dp))
                Text(
                    text = "实时同步 CPU / 内存 / GPU / 温度 与 Codex / Antigravity / Claude / DSH",
                    fontSize = 12.sp,
                    color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
                )
                Spacer(Modifier.height(12.dp))
                TextButton(
                    text = if (state.testingSource) "正在测试连接…" else "保存并测试连接",
                    enabled = !state.testingSource,
                    onClick = { controller.saveAndTestSource(sourceField.text) },
                    modifier = Modifier.fillMaxWidth(),
                    colors = ButtonDefaults.textButtonColorsPrimary(),
                )
            }
        }

        // 5. 传统背屏面板与日志（Shizuku）
        item(key = "legacy") {
            SmallTitle(text = "传统背屏面板（Shizuku）")
            Card(modifier = Modifier.fillMaxWidth()) {
                SwitchPreference(
                    checked = legacyExpanded,
                    onCheckedChange = { legacyExpanded = it },
                    title = "展开传统背屏面板与日志",
                    summary = "传统背屏面板：${if (state.panelEnabled) "已开启" else "已关闭"} · ${state.displaySummary}",
                )
                AnimatedVisibility(visible = legacyExpanded) {
                    Column(modifier = Modifier.padding(start = 16.dp, end = 16.dp, bottom = 16.dp)) {
                        HorizontalDivider()
                        Spacer(Modifier.height(10.dp))
                        val shizukuText = when {
                            !state.shizukuAvailable -> "✗ Shizuku 未运行"
                            !state.shizukuGranted -> "✗ Shizuku 未授权"
                            else -> "✓ Shizuku 已授权（uid ${state.shizukuUid}）"
                        }
                        Text(
                            text = shizukuText,
                            fontSize = 13.sp,
                            color = if (state.shizukuGranted) Color(0xFF34D399) else MiuixTheme.colorScheme.error,
                        )
                        Spacer(Modifier.height(8.dp))

                        SwitchPreference(
                            checked = state.panelEnabled,
                            onCheckedChange = { controller.toggleLegacyPanel(it) },
                            title = "开启传统背屏面板",
                            summary = state.displaySummary,
                            insideMargin = PaddingValues(vertical = 8.dp),
                        )

                        if (state.displays.isNotEmpty()) {
                            val dItems = state.displays.map {
                                "display ${it.id} · ${if (it.isRear) "背屏" else "主屏"}"
                            }
                            val selIdx = state.displays.indexOfFirst { it.selected }.coerceAtLeast(0)
                            OverlayDropdownPreference(
                                items = dItems,
                                selectedIndex = selIdx,
                                title = "目标显示屏",
                                insideMargin = PaddingValues(vertical = 8.dp),
                                onSelectedIndexChange = { idx ->
                                    controller.selectDisplay(state.displays[idx].id)
                                },
                            )
                        }

                        Spacer(Modifier.height(10.dp))
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            TextButton(
                                text = "授权 Shizuku",
                                onClick = { controller.requestShizuku() },
                                modifier = Modifier.weight(1f),
                            )
                            TextButton(
                                text = "立即上屏",
                                onClick = { controller.placeRearNow() },
                                modifier = Modifier.weight(1f),
                            )
                        }
                        Spacer(Modifier.height(8.dp))
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            TextButton(
                                text = "点亮背屏",
                                onClick = { controller.wakeRearNow() },
                                modifier = Modifier.weight(1f),
                            )
                            TextButton(
                                text = "读取背屏信息",
                                onClick = { controller.probeDisplays() },
                                modifier = Modifier.weight(1f),
                            )
                        }

                        Spacer(Modifier.height(12.dp))
                        HorizontalDivider()
                        Spacer(Modifier.height(8.dp))
                        Text(
                            text = "运行日志",
                            fontSize = 13.sp,
                            fontWeight = FontWeight.Medium,
                            color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
                        )
                        Spacer(Modifier.height(4.dp))
                        Text(
                            text = if (state.logs.isEmpty()) "还没有记录" else state.logs.joinToString("\n"),
                            fontSize = 11.sp,
                            fontFamily = FontFamily.Monospace,
                            color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun MiuixStatusChip(
    active: Boolean,
    label: String,
    goodColor: Color,
    modifier: Modifier = Modifier,
) {
    Box(
        modifier = modifier
            .clip(RoundedCornerShape(10.dp))
            .background(
                if (active) goodColor.copy(alpha = 0.14f)
                else MiuixTheme.colorScheme.surfaceContainerHigh,
            )
            .padding(horizontal = 6.dp, vertical = 7.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text = (if (active) "● " else "○ ") + label,
            fontSize = 11.sp,
            color = if (active) goodColor else MiuixTheme.colorScheme.onSurfaceVariantSummary,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

private fun loadColorMiuix(pct: Int, normal: Color, warn: Color, bad: Color): Color {
    return when {
        pct >= 85 -> bad
        pct >= 65 -> warn
        else -> normal
    }
}
