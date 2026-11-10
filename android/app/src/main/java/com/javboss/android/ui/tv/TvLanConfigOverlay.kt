package com.javboss.android.ui.tv

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.javboss.android.core.lan.QrBitmap
import kotlinx.coroutines.delay

/**
 * 电视端「手机扫码配置」浮层：显示二维码 + 地址，手机扫码后在网页上改设置（实时生效）。
 *
 * 有 BackHandler：遥控器 BACK 只关本浮层，不会退出应用。
 */
@Composable
fun TvLanConfigOverlay(
    url: String,
    hint: String?,
    onClose: () -> Unit,
) {
    BackHandler(enabled = true) { onClose() }

    val closeFocus = remember { FocusRequester() }
    LaunchedEffect(Unit) {
        repeat(8) {
            delay(80)
            if (runCatching { closeFocus.requestFocus() }.isSuccess) return@LaunchedEffect
        }
    }
    val bitmap = remember(url) { if (url.isNotBlank()) QrBitmap.create(url, 640) else null }

    // 自适应：电视高度有限时，二维码按可用高度缩放，整列可滚动，底部说明不被裁掉
    androidx.compose.foundation.layout.BoxWithConstraints(
        Modifier.fillMaxSize().background(Color(0xF0101018)).padding(horizontal = 32.dp, vertical = 20.dp),
        contentAlignment = Alignment.Center,
    ) {
        val qrSize = minOf(maxWidth * 0.36f, maxHeight * 0.46f, 320.dp)
        Column(
            modifier = Modifier
                .fillMaxSize()
                .verticalScroll(androidx.compose.foundation.rememberScrollState()),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Text("手机扫码配置电视", style = MaterialTheme.typography.headlineSmall)
            if (bitmap != null) {
                Image(
                    bitmap = bitmap.asImageBitmap(),
                    contentDescription = "配置二维码",
                    modifier = Modifier.size(qrSize).background(Color.White, RoundedCornerShape(12.dp)).padding(10.dp),
                )
                Text(
                    url,
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.primary,
                )
                Text(
                    "手机连同一个 Wi-Fi → 扫码或输入网址打开 → 改哪项都立即生效；\n关掉本窗口网址就立即失效",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    textAlign = TextAlign.Center,
                )
            } else {
                Text(
                    hint ?: "局域网点不出来（电视没连 Wi-Fi？），插网线或连上 Wi-Fi 再试",
                    style = MaterialTheme.typography.bodyLarge,
                    color = MaterialTheme.colorScheme.error,
                    textAlign = TextAlign.Center,
                )
            }
            TvFocusable(
                onClick = onClose,
                shape = RoundedCornerShape(10.dp),
                outlined = true,
                modifier = Modifier.focusRequester(closeFocus),
            ) {
                Text("关闭", modifier = Modifier.padding(horizontal = 28.dp, vertical = 14.dp))
            }
        }
    }
}
