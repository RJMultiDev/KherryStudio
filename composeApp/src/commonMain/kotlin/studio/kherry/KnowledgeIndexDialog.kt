package studio.kherry

import androidx.compose.foundation.layout.*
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

private data class IndexForm(val providerId: Int?, val model: String)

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
    val compatible = providers.filter { it.protocol == ProviderProtocol.OPENAI && apiEndpoint(it.endpoint) != null }
    val groups = listOf("") + sources.map { it.collection }.filter { it.isNotBlank() }.distinct().sorted()
    var group by remember { mutableStateOf("") }
    val drafts = remember { mutableStateMapOf<String, IndexForm>() }
    var status by remember { mutableStateOf<String?>(null) }
    var failed by remember { mutableStateOf(false) }
    var busy by remember { mutableStateOf(false) }
    var progress by remember { mutableStateOf<Pair<Int, Int>?>(null) }
    var justBuilt by remember { mutableStateOf(false) }
    var removal by remember { mutableStateOf<LibraryItem?>(null) }
    val selected = sources.filter { group.isBlank() || it.collection == group }
    val existing = library.firstOrNull { it.kind == LibraryKind.VECTOR_INDEX && it.collection == group }
    val index = remember(existing) { existing?.readKnowledgeIndex() }
    val storedProvider = index?.let { meta ->
        compatible.firstOrNull { it.id == meta.providerId && it.endpoint == meta.endpoint }
    }
    val form = drafts[group] ?: IndexForm(storedProvider?.id ?: compatible.firstOrNull()?.id,
        index?.model ?: "text-embedding-3-small")
    val provider = compatible.firstOrNull { it.id == form.providerId }
    val current = storedProvider != null && index?.revisions == selected.associate { it.id to it.sourceRevision() }
    val hasText = selected.any { it.body.isNotBlank() }
    val buildHint = when {
        sources.isEmpty() -> "请先在资料库导入知识资料。"
        !hasText -> "该集合需要至少一份含正文的知识资料。"
        compatible.isEmpty() -> "请在模型供应商中添加支持 Embeddings 的 OpenAI 兼容服务。"
        provider == null -> "请选择向量供应商。"
        form.model.isBlank() -> "请填写所选供应商的 Embedding 模型 ID。"
        else -> null
    }
    val collectionName = group.ifBlank { "全部资料" }
    val scope = rememberCoroutineScope()

    AlertDialog(
        onDismissRequest = { if (removal == null) close() },
        title = { Text("知识库向量索引") },
        text = {
            Column(
                Modifier.fillMaxWidth().settingsVerticalScroll(),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                if (busy || existing != null) {
                    val colors = MaterialTheme.colorScheme
                    val title = when {
                        busy -> "正在构建索引"
                        current && justBuilt -> "索引已构建"
                        current -> "索引已就绪"
                        index == null -> "无法读取索引，需重新构建"
                        storedProvider == null -> "构建供应商已变更，需重新构建"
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
                            if (!busy && index != null && storedProvider != null) {
                                Text("${storedProvider.name} · ${index.model}", style = MaterialTheme.typography.bodySmall)
                            }
                            if (busy) {
                                if (batch == null) LinearProgressIndicator(Modifier.fillMaxWidth())
                                else LinearProgressIndicator(progress = { batch.first.toFloat() / batch.second },
                                    modifier = Modifier.fillMaxWidth())
                            }
                        }
                    }
                }
                status?.let { Text(it, Modifier.semantics { liveRegion = LiveRegionMode.Polite },
                    color = if (failed) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant) }
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    SettingsChoiceField("知识集合", group.ifBlank { "全部资料" }, groups,
                        { it.ifBlank { "全部资料" } }, enabled = !busy, modifier = Modifier.weight(1f)) {
                        group = it
                        status = null
                        justBuilt = false
                    }
                    SettingsChoiceField("向量供应商", provider?.name ?: "无可用供应商", compatible, { it.name },
                        enabled = !busy, modifier = Modifier.weight(1.25f)) {
                        drafts[group] = form.copy(providerId = it.id)
                        status = null
                    }
                }
                OutlinedTextField(form.model, { drafts[group] = form.copy(model = it); status = null },
                    Modifier.fillMaxWidth(), label = { Text("Embedding 模型 ID") },
                    singleLine = true, enabled = !busy)
                val sourceSummary = if (selected.isEmpty()) "所选集合暂无资料。" else "已选 ${selected.size} 份资料。"
                Text("$sourceSummary 构建时向所选供应商发送文本，索引存于本机。",
                    style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                buildHint?.let { Text(it, style = MaterialTheme.typography.bodyMedium) }
                if (existing != null) {
                    TextButton(enabled = !busy, onClick = { removal = existing },
                        colors = ButtonDefaults.textButtonColors(contentColor = MaterialTheme.colorScheme.error)) {
                        Text("移除索引")
                    }
                }
            }
        },
        confirmButton = {
            TextButton(enabled = !busy && buildHint == null, onClick = {
                val target = checkNotNull(provider)
                busy = true
                status = null
                failed = false
                progress = null
                justBuilt = false
                scope.launch {
                    try {
                        val item = buildKnowledgeIndex(group, selected, target, form.model.trim(), keys[target.id].orEmpty(), requestMode) { done, total ->
                            progress = done to total
                        }
                        save(item)
                        justBuilt = true
                    } catch (cancelled: CancellationException) {
                        throw cancelled
                    } catch (failure: Exception) {
                        failed = true
                        status = failure.message ?: "建立索引失败。"
                    } finally {
                        busy = false
                    }
                }
            }) { Text(if (existing == null) "构建索引" else "重新构建") }
        },
        dismissButton = { TextButton(onClick = close) { Text(if (busy) "取消并关闭" else "关闭") } },
    )
    removal?.let { target ->
        ConfirmAction("移除「${target.collection.ifBlank { "全部资料" }}」的向量索引？", "移除索引", { removal = null }) {
            remove(target)
            removal = null
            justBuilt = false
            failed = false
            status = "已移除向量索引。"
        }
    }
}
