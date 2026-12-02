package studio.kherry

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp

@Composable
internal fun GatewaySettings(handle: GatewayHandle?, busy: Boolean, error: String?, toggle: () -> Unit) {
    val colors = MaterialTheme.colorScheme
    var showKey by remember(handle) { mutableStateOf(false) }
    var feedback by remember(handle) { mutableStateOf<String?>(null) }
    var clipboardError by remember(handle) { mutableStateOf(false) }
    fun copyGatewayValue(value: String, success: String) {
        clipboardError = runCatching { copyText(value) }.isFailure
        feedback = if (clipboardError) "无法复制。可选中文字后手动复制。" else success
    }
    val status = when {
        busy && handle == null -> "启动中…"
        busy -> "停止中…"
        handle != null -> "运行中"
        else -> "未运行"
    }
    Column(Modifier.widthIn(max = 620.dp).fillMaxWidth().fillMaxHeight()) {
        Column(
            Modifier.weight(1f, fill = false).fillMaxWidth().settingsVerticalScroll(),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Surface(
                modifier = Modifier.fillMaxWidth(),
                shape = MaterialTheme.shapes.large,
                color = if (handle == null) colors.surfaceContainer else colors.primaryContainer,
            ) {
                Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Text(status, Modifier.semantics { liveRegion = LiveRegionMode.Polite },
                        style = MaterialTheme.typography.titleMedium)
                    if (handle == null) {
                        Text("监听地址 127.0.0.1", style = MaterialTheme.typography.bodyMedium)
                    } else {
                        SelectionContainer { Text(handle.baseUrl, style = MaterialTheme.typography.bodyMedium) }
                        TextButton(onClick = { copyGatewayValue(handle.baseUrl, "已复制网关地址。") }, enabled = !busy) {
                            Text("复制地址")
                        }
                    }
                }
            }
            if (handle != null) {
                Column(Modifier.padding(horizontal = 4.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Text("临时 API Key", style = MaterialTheme.typography.titleSmall)
                    if (showKey) {
                        SelectionContainer { Text(handle.key, style = MaterialTheme.typography.bodySmall) }
                    } else {
                        Text("密钥已隐藏", style = MaterialTheme.typography.bodySmall, color = colors.onSurfaceVariant)
                    }
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        TextButton(onClick = { copyGatewayValue(handle.key, "已复制临时密钥。") }, enabled = !busy) {
                            Text("复制密钥")
                        }
                        TextButton(onClick = { showKey = !showKey }, enabled = !busy) {
                            Text(if (showKey) "隐藏密钥" else "显示密钥")
                        }
                    }
                }
            }
            Text(
                "向本机应用提供 OpenAI 兼容的模型列表和文本聊天。退出 Kherry Studio 后停止。",
                color = colors.onSurfaceVariant,
                style = MaterialTheme.typography.bodyMedium,
            )
        }
        val notice = error ?: feedback
        notice?.let {
            Text(it, Modifier.fillMaxWidth().heightIn(max = 72.dp).settingsVerticalScroll()
                .semantics { liveRegion = LiveRegionMode.Polite }.padding(vertical = 4.dp),
                style = MaterialTheme.typography.bodySmall,
                color = if (error != null || clipboardError) colors.error else colors.onSurfaceVariant)
        }
        Row(Modifier.fillMaxWidth().padding(top = 8.dp), horizontalArrangement = Arrangement.End) {
            if (handle == null) {
                Button(onClick = toggle, enabled = !busy) { Text(if (busy) "正在启动…" else "启动网关") }
            } else {
                OutlinedButton(onClick = toggle, enabled = !busy) { Text(if (busy) "正在停止…" else "停止网关") }
            }
        }
    }
}
