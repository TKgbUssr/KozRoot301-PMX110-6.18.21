package com.KozOnekey.screens

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.ContentCopy
import androidx.compose.material.icons.rounded.ErrorOutline
import androidx.compose.material.icons.rounded.Info
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.RadioButtonUnchecked
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.KozOnekey.R
import com.KozOnekey.BuildConfig
import com.KozOnekey.RootManager
import com.KozOnekey.RootState
import com.KozOnekey.effects.HapticType
import com.KozOnekey.effects.liquidGlass
import com.KozOnekey.effects.overscrollHapticFeedback
import com.KozOnekey.components.GlassDialog
import com.KozOnekey.components.GlassDialogActionButton
import com.KozOnekey.components.GlassDialogActionRow
import com.KozOnekey.effects.rememberHapticFeedback
import com.KozOnekey.theme.BackgroundMode

private fun stepColor(state: Int): Color = when (state) {
    2 -> Color(0xFF10B981)
    3 -> Color(0xFFEF4444)
    1 -> Color(0xFF3B82F6)
    else -> Color(0xFF64748B)
}

private fun stepText(state: Int, extra: String?): String = when (state) {
    2 -> "完成"
    3 -> "失败"
    1 -> "进行中"
    else -> "待处理"
}.let { if (extra.isNullOrEmpty()) it else it + " · " + extra }

@Composable
fun RootScreen(
    state: RootState,
    backgroundMode: BackgroundMode,
    isDark: Boolean,
    onOpenManager: () -> Unit,
    modifier: Modifier = Modifier
) {
    val statusBarPadding = WindowInsets.statusBars.asPaddingValues().calculateTopPadding().let {
        if (it > 20.dp) it else 48.dp
    }
    val logScroll = rememberScrollState()
    val clipboard = LocalClipboardManager.current
    val haptic = rememberHapticFeedback()
    var showRepairLog by remember { mutableStateOf(false) }

    LaunchedEffect(state.logText) {
        logScroll.animateScrollTo(logScroll.maxValue)
    }

    Box(modifier = modifier.fillMaxSize()) {
    Column(
        modifier = Modifier
            .fillMaxSize()
            .padding(horizontal = 20.dp)
    ) {
        Spacer(modifier = Modifier.height(statusBarPadding + 26.dp))
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(bottom = 8.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                text = stringResource(R.string.root_title),
                fontSize = 32.sp,
                fontWeight = FontWeight.ExtraBold,
                color = if (isDark) Color(0xFFF8FAFC) else Color(0xFF0F172A),
                letterSpacing = (-0.5).sp
            )
            Row(verticalAlignment = Alignment.CenterVertically) {
                Box(
                    modifier = Modifier
                        .size(8.dp)
                        .clip(CircleShape)
                        .background(stepColor(state.statusLevel))
                )
                Spacer(modifier = Modifier.width(8.dp))
                val localizedStatus = when (state.statusText) {
                    "就绪" -> stringResource(R.string.common_ready)
                    "未连接" -> stringResource(R.string.home_spec_stellar_disconnected)
                    "未安装" -> stringResource(R.string.home_spec_stellar_missing)
                    "检测中", "检测中 ..." -> stringResource(R.string.common_processing)
                    "提权成功" -> stringResource(R.string.root_status_success)
                    "失败" -> stringResource(R.string.common_failed)
                    "运行中" -> stringResource(R.string.common_processing)
                    else -> when (state.statusLevel) {
                        2 -> stringResource(R.string.root_status_success)
                        3 -> stringResource(R.string.common_failed)
                        1 -> stringResource(R.string.common_processing)
                        else -> state.statusText
                    }
                }
                Text(
                    text = localizedStatus,
                    fontSize = 13.sp,
                    fontWeight = FontWeight.SemiBold,
                    color = stepColor(state.statusLevel)
                )
                if (state.statusHint.isNotEmpty()) {
                    val localizedHint = when (state.statusHint) {
                        "重启失效" -> stringResource(R.string.root_status_success_hint)
                        else -> state.statusHint
                    }
                    Text(
                        text = " · " + localizedHint,
                        fontSize = 10.sp,
                        color = if (isDark) Color(0xFF64748B) else Color(0xFF94A3B8)
                    )
                }
            }
        }

        // 上方行：版本信息 + FinaSU / BakaSU / YukiSU
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            Text(
                text = stringResource(R.string.root_version_subtitle, BuildConfig.VERSION_NAME),
                fontSize = 11.sp,
                color = if (isDark) Color(0xFF94A3B8) else Color(0xFF64748B),
                maxLines = 1,
                modifier = Modifier.weight(1.2f)
            )
            ManagerChip(state, RootManager.FINASU, isDark, Modifier.weight(1f)) { state.openVersionPicker(RootManager.FINASU) }
            ManagerChip(state, RootManager.BAKASU, isDark, Modifier.weight(1f)) { state.openVersionPicker(RootManager.BAKASU) }
            ManagerChip(state, RootManager.YUKISU, isDark, Modifier.weight(1f)) { state.openVersionPicker(RootManager.YUKISU) }
        }

        Spacer(modifier = Modifier.height(5.dp))

        // 下方行：KernelSU-Next / KernelSU / SukiSU-Ultra
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(7.dp)
        ) {
            ManagerChip(state, RootManager.KERNELSU_NEXT, isDark, Modifier.weight(1f)) { state.openVersionPicker(RootManager.KERNELSU_NEXT) }
            ManagerChip(state, RootManager.KERNELSU, isDark, Modifier.weight(1f)) { state.openVersionPicker(RootManager.KERNELSU) }
            ManagerChip(state, RootManager.SUKISU_ULTRA, isDark, Modifier.weight(1f)) { state.openVersionPicker(RootManager.SUKISU_ULTRA) }
        }

        if (state.managerPresent == false) {
            val selMgr = state.selectedManager
            val selVer = state.getVersionFor(selMgr)
            Text(
                text = if (selMgr.hasBundledManager())
                    stringResource(
                        R.string.root_manager_missing_hint,
                        selMgr.getTitleForVersion(selVer)
                    )
                else
                    stringResource(
                        R.string.root_manager_absent_hint,
                        selMgr.getTitleForVersion(selVer)
                    ),
                fontSize = 9.sp,
                lineHeight = 13.sp,
                color = if (isDark) Color(0xFFF59E0B) else Color(0xFFB45309),
                modifier = Modifier.padding(top = 4.dp)
            )
        }


        Spacer(modifier = Modifier.height(6.dp))

        // progress card
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .liquidGlass(
                    shape = RoundedCornerShape(24.dp),
                    tintColor = if (isDark) Color(0x351E293B) else Color(0x40FFFFFF),
                    borderWidth = 0.dp,
                    elevation = 4.dp,
                    isDark = isDark
                )
                .padding(horizontal = 18.dp, vertical = 8.dp)
        ) {
            Column(verticalArrangement = Arrangement.spacedBy(5.dp)) {
                val stageNames = state.stageNamesOverride ?: state.selectedChain.stageNames.toList()
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = stringResource(R.string.root_progress_title),
                        fontSize = 15.sp,
                        fontWeight = FontWeight.Bold,
                        color = if (isDark) Color(0xFFF1F5F9) else Color(0xFF0F172A)
                    )
                    Text(
                        text = state.stepsDone.toString() + " / " + stageNames.size,
                        fontSize = 15.sp,
                        fontWeight = FontWeight.Bold,
                        color = Color(0xFF3B82F6)
                    )
                }
                val localizedStageNames = listOf(
                    stringResource(R.string.stage_99491_env),
                    stringResource(R.string.stage_99491_deploy),
                    stringResource(R.string.stage_99491_exploit),
                    stringResource(R.string.stage_99491_manager),
                    stringResource(R.string.stage_99491_verify)
                )
                for (i in stageNames.indices) {
                    val st = state.stageStates[i]
                    val sName = if (i < localizedStageNames.size) localizedStageNames[i] else stageNames[i]
                    val sText = when (st) {
                        2 -> stringResource(R.string.common_done)
                        3 -> stringResource(R.string.common_failed)
                        1 -> stringResource(R.string.common_in_progress)
                        else -> stringResource(R.string.common_pending)
                    }.let { base ->
                        val extra = state.stageExtras[i]
                        if (extra.isNullOrEmpty()) base else "$base · $extra"
                    }
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Box(
                            modifier = Modifier
                                .size(20.dp)
                                .clip(CircleShape)
                                .background(stepColor(st).copy(alpha = 0.18f)),
                            contentAlignment = Alignment.Center
                        ) {
                            Icon(
                                imageVector = when (st) {
                                    2 -> Icons.Rounded.CheckCircle
                                    3 -> Icons.Rounded.ErrorOutline
                                    1 -> Icons.Rounded.PlayArrow
                                    else -> Icons.Rounded.RadioButtonUnchecked
                                },
                                contentDescription = null,
                                tint = stepColor(st),
                                modifier = Modifier.size(13.dp)
                            )
                        }
                        Spacer(modifier = Modifier.width(10.dp))
                        Text(
                            text = sName,
                            fontSize = 12.5.sp,
                            color = if (isDark) Color(0xFFE2E8F0) else Color(0xFF334155),
                            modifier = Modifier.weight(1f)
                        )
                        Text(
                            text = sText,
                            fontSize = 11.5.sp,
                            color = stepColor(st)
                        )
                    }
                }
            }
        }

        Spacer(modifier = Modifier.height(8.dp))

        val isShowingLog = !state.rooted || showRepairLog || state.running

        // 核心交互区域：通过 AnimatedContent 在「运行日志」与「框架软重启」两个独立卡片之间平滑替换
        AnimatedContent(
            targetState = isShowingLog,
            transitionSpec = {
                fadeIn(animationSpec = tween(220)) togetherWith fadeOut(animationSpec = tween(180))
            },
            label = "CardSwitchAnimation",
            modifier = Modifier
                .fillMaxWidth()
                .weight(1f)
        ) { showLog ->
            if (showLog) {
                // 卡片 A：原汁原味的「运行日志」独立卡片（完全恢复原版高度与排版，绝不挤压）
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .liquidGlass(
                            shape = RoundedCornerShape(24.dp),
                            tintColor = if (isDark) Color(0x351E293B) else Color(0x40FFFFFF),
                            borderWidth = 0.dp,
                            elevation = 4.dp,
                            isDark = isDark
                        )
                        .padding(horizontal = 14.dp, vertical = 8.dp)
                ) {
                    Column(modifier = Modifier.fillMaxSize()) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(
                                text = stringResource(R.string.root_log_title),
                                fontSize = 15.sp,
                                fontWeight = FontWeight.Bold,
                                color = if (isDark) Color(0xFFF1F5F9) else Color(0xFF0F172A)
                            )
                            val copyMsg = stringResource(R.string.common_copied)
                            IconButton(onClick = {
                                haptic.perform(HapticType.CLICK)
                                clipboard.setText(AnnotatedString(state.logText))
                                state.notifyMessage(copyMsg)
                            }) {
                                Icon(
                                    imageVector = Icons.Rounded.ContentCopy,
                                    contentDescription = stringResource(R.string.root_copy_log),
                                    tint = if (isDark) Color(0xFF94A3B8) else Color(0xFF64748B),
                                    modifier = Modifier.size(19.dp)
                                )
                            }
                        }
                        Box(
                            modifier = Modifier
                                .fillMaxWidth()
                                .weight(1f)
                                .clip(RoundedCornerShape(14.dp))
                                .background(if (isDark) Color(0x33000000) else Color(0x0A000000))
                                .overscrollHapticFeedback(haptic)
                                .verticalScroll(logScroll)
                                .padding(10.dp)
                        ) {
                            Text(
                                text = state.logText.ifEmpty { stringResource(R.string.root_log_waiting) },
                                fontSize = 10.sp,
                                lineHeight = 15.sp,
                                fontFamily = FontFamily.Monospace,
                                color = if (isDark) Color(0xFFCBD5E1) else Color(0xFF334155)
                            )
                        }
                    }
                }
            } else {
                // 卡片 B：独立的「框架软重启」卡片（纯粹独立，充盈美观，不与日志挤压）
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .liquidGlass(
                            shape = RoundedCornerShape(24.dp),
                            tintColor = if (isDark) Color(0x351E293B) else Color(0x40FFFFFF),
                            borderWidth = 0.dp,
                            elevation = 4.dp,
                            isDark = isDark
                        )
                        .clip(RoundedCornerShape(24.dp))
                        .clickable(enabled = !state.running) {
                            haptic.perform(HapticType.CLICK)
                            state.showSoftRebootDialog = true
                        }
                        .padding(horizontal = 18.dp, vertical = 14.dp)
                ) {
                    Column(
                        modifier = Modifier.fillMaxSize(),
                        verticalArrangement = Arrangement.SpaceBetween
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(
                                text = stringResource(R.string.soft_reboot_card_title),
                                fontSize = 15.sp,
                                fontWeight = FontWeight.Bold,
                                color = if (isDark) Color(0xFFF1F5F9) else Color(0xFF0F172A)
                            )
                            Box(
                                modifier = Modifier
                                    .clip(RoundedCornerShape(8.dp))
                                    .background(if (isDark) Color(0x2A10B981) else Color(0x1F10B981))
                                    .padding(horizontal = 8.dp, vertical = 3.dp)
                            ) {
                                Text(
                                    text = stringResource(R.string.common_ready),
                                    fontSize = 11.sp,
                                    fontWeight = FontWeight.SemiBold,
                                    color = if (isDark) Color(0xFF34D399) else Color(0xFF059669)
                                )
                            }
                        }

                        Column(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalAlignment = Alignment.CenterHorizontally
                        ) {
                            Box(
                                modifier = Modifier
                                    .size(50.dp)
                                    .clip(CircleShape)
                                    .background(if (isDark) Color(0x333B82F6) else Color(0x222563EB)),
                                contentAlignment = Alignment.Center
                            ) {
                                Icon(
                                    imageVector = Icons.Rounded.Refresh,
                                    contentDescription = null,
                                    tint = if (isDark) Color(0xFF60A5FA) else Color(0xFF2563EB),
                                    modifier = Modifier.size(26.dp)
                                )
                            }
                            Spacer(modifier = Modifier.height(10.dp))
                            Text(
                                text = stringResource(R.string.soft_reboot_card_action),
                                fontSize = 15.sp,
                                fontWeight = FontWeight.SemiBold,
                                color = if (isDark) Color(0xFFE2E8F0) else Color(0xFF1E293B)
                            )
                            Spacer(modifier = Modifier.height(4.dp))
                            Text(
                                text = stringResource(R.string.soft_reboot_card_sub),
                                fontSize = 11.5.sp,
                                color = if (isDark) Color(0xFF94A3B8) else Color(0xFF64748B),
                                textAlign = TextAlign.Center
                            )
                        }

                        Text(
                            text = stringResource(R.string.soft_reboot_card_desc),
                            fontSize = 11.sp,
                            color = if (isDark) Color(0xFF64748B) else Color(0xFF94A3B8),
                            textAlign = TextAlign.Center,
                            modifier = Modifier.fillMaxWidth()
                        )
                    }
                }
            }
        }

        Spacer(modifier = Modifier.height(6.dp))

        val promptOpen = state.rooted && state.lastOk == true && state.postRootOpenPrompt && !state.running
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(20.dp))
                .background(
                    when {
                        promptOpen -> if (isDark) Color(0xFF059669) else Color(0xFF10B981)
                        isDark -> Color(0xFF3B82F6)
                        else -> Color(0xFF2563EB)
                    }
                )
                .clickable(enabled = !state.running) {
                    haptic.perform(HapticType.CLICK)
                    when {
                        showRepairLog -> {
                            showRepairLog = false
                        }
                        promptOpen -> {
                            state.openManager()
                        }
                        else -> {
                            if (state.rooted) {
                                showRepairLog = true
                            }
                            state.start()
                        }
                    }
                }
                .padding(vertical = 13.dp),
            contentAlignment = Alignment.Center
        ) {
            Text(
                text = when {
                    state.running -> stringResource(R.string.root_btn_processing)
                    showRepairLog -> stringResource(R.string.root_btn_done)
                    promptOpen -> stringResource(R.string.root_btn_open_manager)
                    state.rooted -> stringResource(R.string.root_btn_recheck)
                    state.lastOk == true -> stringResource(R.string.root_btn_again)
                    state.lastOk == false -> stringResource(R.string.root_btn_retry)
                    else -> stringResource(R.string.root_btn_start)
                },
                color = Color.White,
                fontSize = if (promptOpen) 15.sp else 16.sp,
                fontWeight = FontWeight.Bold
            )
        }

        Spacer(modifier = Modifier.height(6.dp))

        Box(
            modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(18.dp))
                .clickable {
                    haptic.perform(HapticType.CLICK)
                    onOpenManager()
                }
                .padding(vertical = 4.dp),
            contentAlignment = Alignment.Center
        ) {
            Text(
                text = stringResource(R.string.root_open_manager_fmt, state.managerName),
                color = if (isDark) Color(0xFF60A5FA) else Color(0xFF2563EB),
                fontSize = 12.5.sp,
                fontWeight = FontWeight.SemiBold
            )
        }


        Spacer(modifier = Modifier.height(108.dp))
    }
    }
}

@Composable
private fun ManagerChip(
    state: RootState,
    m: RootManager,
    isDark: Boolean,
    modifier: Modifier = Modifier,
    onRequestVersions: () -> Unit = {}
) {
    val haptic = rememberHapticFeedback()
    val selected = state.selectedManager == m
    // 所有芯片外观一致：实际生效的管理器由载荷在设备上探测，界面不做"可用/不可用"的
    // 明暗区分（之前把没装的管理器画成半透明暗色，看起来像不能点）。
    val currentVersion = state.getVersionFor(m)
    val versions = m.versions

    // 按钮紧凑单行文本：展示当前管理器与版本/下拉指示，高度与原版完全一致（不挤压日志卡片）
    val chipText = remember(m, currentVersion, versions.size) {
        val arrow = if (versions.size > 1) " ▾" else ""
        when (m) {
            RootManager.SUKISU_ULTRA -> "SukiSU-Nova$arrow"
            RootManager.FINASU -> "FinaSU$arrow"
            RootManager.BAKASU -> "BakaSU$arrow"
            RootManager.KERNELSU_NEXT -> "KernelSU-Next$arrow"
            RootManager.KERNELSU -> "KernelSU$arrow"
            RootManager.YUKISU -> "YukiSU$arrow"
        }
    }

    Box(modifier = modifier) {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(12.dp))
                .background(
                    if (selected) {
                        if (isDark) Color(0x333B82F6) else Color(0x222563EB)
                    } else {
                        if (isDark) Color(0x14FFFFFF) else Color(0x0D000000)
                    }
                )
                .border(
                    width = 1.dp,
                    color = if (selected) Color(0xFF3B82F6).copy(alpha = 0.7f) else Color.Transparent,
                    shape = RoundedCornerShape(12.dp)
                )
                .clickable(enabled = !state.running) {
                    haptic.perform(HapticType.CLICK)
                    // 第一次点击只选中管理器；已选中后再点一次才弹出「选择版本」小窗
                    if (state.selectedManager == m && versions.size > 1) {
                        onRequestVersions()
                    } else {
                        state.selectManager(m)
                    }
                }
                .padding(vertical = 4.dp, horizontal = 2.dp),
            contentAlignment = Alignment.Center
        ) {
            Text(
                text = chipText,
                fontSize = 9.sp,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium,
                color = when {
                    selected -> if (isDark) Color(0xFF60A5FA) else Color(0xFF2563EB)
                    isDark -> Color(0xFF94A3B8)
                    else -> Color(0xFF64748B)
                }
            )
        }

    }
}

@Composable
fun VersionPickerDialog(
    visible: Boolean,
    state: RootState,
    m: RootManager,
    isDark: Boolean,
    backdrop: com.kyant.backdrop.Backdrop?,
    onDismiss: () -> Unit
) {
    val haptic = rememberHapticFeedback()
    val currentVersion = state.getVersionFor(m)
    val versions = m.versions
    GlassDialog(
        visible = visible,
        isDark = isDark,
        icon = Icons.Rounded.Info,
        iconTint = if (isDark) Color(0xFF60A5FA) else Color(0xFF2563EB),
        title = "选择版本",
        subtitle = m.getTitleForVersion(currentVersion) + " · 当前 " + currentVersion,
        onDismiss = onDismiss,
        backdrop = backdrop
    ) {
        versions.forEach { ver ->
            val isCur = ver.versionCodeStr == currentVersion
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(14.dp))
                    .background(
                        if (isCur) {
                            if (isDark) Color(0x2B3B82F6) else Color(0x1F2563EB)
                        } else if (isDark) Color(0x14FFFFFF) else Color(0x0D000000)
                    )
                    .clickable {
                        haptic.perform(HapticType.CLICK)
                        state.checkAndSelectManagerVersion(m, ver)
                        onDismiss()
                    }
                    .padding(horizontal = 12.dp, vertical = 9.dp)
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text(
                                text = "${ver.title} ${ver.versionCodeStr}",
                                fontSize = 13.sp,
                                fontWeight = if (isCur) FontWeight.Bold else FontWeight.SemiBold,
                                color = when {
                                    isCur -> if (isDark) Color(0xFF60A5FA) else Color(0xFF2563EB)
                                    isDark -> Color(0xFFF1F5F9)
                                    else -> Color(0xFF0F172A)
                                }
                            )
                            if (ver.isLatest) {
                                Spacer(modifier = Modifier.width(6.dp))
                                Box(
                                    modifier = Modifier
                                        .clip(RoundedCornerShape(4.dp))
                                        .background(if (isDark) Color(0x2A10B981) else Color(0x1F10B981))
                                        .padding(horizontal = 4.dp, vertical = 1.dp)
                                ) {
                                    Text(
                                        text = "最新",
                                        fontSize = 8.5.sp,
                                        fontWeight = FontWeight.Bold,
                                        color = Color(0xFF10B981)
                                    )
                                }
                            }
                        }
                        Spacer(modifier = Modifier.height(2.dp))
                        Text(
                            text = ver.subtitle,
                            fontSize = 10.sp,
                            color = if (isDark) Color(0xFF94A3B8) else Color(0xFF64748B),
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                    if (isCur) {
                        Spacer(modifier = Modifier.width(8.dp))
                        Icon(
                            imageVector = Icons.Rounded.CheckCircle,
                            contentDescription = "当前选择",
                            tint = if (isDark) Color(0xFF60A5FA) else Color(0xFF2563EB),
                            modifier = Modifier.size(16.dp)
                        )
                    }
                }
            }
            Spacer(modifier = Modifier.height(6.dp))
        }
        GlassDialogActionRow {
            GlassDialogActionButton("关闭", isDark) { onDismiss() }
        }
    }
}
