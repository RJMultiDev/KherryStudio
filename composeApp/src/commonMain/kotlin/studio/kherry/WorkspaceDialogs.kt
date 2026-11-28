package studio.kherry

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.mikepenz.markdown.m3.Markdown
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch
import kotlin.uuid.ExperimentalUuidApi
import kotlin.uuid.Uuid

@OptIn(ExperimentalUuidApi::class)
@Composable
internal fun WorkspaceLibrary(
    items: List<LibraryItem>,
    save: (LibraryItem) -> Unit,
    remove: (LibraryItem) -> Unit,
    insert: (String) -> Unit,
    close: () -> Unit,
) {
    var section by remember { mutableStateOf(LibraryKind.NOTE) }
    var query by remember { mutableStateOf("") }
    var editing by remember { mutableStateOf<LibraryItem?>(null) }
    var deleting by remember { mutableStateOf<LibraryItem?>(null) }
    var status by remember { mutableStateOf<String?>(null) }
    val scope = rememberCoroutineScope()
    val toDelete = deleting
    val editor = editing
    if (toDelete != null) {
        ConfirmAction("删除「${toDelete.title}」？", "删除", { deleting = null }) {
            remove(toDelete)
            deleting = null
        }
    } else if (editor != null) {
        var draft by remember(editor.id) { mutableStateOf(editor) }
        var preview by remember(editor.id) { mutableStateOf(false) }
        AlertDialog(
            onDismissRequest = { editing = null },
            title = { Text("编辑${editor.kind.label}") },
            text = {
                Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState())) {
                    OutlinedTextField(
                        draft.title, { draft = draft.copy(title = it) },
                        modifier = Modifier.fillMaxWidth(), label = { Text("标题") }, singleLine = true,
                    )
                    if (editor.kind == LibraryKind.NOTE) {
                        TextButton(onClick = { preview = !preview }) { Text(if (preview) "编辑正文" else "Markdown 预览") }
                    }
                    if (preview) {
                        SelectionContainer { Markdown(draft.body) }
                    } else {
                        OutlinedTextField(
                            draft.body, { draft = draft.copy(body = it) },
                            modifier = Modifier.fillMaxWidth(), label = { Text("正文") }, minLines = 6, maxLines = 12,
                        )
                    }
                }
            },
            confirmButton = {
                TextButton(enabled = draft.title.isNotBlank() && draft.body.isNotBlank(), onClick = {
                    save(draft.copy(title = draft.title.trim()))
                    editing = null
                }) { Text("保存") }
            },
            dismissButton = { TextButton(onClick = { editing = null }) { Text("取消") } },
        )
    } else {
        AlertDialog(
            onDismissRequest = close,
            title = { Text("资料库") },
            text = {
                Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        LibraryKind.entries.forEach { kind ->
                            FilterChip(selected = section == kind, onClick = { section = kind }, label = { Text(kind.label) })
                        }
                    }
                    OutlinedTextField(
                        query, { query = it }, modifier = Modifier.fillMaxWidth(),
                        label = { Text("搜索标题和正文") }, singleLine = true,
                    )
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        TextButton(onClick = {
                            editing = LibraryItem(Uuid.random().toString(), section, "", "")
                        }) { Text("新建") }
                        if (section != LibraryKind.PROMPT) {
                            TextButton(onClick = {
                                val kind = section
                                scope.launch {
                                    try {
                                        val (name, text) = pickTextFile("txt", "md", "markdown", "csv", "log")
                                            ?: return@launch
                                        editing = LibraryItem(Uuid.random().toString(), kind, name, text)
                                    } catch (cancelled: CancellationException) {
                                        throw cancelled
                                    } catch (error: Exception) {
                                        status = error.message ?: "导入失败。"
                                    }
                                }
                            }) { Text("导入文本文件") }
                        }
                    }
                    status?.let { Text(it, color = MaterialTheme.colorScheme.error) }
                    val results = items.filter { item ->
                        item.kind == section && (item.title.contains(query, true) || item.body.contains(query, true))
                    }.sortedBy { it.title }
                    if (results.isEmpty()) Text("暂无匹配内容", style = MaterialTheme.typography.bodySmall)
                    LazyColumn(Modifier.heightIn(max = 300.dp)) {
                        items(results, key = { it.id }) { item ->
                            Column(Modifier.fillMaxWidth()) {
                                Text(item.title, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                FlowRow {
                                    TextButton(onClick = { editing = item }) { Text("打开") }
                                    if (item.kind == LibraryKind.PROMPT) {
                                        TextButton(onClick = { insert(item.body); close() }) { Text("插入对话") }
                                    }
                                    TextButton(onClick = { deleting = item }) { Text("删除") }
                                }
                            }
                            HorizontalDivider()
                        }
                    }
                }
            },
            confirmButton = { TextButton(onClick = close) { Text("完成") } },
        )
    }
}

@Composable
internal fun ConfirmAction(title: String, action: String, close: () -> Unit, confirm: () -> Unit) {
    AlertDialog(
        onDismissRequest = close,
        title = { Text(title) },
        confirmButton = { TextButton(onClick = confirm) { Text(action) } },
        dismissButton = { TextButton(onClick = close) { Text("取消") } },
    )
}

@Composable
internal fun TranslationDialog(
    provider: ProviderProfile,
    apiKey: String,
    insert: (String) -> Unit,
    close: () -> Unit,
) {
    var source by remember { mutableStateOf("") }
    var language by remember { mutableStateOf("英语") }
    var output by remember { mutableStateOf("") }
    var error by remember { mutableStateOf<String?>(null) }
    var busy by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    AlertDialog(
        onDismissRequest = close,
        title = { Text("文本翻译") },
        text = {
            Column(
                Modifier.fillMaxWidth().verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Text(provider.name + " · " + provider.model, style = MaterialTheme.typography.bodySmall)
                OutlinedTextField(
                    language, { language = it }, modifier = Modifier.fillMaxWidth(), label = { Text("目标语言") },
                    enabled = !busy, singleLine = true,
                )
                OutlinedTextField(
                    source, { source = it }, modifier = Modifier.fillMaxWidth(), label = { Text("原文") },
                    enabled = !busy, minLines = 3, maxLines = 8,
                )
                TextButton(enabled = !busy, onClick = {
                    scope.launch {
                        try {
                            pickTextFile("txt", "md", "markdown", "csv")?.let { source = it.second }
                        } catch (cancelled: CancellationException) {
                            throw cancelled
                        } catch (e: Exception) {
                            error = e.message ?: "导入失败。"
                        }
                    }
                }) { Text("从文件载入原文") }
                error?.let { Text(it, color = MaterialTheme.colorScheme.error) }
                if (output.isNotBlank()) {
                    SelectionContainer { Text(output) }
                    FlowRow {
                        TextButton(onClick = { insert(output); close() }) { Text("插入对话") }
                        TextButton(onClick = {
                            scope.launch {
                                try {
                                    exportText("kherry-translation", "txt", output)
                                } catch (cancelled: CancellationException) {
                                    throw cancelled
                                } catch (e: Exception) {
                                    error = e.message ?: "导出失败。"
                                }
                            }
                        }) { Text("保存译文") }
                    }
                }
            }
        },
        confirmButton = {
            TextButton(enabled = !busy && source.isNotBlank() && language.isNotBlank(), onClick = {
                val prompt = source
                val target = language
                output = ""
                error = null
                busy = true
                scope.launch {
                    try {
                        streamReply(provider, apiKey, listOf(
                            Message("system", "将用户消息翻译成$target，保留原来的排版，仅输出译文。"),
                            Message("user", prompt),
                        )) { output += it }
                    } catch (cancelled: CancellationException) {
                        throw cancelled
                    } catch (e: Exception) {
                        error = e.message ?: "翻译失败。"
                    } finally {
                        busy = false
                    }
                }
            }) { Text(if (busy) "翻译中…" else "翻译") }
        },
        dismissButton = { TextButton(onClick = close) { Text("关闭") } },
    )
}
