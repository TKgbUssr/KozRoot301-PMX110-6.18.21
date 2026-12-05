package com.KozOnekey.components

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Coffee
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.kyant.backdrop.Backdrop
import com.KozOnekey.R

/**
 * 赞赏码弹窗。复用 [GlassDialog]，与「开源致谢 / 更新」同款：
 * 预测性返回手势、背景 backdrop 虚化、弹簧进出场动画都一致。
 * 二维码始终放在白底卡片上，深色模式下也能正常扫。
 */
@Composable
fun DonateDialog(
    visible: Boolean,
    isDark: Boolean,
    onDismiss: () -> Unit,
    backdrop: Backdrop? = null
) {
    GlassDialog(
        visible = visible,
        isDark = isDark,
        icon = Icons.Rounded.Coffee,
        iconTint = Color(0xFFF59E0B),
        title = stringResource(R.string.donate_title),
        subtitle = stringResource(R.string.donate_sub),
        onDismiss = onDismiss,
        backdrop = backdrop
    ) {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(16.dp))
                .background(Color.White)
                .padding(12.dp)
        ) {
            Image(
                painter = painterResource(R.drawable.donate_qr),
                contentDescription = stringResource(R.string.donate_qr_desc),
                contentScale = ContentScale.Fit,
                modifier = Modifier
                    .fillMaxWidth()
                    .aspectRatio(1f)
            )
        }
        Spacer(modifier = Modifier.height(12.dp))
        Text(
            text = stringResource(R.string.donate_hint),
            fontSize = 11.5.sp,
            lineHeight = 17.sp,
            color = if (isDark) Color(0xFFCBD5E1) else Color(0xFF334155)
        )
        Spacer(modifier = Modifier.height(6.dp))
        Text(
            text = stringResource(R.string.donate_thanks),
            fontSize = 11.sp,
            fontWeight = FontWeight.SemiBold,
            color = if (isDark) Color(0xFF93C5FD) else Color(0xFF2563EB)
        )
        Spacer(modifier = Modifier.height(16.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            GlassDialogActionButton(
                stringResource(R.string.common_close),
                isDark
            ) { onDismiss() }
        }
    }
}
