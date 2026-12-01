package studio.kherry

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.selection.toggleable
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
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

    fun startComparison() {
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
    }

    AlertDialog(
        onDismissRequest = close,
        title = { Text("多模型对比") },
        text = {
            Column(Modifier.fillMaxWidth()) {
                if (results.isEmpty()) {
                    OutlinedTextField(
                        filter, { filter = it }, modifier = Modifier.fillMaxWidth(),
                        label = { Text("查找模型") }, singleLine = true,
                    )
                    Spacer(Modifier.height(8.dp))
                }
                LazyColumn(Modifier.heightIn(max = 410.dp)) {
                    if (results.isEmpty()) {
                        val visibleChoices = choices.filter { it.label.contains(filter.trim(), ignoreCase = true) }
                        if (visibleChoices.isEmpty()) item { Text("没有匹配的模型", Modifier.padding(vertical = 12.dp)) }
                        items(visibleChoices) { choice ->
                            val selected = choice in picked
                            val enabled = selected || picked.size < 4
                            Row(
                                Modifier.fillMaxWidth().heightIn(min = 44.dp)
                                    .clip(MaterialTheme.shapes.medium)
                                    .background(if (selected) MaterialTheme.colorScheme.secondaryContainer else Color.Transparent)
                                    .toggleable(value = selected, enabled = enabled, role = Role.Checkbox, onValueChange = { checked ->
                                        if (checked) picked.add(choice) else picked.remove(choice)
                                    })
                                    .padding(horizontal = 12.dp, vertical = 4.dp),
                                horizontalArrangement = Arrangement.spacedBy(12.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Checkbox(
                                    checked = selected, enabled = enabled, onCheckedChange = null,
                                )
                                Text(choice.label, style = MaterialTheme.typography.bodyMedium)
                            }
                        }
                    } else {
                        items(picked.toList()) { choice ->
                            val result = results[choice] ?: return@items
                            Column(Modifier.padding(vertical = 12.dp)) {
                                Text(choice.label, style = MaterialTheme.typography.titleSmall)
                                if (result.text.isNotEmpty()) RichMarkdown(result.text)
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
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("已选 ${picked.size}/4", Modifier.semantics { liveRegion = LiveRegionMode.Polite },
                        style = MaterialTheme.typography.labelMedium)
                    Button(enabled = picked.size in 2..4 && !busy, onClick = ::startComparison) { Text("开始对比") }
                }
            }
        },
        dismissButton = { TextButton(onClick = close) { Text(if (busy) "停止并关闭" else "关闭") } },
    )
}
