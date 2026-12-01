package studio.kherry

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch

@Composable
internal fun BackupSettings(snapshot: () -> SavedStudio, restore: suspend (SavedStudio) -> Unit) {
    var candidate by remember { mutableStateOf<SavedStudio?>(null) }
    var status by remember { mutableStateOf<String?>(null) }
    var busy by remember { mutableStateOf(false) }
    var url by remember { mutableStateOf("") }
    var username by remember { mutableStateOf("") }
    var password by remember { mutableStateOf("") }
    val scope = rememberCoroutineScope()

    fun run(action: suspend () -> String?) {
        if (busy) return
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

    Column(
        Modifier.fillMaxWidth().verticalScroll(rememberScrollState()),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Text("本地 JSON", Modifier.semantics { heading() }, style = MaterialTheme.typography.titleMedium)
        Text("备份包含对话、资料库和供应商配置，不含 API Key。", style = MaterialTheme.typography.bodyMedium)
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
        HorizontalDivider(Modifier.padding(vertical = 4.dp))
        Text("WebDAV", Modifier.semantics { heading() }, style = MaterialTheme.typography.titleMedium)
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
        val canUseWebDav = !busy && url.isNotBlank()
        val colors = MaterialTheme.colorScheme
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            TextButton(enabled = canUseWebDav, onClick = {
                run {
                    candidate = decodeBackup(getWebDavBackup(url, username, password))
                    null
                }
            }) { Text("下载备份") }
            OutlinedButton(
                enabled = canUseWebDav,
                colors = ButtonDefaults.outlinedButtonColors(contentColor = colors.error),
                border = BorderStroke(1.dp, if (canUseWebDav) colors.error else colors.outlineVariant),
                onClick = {
                    run {
                        putWebDavBackup(url, username, password, encodeBackup(snapshot()))
                        "已写入 WebDAV。"
                    }
                },
            ) { Text("上传并覆盖远端文件") }
        }
        if (busy) LinearProgressIndicator(Modifier.fillMaxWidth())
        status?.let { Text(it) }
    }
    candidate?.let { incoming ->
        AlertDialog(
            onDismissRequest = { if (!busy) candidate = null },
            title = { Text("恢复工作区") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("当前对话、资料库和供应商配置将被备份内容替换。")
                    Text("备份包含 ${incoming.conversations.size} 条对话、${incoming.library.size} 项资料和 ${incoming.providers.size} 个供应商。",
                        style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    if (busy) LinearProgressIndicator(Modifier.fillMaxWidth())
                    status?.let { Text(it, color = MaterialTheme.colorScheme.error) }
                }
            },
            dismissButton = { TextButton(enabled = !busy, onClick = { candidate = null }) { Text("取消") } },
            confirmButton = {
                val colors = MaterialTheme.colorScheme
                Button(enabled = !busy, colors = ButtonDefaults.buttonColors(containerColor = colors.error, contentColor = colors.onError),
                    onClick = {
                        run {
                            restore(incoming)
                            candidate = null
                            "已恢复工作区。"
                        }
                    }) { Text("替换工作区并恢复") }
            },
        )
    }
}
