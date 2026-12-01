package studio.kherry

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp

@Composable
internal fun GatewaySettings(handle: GatewayHandle?, busy: Boolean, error: String?, toggle: () -> Unit) {
    val colors = MaterialTheme.colorScheme
    val status = when {
        busy && handle == null -> "启动中…"
        busy -> "停止中…"
        handle != null -> "运行中"
        else -> "未运行"
    }
    Column(Modifier.widthIn(max = 620.dp).fillMaxWidth().fillMaxHeight()) {
        Column(
            Modifier.weight(1f, fill = false).fillMaxWidth().verticalScroll(rememberScrollState()),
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
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            SelectionContainer(Modifier.weight(1f)) { Text(handle.baseUrl) }
                            TextButton(onClick = { copyText(handle.baseUrl) }) { Text("复制地址") }
                        }
                    }
                }
            }
            error?.let { Text(it, color = colors.error) }
            if (handle != null) {
                Column(Modifier.padding(horizontal = 4.dp)) {
                    Text("临时 API Key", style = MaterialTheme.typography.titleSmall)
                    SelectionContainer { Text(handle.key, style = MaterialTheme.typography.bodySmall) }
                    TextButton(onClick = { copyText(handle.key) }) { Text("复制密钥") }
                }
            }
            Text(
                "向本机应用提供 OpenAI 兼容的模型列表和文本聊天。退出 Kherry Studio 后停止。",
                color = colors.onSurfaceVariant,
                style = MaterialTheme.typography.bodyMedium,
            )
        }
        Row(Modifier.fillMaxWidth().padding(top = 8.dp), horizontalArrangement = Arrangement.End) {
            if (handle == null) {
                Button(onClick = toggle, enabled = !busy) { Text("启动网关") }
            } else {
                OutlinedButton(onClick = toggle, enabled = !busy) { Text("停止网关") }
            }
        }
    }
}
