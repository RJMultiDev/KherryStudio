package studio.kherry

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import io.ktor.http.URLProtocol
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch

private data class BackupFeedback(val text: String, val failed: Boolean = false)

@Composable
internal fun BackupSettings(snapshot: () -> SavedStudio, restore: suspend (SavedStudio) -> Unit) {
    var candidate by remember { mutableStateOf<SavedStudio?>(null) }
    var status by remember { mutableStateOf<BackupFeedback?>(null) }
    var progress by remember { mutableStateOf<String?>(null) }
    var confirmUpload by remember { mutableStateOf(false) }
    var url by remember { mutableStateOf("") }
    var username by remember { mutableStateOf("") }
    var password by remember { mutableStateOf("") }
    val scope = rememberCoroutineScope()

    val busy = progress != null

    fun run(message: String, action: suspend () -> String?) {
        if (progress != null) return
        progress = message
        status = null
        scope.launch {
            try {
                status = action()?.let { BackupFeedback(it) }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Exception) {
                status = BackupFeedback(error.message ?: "备份操作失败。", failed = true)
            } finally {
                progress = null
            }
        }
    }

    val validUrl = remember(url) { apiEndpoint(url)?.protocol == URLProtocol.HTTPS }
    val canUseWebDav = !busy && validUrl
    Column(Modifier.fillMaxSize(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Column(Modifier.weight(1f).fillMaxWidth().settingsVerticalScroll(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text("本地 JSON", Modifier.semantics { heading() }, style = MaterialTheme.typography.titleMedium)
            Text("备份包含对话、资料库和供应商配置，不含 API Key。", style = MaterialTheme.typography.bodyMedium)
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                TextButton(enabled = !busy, onClick = {
                    run("正在导出备份…") {
                        if (exportText("kherry-backup", "json", encodeBackup(snapshot()))) "已保存备份。" else null
                    }
                }) { Text("导出 JSON") }
                TextButton(enabled = !busy, onClick = {
                    run("正在读取备份…") {
                        val file = pickBackupFile() ?: return@run null
                        candidate = decodeBackup(file)
                        null
                    }
                }) { Text("读取 JSON") }
            }
            HorizontalDivider(Modifier.padding(vertical = 4.dp))
            Text("WebDAV", Modifier.semantics { heading() }, style = MaterialTheme.typography.titleMedium)
            OutlinedTextField(
                url, { url = it }, modifier = Modifier.fillMaxWidth(), label = { Text("HTTPS 备份文件地址") },
                placeholder = { Text("https://server.example/dav/kherry.json") }, singleLine = true, enabled = !busy,
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri),
                isError = url.isNotBlank() && !validUrl,
                supportingText = if (url.isNotBlank() && !validUrl) {
                    { Text("请输入有效的 HTTPS 备份文件地址。") }
                } else null,
            )
            OutlinedTextField(
                username, { username = it }, modifier = Modifier.fillMaxWidth(), label = { Text("用户名") },
                singleLine = true, enabled = !busy,
            )
            OutlinedTextField(
                password, { password = it }, modifier = Modifier.fillMaxWidth(), label = { Text("密码") },
                singleLine = true, visualTransformation = PasswordVisualTransformation(), enabled = !busy,
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
            )
            val colors = MaterialTheme.colorScheme
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                TextButton(enabled = canUseWebDav, onClick = {
                    run("正在下载备份…") {
                        candidate = decodeBackup(getWebDavBackup(url, username, password))
                        null
                    }
                }) { Text("下载备份") }
                OutlinedButton(
                    enabled = canUseWebDav,
                    colors = ButtonDefaults.outlinedButtonColors(contentColor = colors.error),
                    border = BorderStroke(1.dp, if (canUseWebDav) colors.error else colors.outlineVariant),
                    onClick = { confirmUpload = true },
                ) { Text("上传并覆盖远端文件") }
            }
        }
        if (candidate == null) BackupStatus(progress, status)
    }
    if (confirmUpload) {
        val colors = MaterialTheme.colorScheme
        AlertDialog(
            onDismissRequest = { confirmUpload = false },
            title = { Text("覆盖远端备份？") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("当前工作区将写入以下文件。该地址已有备份时，旧文件会被覆盖。")
                    Text(url.trim(), maxLines = 3, overflow = TextOverflow.Ellipsis,
                        color = colors.onSurfaceVariant, style = MaterialTheme.typography.bodySmall)
                }
            },
            dismissButton = { TextButton(onClick = { confirmUpload = false }) { Text("取消") } },
            confirmButton = {
                Button(
                    enabled = canUseWebDav,
                    colors = ButtonDefaults.buttonColors(containerColor = colors.error, contentColor = colors.onError),
                    onClick = {
                        confirmUpload = false
                        run("正在上传备份…") {
                            putWebDavBackup(url, username, password, encodeBackup(snapshot()))
                            "已写入 WebDAV。"
                        }
                    },
                ) { Text("覆盖备份") }
            },
        )
    }
    candidate?.let { incoming ->
        AlertDialog(
            onDismissRequest = { if (!busy) candidate = null },
            title = { Text("恢复工作区") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("当前对话、翻译历史、资料库和供应商配置将被备份内容替换。")
                    Text("备份包含 ${incoming.conversations.size} 条对话、${incoming.translationHistory.size} 条翻译历史、${incoming.library.size} 项资料和 ${incoming.providers.size} 个供应商。",
                        style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    BackupStatus(progress, status)
                }
            },
            dismissButton = { TextButton(enabled = !busy, onClick = { candidate = null }) { Text("取消") } },
            confirmButton = {
                val colors = MaterialTheme.colorScheme
                Button(enabled = !busy, colors = ButtonDefaults.buttonColors(containerColor = colors.error, contentColor = colors.onError),
                    onClick = {
                        run("正在恢复工作区…") {
                            restore(incoming)
                            candidate = null
                            "已恢复工作区。"
                        }
                    }) { Text("替换工作区并恢复") }
            },
        )
    }
}

@Composable
private fun BackupStatus(progress: String?, feedback: BackupFeedback?) {
    if (progress != null) {
        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
            LinearProgressIndicator(Modifier.fillMaxWidth())
            Text(progress, Modifier.semantics { liveRegion = LiveRegionMode.Polite },
                style = MaterialTheme.typography.bodySmall)
        }
    } else if (feedback != null) {
        Text(feedback.text, Modifier.semantics { liveRegion = LiveRegionMode.Polite },
            color = if (feedback.failed) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant)
    }
}
