package studio.kherry

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch
import kotlin.uuid.ExperimentalUuidApi
import kotlin.uuid.Uuid

@OptIn(ExperimentalUuidApi::class)
@Composable
internal fun WorkspaceLibrary(
    items: List<LibraryItem>,
    provider: ProviderProfile,
    apiKey: String,
    requestMode: ModelRequestMode,
    save: (LibraryItem) -> Unit,
    remove: (LibraryItem) -> Unit,
    onInsert: (String) -> Unit,
    editing: LibraryItem?,
    edit: (LibraryItem?) -> Unit,
) {
    var section by remember { mutableStateOf(LibraryKind.NOTE) }
    var query by remember { mutableStateOf("") }
    var deleting by remember { mutableStateOf<LibraryItem?>(null) }
    var status by remember { mutableStateOf<String?>(null) }
    var importing by remember { mutableStateOf(false) }
    var importsOpen by remember(section) { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    val toDelete = deleting
    val listState = rememberLazyListState()
    if (editing != null) {
        if (editing.kind == LibraryKind.FILE) {
            LibraryFilePreview(editing)
        } else {
            LibraryDocumentEditor(editing, save = {
                save(it)
                edit(null)
            })
        }
        return
    }
    val results = items.filter { item ->
        item.kind == section && (item.title.contains(query, true) ||
            item.collection.contains(query, true) || (item.kind != LibraryKind.FILE && item.body.contains(query, true)))
    }.sortedBy { it.title }
    fun importFile(kind: LibraryKind) {
        scope.launch {
            try {
                if (kind == LibraryKind.FILE) {
                    val file = pickMediaFile(16_000_000, "png", "jpg", "jpeg", "webp", "wav") ?: return@launch
                    save(file.asLibraryItem(Uuid.random().toString()))
                } else {
                    val (name, text) = pickDocument(provider, apiKey, requestMode) ?: return@launch
                    edit(LibraryItem(Uuid.random().toString(), kind, name, text))
                }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Exception) {
                status = error.message ?: "导入失败。"
            }
        }
    }

    fun importFolder() {
        importing = true
        status = null
        scope.launch {
            try {
                val imported = pickKnowledgeFolder(provider, apiKey, requestMode) ?: return@launch
                imported.files.forEach(save)
                status = "已导入 ${imported.files.size} 份资料，跳过 ${imported.skipped} 份。每次最多读取 24 份文档。"
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Exception) {
                status = error.message ?: "目录导入失败。"
            } finally {
                importing = false
            }
        }
    }

    LazyColumn(Modifier.fillMaxSize(), state = listState, verticalArrangement = Arrangement.spacedBy(4.dp)) {
        stickyHeader {
            Surface(color = MaterialTheme.colorScheme.surface) {
                Row(
                    Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(4.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    OutlinedTextField(
                        query, { query = it }, modifier = Modifier.weight(1f),
                        label = { Text("搜索标题和正文") }, singleLine = true,
                    )
                    if (section != LibraryKind.FILE) {
                        FilledTonalIconButton(onClick = {
                            edit(LibraryItem(Uuid.random().toString(), section, "", ""))
                        }) { StudioGlyph(StudioIcon.ADD, "新建${section.label}") }
                    }
                    if (section != LibraryKind.PROMPT) {
                        Box {
                            IconButton(onClick = { importsOpen = true }) {
                                StudioGlyph(StudioIcon.MORE, "导入选项")
                            }
                            DropdownMenu(importsOpen, onDismissRequest = { importsOpen = false }) {
                                DropdownMenuItem(
                                    text = { Text(if (section == LibraryKind.FILE) "导入图片或 WAV" else "导入文档或识别图片") },
                                    onClick = {
                                        importsOpen = false
                                        importFile(section)
                                    },
                                )
                                if (section == LibraryKind.SOURCE) {
                                    DropdownMenuItem(
                                        text = { Text("导入目录到集合") },
                                        enabled = !importing,
                                        onClick = {
                                            importsOpen = false
                                            importFolder()
                                        },
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }
        item {
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                listOf(LibraryKind.NOTE, LibraryKind.SOURCE, LibraryKind.PROMPT, LibraryKind.FILE).forEach { kind ->
                    FilterChip(selected = section == kind, onClick = { section = kind }, label = { Text(kind.label) })
                }
            }
        }
        if (importing) item { LinearProgressIndicator(Modifier.fillMaxWidth()) }
        status?.let { message -> item { Text(message, color = MaterialTheme.colorScheme.error) } }
        if (results.isEmpty()) item { Text("暂无匹配内容", style = MaterialTheme.typography.bodySmall) }
        items(results, key = { it.id }) { item ->
            var actions by remember { mutableStateOf(false) }
            ListItem(
                headlineContent = { Text(item.title, maxLines = 1, overflow = TextOverflow.Ellipsis) },
                supportingContent = if (item.collection.isNotBlank()) {
                    { Text(item.collection, maxLines = 1, overflow = TextOverflow.Ellipsis) }
                } else null,
                trailingContent = {
                    Box {
                        IconButton(onClick = { actions = true }) {
                            StudioGlyph(StudioIcon.MORE, "${item.title}的操作", Modifier.size(18.dp))
                        }
                        DropdownMenu(actions, onDismissRequest = { actions = false }) {
                            if (item.kind == LibraryKind.PROMPT) {
                                DropdownMenuItem(text = { Text("插入对话") }, onClick = {
                                    actions = false
                                    onInsert(item.body)
                                })
                            }
                            DropdownMenuItem(text = { Text("删除") }, onClick = {
                                actions = false
                                deleting = item
                            })
                        }
                    }
                },
                modifier = Modifier.clickable { edit(item) },
            )
            HorizontalDivider()
        }
    }
    if (toDelete != null) {
        ConfirmAction("删除「${toDelete.title}」？", "删除", { deleting = null }) {
            remove(toDelete)
            deleting = null
        }
    }
}

@Composable
private fun LibraryFilePreview(item: LibraryItem) {
    val file = remember(item) { runCatching { item.mediaFile() }.getOrNull() }
    var error by remember(item.id) { mutableStateOf<String?>(null) }
    val scope = rememberCoroutineScope()
    DisposableEffect(item.id) { onDispose { stopSpeech() } }
    Column(Modifier.fillMaxSize(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(item.title, style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 2, overflow = TextOverflow.Ellipsis)
        Box(Modifier.weight(1f).fillMaxWidth(), contentAlignment = Alignment.Center) {
            when {
                file == null -> Text("文件数据无法读取。")
                file.name.endsWith(".wav", ignoreCase = true) -> {
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        FilledTonalButton(onClick = {
                            try {
                                playSpeech(file.bytes)
                            } catch (failure: Exception) {
                                error = failure.message ?: "无法播放音频。"
                            }
                        }) { Text("播放") }
                        OutlinedButton(onClick = ::stopSpeech) { Text("停止") }
                    }
                }
                else -> ImagePreview(file.bytes)
            }
        }
        error?.let { Text(it, color = MaterialTheme.colorScheme.error) }
        FilledTonalButton(modifier = Modifier.align(Alignment.End), enabled = file != null, onClick = {
            scope.launch {
                try {
                    exportMedia(checkNotNull(file))
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (failure: Exception) {
                    error = failure.message ?: "无法导出文件。"
                }
            }
        }) { Text("导出") }
    }
}

@Composable
private fun LibraryDocumentEditor(editor: LibraryItem, save: (LibraryItem) -> Unit) {
    var draft by remember(editor.id) { mutableStateOf(editor) }
    var preview by remember(editor.id) { mutableStateOf(false) }
    Column(Modifier.fillMaxSize(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        OutlinedTextField(
            draft.title, { draft = draft.copy(title = it) },
            modifier = Modifier.fillMaxWidth(), label = { Text("标题") }, singleLine = true,
        )
        if (editor.kind == LibraryKind.SOURCE) {
            OutlinedTextField(
                draft.collection, { draft = draft.copy(collection = it) },
                modifier = Modifier.fillMaxWidth(), label = { Text("知识集合") }, singleLine = true,
                supportingText = { Text("同名集合可在对话中一起检索。") },
            )
        }
        if (editor.kind == LibraryKind.NOTE) {
            SingleChoiceSegmentedButtonRow(Modifier.widthIn(max = 240.dp).fillMaxWidth()) {
                SegmentedButton(
                    selected = !preview,
                    onClick = { preview = false },
                    shape = SegmentedButtonDefaults.itemShape(0, 2),
                ) { Text("编辑") }
                SegmentedButton(
                    selected = preview,
                    onClick = { preview = true },
                    shape = SegmentedButtonDefaults.itemShape(1, 2),
                ) { Text("预览") }
            }
        }
        if (preview) {
            Surface(
                modifier = Modifier.weight(1f).fillMaxWidth().padding(top = 8.dp),
                shape = OutlinedTextFieldDefaults.shape,
                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline),
            ) {
                Column(Modifier.verticalScroll(rememberScrollState()).padding(14.dp)) {
                    SelectionContainer { RichMarkdown(draft.body) }
                }
            }
        } else {
            OutlinedTextField(
                draft.body, { draft = draft.copy(body = it) },
                modifier = Modifier.weight(1f).fillMaxWidth(), label = { Text("正文") },
            )
        }
        HorizontalDivider()
        Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.CenterEnd) {
            Button(enabled = draft.title.isNotBlank() && draft.body.isNotBlank(), onClick = {
                save(draft.copy(title = draft.title.trim(), collection = draft.collection.trim()))
            }) { Text("保存") }
        }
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
internal fun TranslationSettings(
    provider: ProviderProfile,
    apiKey: String,
    requestMode: ModelRequestMode,
    insert: (String) -> Unit,
) {
    var source by remember { mutableStateOf("") }
    var language by remember { mutableStateOf("英语") }
    var output by remember { mutableStateOf("") }
    var showResult by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    var busy by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    fun translate() {
        val prompt = source
        val target = language
        output = ""
        showResult = true
        error = null
        busy = true
        scope.launch {
            try {
                streamReply(provider, apiKey, listOf(
                    Message("system", "将用户消息翻译成$target，保留原来的排版，仅输出译文。"),
                    Message("user", prompt),
                ), requestMode = requestMode) { output += it }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (failure: Exception) {
                error = failure.message ?: "翻译失败。"
            } finally {
                busy = false
            }
        }
    }

    Column(Modifier.fillMaxSize(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text("${provider.name} · ${provider.model}", style = MaterialTheme.typography.bodySmall)
        val resultVisible = output.isNotBlank() && showResult
        if (output.isNotBlank()) {
            SingleChoiceSegmentedButtonRow(Modifier.widthIn(max = 240.dp).fillMaxWidth()) {
                SegmentedButton(selected = !showResult, onClick = { showResult = false },
                    shape = SegmentedButtonDefaults.itemShape(0, 2)) { Text("原文") }
                SegmentedButton(selected = showResult, onClick = { showResult = true },
                    shape = SegmentedButtonDefaults.itemShape(1, 2)) { Text("译文") }
            }
        }
        if (resultVisible) {
            Row(
                Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(2.dp),
            ) {
                Text("译文", Modifier.weight(1f), style = MaterialTheme.typography.titleMedium)
                TextButton(
                    enabled = !busy, onClick = { insert(output) },
                    contentPadding = PaddingValues(horizontal = 8.dp),
                ) { Text("插入对话") }
                TextButton(enabled = !busy, contentPadding = PaddingValues(horizontal = 8.dp), onClick = {
                    scope.launch {
                        try {
                            exportText("kherry-translation", "txt", output)
                        } catch (cancelled: CancellationException) {
                            throw cancelled
                        } catch (failure: Exception) {
                            error = failure.message ?: "导出失败。"
                        }
                    }
                }) { Text("保存译文") }
            }
            HorizontalDivider()
            Column(Modifier.weight(1f).fillMaxWidth().verticalScroll(rememberScrollState())) {
                SelectionContainer { Text(output) }
            }
        } else {
            OutlinedTextField(
                language, { language = it }, modifier = Modifier.fillMaxWidth(), label = { Text("目标语言") },
                enabled = !busy, singleLine = true,
            )
            OutlinedTextField(
                source, { source = it }, modifier = Modifier.fillMaxWidth().weight(1f),
                label = { Text("原文") }, enabled = !busy,
            )
        }
        error?.let { Text(it, color = MaterialTheme.colorScheme.error) }
        if (!resultVisible) {
            HorizontalDivider()
            Row(
                Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                TextButton(enabled = !busy, onClick = {
                    scope.launch {
                        try {
                            pickDocument(provider, apiKey, requestMode)?.let { source = it.second }
                        } catch (cancelled: CancellationException) {
                            throw cancelled
                        } catch (failure: Exception) {
                            error = failure.message ?: "导入失败。"
                        }
                    }
                }) { Text("从文件载入原文") }
                Button(enabled = !busy && source.isNotBlank() && language.isNotBlank(), onClick = ::translate) {
                    Text(if (busy) "翻译中…" else "翻译")
                }
            }
        }
    }
}
