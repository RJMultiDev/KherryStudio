package studio.kherry

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch

@Composable
internal fun BackupDialog(snapshot: () -> SavedStudio, restore: (SavedStudio) -> Unit, close: () -> Unit) {
    var candidate by remember { mutableStateOf<SavedStudio?>(null) }
    var status by remember { mutableStateOf<String?>(null) }
    var busy by remember { mutableStateOf(false) }
    var url by remember { mutableStateOf("") }
    var username by remember { mutableStateOf("") }
    var password by remember { mutableStateOf("") }
    val scope = rememberCoroutineScope()

    fun run(action: suspend () -> String?) {
        busy = true
        status = null
        scope.launch {
            try {
                status = action()
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Exception) {
                status = error.message ?: "备份操作失败。"
            } finally {
                busy = false
            }
        }
    }

    val incoming = candidate
    if (incoming != null) {
        ConfirmAction("用备份替换当前工作区？", "恢复备份", { candidate = null }) {
            restore(incoming)
            close()
        }
        return
    }
    AlertDialog(
        onDismissRequest = close,
        title = { Text("备份与恢复") },
        text = {
            Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState())) {
                Text("备份包含对话、资料库和供应商配置。API Key 不写入备份。")
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    TextButton(enabled = !busy, onClick = {
                        run { if (exportText("kherry-backup", "json", encodeBackup(snapshot()))) "已保存备份。" else null }
                    }) { Text("导出 JSON") }
                    TextButton(enabled = !busy, onClick = {
                        run {
                            val file = pickBackupFile() ?: return@run null
                            candidate = decodeBackup(file)
                            null
                        }
                    }) { Text("读取 JSON") }
                }
                HorizontalDivider(Modifier.padding(vertical = 8.dp))
                Text("WebDAV", style = MaterialTheme.typography.titleSmall)
                OutlinedTextField(
                    url, { url = it }, modifier = Modifier.fillMaxWidth(), label = { Text("完整备份文件 URL") },
                    placeholder = { Text("https://server.example/dav/kherry.json") }, singleLine = true, enabled = !busy,
                )
                OutlinedTextField(
                    username, { username = it }, modifier = Modifier.fillMaxWidth(), label = { Text("用户名") },
                    singleLine = true, enabled = !busy,
                )
                OutlinedTextField(
                    password, { password = it }, modifier = Modifier.fillMaxWidth(), label = { Text("密码") },
                    singleLine = true, visualTransformation = PasswordVisualTransformation(), enabled = !busy,
                )
                FlowRow {
                    TextButton(enabled = !busy && url.isNotBlank(), onClick = {
                        run {
                            putWebDavBackup(url, username, password, encodeBackup(snapshot()))
                            "已写入 WebDAV。"
                        }
                    }) { Text("上传并覆盖远端文件") }
                    TextButton(enabled = !busy && url.isNotBlank(), onClick = {
                        run {
                            candidate = decodeBackup(getWebDavBackup(url, username, password))
                            null
                        }
                    }) { Text("下载备份") }
                }
                if (busy) LinearProgressIndicator(Modifier.fillMaxWidth())
                status?.let { Text(it) }
            }
        },
        confirmButton = { TextButton(onClick = close) { Text("关闭") } },
    )
}
