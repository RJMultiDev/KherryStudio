package studio.kherry

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch

@Composable
internal fun KnowledgeIndexDialog(
    library: List<LibraryItem>,
    providers: List<ProviderProfile>,
    keys: Map<Int, String>,
    requestMode: ModelRequestMode,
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
    var progress by remember { mutableStateOf<Pair<Int, Int>?>(null) }
    var justBuilt by remember { mutableStateOf(false) }
    val provider = compatible.firstOrNull { it.id == providerId }
    val selected = sources.filter { group.isBlank() || it.collection == group }
    val existing = library.firstOrNull { it.kind == LibraryKind.VECTOR_INDEX && it.collection == group }
    val index = remember(existing) { existing?.readKnowledgeIndex() }
    val current = index?.revisions == selected.associate { it.id to it.sourceRevision() }
    val collectionName = group.ifBlank { "全部资料" }
    val scope = rememberCoroutineScope()

    AlertDialog(
        onDismissRequest = close,
        title = { Text("知识库向量索引") },
        text = {
            Column(
                Modifier.fillMaxWidth().verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                if (busy || existing != null) {
                    val colors = MaterialTheme.colorScheme
                    val title = when {
                        busy -> "正在构建索引"
                        current && justBuilt -> "索引已构建"
                        current -> "索引已就绪"
                        else -> "资料已变更，需重新构建"
                    }
                    Surface(Modifier.fillMaxWidth().semantics { liveRegion = LiveRegionMode.Polite },
                        shape = MaterialTheme.shapes.medium,
                        color = if (current && !busy) colors.primaryContainer else colors.surface) {
                        Column(Modifier.padding(10.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                            Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
                                if (current && !busy) StudioGlyph(StudioIcon.CHECK, modifier = Modifier.size(16.dp))
                                Text(title, style = MaterialTheme.typography.titleSmall)
                            }
                            val batch = progress
                            val detail = when {
                                busy && batch == null -> "$collectionName · 正在准备段落…"
                                busy && batch != null -> "$collectionName · 已生成 ${batch.first} / ${batch.second} 个向量"
                                current && index != null -> "$collectionName · ${index.passages.size} 个向量"
                                else -> collectionName
                            }
                            Text(detail, style = MaterialTheme.typography.bodySmall)
                            if (busy) {
                                if (batch == null) LinearProgressIndicator(Modifier.fillMaxWidth())
                                else LinearProgressIndicator(progress = { batch.first.toFloat() / batch.second },
                                    modifier = Modifier.fillMaxWidth())
                            }
                        }
                    }
                }
                status?.let { Text(it) }
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    SettingsChoiceField("知识集合", group.ifBlank { "全部资料" }, groups,
                        { it.ifBlank { "全部资料" } }, enabled = !busy, modifier = Modifier.weight(1f)) {
                        group = it
                        status = null
                        justBuilt = false
                    }
                    SettingsChoiceField("向量供应商", provider?.name ?: "无可用供应商", compatible, { it.name },
                        enabled = !busy, modifier = Modifier.weight(1.25f)) { providerId = it.id }
                }
                OutlinedTextField(model, { model = it }, Modifier.fillMaxWidth(), label = { Text("Embedding 模型 ID") },
                    singleLine = true, enabled = !busy)
                val sourceSummary = if (selected.isEmpty()) "所选集合暂无资料。" else "已选 ${selected.size} 份资料。"
                Text("$sourceSummary 构建时向所选供应商发送文本，索引存于本机。",
                    style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                if (existing != null) {
                    TextButton(enabled = !busy, onClick = {
                        remove(existing)
                        justBuilt = false
                        status = "已移除向量索引。"
                    }) { Text("移除索引") }
                }
            }
        },
        confirmButton = {
            TextButton(enabled = !busy && provider != null && selected.isNotEmpty() && model.isNotBlank(), onClick = {
                val target = checkNotNull(provider)
                busy = true
                status = null
                progress = null
                justBuilt = false
                scope.launch {
                    try {
                        val item = buildKnowledgeIndex(group, selected, target, model.trim(), keys[target.id].orEmpty(), requestMode) { done, total ->
                            progress = done to total
                        }
                        save(item)
                        justBuilt = true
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
