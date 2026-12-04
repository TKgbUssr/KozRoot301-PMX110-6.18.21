package com.KozOnekey.screens

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.PowerManager
import android.provider.Settings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.rounded.AutoAwesome
import androidx.compose.material.icons.rounded.BatteryChargingFull
import androidx.compose.material.icons.rounded.Bolt
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.DeleteOutline
import androidx.compose.material.icons.rounded.Link
import androidx.compose.material.icons.rounded.OpenInNew
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Wifi
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.ContextCompat
import com.KozOnekey.LiveCloudNotifier
import com.KozOnekey.R
import com.KozOnekey.RootManager
import com.KozOnekey.RootState
import com.KozOnekey.adb.BuiltInAdbChannel
import com.KozOnekey.components.LiquidGlassSwitch
import com.KozOnekey.effects.HapticType
import com.KozOnekey.effects.liquidGlass
import com.KozOnekey.effects.rememberHapticFeedback

@Composable
fun AdvancedSettingsSubMenu(
    state: RootState,
    isDark: Boolean,
    statusBarPadding: Dp,
    onBack: () -> Unit
) {
    val context = LocalContext.current
    val haptic = rememberHapticFeedback()
    val pairingHint = stringResource(R.string.adv_toast_pairing_hint)
    val needLocalNetMsg = stringResource(R.string.adv_toast_need_local_net)

    val launchPairingAfterPermissions: () -> Unit = {
        BuiltInAdbChannel.startPairingServiceAndOpenSettings(context)
        state.notifyMessage(pairingHint)
        state.syncBuiltInUiState()
    }

    val localNetLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestMultiplePermissions()
    ) {
        if (BuiltInAdbChannel.isLocalNetworkPermissionGranted(context)) {
            launchPairingAfterPermissions()
        } else {
            state.notifyMessage(needLocalNetMsg)
        }
    }

    val proceedWithLocalNetCheck: () -> Unit = {
        if (BuiltInAdbChannel.isLocalNetworkPermissionGranted(context)) {
            launchPairingAfterPermissions()
        } else {
            val perms = BuiltInAdbChannel.localNetworkPermissions()
            if (perms.isNotEmpty()) {
                localNetLauncher.launch(perms)
            } else {
                launchPairingAfterPermissions()
            }
        }
    }

    val notifLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestPermission()
    ) { granted ->
        if (granted && BuiltInAdbChannel.isNotificationPermissionGranted(context)) {
            proceedWithLocalNetCheck()
        } else {
            state.pairingNotifDialogVisible = true
        }
    }

    val startPairingEntryFlow: () -> Unit = {
        when {
            BuiltInAdbChannel.isNotificationPermissionGranted(context) -> {
                proceedWithLocalNetCheck()
            }
            Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
                ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) !=
                PackageManager.PERMISSION_GRANTED -> {
                notifLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
            }
            else -> {
                state.pairingNotifDialogVisible = true
            }
        }
    }

    Spacer(modifier = Modifier.height(statusBarPadding + 26.dp))

    // 顶部返回与标题
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(bottom = 14.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        IconButton(
            onClick = {
                haptic.perform(HapticType.CLICK)
                onBack()
            },
            modifier = Modifier
                .size(40.dp)
                .clip(CircleShape)
        ) {
            Icon(
                imageVector = Icons.AutoMirrored.Rounded.ArrowBack,
                contentDescription = stringResource(R.string.settings_sub_back),
                tint = if (isDark) Color(0xFFF8FAFC) else Color(0xFF0F172A),
                modifier = Modifier.size(24.dp)
            )
        }
        Spacer(modifier = Modifier.width(6.dp))
        Text(
            text = stringResource(R.string.settings_cat_advanced),
            fontSize = 24.sp,
            fontWeight = FontWeight.ExtraBold,
            color = if (isDark) Color(0xFFF8FAFC) else Color(0xFF0F172A),
            letterSpacing = (-0.5).sp
        )
    }

    // Section 1: 内置无线调试通道（配对与状态）
    Text(
        text = stringResource(R.string.adv_sec_bridge),
        fontSize = 15.sp,
        fontWeight = FontWeight.Bold,
        color = if (isDark) Color(0xFF93C5FD) else Color(0xFF2563EB),
        modifier = Modifier.padding(bottom = 10.dp)
    )

    val cardShape = RoundedCornerShape(22.dp)
    val isPairingActive = state.builtInState == BuiltInAdbChannel.ConnectionState.PAIRING
    val isConnecting = state.builtInState == BuiltInAdbChannel.ConnectionState.CONNECTING

    Box(
        modifier = Modifier
            .fillMaxWidth()
            .liquidGlass(
                shape = cardShape,
                tintColor = if (isDark) Color(0x351E293B) else Color(0x40FFFFFF),
                borderWidth = 0.dp,
                elevation = 4.dp,
                isDark = isDark
            )
            .padding(18.dp)
    ) {
        Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    StatusBadgePill(
                        text = if (state.builtInPaired) stringResource(R.string.adv_status_paired)
                        else stringResource(R.string.adv_status_unpaired),
                        accent = if (state.builtInPaired) Color(0xFF10B981) else Color(0xFFF59E0B),
                        isDark = isDark
                    )
                    val connLabel = when {
                        isPairingActive -> stringResource(R.string.adv_status_pairing)
                        state.builtInConnected && state.builtInEndpoint.isNotEmpty() ->
                            "${stringResource(R.string.adv_status_connected)} (${state.builtInEndpoint})"
                        state.builtInConnected -> stringResource(R.string.adv_status_connected)
                        isConnecting -> stringResource(R.string.adv_status_connecting)
                        else -> stringResource(R.string.adv_status_disconnected)
                    }
                    val connColor = when {
                        state.builtInConnected -> Color(0xFF3B82F6)
                        isPairingActive || isConnecting -> Color(0xFF38BDF8)
                        else -> if (isDark) Color(0xFF94A3B8) else Color(0xFF64748B)
                    }
                    StatusBadgePill(text = connLabel, accent = connColor, isDark = isDark)
                }
            }

            if (state.builtInPairingStatus.isNotEmpty()) {
                Text(
                    text = state.builtInPairingStatus,
                    fontSize = 12.sp,
                    color = if (state.builtInPairingStatus.startsWith("✗")) Color(0xFFEF4444)
                    else if (isDark) Color(0xFF93C5FD) else Color(0xFF2563EB)
                )
            }

            if (!state.builtInPaired) {
                Text(
                    text = stringResource(R.string.adv_guide_steps),
                    fontSize = 12.sp,
                    lineHeight = 18.sp,
                    color = if (isDark) Color(0xFFCBD5E1) else Color(0xFF475569)
                )

                if (!isPairingActive) {
                    GlassActionPill(
                        text = stringResource(R.string.adv_btn_pair),
                        icon = Icons.Rounded.Wifi,
                        accent = Color(0xFF2563EB),
                        filled = true,
                        isDark = isDark,
                        modifier = Modifier.fillMaxWidth(),
                        onClick = { startPairingEntryFlow() }
                    )
                }
            } else if (!isPairingActive) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    GlassActionPill(
                        text = stringResource(R.string.adv_btn_test_connect),
                        icon = Icons.Rounded.Link,
                        accent = Color(0xFF2563EB),
                        isDark = isDark,
                        modifier = Modifier.weight(1f),
                        onClick = { state.connectBuiltInWithBanner(showSuccessBanner = true) }
                    )
                    GlassActionPill(
                        text = stringResource(R.string.adv_btn_repair),
                        icon = Icons.Rounded.Refresh,
                        accent = Color(0xFF0EA5E9),
                        isDark = isDark,
                        modifier = Modifier.weight(1f),
                        onClick = { startPairingEntryFlow() }
                    )
                    GlassActionPill(
                        text = stringResource(R.string.adv_btn_delete_pair),
                        icon = Icons.Rounded.DeleteOutline,
                        accent = Color(0xFFEF4444),
                        isDark = isDark,
                        modifier = Modifier.weight(1f),
                        onClick = { state.deletePairingDialogVisible = true }
                    )
                }

                HorizontalDivider(color = if (isDark) Color(0x1AFFFFFF) else Color(0x14000000))

                Text(
                    text = if (state.builtInHasWriteSecure) {
                        stringResource(R.string.adv_perm_write_secure_ok)
                    } else {
                        stringResource(R.string.adv_perm_write_secure_missing)
                    },
                    fontSize = 11.5.sp,
                    lineHeight = 16.sp,
                    color = if (state.builtInHasWriteSecure) Color(0xFF10B981) else Color(0xFFF59E0B)
                )

                val pm = remember(context) {
                    context.getSystemService(PowerManager::class.java)
                }
                val batteryIgnored = remember(context, state.builtInPaired, state.autoRootOnBoot) {
                    pm?.isIgnoringBatteryOptimizations(context.packageName) ?: true
                }
                if (!batteryIgnored) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(14.dp))
                            .background(if (isDark) Color(0x22F59E0B) else Color(0x14F59E0B))
                            .padding(horizontal = 12.dp, vertical = 10.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.BatteryChargingFull,
                            contentDescription = null,
                            tint = Color(0xFFF59E0B),
                            modifier = Modifier.size(18.dp)
                        )
                        Text(
                            text = stringResource(R.string.adv_battery_opt_tip),
                            fontSize = 11.sp,
                            lineHeight = 15.sp,
                            color = if (isDark) Color(0xFFFDE68A) else Color(0xFF92400E),
                            modifier = Modifier.weight(1f)
                        )
                        Text(
                            text = stringResource(R.string.adv_battery_opt_btn),
                            fontSize = 11.5.sp,
                            fontWeight = FontWeight.Bold,
                            color = if (isDark) Color(0xFF93C5FD) else Color(0xFF2563EB),
                            modifier = Modifier
                                .clip(RoundedCornerShape(10.dp))
                                .clickable {
                                    haptic.perform(HapticType.CLICK)
                                    runCatching {
                                        context.startActivity(
                                            Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS).apply {
                                                data = Uri.parse("package:${context.packageName}")
                                                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                                            }
                                        )
                                    }
                                }
                                .padding(horizontal = 8.dp, vertical = 4.dp)
                        )
                    }
                }
            }

            if (isPairingActive) {
                var inlineCode by remember { mutableStateOf("") }
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    OutlinedTextField(
                        value = inlineCode,
                        onValueChange = { next -> inlineCode = next.filter { it.isDigit() }.take(6) },
                        singleLine = true,
                        label = { Text(stringResource(R.string.adv_pairing_input_hint), fontSize = 12.sp) },
                        keyboardOptions = KeyboardOptions(
                            keyboardType = KeyboardType.Number,
                            imeAction = ImeAction.Done
                        ),
                        keyboardActions = KeyboardActions(
                            onDone = {
                                if (inlineCode.length == 6 && BuiltInAdbChannel.submitPairingCode(context, inlineCode)) {
                                    inlineCode = ""
                                }
                            }
                        ),
                        modifier = Modifier.weight(1f)
                    )
                    val pairingHint = stringResource(R.string.adv_pairing_input_hint)
                    GlassActionPill(
                        text = stringResource(R.string.adv_pairing_inline_btn),
                        icon = Icons.Rounded.Check,
                        accent = Color(0xFF10B981),
                        filled = inlineCode.length == 6,
                        isDark = isDark,
                        onClick = {
                            if (BuiltInAdbChannel.submitPairingCode(context, inlineCode)) {
                                inlineCode = ""
                            } else {
                                state.notifyMessage(pairingHint)
                            }
                        }
                    )
                }
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    GlassActionPill(
                        text = stringResource(R.string.adv_btn_open_dev),
                        icon = Icons.Rounded.OpenInNew,
                        accent = Color(0xFF2563EB),
                        isDark = isDark,
                        modifier = Modifier.weight(1f),
                        onClick = { BuiltInAdbChannel.openWirelessDebuggingSettings(context) }
                    )
                    GlassActionPill(
                        text = stringResource(R.string.adv_btn_stop_pair),
                        icon = Icons.Rounded.Close,
                        accent = Color(0xFFEF4444),
                        isDark = isDark,
                        modifier = Modifier.weight(1f),
                        onClick = { BuiltInAdbChannel.stopPairingService(context) }
                    )
                }
            }
        }
    }

    Spacer(modifier = Modifier.height(22.dp))

    // OPPO 流体云 / Android 16+ 系统实况配置
    Text(
        text = stringResource(R.string.adv_sec_livecloud),
        fontSize = 15.sp,
        fontWeight = FontWeight.Bold,
        color = if (isDark) Color(0xFF93C5FD) else Color(0xFF2563EB),
        modifier = Modifier.padding(bottom = 10.dp)
    )

    val liveSupported = LiveCloudNotifier.supportsPromotedOngoing()
    val liveBadgeText = when {
        !liveSupported -> stringResource(R.string.adv_livecloud_status_unsupported)
        !state.liveActivityEnabled -> stringResource(R.string.adv_livecloud_status_off)
        state.canPostPromoted -> stringResource(R.string.adv_livecloud_status_ready)
        else -> stringResource(R.string.adv_livecloud_status_need_perm)
    }
    val liveBadgeAccent = when {
        !liveSupported -> Color(0xFF94A3B8)
        !state.liveActivityEnabled -> Color(0xFF94A3B8)
        state.canPostPromoted -> Color(0xFF10B981)
        else -> Color(0xFFF59E0B)
    }

    Box(
        modifier = Modifier
            .fillMaxWidth()
            .liquidGlass(
                shape = cardShape,
                tintColor = if (isDark) Color(0x351E293B) else Color(0x40FFFFFF),
                borderWidth = 0.dp,
                elevation = 4.dp,
                isDark = isDark
            )
            .padding(18.dp)
    ) {
        Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clickable {
                        haptic.perform(HapticType.CLICK)
                        state.updateLiveActivityEnabled(!state.liveActivityEnabled)
                    },
                verticalAlignment = Alignment.CenterVertically
            ) {
                Box(
                    modifier = Modifier
                        .size(40.dp)
                        .clip(CircleShape)
                        .background(
                            Brush.linearGradient(listOf(Color(0xFF10B981), Color(0xFF0EA5E9)))
                        ),
                    contentAlignment = Alignment.Center
                ) {
                    Icon(
                        imageVector = Icons.Rounded.AutoAwesome,
                        contentDescription = null,
                        tint = Color.White,
                        modifier = Modifier.size(21.dp)
                    )
                }
                Spacer(modifier = Modifier.width(12.dp))
                Column(modifier = Modifier.weight(1f).padding(end = 10.dp)) {
                    Text(
                        text = stringResource(R.string.adv_livecloud_title),
                        fontSize = 14.5.sp,
                        fontWeight = FontWeight.Bold,
                        color = if (isDark) Color(0xFFF1F5F9) else Color(0xFF0F172A)
                    )
                    Spacer(modifier = Modifier.height(4.dp))
                    StatusBadgePill(
                        text = liveBadgeText,
                        accent = liveBadgeAccent,
                        isDark = isDark
                    )
                }
                LiquidGlassSwitch(
                    checked = state.liveActivityEnabled,
                    onCheckedChange = { state.updateLiveActivityEnabled(it) },
                    isDark = isDark
                )
            }

            Text(
                text = stringResource(R.string.adv_livecloud_desc),
                fontSize = 12.sp,
                lineHeight = 17.sp,
                color = if (isDark) Color(0xFF94A3B8) else Color(0xFF64748B)
            )

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                GlassActionPill(
                    text = stringResource(R.string.adv_livecloud_btn_sys_settings),
                    icon = Icons.Rounded.OpenInNew,
                    accent = Color(0xFF2563EB),
                    isDark = isDark,
                    modifier = Modifier.weight(1f),
                    onClick = { LiveCloudNotifier.openPromotionSettings(context) }
                )
                GlassActionPill(
                    text = stringResource(R.string.adv_livecloud_btn_preview),
                    icon = Icons.Rounded.AutoAwesome,
                    accent = Color(0xFF10B981),
                    isDark = isDark,
                    modifier = Modifier.weight(1f),
                    onClick = { state.previewLiveCloudCapsule() }
                )
            }
        }
    }

    // 配对成功后展开的配置项（内置通道优先 + 开机全自动提权）
    AnimatedVisibility(
        visible = state.builtInPaired,
        enter = fadeIn() + expandVertically(),
        exit = fadeOut() + shrinkVertically()
    ) {
        Column(verticalArrangement = Arrangement.spacedBy(0.dp)) {
            Spacer(modifier = Modifier.height(22.dp))

            // Section 2: 附加功能 · 内置通道优先
            Text(
                text = stringResource(R.string.adv_sec_builtin_priority),
                fontSize = 15.sp,
                fontWeight = FontWeight.Bold,
                color = if (isDark) Color(0xFF93C5FD) else Color(0xFF2563EB),
                modifier = Modifier.padding(bottom = 10.dp)
            )

            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .liquidGlass(
                        shape = cardShape,
                        tintColor = if (isDark) Color(0x351E293B) else Color(0x40FFFFFF),
                        borderWidth = 0.dp,
                        elevation = 4.dp,
                        isDark = isDark
                    )
                    .clickable {
                        haptic.perform(HapticType.CLICK)
                        state.updatePreferBuiltInBridge(!state.preferBuiltInBridge)
                    }
                    .padding(horizontal = 18.dp, vertical = 14.dp)
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Box(
                        modifier = Modifier
                            .size(40.dp)
                            .clip(CircleShape)
                            .background(
                                Brush.linearGradient(listOf(Color(0xFF38BDF8), Color(0xFF2563EB)))
                            ),
                        contentAlignment = Alignment.Center
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.Bolt,
                            contentDescription = null,
                            tint = Color.White,
                            modifier = Modifier.size(21.dp)
                        )
                    }
                    Spacer(modifier = Modifier.width(12.dp))
                    Column(modifier = Modifier.weight(1f).padding(end = 10.dp)) {
                        Text(
                            text = stringResource(R.string.adv_builtin_priority_title),
                            fontSize = 14.5.sp,
                            fontWeight = FontWeight.Bold,
                            color = if (isDark) Color(0xFFF1F5F9) else Color(0xFF0F172A)
                        )
                        Spacer(modifier = Modifier.height(2.dp))
                        Text(
                            text = stringResource(R.string.adv_builtin_priority_desc),
                            fontSize = 11.5.sp,
                            lineHeight = 16.sp,
                            color = if (isDark) Color(0xFF94A3B8) else Color(0xFF64748B)
                        )
                    }
                    LiquidGlassSwitch(
                        checked = state.preferBuiltInBridge,
                        onCheckedChange = { state.updatePreferBuiltInBridge(it) },
                        isDark = isDark
                    )
                }
            }

            Spacer(modifier = Modifier.height(22.dp))

            // Section 3: 开机全自动提权
            Text(
                text = stringResource(R.string.adv_sec_autoboot),
                fontSize = 15.sp,
                fontWeight = FontWeight.Bold,
                color = if (isDark) Color(0xFF93C5FD) else Color(0xFF2563EB),
                modifier = Modifier.padding(bottom = 10.dp)
            )

            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .liquidGlass(
                        shape = cardShape,
                        tintColor = if (isDark) Color(0x351E293B) else Color(0x40FFFFFF),
                        borderWidth = 0.dp,
                        elevation = 4.dp,
                        isDark = isDark
                    )
                    .padding(horizontal = 18.dp, vertical = 14.dp)
            ) {
                Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clickable {
                                haptic.perform(HapticType.CLICK)
                                state.updateAutoRootOnBoot(!state.autoRootOnBoot)
                            },
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Box(
                            modifier = Modifier
                                .size(40.dp)
                                .clip(CircleShape)
                                .background(
                                    Brush.linearGradient(
                                        if (state.autoRootOnBoot) listOf(Color(0xFF10B981), Color(0xFF059669))
                                        else listOf(Color(0xFF64748B), Color(0xFF475569))
                                    )
                                ),
                            contentAlignment = Alignment.Center
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.AutoAwesome,
                                contentDescription = null,
                                tint = Color.White,
                                modifier = Modifier.size(20.dp)
                            )
                        }
                        Spacer(modifier = Modifier.width(12.dp))
                        Column(modifier = Modifier.weight(1f).padding(end = 10.dp)) {
                            Text(
                                text = stringResource(R.string.adv_autoboot_title),
                                fontSize = 14.5.sp,
                                fontWeight = FontWeight.Bold,
                                color = if (isDark) Color(0xFFF1F5F9) else Color(0xFF0F172A)
                            )
                            Spacer(modifier = Modifier.height(2.dp))
                            Text(
                                text = stringResource(R.string.adv_autoboot_desc),
                                fontSize = 11.5.sp,
                                lineHeight = 16.sp,
                                color = if (isDark) Color(0xFF94A3B8) else Color(0xFF64748B)
                            )
                        }
                        LiquidGlassSwitch(
                            checked = state.autoRootOnBoot,
                            onCheckedChange = { state.updateAutoRootOnBoot(it) },
                            isDark = isDark
                        )
                    }

                    HorizontalDivider(color = if (isDark) Color(0x1AFFFFFF) else Color(0x14000000))

                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(14.dp))
                            .background(if (isDark) Color(0x20F59E0B) else Color(0x14F59E0B))
                            .border(
                                0.8.dp,
                                Color(0xFFF59E0B).copy(alpha = 0.35f),
                                RoundedCornerShape(14.dp)
                            )
                            .padding(12.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Text(
                            text = stringResource(R.string.adv_coloros_autostart_title),
                            fontSize = 12.sp,
                            fontWeight = FontWeight.Bold,
                            color = if (isDark) Color(0xFFFCD34D) else Color(0xFFB45309)
                        )
                        Text(
                            text = stringResource(R.string.adv_coloros_autostart_desc),
                            fontSize = 11.sp,
                            lineHeight = 16.sp,
                            color = if (isDark) Color(0xFFFDE68A) else Color(0xFF92400E)
                        )
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            GlassActionPill(
                                text = stringResource(R.string.adv_coloros_btn_power_bg),
                                icon = Icons.Rounded.BatteryChargingFull,
                                accent = Color(0xFFF59E0B),
                                isDark = isDark,
                                modifier = Modifier.weight(1f),
                                onClick = { BuiltInAdbChannel.openAppDetailsSettings(context) }
                            )
                            val autostartFallbackMsg = stringResource(R.string.adv_toast_autostart_fallback)
                            GlassActionPill(
                                text = stringResource(R.string.adv_coloros_btn_autostart),
                                icon = Icons.Rounded.OpenInNew,
                                accent = Color(0xFF2563EB),
                                isDark = isDark,
                                modifier = Modifier.weight(1f),
                                onClick = {
                                    if (!BuiltInAdbChannel.openApplicationsSettings(context)) {
                                        state.notifyMessage(autostartFallbackMsg)
                                    }
                                }
                            )
                        }
                    }

                    HorizontalDivider(color = if (isDark) Color(0x1AFFFFFF) else Color(0x14000000))

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = stringResource(R.string.adv_autoboot_follow_mgr_title),
                                fontSize = 13.5.sp,
                                fontWeight = FontWeight.Bold,
                                color = if (isDark) Color(0xFFE2E8F0) else Color(0xFF1E293B)
                            )
                            Spacer(modifier = Modifier.height(2.dp))
                            Text(
                                text = stringResource(R.string.adv_autoboot_follow_mgr_desc),
                                fontSize = 11.5.sp,
                                lineHeight = 16.sp,
                                color = if (isDark) Color(0xFF94A3B8) else Color(0xFF64748B)
                            )
                        }
                        LiquidGlassSwitch(
                            checked = state.autoRootFollowSelected,
                            onCheckedChange = { state.updateAutoRootFollowSelected(it) },
                            isDark = isDark
                        )
                    }

                    HorizontalDivider(color = if (isDark) Color(0x1AFFFFFF) else Color(0x14000000))

                    Text(
                        text = stringResource(R.string.adv_autoboot_mgr_title),
                        fontSize = 13.5.sp,
                        fontWeight = FontWeight.Bold,
                        color = if (isDark) Color(0xFFE2E8F0) else Color(0xFF1E293B)
                    )

                    if (state.autoRootFollowSelected) {
                        val fm = state.selectedManager
                        val fv = state.getVersionFor(fm)
                        Text(
                            text = stringResource(
                                R.string.adv_autoboot_follow_mgr_current_fmt,
                                fm.getTitleForVersion(fv),
                                fv
                            ),
                            fontSize = 12.sp,
                            fontWeight = FontWeight.SemiBold,
                            color = if (isDark) Color(0xFF67E8F9) else Color(0xFF0E7490)
                        )
                    } else {
                        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            for (mgr in RootManager.values()) {
                                for (ver in mgr.getVersions()) {
                                    val selected = state.autoRootManagerId == mgr.id &&
                                        state.autoRootManagerVer == ver.versionCodeStr
                                    AutoRootTargetCapsule(
                                        title = ver.title,
                                        version = ver.versionCodeStr,
                                        subtitle = ver.subtitle,
                                        selected = selected,
                                        isDark = isDark,
                                        onClick = {
                                            haptic.perform(HapticType.CLICK)
                                            state.updateAutoRootTarget(mgr, ver.versionCodeStr)
                                        }
                                    )
                                }
                            }
                        }
                    }

                    val targetMgr = if (state.autoRootFollowSelected) {
                        state.selectedManager
                    } else {
                        RootManager.fromId(state.autoRootManagerId)
                    }
                    val targetVer = if (state.autoRootFollowSelected) {
                        state.getVersionFor(targetMgr)
                    } else {
                        state.autoRootManagerVer
                    }
                    Text(
                        text = "自动提权将使用 " + targetMgr.getTitleForVersion(targetVer) +
                            "；链路固定为 CVE-2026-99491 real_cred。",
                        fontSize = 11.5.sp,
                        lineHeight = 16.sp,
                        color = if (isDark) Color(0xFF94A3B8) else Color(0xFF64748B)
                    )

                }
            }
        }
    }
}

@Composable
private fun StatusBadgePill(text: String, accent: Color, isDark: Boolean) {
    val shape = RoundedCornerShape(999.dp)
    Box(
        modifier = Modifier
            .clip(shape)
            .background(accent.copy(alpha = if (isDark) 0.20f else 0.12f))
            .border(0.8.dp, accent.copy(alpha = 0.45f), shape)
            .padding(horizontal = 10.dp, vertical = 4.dp)
    ) {
        Text(
            text = text,
            fontSize = 11.5.sp,
            fontWeight = FontWeight.SemiBold,
            color = if (isDark) accent.copy(alpha = 0.95f) else accent
        )
    }
}

@Composable
private fun GlassActionPill(
    text: String,
    icon: ImageVector,
    accent: Color,
    isDark: Boolean,
    modifier: Modifier = Modifier,
    filled: Boolean = false,
    onClick: () -> Unit
) {
    val haptic = rememberHapticFeedback()
    val shape = RoundedCornerShape(14.dp)
    val bg = when {
        filled -> accent
        else -> accent.copy(alpha = if (isDark) 0.22f else 0.12f)
    }
    val fg = when {
        filled -> Color.White
        isDark -> accent.copy(alpha = 0.95f)
        else -> accent
    }
    Row(
        modifier = modifier
            .clip(shape)
            .background(bg)
            .border(0.8.dp, accent.copy(alpha = if (filled) 0.8f else 0.4f), shape)
            .clickable {
                haptic.perform(HapticType.CLICK)
                onClick()
            }
            .padding(horizontal = 10.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.Center
    ) {
        Icon(imageVector = icon, contentDescription = null, tint = fg, modifier = Modifier.size(16.dp))
        Spacer(modifier = Modifier.width(5.dp))
        Text(
            text = text,
            fontSize = 12.sp,
            fontWeight = FontWeight.Bold,
            color = fg,
            maxLines = 1
        )
    }
}

@Composable
private fun AutoRootTargetCapsule(
    title: String,
    version: String,
    subtitle: String,
    selected: Boolean,
    isDark: Boolean,
    onClick: () -> Unit
) {
    val shape = RoundedCornerShape(15.dp)
    val bg = if (selected) {
        if (isDark) Color(0x361E3A8A) else Color(0x223B82F6)
    } else {
        if (isDark) Color(0x221E293B) else Color(0x32FFFFFF)
    }
    val border = if (selected) {
        if (isDark) Color(0x5560A5FA) else Color(0x553B82F6)
    } else {
        if (isDark) Color(0x1EFFFFFF) else Color(0x35FFFFFF)
    }
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(shape)
            .background(bg)
            .border(0.9.dp, border, shape)
            .clickable(onClick = onClick)
            .padding(horizontal = 14.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Column(modifier = Modifier.weight(1f)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    text = title,
                    fontSize = 13.5.sp,
                    fontWeight = FontWeight.Bold,
                    color = if (selected) {
                        if (isDark) Color(0xFF93C5FD) else Color(0xFF1D4ED8)
                    } else {
                        if (isDark) Color(0xFFE2E8F0) else Color(0xFF1E293B)
                    }
                )
                Spacer(modifier = Modifier.width(6.dp))
                Text(
                    text = version,
                    fontSize = 11.5.sp,
                    fontWeight = FontWeight.SemiBold,
                    color = if (selected) Color(0xFF10B981) else (if (isDark) Color(0xFF94A3B8) else Color(0xFF64748B))
                )
            }
            Text(
                text = subtitle,
                fontSize = 10.5.sp,
                color = if (isDark) Color(0xFF64748B) else Color(0xFF94A3B8),
                maxLines = 1,
                modifier = Modifier.padding(top = 1.dp)
            )
        }
        if (selected) {
            Icon(
                imageVector = Icons.Rounded.Check,
                contentDescription = null,
                tint = if (isDark) Color(0xFF60A5FA) else Color(0xFF2563EB),
                modifier = Modifier.size(18.dp)
            )
        }
    }
}

