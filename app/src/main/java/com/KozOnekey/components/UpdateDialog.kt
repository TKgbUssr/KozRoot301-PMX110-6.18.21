package com.KozOnekey.components

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.SystemUpdate
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.kyant.backdrop.Backdrop
import com.KozOnekey.R
import com.KozOnekey.UpdateChecker

/**
 * 更新弹窗。与「开源致谢 / 日志详情」完全同款：复用 [GlassDialog]，
 * 因此预测性返回手势、背景 backdrop 虚化折射、弹簧进出场动画都是同一套。
 */
@Composable
fun UpdateDialog(
    visible: Boolean,
    isDark: Boolean,
    checking: Boolean,
    result: UpdateChecker.Result?,
    currentVersion: String,
    onDismiss: () -> Unit,
    onDownload: (UpdateChecker.Release) -> Unit,
    onSkipRemind: (UpdateChecker.Release) -> Unit,
    onRetry: () -> Unit,
    downloadSource: String? = null,
    downloadProbing: Boolean = false,
    backdrop: Backdrop? = null
) {
    val release = result?.release
    val hasNew = release != null && (result?.ok == true) &&
        UpdateChecker.isNewer(release.tag, currentVersion)

    val downloadLine = when {
        downloadProbing -> stringResource(R.string.update_download_probing)
        !downloadSource.isNullOrBlank() ->
            stringResource(R.string.update_download_source_fmt, downloadSource)
        else -> null
    }

    val title: String
    val subtitle: String
    val tint: Color
    when {
        checking -> {
            title = stringResource(R.string.update_title_checking)
            subtitle = stringResource(R.string.update_title_checking_sub)
            tint = Color(0xFF3B82F6)
        }
        hasNew -> {
            title = stringResource(R.string.update_title_new)
            subtitle = stringResource(R.string.update_current_fmt, currentVersion)
            tint = Color(0xFF10B981)
        }
        result?.ok == true -> {
            title = stringResource(R.string.update_title_latest)
            subtitle = stringResource(R.string.update_current_fmt, currentVersion)
            tint = Color(0xFF3B82F6)
        }
        else -> {
            title = stringResource(R.string.update_title_error)
            subtitle = stringResource(R.string.update_current_fmt, currentVersion)
            tint = Color(0xFFF59E0B)
        }
    }

    GlassDialog(
        visible = visible,
        isDark = isDark,
        icon = Icons.Rounded.SystemUpdate,
        iconTint = tint,
        title = title,
        subtitle = subtitle,
        onDismiss = onDismiss,
        backdrop = backdrop
    ) {
        when {
            checking -> {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    CircularProgressIndicator(
                        modifier = Modifier.size(18.dp),
                        strokeWidth = 2.dp,
                        color = if (isDark) Color(0xFF93C5FD) else Color(0xFF2563EB)
                    )
                    Spacer(modifier = Modifier.width(12.dp))
                    Text(
                        text = stringResource(R.string.update_checking_body),
                        fontSize = 13.sp,
                        color = if (isDark) Color(0xFFCBD5E1) else Color(0xFF334155)
                    )
                }
            }
            hasNew && release != null -> {
                Text(
                    text = stringResource(R.string.update_new_body_fmt, release.tag),
                    fontSize = 13.sp,
                    lineHeight = 19.sp,
                    color = if (isDark) Color(0xFFCBD5E1) else Color(0xFF334155)
                )
                val meta = buildString {
                    if (release.sizeBytes > 0) {
                        append(String.format(java.util.Locale.US, "%.1f MB", release.sizeBytes / 1048576.0))
                    }
                }
                if (meta.isNotEmpty()) {
                    Spacer(modifier = Modifier.height(6.dp))
                    Text(
                        text = meta,
                        fontSize = 11.sp,
                        color = if (isDark) Color(0xFF94A3B8) else Color(0xFF64748B)
                    )
                }
                Spacer(modifier = Modifier.height(6.dp))
                Text(
                    text = stringResource(R.string.update_source_fmt, release.source),
                    fontSize = 10.5.sp,
                    color = if (isDark) Color(0xFF94A3B8) else Color(0xFF64748B)
                )
                if (downloadLine != null) {
                    Spacer(modifier = Modifier.height(3.dp))
                    Text(
                        text = downloadLine,
                        fontSize = 10.5.sp,
                        color = if (isDark) Color(0xFF93C5FD) else Color(0xFF2563EB)
                    )
                }
                if (release.notes.isNotBlank()) {
                    Spacer(modifier = Modifier.height(12.dp))
                    Text(
                        text = stringResource(R.string.update_notes_title),
                        fontSize = 11.sp,
                        fontWeight = FontWeight.Bold,
                        color = if (isDark) Color(0xFF93C5FD) else Color(0xFF2563EB)
                    )
                    Spacer(modifier = Modifier.height(6.dp))
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(max = 168.dp)
                            .clip(RoundedCornerShape(14.dp))
                            .background(if (isDark) Color(0x33000000) else Color(0x0A000000))
                            .border(
                                width = 1.dp,
                                color = if (isDark) Color(0x1AFFFFFF) else Color(0x14000000),
                                shape = RoundedCornerShape(14.dp)
                            )
                            .verticalScroll(rememberScrollState())
                            .padding(12.dp)
                    ) {
                        Text(
                            text = release.notes,
                            fontSize = 11.sp,
                            lineHeight = 17.sp,
                            color = if (isDark) Color(0xFFCBD5E1) else Color(0xFF334155)
                        )
                    }
                }
                Spacer(modifier = Modifier.height(16.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    GlassDialogActionButton(
                        stringResource(R.string.update_action_download),
                        isDark
                    ) { onDownload(release) }
                    GlassDialogActionButton(
                        stringResource(R.string.update_action_skip),
                        isDark
                    ) { onSkipRemind(release) }
                    GlassDialogActionButton(
                        stringResource(R.string.update_action_close),
                        isDark
                    ) { onDismiss() }
                }
            }
            result?.ok == true -> {
                Text(
                    text = stringResource(R.string.update_latest_body_fmt, currentVersion),
                    fontSize = 13.sp,
                    lineHeight = 19.sp,
                    color = if (isDark) Color(0xFFCBD5E1) else Color(0xFF334155)
                )
                Spacer(modifier = Modifier.height(6.dp))
                Text(
                    text = stringResource(R.string.update_source_fmt, release?.source.orEmpty()),
                    fontSize = 10.5.sp,
                    color = if (isDark) Color(0xFF94A3B8) else Color(0xFF64748B)
                )
                Spacer(modifier = Modifier.height(16.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    GlassDialogActionButton(
                        stringResource(R.string.update_action_close),
                        isDark
                    ) { onDismiss() }
                }
            }
            else -> {
                Text(
                    text = stringResource(R.string.update_error_body),
                    fontSize = 13.sp,
                    lineHeight = 19.sp,
                    color = if (isDark) Color(0xFFCBD5E1) else Color(0xFF334155)
                )
                val detail = result?.error
                if (!detail.isNullOrBlank()) {
                    Spacer(modifier = Modifier.height(6.dp))
                    Text(
                        text = detail,
                        fontSize = 10.5.sp,
                        color = if (isDark) Color(0xFF94A3B8) else Color(0xFF64748B)
                    )
                }
                Spacer(modifier = Modifier.height(16.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    GlassDialogActionButton(
                        stringResource(R.string.update_action_retry),
                        isDark
                    ) { onRetry() }
                    GlassDialogActionButton(
                        stringResource(R.string.update_action_close),
                        isDark
                    ) { onDismiss() }
                }
            }
        }
    }
}
