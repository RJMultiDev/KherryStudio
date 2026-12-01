package studio.kherry

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch

@Composable
internal fun KnowledgeIndexDialog(
    library: List<LibraryItem>,
    providers: List<ProviderProfile>,
    keys: Map<Int, String>,
    save: (LibraryItem) -> Unit,
    remove: (LibraryItem) -> Unit,
    close: () -> Unit,
) {
    val sources = library.filter { it.kind == LibraryKind.SOURCE }
    val compatible = providers.filter { it.protocol == ProviderProtocol.OPENAI }
    val groups = listOf("") + sources.map { it.collection }.filter { it.isNotBlank() }.distinct().sorted()
    var group by remember { mutableStateOf("") }
    var providerId by remember { mutableStateOf(compatible.firstOrNull()?.id) }
    var model by remember { mutableStateOf("text-embedding-3-small") }
    var status by remember { mutableStateOf<String?>(null) }
    var busy by remember { mutableStateOf(false) }
    val provider = compatible.firstOrNull { it.id == providerId }
    val selected = sources.filter { group.isBlank() || it.collection == group }
    val existing = library.firstOrNull { it.kind == LibraryKind.VECTOR_INDEX && it.collection == group }
    val scope = rememberCoroutineScope()

    AlertDialog(
        onDismissRequest = close,
        title = { Text("知识库向量索引") },
        text = {
            Column(
                Modifier.fillMaxWidth().verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    IndexPicker("知识集合", groups, group, { it.ifBlank { "全部资料" } },
                        enabled = !busy, modifier = Modifier.weight(1f)) {
                        group = it
                        status = null
                    }
                    IndexPicker("向量供应商", compatible, provider, { it.name }, enabled = !busy,
                        modifier = Modifier.weight(1f)) { providerId = it.id }
                }
                OutlinedTextField(model, { model = it }, Modifier.fillMaxWidth(), label = { Text("Embedding 模型 ID") },
                    singleLine = true, enabled = !busy)
                val sourceSummary = if (selected.isEmpty()) "所选集合暂无资料。" else "已选 ${selected.size} 份资料。"
                Text("$sourceSummary 构建时向所选供应商发送文本，索引存于本机。",
                    style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                if (existing != null) {
                    val index = remember(existing) { existing.readKnowledgeIndex() }
                    val current = index?.revisions == selected.associate { it.id to it.sourceRevision() }
                    Text(if (current) "此集合已有向量索引。" else "资料已变更，重新构建后可继续使用向量检索。")
                    TextButton(enabled = !busy, onClick = { remove(existing); status = "已移除向量索引。" }) { Text("移除索引") }
                }
                if (busy) LinearProgressIndicator(Modifier.fillMaxWidth())
                status?.let { Text(it) }
            }
        },
        confirmButton = {
            TextButton(enabled = !busy && provider != null && selected.isNotEmpty() && model.isNotBlank(), onClick = {
                val target = checkNotNull(provider)
                busy = true
                status = "正在准备段落…"
                scope.launch {
                    try {
                        val item = buildKnowledgeIndex(group, selected, target, model.trim(), keys[target.id].orEmpty()) { done, total ->
                            status = "已生成 $done / $total 个向量。"
                        }
                        save(item)
                        status = "向量索引已保存。"
                    } catch (cancelled: CancellationException) {
                        throw cancelled
                    } catch (failure: Exception) {
                        status = failure.message ?: "建立索引失败。"
                    } finally {
                        busy = false
                    }
                }
            }) { Text("构建索引") }
        },
        dismissButton = { TextButton(onClick = close) { Text(if (busy) "取消并关闭" else "关闭") } },
    )
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun <T : Any> IndexPicker(
    title: String,
    options: List<T>,
    selected: T?,
    label: (T) -> String,
    enabled: Boolean,
    modifier: Modifier = Modifier,
    select: (T) -> Unit,
) {
    var expanded by remember { mutableStateOf(false) }
    ExposedDropdownMenuBox(expanded = expanded, onExpandedChange = { expanded = it }, modifier = modifier) {
        OutlinedTextField(
            value = selected?.let(label).orEmpty(),
            onValueChange = {},
            modifier = Modifier.fillMaxWidth().menuAnchor(ExposedDropdownMenuAnchorType.PrimaryNotEditable,
                enabled = enabled && options.isNotEmpty()),
            enabled = enabled && options.isNotEmpty(),
            readOnly = true,
            singleLine = true,
            label = { Text(title) },
            trailingIcon = { ExposedDropdownMenuDefaults.TrailingIcon(expanded) },
        )
        ExposedDropdownMenu(expanded = expanded, onDismissRequest = { expanded = false }, matchAnchorWidth = false) {
            options.forEach { option ->
                DropdownMenuItem(
                    text = { Text(label(option), maxLines = 2, overflow = TextOverflow.Ellipsis) },
                    onClick = { select(option); expanded = false },
                )
            }
        }
    }
}
