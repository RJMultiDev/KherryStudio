package studio.kherry

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.mikepenz.markdown.m3.Markdown
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch

@Composable
internal fun EditTextDialog(
    title: String,
    initial: String,
    lines: Int = 1,
    close: () -> Unit,
    save: (String) -> Unit,
) {
    var text by remember { mutableStateOf(initial) }
    AlertDialog(
        onDismissRequest = close,
        title = { Text(title) },
        text = {
            OutlinedTextField(text, { text = it }, modifier = Modifier.fillMaxWidth(), minLines = lines, maxLines = lines + 3)
        },
        confirmButton = { TextButton(onClick = { save(text.trim()) }, enabled = text.isNotBlank()) { Text("保存") } },
        dismissButton = { TextButton(onClick = close) { Text("取消") } },
    )
}

private data class ModelChoice(val provider: ProviderProfile, val model: String) {
    val label get() = "${provider.name} · $model"
}

private data class ComparisonResult(val text: String = "", val done: Boolean = false, val error: String? = null)

@Composable
internal fun CompareDialog(
    providers: List<ProviderProfile>,
    keys: Map<Int, String>,
    history: List<Message>,
    adopt: (Message) -> Unit,
    close: () -> Unit,
) {
    val choices = remember(providers) {
        providers.flatMap { provider ->
            provider.models.filter { it.isNotBlank() }.distinct().map { ModelChoice(provider, it) }
        }
    }
    val picked = remember { mutableStateListOf<ModelChoice>() }
    val results = remember { mutableStateMapOf<ModelChoice, ComparisonResult>() }
    var busy by remember { mutableStateOf(false) }
    var filter by remember { mutableStateOf("") }
    val scope = rememberCoroutineScope()
    AlertDialog(
        onDismissRequest = close,
        title = { Text("多模型对比") },
        text = {
            Column(Modifier.fillMaxWidth()) {
                if (results.isEmpty()) {
                    Text("选择 2 至 4 个模型并发送同一条消息。")
                    OutlinedTextField(
                        filter, { filter = it }, modifier = Modifier.fillMaxWidth(),
                        label = { Text("查找模型") }, singleLine = true,
                    )
                }
                LazyColumn(Modifier.heightIn(max = 410.dp)) {
                    if (results.isEmpty()) {
                        items(choices.filter { it.label.contains(filter, true) }) { choice ->
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Checkbox(
                                    checked = choice in picked,
                                    enabled = choice in picked || picked.size < 4,
                                    onCheckedChange = { checked ->
                                        if (checked) picked.add(choice) else picked.remove(choice)
                                    },
                                )
                                Text(choice.label)
                            }
                        }
                    } else {
                        items(picked.toList()) { choice ->
                            val result = results[choice] ?: return@items
                            Column(Modifier.padding(vertical = 12.dp)) {
                                Text(choice.label, style = MaterialTheme.typography.titleSmall)
                                if (result.text.isNotEmpty()) Markdown(result.text)
                                if (!result.done) Text("正在生成…")
                                result.error?.let { Text(it, color = MaterialTheme.colorScheme.error) }
                                TextButton(enabled = result.done && result.error == null, onClick = {
                                    adopt(Message("assistant", result.text, modelLabel = choice.label))
                                }) { Text("采用此回复") }
                            }
                            HorizontalDivider()
                        }
                    }
                }
            }
        },
        confirmButton = {
            if (results.isEmpty()) {
                TextButton(enabled = picked.size in 2..4 && !busy, onClick = {
                    val selected = picked.toList()
                    selected.forEach { results[it] = ComparisonResult() }
                    busy = true
                    scope.launch {
                        try {
                            coroutineScope {
                                selected.forEach { choice ->
                                    launch {
                                        val buffer = StringBuilder()
                                        try {
                                            val config = choice.provider.copy(model = choice.model)
                                            streamReply(config, keys[config.id].orEmpty(), history) {
                                                buffer.append(it)
                                                results[choice] = ComparisonResult(buffer.toString())
                                            }
                                            results[choice] = ComparisonResult(buffer.toString(), done = true)
                                        } catch (cancelled: CancellationException) {
                                            throw cancelled
                                        } catch (error: Exception) {
                                            results[choice] = ComparisonResult(buffer.toString(), true, error.message ?: "生成失败。")
                                        }
                                    }
                                }
                            }
                        } finally {
                            busy = false
                        }
                    }
                }) { Text("开始对比") }
            }
        },
        dismissButton = { TextButton(onClick = close) { Text(if (busy) "停止并关闭" else "关闭") } },
    )
}
