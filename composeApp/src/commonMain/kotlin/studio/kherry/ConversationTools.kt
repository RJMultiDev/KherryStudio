package studio.kherry

import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.input.key.*
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import kotlinx.coroutines.Job
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch

@Composable
internal fun QuickPhrasePicker(library: List<LibraryItem>, close: () -> Unit, insert: (LibraryItem) -> Unit, manage: (Boolean) -> Unit) {
    var query by remember { mutableStateOf("") }
    val phrases = library.filter { it.kind == LibraryKind.PROMPT && it.body.isNotBlank() }.sortedBy { it.title }
    val term = query.trim()
    val matches = phrases.filter { it.title.contains(term, true) || it.body.contains(term, true) }
    val list = rememberLazyListState()
    AlertDialog(onDismissRequest = close, title = { Text("快捷短语") },
        text = {
            if (phrases.isEmpty()) Text("保存常用提示词后，即可在光标处插入。")
            else Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                val focus = remember { FocusRequester() }
                LaunchedEffect(Unit) { focus.requestFocus() }
                OutlinedTextField(query, { query = it; list.requestScrollToItem(0) },
                    Modifier.fillMaxWidth().focusRequester(focus), singleLine = true, label = { Text("搜索标题或正文") },
                    trailingIcon = if (query.isEmpty()) null else {
                        { IconButton(onClick = { query = ""; list.requestScrollToItem(0) }) { StudioGlyph(StudioIcon.CLOSE, "清除搜索") } }
                    })
                if (matches.isEmpty()) Text("没有匹配的快捷短语", style = MaterialTheme.typography.bodyMedium)
                LazyColumn(Modifier.heightIn(max = 300.dp).settingsTouchScroll(list), state = list) {
                    items(matches, key = { it.id }) { phrase ->
                        DropdownMenuItem(text = {
                            Column {
                                Text(phrase.title, maxLines = 1, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.titleSmall)
                                Text(phrase.body, maxLines = 2, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.bodySmall)
                            }
                        }, onClick = { insert(phrase) })
                    }
                }
            }
        },
        confirmButton = { TextButton(onClick = { manage(phrases.isEmpty()) }) { Text(if (phrases.isEmpty()) "新建提示词" else "管理提示词") } },
        dismissButton = { TextButton(onClick = close) { Text("关闭") } })
}

internal data class ChatSearchHit(val index: Int, val excerpt: String)

internal enum class ChatSearchScope(val label: String, val role: String?) {
    ALL("全部", null),
    USER("我的消息", "user"),
    ASSISTANT("助手回复", "assistant"),
}

internal fun findChatMessages(
    messages: List<Message>,
    query: String,
    streaming: Boolean,
    scope: ChatSearchScope = ChatSearchScope.ALL,
): List<ChatSearchHit> {
    val term = query.trim()
    if (term.isEmpty()) return emptyList()
    return messages.mapIndexedNotNull { index, message ->
        if (scope.role != null && message.role != scope.role) return@mapIndexedNotNull null
        if (streaming && index == messages.lastIndex && message.incomplete) return@mapIndexedNotNull null
        for (field in sequenceOf(message.content) + message.images.asSequence().map { it.name }) {
            val start = field.indexOf(term, ignoreCase = true)
            if (start >= 0) {
                val from = (start - 12).coerceAtLeast(0)
                val to = (start + term.length.coerceAtMost(80) + 24).coerceAtMost(field.length)
                val snippet = field.substring(from, to).replace('\n', ' ')
                return@mapIndexedNotNull ChatSearchHit(index,
                    (if (from > 0) "…" else "") + snippet + (if (to < field.length) "…" else ""))
            }
        }
        null
    }
}

@Composable
internal fun ConversationFindBar(chat: Conversation, locate: (Int?) -> Unit, close: () -> Unit) {
    var query by remember { mutableStateOf("") }
    var scope by remember { mutableStateOf(ChatSearchScope.ALL) }
    var cursor by remember(query, scope) { mutableIntStateOf(0) }
    val hits by remember(chat) { derivedStateOf { findChatMessages(chat.messages, query, chat.request != null, scope) } }
    val current = cursor.coerceIn(0, hits.lastIndex.coerceAtLeast(0))
    val hit = hits.getOrNull(current)
    LaunchedEffect(query, scope, hit?.index) { locate(hit?.index) }
    val focus = remember { FocusRequester() }
    LaunchedEffect(Unit) { focus.requestFocus() }
    fun move(step: Int) {
        if (hits.isEmpty()) return
        cursor = (current + step + hits.size) % hits.size
        if (cursor == current) locate(hit?.index)
    }

    Column(Modifier.fillMaxWidth().padding(horizontal = 12.dp).onPreviewKeyEvent { event ->
        when (event.key) {
            Key.Escape -> { if (event.type == KeyEventType.KeyDown) close(); true }
            else -> false
        }
    }) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            OutlinedTextField(query, { query = it }, Modifier.weight(1f).focusRequester(focus)
                .onPreviewKeyEvent { event ->
                    if (event.key != Key.Enter && event.key != Key.NumPadEnter) false
                    else {
                        if (event.type == KeyEventType.KeyDown) move(if (event.isShiftPressed) -1 else 1)
                        true
                    }
                }, singleLine = true, label = { Text("查找消息") })
            IconButton(onClick = { move(-1) }, enabled = hits.isNotEmpty()) { StudioGlyph(StudioIcon.BACK, "上一条匹配消息") }
            IconButton(onClick = { move(1) }, enabled = hits.isNotEmpty()) { StudioGlyph(StudioIcon.NEXT, "下一条匹配消息") }
            IconButton(onClick = close) { StudioGlyph(StudioIcon.CLOSE, "关闭查找") }
        }
        FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            ChatSearchScope.entries.forEach { option ->
                FilterChip(selected = scope == option, onClick = { scope = option }, label = { Text(option.label) })
            }
        }
        if (query.isNotBlank()) Text(
            if (hit == null) "没有匹配的消息" else "第 ${current + 1} / ${hits.size} 条 · ${hit.excerpt}",
            Modifier.padding(vertical = 4.dp).semantics { liveRegion = LiveRegionMode.Polite },
            maxLines = 1, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.bodySmall)
    }
}

@Composable
internal fun QuoteReplyDialog(source: String, close: () -> Unit, insert: (String) -> Unit) {
    var preview by remember(source) { mutableStateOf(TextFieldValue(source)) }
    var selectionBeforeBlur by remember(source) { mutableStateOf<TextRange?>(null) }
    fun selectedExcerpt(): String? {
        val selection = selectionBeforeBlur ?: preview.selection
        return source.substring(selection.min, selection.max).takeIf { it.isNotBlank() }
    }
    AlertDialog(
        onDismissRequest = close,
        title = { Text("引用到草稿") },
        text = {
            OutlinedTextField(
                value = preview,
                onValueChange = { preview = preview.copy(selection = it.selection) },
                readOnly = true,
                modifier = Modifier.fillMaxWidth()
                    .onFocusChanged { if (it.isFocused) selectionBeforeBlur = null }
                    .onPreviewKeyEvent { event ->
                        if (event.type == KeyEventType.KeyDown) {
                            selectionBeforeBlur = preview.selection.takeIf { event.key == Key.Tab }
                        }
                        false
                    }
                    .pointerInput(source) {
                        awaitEachGesture {
                            awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial)
                            selectionBeforeBlur = null
                        }
                    },
                label = { Text("Markdown 原文") },
                minLines = 4,
                maxLines = 8,
            )
        },
        confirmButton = {
            FlowRow(horizontalArrangement = Arrangement.End) {
                TextButton(onClick = { insert(source) }) { Text("引用全文") }
                TextButton(
                    onClick = { selectedExcerpt()?.let(insert) },
                    enabled = selectedExcerpt() != null,
                    modifier = Modifier.pointerInput(source) {
                        awaitEachGesture {
                            // Read-only text selection can be cleared when the button takes focus.
                            awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial)
                            if (selectionBeforeBlur == null) selectionBeforeBlur = preview.selection
                        }
                    },
                ) { Text("引用所选") }
            }
        },
        dismissButton = { TextButton(onClick = close) { Text("取消") } },
    )
}

@Composable
internal fun EditTextDialog(
    title: String,
    initial: String,
    lines: Int = 1,
    close: () -> Unit,
    hint: String? = null,
    extraAction: (@Composable (String) -> Unit)? = null,
    saveLabel: String = "保存",
    save: (String) -> Unit,
) {
    var text by remember { mutableStateOf(initial) }
    AlertDialog(
        onDismissRequest = close,
        title = { Text(title) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(text, { text = it }, modifier = Modifier.fillMaxWidth(),
                    supportingText = hint?.let { { Text(it) } },
                    singleLine = lines == 1, minLines = lines, maxLines = if (lines == 1) 1 else lines + 3)
                extraAction?.invoke(text)
            }
        },
        confirmButton = { TextButton(onClick = { save(if (lines == 1) text.trim() else text) }, enabled = text.isNotBlank()) { Text(saveLabel) } },
        dismissButton = { TextButton(onClick = close) { Text("取消") } },
    )
}

@Composable
internal fun ChatModelPicker(
    provider: ProviderProfile,
    profiles: List<ProviderProfile>,
    pick: (Int, String) -> Unit,
    togglePin: (Int, String) -> Unit,
    manage: () -> Unit,
    close: () -> Unit,
    openPreset: (() -> Unit)?,
) {
    var query by remember { mutableStateOf("") }
    var pinnedOnly by remember { mutableStateOf(false) }
    val modelList = rememberLazyListState()
    val filterModels: (String) -> Unit = {
        query = it
        modelList.requestScrollToItem(0)
    }
    AlertDialog(
        onDismissRequest = close,
        title = { Text("选择模型") },
        text = {
            if (openPreset != null) {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("${provider.name} · ${provider.model}", style = MaterialTheme.typography.titleSmall)
                    Text("此对话的模型由对话预设选择。")
                    OutlinedButton(onClick = openPreset) { Text("查看对话预设") }
                }
            } else {
                Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(
                        query, filterModels, modifier = Modifier.fillMaxWidth(),
                        label = { Text("搜索供应商或模型") }, singleLine = true,
                        leadingIcon = { StudioGlyph(StudioIcon.SEARCH, modifier = Modifier.size(18.dp)) },
                        trailingIcon = if (query.isNotEmpty()) {
                            { IconButton(onClick = { filterModels("") }) { StudioGlyph(StudioIcon.CLOSE, "清除搜索") } }
                        } else null,
                    )
                    if (pinnedOnly || profiles.any { it.pinnedModels.isNotEmpty() }) {
                        FilterChip(
                            selected = pinnedOnly,
                            onClick = {
                                pinnedOnly = !pinnedOnly
                                modelList.requestScrollToItem(0)
                            },
                            label = { Text("只看置顶") },
                        )
                    }
                    val search = query.trim()
                    val groups = profiles.sortedByDescending { it.id == provider.id }.mapNotNull { profile ->
                        val models = profile.modelPickerIds(pinnedOnly).filter {
                            profile.name.contains(search, true) || it.contains(search, true)
                        }
                        models.takeIf { it.isNotEmpty() }?.let { profile to it }
                    }
                    LazyColumn(Modifier.fillMaxWidth().height(296.dp), state = modelList) {
                        if (groups.isEmpty()) item {
                            Text(if (pinnedOnly) "没有匹配的置顶模型" else "没有匹配的模型", Modifier.padding(12.dp))
                        }
                        groups.forEach { (profile, models) ->
                            item(key = "provider:${profile.id}") {
                                Text(
                                    profile.name,
                                    Modifier.padding(start = 12.dp, top = 12.dp, bottom = 4.dp).semantics { heading() },
                                    style = MaterialTheme.typography.labelLarge,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                            items(models, key = { "${profile.id}:$it" }) { model ->
                                val checked = profile.id == provider.id && model == provider.model
                                ModelPickerItem(model, checked, model in profile.pinnedModels, { togglePin(profile.id, model) }) {
                                    pick(profile.id, model)
                                }
                            }
                        }
                    }
                }
            }
        },
        confirmButton = { TextButton(onClick = manage) { Text("管理供应商") } },
        dismissButton = { TextButton(onClick = close) { Text("关闭") } },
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
    requestMode: ModelRequestMode,
    adopt: (Message) -> Unit,
    close: () -> Unit,
) {
    val choices = remember(providers) {
        providers.flatMap { provider ->
            provider.modelIds().map { ModelChoice(provider, it) }
        }
    }
    val picked = remember { mutableStateListOf<ModelChoice>() }
    val results = remember { mutableStateMapOf<ModelChoice, ComparisonResult>() }
    var comparison by remember { mutableStateOf<Job?>(null) }
    var busy by remember { mutableStateOf(false) }
    var filter by remember { mutableStateOf("") }
    val scope = rememberCoroutineScope()

    fun startComparison() {
        if (busy) return
        val selected = picked.toList()
        selected.forEach { results[it] = ComparisonResult() }
        busy = true
        comparison = scope.launch {
            try {
                coroutineScope {
                    selected.forEach { choice ->
                        launch {
                            val buffer = StringBuilder()
                            try {
                                val config = choice.provider.copy(model = choice.model)
                                streamReply(config, keys[config.id].orEmpty(), history, requestMode = requestMode) {
                                    buffer.append(it)
                                    results[choice] = ComparisonResult(buffer.toString())
                                }
                                check(buffer.isNotBlank()) { "服务未返回文本回复。" }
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
                selected.forEach { choice ->
                    val latest = results.getValue(choice)
                    if (!latest.done) results[choice] = latest.copy(done = true, error = "已停止生成。")
                }
                busy = false
            }
        }
    }

    if (results.isNotEmpty()) {
        ComparisonResultsDialog(picked, results, busy, stop = { comparison?.cancel() },
            reselect = { results.clear() }, adopt = adopt, close = close)
        return
    }

    AlertDialog(
        onDismissRequest = close,
        title = { Text("多模型对比") },
        text = {
            Column(Modifier.fillMaxWidth()) {
                OutlinedTextField(
                    filter, { filter = it }, modifier = Modifier.fillMaxWidth(),
                    label = { Text("查找模型") }, singleLine = true,
                )
                Spacer(Modifier.height(8.dp))
                LazyColumn(Modifier.heightIn(max = 410.dp)) {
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
                            Checkbox(checked = selected, enabled = enabled, onCheckedChange = null)
                            Text(choice.label, style = MaterialTheme.typography.bodyMedium)
                        }
                    }
                }
            }
        },
        confirmButton = {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("已选 ${picked.size}/4", Modifier.semantics { liveRegion = LiveRegionMode.Polite },
                    style = MaterialTheme.typography.labelMedium)
                Button(enabled = picked.size in 2..4, onClick = ::startComparison) { Text("开始对比") }
            }
        },
        dismissButton = { TextButton(onClick = close) { Text("关闭") } },
    )
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun ComparisonResultsDialog(
    models: List<ModelChoice>,
    results: Map<ModelChoice, ComparisonResult>,
    busy: Boolean,
    stop: () -> Unit,
    reselect: () -> Unit,
    adopt: (Message) -> Unit,
    close: () -> Unit,
) {
    var selectedIndex by remember { mutableIntStateOf(0) }
    Dialog(onDismissRequest = close, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Box(
            Modifier.fillMaxSize().safeDrawingPadding().imePadding().padding(8.dp),
            contentAlignment = Alignment.Center,
        ) {
            Surface(
                Modifier.widthIn(max = 920.dp).fillMaxWidth().heightIn(max = 690.dp).fillMaxHeight(),
                shape = MaterialTheme.shapes.extraLarge,
                color = MaterialTheme.colorScheme.surfaceContainer,
            ) {
                Column(Modifier.fillMaxSize().padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Row(
                        Modifier.fillMaxWidth().padding(start = 8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text("多模型对比", Modifier.weight(1f).semantics { heading() },
                            style = MaterialTheme.typography.titleLarge)
                        if (busy) TextButton(onClick = stop) { Text("停止生成") }
                        else TextButton(onClick = reselect) { Text("重新选模型") }
                        IconButton(onClick = close) { StudioGlyph(StudioIcon.CLOSE, "关闭对比结果") }
                    }
                    BoxWithConstraints(Modifier.weight(1f).fillMaxWidth()) {
                        if (maxWidth >= 640.dp) {
                            Column(Modifier.fillMaxSize(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                models.chunked(2).forEach { pair ->
                                    Row(Modifier.weight(1f), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                        pair.forEach { choice ->
                                            ComparisonAnswer(choice, results.getValue(choice), adopt,
                                                Modifier.weight(1f).fillMaxHeight())
                                        }
                                    }
                                }
                            }
                        } else {
                            Column(Modifier.fillMaxSize(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                PrimaryScrollableTabRow(
                                    selectedTabIndex = selectedIndex,
                                    edgePadding = 0.dp,
                                    containerColor = MaterialTheme.colorScheme.surfaceContainer,
                                ) {
                                    models.forEachIndexed { index, choice ->
                                        val repeats = models.count { it.model == choice.model } > 1
                                        Tab(
                                            selected = index == selectedIndex,
                                            onClick = { selectedIndex = index },
                                            text = {
                                                Text(
                                                    if (repeats) choice.label else choice.model,
                                                    modifier = Modifier.widthIn(max = 144.dp),
                                                    overflow = TextOverflow.Ellipsis,
                                                    maxLines = 1,
                                                )
                                            },
                                        )
                                    }
                                }
                                val choice = models[selectedIndex]
                                key(choice) {
                                    ComparisonAnswer(choice, results.getValue(choice), adopt, Modifier.fillMaxSize())
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun ComparisonAnswer(
    choice: ModelChoice,
    result: ComparisonResult,
    adopt: (Message) -> Unit,
    modifier: Modifier,
) {
    Surface(modifier, shape = MaterialTheme.shapes.large, color = MaterialTheme.colorScheme.surface) {
        Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(choice.label, Modifier.semantics { heading() }, style = MaterialTheme.typography.titleMedium,
                maxLines = 2, overflow = TextOverflow.Ellipsis)
            HorizontalDivider()
            Column(
                Modifier.weight(1f).fillMaxWidth().verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                if (result.text.isNotEmpty()) RichMarkdown(result.text)
                if (!result.done) Text("正在生成…", style = MaterialTheme.typography.bodySmall)
                result.error?.let { Text(it, color = MaterialTheme.colorScheme.error) }
            }
            FilledTonalButton(
                modifier = Modifier.align(Alignment.End),
                enabled = result.done && result.error == null,
                onClick = { adopt(Message("assistant", result.text, modelLabel = choice.label)) },
            ) { Text("采用此回复") }
        }
    }
}
