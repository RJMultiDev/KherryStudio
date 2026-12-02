package studio.kherry

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlin.uuid.ExperimentalUuidApi
import kotlin.uuid.Uuid

private data class WorkspaceFeedback(val text: String, val failed: Boolean = false)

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
    initialSection: LibraryKind,
    editing: LibraryItem?,
    edit: (LibraryItem?) -> Unit,
    reportDocumentDirty: (Boolean) -> Unit = {},
) {
    var section by remember(initialSection) { mutableStateOf(initialSection) }
    var query by remember { mutableStateOf("") }
    var deleting by remember { mutableStateOf<LibraryItem?>(null) }
    var status by remember { mutableStateOf<WorkspaceFeedback?>(null) }
    var importing by remember { mutableStateOf<String?>(null) }
    var importsOpen by remember(section) { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    val toDelete = deleting
    val listState = rememberLazyListState()
    if (editing != null) {
        if (editing.kind == LibraryKind.FILE) {
            LibraryFilePreview(editing)
        } else {
            LibraryDocumentEditor(
                editing,
                collections = items.asSequence().filter { it.kind == LibraryKind.SOURCE }
                    .map { it.collection }.filter { it.isNotBlank() }.distinct().sorted().toList(),
                stored = items.any { it.id == editing.id },
                reportDirty = reportDocumentDirty,
                save = {
                    val newSource = it.kind == LibraryKind.SOURCE && items.none { item -> item.id == it.id }
                    save(it)
                    if (newSource) {
                        section = LibraryKind.SOURCE
                        query = ""
                        val index = items.filter { item -> item.kind == section }.sortedBy { item -> item.title }
                            .indexOfFirst { item -> item.id == it.id }
                        listState.requestScrollToItem(index.coerceAtLeast(0))
                    }
                    edit(null)
                },
            )
        }
        return
    }
    val search = query.trim()
    val results = items.filter { item ->
        item.kind == section && (item.title.contains(search, true) ||
            item.collection.contains(search, true) || (item.kind != LibraryKind.FILE && item.body.contains(search, true)))
    }.sortedBy { it.title }
    fun runImport(progress: String, action: suspend () -> String?) {
        if (importing != null) return
        importing = progress
        status = null
        listState.requestScrollToItem(0)
        scope.launch {
            try {
                status = action()?.let { WorkspaceFeedback(it) }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Exception) {
                status = WorkspaceFeedback(error.message ?: "导入失败。", failed = true)
            } finally {
                importing = null
            }
        }
    }
    fun changeQuery(value: String) {
        if (value == query) return
        query = value
        listState.requestScrollToItem(0)
    }
    fun importFile(kind: LibraryKind) {
        runImport("正在导入文件…") {
            if (kind == LibraryKind.FILE) {
                val file = pickMediaFile(16_000_000, "png", "jpg", "jpeg", "webp", "wav") ?: return@runImport null
                save(file.asLibraryItem(Uuid.random().toString()))
                "已导入「${file.name}」。"
            } else {
                val (name, text) = pickDocument(provider, apiKey, requestMode) ?: return@runImport null
                edit(LibraryItem(Uuid.random().toString(), kind, name, text))
                null
            }
        }
    }

    fun importFolder() {
        runImport("正在导入目录…") {
            val imported = pickKnowledgeFolder(provider, apiKey, requestMode) ?: return@runImport null
            imported.files.forEach(save)
            val feedback = when {
                imported.files.isEmpty() && imported.skipped == 0 -> "未找到可导入的文件。"
                imported.files.isEmpty() -> "未导入文件，跳过了 ${imported.skipped} 份。"
                imported.skipped == 0 -> "已导入 ${imported.files.size} 份资料。"
                else -> "已导入 ${imported.files.size} 份资料，跳过 ${imported.skipped} 份。"
            }
            if (imported.files.size + imported.skipped == 24) "$feedback 每次最多读取 24 份文档。" else feedback
        }
    }

    LazyColumn(Modifier.fillMaxSize().settingsTouchScroll(listState), state = listState, verticalArrangement = Arrangement.spacedBy(4.dp)) {
        stickyHeader {
            Surface(color = MaterialTheme.colorScheme.surface) {
                Row(
                    Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(4.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    OutlinedTextField(
                        query, ::changeQuery, modifier = Modifier.weight(1f),
                        label = { Text(if (section == LibraryKind.FILE) "搜索文件名" else "搜索${section.label}") },
                        singleLine = true,
                        trailingIcon = if (query.isNotEmpty()) {
                            { IconButton(onClick = { changeQuery("") }) { StudioGlyph(StudioIcon.CLOSE, "清除搜索") } }
                        } else null,
                    )
                    if (section != LibraryKind.FILE) {
                        FilledTonalIconButton(enabled = importing == null, onClick = {
                            edit(LibraryItem(Uuid.random().toString(), section, "", ""))
                        }) { StudioGlyph(StudioIcon.ADD, "新建${section.label}") }
                    }
                    if (section != LibraryKind.PROMPT) {
                        Box {
                            IconButton(enabled = importing == null, onClick = { importsOpen = true }) {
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
                                        enabled = importing == null,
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
                    FilterChip(
                        selected = section == kind,
                        enabled = importing == null,
                        onClick = {
                            if (section != kind) {
                                section = kind
                                listState.requestScrollToItem(0)
                            }
                        },
                        label = { Text(kind.label) },
                    )
                }
            }
        }
        importing?.let { progress -> item {
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                LinearProgressIndicator(Modifier.fillMaxWidth())
                Text(progress, Modifier.semantics { liveRegion = LiveRegionMode.Polite },
                    style = MaterialTheme.typography.bodySmall)
            }
        } }
        status?.let { feedback -> item {
            Text(feedback.text, Modifier.semantics { liveRegion = LiveRegionMode.Polite },
                color = if (feedback.failed) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant)
        } }
        if (results.isEmpty() && importing == null) item {
            Text(if (search.isEmpty()) "暂无${section.label}" else "没有匹配的${section.label}",
                style = MaterialTheme.typography.bodySmall)
        }
        items(results, key = { it.id }) { item ->
            var actions by remember { mutableStateOf(false) }
            ListItem(
                headlineContent = { Text(item.title, maxLines = 1, overflow = TextOverflow.Ellipsis) },
                supportingContent = if (item.collection.isNotBlank()) {
                    { Text(item.collection, maxLines = 1, overflow = TextOverflow.Ellipsis) }
                } else null,
                trailingContent = {
                    Box {
                        IconButton(enabled = importing == null, onClick = { actions = true }) {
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
                modifier = Modifier.clickable(enabled = importing == null, role = Role.Button) { edit(item) },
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
    val decoded by produceState<Result<MediaFile>?>(null, item) {
        value = null
        value = withContext(Dispatchers.Default) { runCatching { item.mediaFile() } }
    }
    val file = decoded?.getOrNull()
    var status by remember(item.id) { mutableStateOf<WorkspaceFeedback?>(null) }
    var exporting by remember(item.id) { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    DisposableEffect(item.id) { onDispose { stopSpeech() } }
    Column(Modifier.fillMaxSize(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(item.title, style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 2, overflow = TextOverflow.Ellipsis)
        Box(Modifier.weight(1f).fillMaxWidth(), contentAlignment = Alignment.Center) {
            when {
                decoded == null -> CircularProgressIndicator(
                    Modifier.size(28.dp).semantics { contentDescription = "正在读取文件" },
                )
                file == null -> Text("文件数据无法读取。", color = MaterialTheme.colorScheme.error)
                file.name.endsWith(".wav", ignoreCase = true) -> {
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        FilledTonalButton(onClick = {
                            status = null
                            try {
                                playSpeech(file.bytes)
                            } catch (failure: Exception) {
                                status = WorkspaceFeedback(failure.message ?: "无法播放音频。", failed = true)
                            }
                        }) { Text("播放") }
                        OutlinedButton(onClick = ::stopSpeech) { Text("停止") }
                    }
                }
                else -> ImagePreview(file.bytes)
            }
        }
        status?.let { feedback ->
            Text(feedback.text, Modifier.semantics { liveRegion = LiveRegionMode.Polite },
                color = if (feedback.failed) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant)
        }
        FilledTonalButton(modifier = Modifier.align(Alignment.End), enabled = file != null && !exporting, onClick = {
            val selected = file ?: return@FilledTonalButton
            if (exporting) return@FilledTonalButton
            exporting = true
            status = null
            scope.launch {
                try {
                    if (exportMedia(selected)) status = WorkspaceFeedback("文件已导出。")
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (failure: Exception) {
                    status = WorkspaceFeedback(failure.message ?: "无法导出文件。", failed = true)
                } finally {
                    exporting = false
                }
            }
        }) { Text(if (exporting) "正在导出…" else "导出") }
    }
}

@Composable
private fun LibraryDocumentEditor(
    editor: LibraryItem,
    collections: List<String>,
    stored: Boolean,
    reportDirty: (Boolean) -> Unit,
    save: (LibraryItem) -> Unit,
) {
    var draft by remember(editor.id) { mutableStateOf(editor) }
    var preview by remember(editor.id) { mutableStateOf(false) }
    val report by rememberUpdatedState(reportDirty)
    val unsavedImport = !stored && (editor.title.isNotBlank() || editor.body.isNotBlank())
    val dirty = unsavedImport || draft != editor
    SideEffect { report(dirty) }
    DisposableEffect(editor.id) { onDispose { report(false) } }
    Column(Modifier.fillMaxSize(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        BoxWithConstraints(Modifier.weight(1f).fillMaxWidth()) {
            val short = maxHeight < 360.dp
            Column(
                if (short) Modifier.fillMaxWidth().settingsVerticalScroll() else Modifier.fillMaxSize(),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                OutlinedTextField(
                    draft.title, { draft = draft.copy(title = it) },
                    modifier = Modifier.fillMaxWidth(), label = { Text("标题") }, singleLine = true,
                )
                if (editor.kind == LibraryKind.SOURCE) {
                    var chooseCollection by remember { mutableStateOf(false) }
                    OutlinedTextField(
                        draft.collection, { draft = draft.copy(collection = it) },
                        modifier = Modifier.fillMaxWidth(), label = { Text("知识集合") }, singleLine = true,
                        supportingText = { Text("可输入新集合；留空的资料可通过「全部知识资料」检索。") },
                        trailingIcon = if (collections.isEmpty()) null else {
                            {
                                Box {
                                    IconButton(onClick = { chooseCollection = true }) {
                                        StudioGlyph(StudioIcon.DOWN, "选择已有知识集合")
                                    }
                                    DropdownMenu(chooseCollection, { chooseCollection = false }) {
                                        collections.forEach { name ->
                                            DropdownMenuItem(text = { Text(name) }, onClick = {
                                                draft = draft.copy(collection = name)
                                                chooseCollection = false
                                            })
                                        }
                                    }
                                }
                            }
                        },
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
                val body = if (short) Modifier.fillMaxWidth() else Modifier.weight(1f).fillMaxWidth()
                if (preview) {
                    Surface(
                        modifier = body,
                        shape = OutlinedTextFieldDefaults.shape,
                        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline),
                    ) {
                        Column((if (short) Modifier else Modifier.settingsVerticalScroll()).padding(14.dp)) {
                            if (draft.body.isBlank()) Text("输入正文后预览。")
                            else SelectionContainer { RichMarkdown(draft.body) }
                        }
                    }
                } else {
                    OutlinedTextField(
                        draft.body, { draft = draft.copy(body = it) },
                        modifier = body, label = { Text("正文") }, minLines = if (short) 4 else 1,
                        maxLines = if (short) 8 else Int.MAX_VALUE,
                    )
                }
            }
        }
        HorizontalDivider()
        Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.CenterEnd) {
            Button(enabled = dirty && draft.title.isNotBlank() && draft.body.isNotBlank(), onClick = {
                report(false)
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
    initialSource: String,
    history: List<TranslationRecord>,
    record: (TranslationRecord) -> Unit,
    setStarred: (String, Boolean) -> Unit,
    remove: (String) -> Unit,
    insert: (String) -> Unit,
) {
    var source by remember { mutableStateOf(initialSource) }
    var language by remember { mutableStateOf("英语") }
    var choosingLanguage by remember { mutableStateOf(false) }
    var historyOpen by remember { mutableStateOf(false) }
    var replaceWith by remember { mutableStateOf<String?>(null) }
    var resultModel by remember { mutableStateOf("") }
    var output by remember { mutableStateOf("") }
    var showResult by remember { mutableStateOf(false) }
    var resultSource by remember { mutableStateOf("") }
    var resultLanguage by remember { mutableStateOf("") }
    var complete by remember { mutableStateOf(false) }
    var stopped by remember { mutableStateOf(false) }
    var translationError by remember { mutableStateOf<String?>(null) }
    var request by remember { mutableStateOf<Job?>(null) }
    var importing by remember { mutableStateOf(false) }
    var importError by remember { mutableStateOf<String?>(null) }
    var incoming by remember { mutableStateOf<Pair<String, String>?>(null) }
    var exporting by remember { mutableStateOf(false) }
    var copyNotice by remember { mutableStateOf<WorkspaceFeedback?>(null) }
    var exportNotice by remember { mutableStateOf<WorkspaceFeedback?>(null) }
    val busy = request != null
    val editingEnabled = !busy && !importing
    val scope = rememberCoroutineScope()
    fun translate() {
        if (request != null || importing || exporting || source.isBlank() || language.isBlank()) return
        val prompt = source
        val target = language.trim()
        val modelLabel = "${provider.name} · ${provider.model}"
        resultModel = modelLabel
        resultSource = prompt
        resultLanguage = target
        output = ""
        showResult = true
        translationError = null
        copyNotice = null
        exportNotice = null
        complete = false
        stopped = false
        val job = scope.launch(start = CoroutineStart.LAZY) {
            try {
                streamReply(provider, apiKey, listOf(
                    Message("system", "将用户消息翻译成$target，保留原来的排版，仅输出译文。"),
                    Message("user", prompt),
                ), requestMode = requestMode) { output += it }
                complete = output.isNotBlank()
                if (complete) record(TranslationRecord(Uuid.random().toString(), kotlin.time.Clock.System.now().toEpochMilliseconds(),
                    prompt, output, target, modelLabel))
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (failure: Exception) {
                translationError = failure.message ?: "翻译失败。"
            } finally {
                request = null
            }
        }
        request = job
        job.start()
    }

    fun importSource() {
        if (request != null || importing || exporting) return
        importing = true
        importError = null
        scope.launch {
            try {
                val document = pickDocument(provider, apiKey, requestMode) ?: return@launch
                if (source.isBlank() || source == document.second) source = document.second
                else incoming = document
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (failure: Exception) {
                importError = failure.message ?: "导入失败。"
            } finally {
                importing = false
            }
        }
    }

    fun loadTranslation(item: TranslationRecord) {
        source = item.source
        resultSource = item.source
        language = item.language
        resultLanguage = item.language
        resultModel = item.modelLabel
        output = item.output
        complete = true
        stopped = false
        translationError = null
        importError = null
        copyNotice = null
        exportNotice = null
        showResult = true
        historyOpen = false
        replaceWith = null
    }

    if (choosingLanguage) {
        TranslationLanguagePicker(language, close = { choosingLanguage = false }) { selected ->
            language = selected
            choosingLanguage = false
        }
    }
    if (historyOpen) {
        TranslationHistoryDialog(history, close = { historyOpen = false }, setStarred = setStarred, remove = remove, load = { item ->
            if (source.isNotBlank() && (source != item.source || language.trim() != item.language)) replaceWith = item.id
            else loadTranslation(item)
        })
    }
    history.firstOrNull { it.id == replaceWith }?.let { entry ->
        ConfirmAction("用历史记录替换当前原文和目标语言？", "载入", { replaceWith = null }) { loadTranslation(entry) }
    }
    Column(Modifier.fillMaxSize(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Text(if (showResult) resultModel else "${provider.name} · ${provider.model}",
                modifier = Modifier.weight(1f), style = MaterialTheme.typography.bodySmall)
            TextButton(enabled = !busy && !importing && !exporting, onClick = { historyOpen = true }) { Text("翻译历史") }
        }
        if (resultLanguage.isNotBlank()) {
            SingleChoiceSegmentedButtonRow(Modifier.widthIn(max = 240.dp).fillMaxWidth()) {
                SegmentedButton(selected = !showResult, onClick = { showResult = false },
                    shape = SegmentedButtonDefaults.itemShape(0, 2)) { Text("原文") }
                SegmentedButton(selected = showResult, onClick = { showResult = true },
                    shape = SegmentedButtonDefaults.itemShape(1, 2)) { Text("译文") }
            }
        }
        if (showResult) {
            val sameDraft = resultSource == source && resultLanguage == language.trim()
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Text(
                    "${if (sameDraft) "译文" else "上次译文"} · $resultLanguage",
                    modifier = Modifier.weight(1f),
                    style = MaterialTheme.typography.titleMedium,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
                TextButton(enabled = output.isNotBlank(), onClick = {
                    copyNotice = try {
                        copyText(output)
                        WorkspaceFeedback(if (complete) "已复制译文。" else "已复制当前译文片段。")
                    } catch (failure: Exception) {
                        WorkspaceFeedback("无法写入剪贴板，请重试。", failed = true)
                    }
                }) { Text(if (complete || output.isBlank()) "复制译文" else "复制片段") }
            }
            if (complete) FlowRow(
                Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(4.dp, Alignment.End),
            ) {
                TextButton(
                    enabled = !exporting, onClick = { insert(output) },
                    contentPadding = PaddingValues(horizontal = 8.dp),
                ) { Text("插入对话") }
                TextButton(enabled = !exporting, contentPadding = PaddingValues(horizontal = 8.dp), onClick = {
                    if (exporting) return@TextButton
                    val result = output
                    exporting = true
                    exportNotice = null
                    scope.launch {
                        try {
                            if (exportText("kherry-translation", "txt", result)) exportNotice = WorkspaceFeedback("译文已保存。")
                        } catch (cancelled: CancellationException) {
                            throw cancelled
                        } catch (failure: Exception) {
                            exportNotice = WorkspaceFeedback(failure.message ?: "导出失败。", failed = true)
                        } finally {
                            exporting = false
                        }
                    }
                }) { Text(if (exporting) "正在保存…" else "保存译文") }
            }
            HorizontalDivider()
            Column(Modifier.weight(1f).fillMaxWidth().settingsVerticalScroll(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                val failure = translationError
                val message = when {
                    failure != null -> failure
                    stopped -> "已停止翻译。"
                    busy && output.isEmpty() -> "等待模型回复…"
                    !busy && !complete && output.isBlank() -> "没有收到译文。"
                    else -> null
                }
                message?.let {
                    Text(it, Modifier.semantics { liveRegion = LiveRegionMode.Polite },
                        color = if (failure == null) MaterialTheme.colorScheme.onSurfaceVariant else MaterialTheme.colorScheme.error)
                }
                if (output.isNotEmpty()) SelectionContainer { Text(output) }
            }
            copyNotice?.let { feedback ->
                Text(feedback.text, Modifier.semantics { liveRegion = LiveRegionMode.Polite },
                    color = if (feedback.failed) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant)
            }
            exportNotice?.let { feedback ->
                Text(feedback.text, Modifier.semantics { liveRegion = LiveRegionMode.Polite },
                    color = if (feedback.failed) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant)
            }
        } else {
            BoxWithConstraints(Modifier.weight(1f).fillMaxWidth()) {
                val short = maxHeight < 250.dp
                Column(
                    if (short) Modifier.fillMaxWidth().settingsVerticalScroll() else Modifier.fillMaxSize(),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    OutlinedTextField(
                        language, { language = it }, modifier = Modifier.fillMaxWidth(), label = { Text("目标语言") },
                        trailingIcon = {
                            IconButton(enabled = editingEnabled, onClick = { choosingLanguage = true }) {
                                StudioGlyph(StudioIcon.DOWN, "选择常用语言")
                            }
                        },
                        enabled = editingEnabled, singleLine = true,
                    )
                    OutlinedTextField(
                        source, { source = it },
                        modifier = if (short) Modifier.fillMaxWidth() else Modifier.fillMaxWidth().weight(1f),
                        label = { Text("原文") }, enabled = editingEnabled,
                        minLines = if (short) 3 else 1, maxLines = if (short) 7 else Int.MAX_VALUE,
                    )
                }
            }
            importError?.let {
                Text(it, Modifier.semantics { liveRegion = LiveRegionMode.Polite }, color = MaterialTheme.colorScheme.error)
            }
        }
        if (busy || importing) LinearProgressIndicator(Modifier.fillMaxWidth())
        if (busy) {
            TextButton(modifier = Modifier.align(Alignment.End), onClick = {
                stopped = true
                request?.cancel()
            }) { Text("停止翻译") }
        } else if (!showResult) {
            HorizontalDivider()
            FlowRow(
                Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.End),
            ) {
                TextButton(enabled = !importing && !exporting, onClick = ::importSource) {
                    Text(if (importing) "正在载入…" else "从文件载入原文")
                }
                Button(enabled = editingEnabled && !exporting && source.isNotBlank() && language.isNotBlank(), onClick = ::translate) {
                    Text("翻译")
                }
            }
        }
    }
    incoming?.let { document ->
        AlertDialog(
            onDismissRequest = { incoming = null },
            title = { Text("替换当前原文？") },
            text = { Text("将用「${document.first}」的内容替换正在编辑的原文。") },
            dismissButton = { TextButton(onClick = { incoming = null }) { Text("取消") } },
            confirmButton = {
                Button(onClick = {
                    source = document.second
                    incoming = null
                }) { Text("替换原文") }
            },
        )
    }
}

@Composable
private fun TranslationHistoryDialog(
    history: List<TranslationRecord>,
    close: () -> Unit,
    setStarred: (String, Boolean) -> Unit,
    remove: (String) -> Unit,
    load: (TranslationRecord) -> Unit,
) {
    var query by remember { mutableStateOf("") }
    var starredOnly by remember { mutableStateOf(false) }
    val term = query.trim()
    val list = rememberLazyListState()
    var hits by remember(history, term, starredOnly) { mutableStateOf<List<TranslationRecord>?>(null) }
    LaunchedEffect(history, term, starredOnly) {
        if (term.isNotEmpty() || starredOnly) hits = withContext(Dispatchers.Default) {
            history.filter { item ->
                ensureActive()
                (!starredOnly || item.starred) && (term.isEmpty() ||
                    item.source.contains(term, ignoreCase = true) || item.output.contains(term, ignoreCase = true))
            }
        }
    }
    var preview by remember { mutableStateOf<String?>(null) }
    var deleting by remember { mutableStateOf<String?>(null) }
    val entry = history.firstOrNull { it.id == preview }
    val pending = deleting
    if (pending != null) {
        ConfirmAction("删除这条翻译历史？", "删除", { deleting = null }) {
            remove(pending)
            deleting = null
            preview = null
        }
        return
    }
    AlertDialog(
        onDismissRequest = { if (entry != null) preview = null else close() },
        title = { Text(if (entry == null) "翻译历史" else "历史译文 · ${entry.language}") },
        text = {
            if (entry != null) {
                Column(Modifier.fillMaxWidth().settingsVerticalScroll(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(entry.modelLabel, Modifier.weight(1f), style = MaterialTheme.typography.labelMedium)
                        TranslationStar(entry, setStarred)
                    }
                    Text("原文", style = MaterialTheme.typography.titleSmall)
                    SelectionContainer { Text(entry.source) }
                    HorizontalDivider()
                    Text("译文", style = MaterialTheme.typography.titleSmall)
                    SelectionContainer { Text(entry.output) }
                    TextButton(onClick = { deleting = entry.id }) { Text("删除记录", color = MaterialTheme.colorScheme.error) }
                }
            } else if (history.isEmpty()) {
                Text("完成翻译后，可在这里查看原文和译文。")
            } else {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    SettingsSearchField(query, "搜索原文或译文", {
                        query = it
                        list.requestScrollToItem(0)
                    }, Modifier.fillMaxWidth())
                    FilterChip(selected = starredOnly, onClick = {
                        starredOnly = !starredOnly
                        list.requestScrollToItem(0)
                    }, label = { Text("仅看收藏") })
                    val visible = if (term.isEmpty() && !starredOnly) history else hits
                    when {
                        visible == null -> LinearProgressIndicator(Modifier.fillMaxWidth())
                        visible.isEmpty() -> Text(if (starredOnly && term.isEmpty()) "还没有收藏的翻译。" else "没有匹配的翻译记录。")
                        else -> LazyColumn(Modifier.fillMaxWidth().heightIn(max = 400.dp).settingsTouchScroll(list), state = list) {
                            items(visible, key = { it.id }) { item ->
                                ListItem(
                                    modifier = Modifier.clickable { preview = item.id },
                                    trailingContent = { TranslationStar(item, setStarred) },
                                    overlineContent = { Text(item.language + " · " + item.modelLabel, maxLines = 1, overflow = TextOverflow.Ellipsis) },
                                    headlineContent = { Text(translationExcerpt(item.source, term), maxLines = 2, overflow = TextOverflow.Ellipsis) },
                                    supportingContent = { Text(translationExcerpt(item.output, term), maxLines = 2, overflow = TextOverflow.Ellipsis) },
                                )
                            }
                        }
                    }
                }
            }
        },
        confirmButton = {
            if (entry == null) TextButton(onClick = close) { Text("关闭") }
            else TextButton(onClick = { load(entry) }) { Text("载入到翻译面板") }
        },
        dismissButton = { if (entry != null) TextButton(onClick = { preview = null }) { Text("返回历史") } },
    )
}

private fun translationExcerpt(text: String, term: String): String {
    if (term.isEmpty()) return text
    val match = text.indexOf(term, ignoreCase = true)
    if (match <= 0) return text
    val start = (match - 12).coerceAtLeast(text.lastIndexOf('\n', match - 1) + 1)
    return if (start == 0) text else "…" + text.substring(start, (match + 100).coerceAtMost(text.length))
}

@Composable
private fun TranslationStar(item: TranslationRecord, setStarred: (String, Boolean) -> Unit) {
    IconToggleButton(checked = item.starred, onCheckedChange = { setStarred(item.id, it) },
        modifier = Modifier.semantics { contentDescription = if (item.starred) "取消收藏" else "收藏翻译" }) {
        Text(if (item.starred) "★" else "☆", style = MaterialTheme.typography.titleLarge)
    }
}
