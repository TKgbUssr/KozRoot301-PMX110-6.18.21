package com.KozOnekey.screens

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.changedToUpIgnoreConsumed
import androidx.compose.ui.input.pointer.positionChange
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.foundation.interaction.MutableInteractionSource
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
import androidx.compose.material.icons.rounded.AdminPanelSettings
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.ChevronRight
import androidx.compose.material.icons.rounded.ErrorOutline
import androidx.compose.material.icons.rounded.Link
import androidx.compose.material.icons.rounded.PowerSettingsNew
import androidx.compose.material.icons.rounded.Security
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.KozOnekey.BuildConfig
import com.KozOnekey.R
import com.KozOnekey.RootState
import com.KozOnekey.components.QuickStatsRow
import com.KozOnekey.components.RadarHeroCard
import com.KozOnekey.components.SpecItem
import com.KozOnekey.components.SystemSpecCard
import com.KozOnekey.effects.HapticType
import com.KozOnekey.effects.liquidGlass
import com.KozOnekey.effects.overscrollHapticFeedback
import com.KozOnekey.effects.rememberHapticFeedback
import com.KozOnekey.models.HeroAnimationType
import com.KozOnekey.theme.BackgroundMode

@Composable
fun HomeScreen(
    backgroundMode: BackgroundMode,
    isDark: Boolean,
    state: RootState,
    heroAnimationType: HeroAnimationType = HeroAnimationType.CLASSIC_RADAR,
    onHeroAnimationTypeChange: (HeroAnimationType) -> Unit = {},
    heroCardAlpha: Float = 0.75f,
    onHeroCardAlphaChange: (Float) -> Unit = {},
    heroCardHeight: Float = 150f,
    onHeroCardHeightChange: (Float) -> Unit = {},
    onNavigateToRoot: () -> Unit,
    onNavigateToLogs: () -> Unit,
    onOpenManager: () -> Unit,
    onOpenStellar: () -> Unit,
    onShowBanner: (String) -> Unit = {},
    modifier: Modifier = Modifier
) {
    var selectedMode by remember { mutableIntStateOf(2) }

    val context = LocalContext.current
    val scrollState = rememberScrollState()
    val haptic = rememberHapticFeedback()

    val statusBarPadding = WindowInsets.statusBars.asPaddingValues().calculateTopPadding().let {
        if (it > 20.dp) it else 48.dp
    }

    Box(modifier = modifier.fillMaxSize()) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .overscrollHapticFeedback(haptic)
                .verticalScroll(scrollState)
                .padding(horizontal = 20.dp)
        ) {
            Spacer(modifier = Modifier.height(statusBarPadding + 14.dp))

            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(vertical = 12.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column {
                    Text(
                        text = "KozRoot",
                        fontSize = 32.sp,
                        fontWeight = FontWeight.ExtraBold,
                        color = if (isDark) Color(0xFFF8FAFC) else Color(0xFF0F172A),
                        letterSpacing = (-0.5).sp
                    )
                    Text(
                        text = stringResource(R.string.home_status_temp_root) + " · " + state.managerName,
                        fontSize = 12.sp,
                        color = if (isDark) Color(0xFF94A3B8) else Color(0xFF64748B)
                    )
                }
                IconButton(
                    onClick = {
                        haptic.perform(HapticType.CLICK)
                        onOpenManager()
                    },
                    modifier = Modifier
                        .size(44.dp)
                        .clip(CircleShape)
                ) {
                    Icon(
                        imageVector = Icons.Rounded.PowerSettingsNew,
                        contentDescription = stringResource(R.string.root_open_manager_fmt, state.managerName),
                        tint = if (isDark) Color(0xFFE2E8F0) else Color(0xFF1E293B),
                        modifier = Modifier.size(28.dp)
                    )
                }
            }

            Spacer(modifier = Modifier.height(10.dp))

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
            val localizedHint = if (state.statusHint.isNotEmpty()) {
                " · " + when (state.statusHint) {
                    "重启失效" -> stringResource(R.string.root_status_success_hint)
                    else -> state.statusHint
                }
            } else ""

            RadarHeroCard(
                statusText = localizedStatus,
                versionText = stringResource(R.string.root_version_subtitle, BuildConfig.VERSION_NAME) + localizedHint,
                animationType = heroAnimationType,
                onAnimationTypeChange = onHeroAnimationTypeChange,
                backgroundMode = backgroundMode,
                isDark = isDark,
                cardHeightDp = heroCardHeight,
                onCardHeightChange = onHeroCardHeightChange,
                cardAlpha = heroCardAlpha,
                onCardAlphaChange = onHeroCardAlphaChange,
                onHeroTap = onOpenStellar
            )

            Spacer(modifier = Modifier.height(10.dp))

            Spacer(modifier = Modifier.height(16.dp))

            QuickStatsRow(
                superuserCount = state.stepsDone,
                moduleCount = state.recordCount,
                label1 = stringResource(R.string.root_progress_title),
                label2 = stringResource(R.string.tab_logs),
                backgroundMode = backgroundMode,
                isDark = isDark,
                onSuperuserClick = onNavigateToRoot,
                onModuleClick = onNavigateToLogs
            )

            Spacer(modifier = Modifier.height(16.dp))

            AnimatedContent(
                targetState = selectedMode,
                transitionSpec = { fadeIn() togetherWith fadeOut() },
                label = "modeSwitch"
            ) { mode ->
                if (mode == 2) {
                    val context = androidx.compose.ui.platform.LocalContext.current
                    val stellarConnectedText = when (state.stellarConnected) {
                        true -> stringResource(R.string.home_spec_stellar_connected)
                        false -> stringResource(R.string.home_spec_stellar_disconnected)
                        null -> stringResource(R.string.common_processing)
                    }
                    val managerPresentText = managerStatusText(state)
                    SystemSpecCard(
                        backgroundMode = backgroundMode,
                        isDark = isDark,
                        onCopy = onShowBanner,
                        specs = listOf(
                            SpecItem(stringResource(R.string.home_spec_device), "OPPO " + state.devModel),
                            SpecItem(stringResource(R.string.home_spec_kernel), state.devKernel),
                            SpecItem("Android", state.devSystem),
                            SpecItem(stringResource(R.string.home_spec_selinux), state.devSelinux),
                            SpecItem(state.getShellServiceTitle(context), stellarConnectedText),
                            SpecItem(stringResource(R.string.home_spec_manager_name_fmt, state.managerName), managerPresentText)
                        )
                    )
                } else {
                    RootControlsCard(
                        state = state,
                        backgroundMode = backgroundMode,
                        isDark = isDark,
                        onStart = onNavigateToRoot,
                        onOpenManager = onOpenManager,
                        onOpenStellar = onOpenStellar
                    )
                }
            }

            Spacer(modifier = Modifier.height(18.dp))

            Box(
                modifier = Modifier.fillMaxWidth(),
                contentAlignment = Alignment.Center
            ) {
                Row(
                    modifier = Modifier
                        .clip(RoundedCornerShape(16.dp))
                        .background(if (isDark) Color(0x33FFFFFF) else Color(0x1F000000))
                        .clickable {
                            haptic.perform(HapticType.CLICK)
                            selectedMode = if (selectedMode == 1) 2 else 1
                        }
                        .padding(horizontal = 14.dp, vertical = 6.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = "$selectedMode/2",
                        fontSize = 13.sp,
                        fontWeight = FontWeight.Bold,
                        color = if (isDark) Color(0xFFE2E8F0) else Color(0xFF334155)
                    )
                    Spacer(modifier = Modifier.width(6.dp))
                    Text(
                        text = if (selectedMode == 2) stringResource(R.string.home_mode_specs) else stringResource(R.string.home_mode_controls),
                        fontSize = 12.sp,
                        color = if (isDark) Color(0xFF94A3B8) else Color(0xFF64748B)
                    )
                }
            }

            Spacer(modifier = Modifier.height(140.dp))
        }
    }
}

@Composable
fun RootControlsCard(
    state: RootState,
    backgroundMode: BackgroundMode,
    isDark: Boolean,
    onStart: () -> Unit,
    onOpenManager: () -> Unit,
    onOpenStellar: () -> Unit,
    modifier: Modifier = Modifier
) {
    val cardShape = RoundedCornerShape(26.dp)
    val haptic = rememberHapticFeedback()
    val running = state.running

    Box(
        modifier = modifier
            .fillMaxWidth()
            .liquidGlass(
                shape = cardShape,
                tintColor = if (isDark) Color(0x351E293B) else Color(0x40FFFFFF),
                borderWidth = 0.dp,
                elevation = 4.dp,
                isDark = isDark
            )
            .padding(20.dp)
    ) {
        Column(verticalArrangement = Arrangement.spacedBy(16.dp)) {
            Text(
                text = stringResource(R.string.tab_root),
                fontSize = 16.sp,
                fontWeight = FontWeight.Bold,
                color = if (isDark) Color(0xFFF1F5F9) else Color(0xFF0F172A)
            )

            val homeContext = androidx.compose.ui.platform.LocalContext.current
            InfoRow(
                icon = Icons.Rounded.Link,
                title = state.getShellServiceTitle(homeContext),
                subtitle = when (state.stellarConnected) {
                    true -> stringResource(R.string.home_spec_stellar_connected)
                    false -> stringResource(R.string.home_spec_stellar_disconnected)
                    null -> stringResource(R.string.common_processing)
                },
                valueColor = if (state.stellarConnected == true) Color(0xFF10B981) else Color(0xFFF59E0B),
                isDark = isDark,
                onClick = onOpenStellar
            )

            InfoRow(
                icon = Icons.Rounded.AdminPanelSettings,
                title = stringResource(R.string.root_open_manager_fmt, state.managerName),
                subtitle = managerStatusText(state),
                valueColor = when {
                    state.managerPresent == true && state.rooted -> Color(0xFF10B981)
                    state.managerPresent == true && state.stellarConnected != true -> Color(0xFFF59E0B)
                    isDark -> Color(0xFF60A5FA)
                    else -> Color(0xFF2563EB)
                },
                isDark = isDark,
                onClick = onOpenManager
            )

            InfoRow(
                icon = Icons.Rounded.Security,
                title = "SELinux",
                subtitle = state.devSelinux,
                valueColor = if (state.devSelinux == "Enforcing") Color(0xFF10B981) else Color(0xFFF59E0B),
                isDark = isDark,
                onClick = {}
            )

            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(20.dp))
                    .background(
                        if (isDark) Color(0xFF3B82F6) else Color(0xFF2563EB)
                    )
                    .clickable(
                        interactionSource = remember { MutableInteractionSource() },
                        indication = null
                    ) {
                        haptic.perform(HapticType.CLICK)
                        if (!running) onStart()
                    }
                    .padding(vertical = 16.dp),
                contentAlignment = Alignment.Center
            ) {
                Text(
                    text = when {
                        running -> stringResource(R.string.root_btn_processing)
                        state.rooted -> stringResource(R.string.root_btn_recheck)
                        state.lastOk == true -> stringResource(R.string.root_btn_again)
                        state.lastOk == false -> stringResource(R.string.root_btn_retry)
                        else -> stringResource(R.string.root_btn_start)
                    },
                    color = Color.White,
                    fontSize = 17.sp,
                    fontWeight = FontWeight.Bold
                )
            }
        }
    }
}

@Composable
fun InfoRow(
    icon: ImageVector,
    title: String,
    subtitle: String,
    valueColor: Color,
    isDark: Boolean,
    onClick: () -> Unit
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable { onClick() },
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically
    ) {
        Row(
            modifier = Modifier.weight(1f),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Icon(
                imageVector = icon,
                contentDescription = title,
                tint = if (isDark) Color(0xFF60A5FA) else Color(0xFF2563EB),
                modifier = Modifier.size(24.dp)
            )
            Spacer(modifier = Modifier.width(12.dp))
            Column {
                Text(
                    text = title,
                    fontSize = 15.sp,
                    fontWeight = FontWeight.SemiBold,
                    color = if (isDark) Color(0xFFF1F5F9) else Color(0xFF0F172A)
                )
                Text(
                    text = subtitle,
                    fontSize = 12.sp,
                    color = valueColor
                )
            }
        }
    }
}

@Composable
private fun managerStatusText(state: RootState): String = when (state.managerPresent) {
    true -> when {
        state.rooted -> stringResource(R.string.home_spec_manager_working)
        state.stellarConnected != true -> stringResource(R.string.home_spec_manager_unprobed)
        else -> stringResource(R.string.home_spec_manager_not_working)
    }
    false -> stringResource(R.string.home_spec_stellar_missing)
    null -> stringResource(R.string.common_processing)
}
