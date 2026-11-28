package studio.kherry

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.ui.unit.dp

@Composable
internal fun GatewayDialog(handle: GatewayHandle?, busy: Boolean, error: String?, toggle: () -> Unit, close: () -> Unit) {
    AlertDialog(
        onDismissRequest = close,
        title = { Text("本机 API 网关") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("向本机应用提供 OpenAI 兼容的模型列表和文本聊天。网关仅监听 127.0.0.1，退出 Kherry Studio 后停止。")
                if (handle != null) {
                    Text("API 根地址")
                    SelectionContainer { Text(handle.baseUrl) }
                    TextButton(onClick = { copyText(handle.baseUrl) }) { Text("复制地址") }
                    Text("临时 API Key")
                    SelectionContainer { Text(handle.key) }
                    TextButton(onClick = { copyText(handle.key) }) { Text("复制密钥") }
                }
                error?.let { Text(it, color = MaterialTheme.colorScheme.error) }
            }
        },
        confirmButton = {
            TextButton(onClick = toggle, enabled = !busy) {
                Text(if (handle == null) "启动网关" else "停止网关")
            }
        },
        dismissButton = { TextButton(onClick = close) { Text("关闭") } },
    )
}
