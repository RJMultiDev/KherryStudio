package studio.kherry

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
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
            Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState())) {
                Text("构建时把所选文本发给向量供应商。索引存于本机。引用集合时用同一模型计算问题向量。")
                Text("知识集合", style = MaterialTheme.typography.titleSmall)
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    groups.forEach { option ->
                        FilterChip(selected = group == option, enabled = !busy, onClick = {
                            group = option
                            status = null
                        }, label = { Text(option.ifBlank { "全部资料" }) })
                    }
                }
                Text("向量供应商", style = MaterialTheme.typography.titleSmall)
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    compatible.forEach { option ->
                        FilterChip(selected = providerId == option.id, enabled = !busy,
                            onClick = { providerId = option.id }, label = { Text(option.name) })
                    }
                }
                OutlinedTextField(model, { model = it }, Modifier.fillMaxWidth(), label = { Text("Embedding 模型 ID") },
                    singleLine = true, enabled = !busy)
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
