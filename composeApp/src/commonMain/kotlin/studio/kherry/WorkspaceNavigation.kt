package studio.kherry

import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.relocation.BringIntoViewRequester
import androidx.compose.foundation.relocation.bringIntoViewRequester
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlin.uuid.Uuid

@Composable
internal expect fun DetachedWorkspaceWindow(
    title: String,
    pinned: Boolean,
    close: () -> Unit,
    content: @Composable () -> Unit,
)

internal expect val canDetachWorkspaceWindow: Boolean
internal expect val supportsDesktopScale: Boolean

internal enum class CloseTabs { THIS, OTHERS, RIGHT }

@Composable
private fun TabActions(title: String, hasRight: Boolean, shortcut: Int?, onClose: (CloseTabs) -> Unit) {
    var expanded by remember { mutableStateOf(false) }
    Box {
        IconButton(onClick = { expanded = true }) {
            StudioGlyph(StudioIcon.MORE, "标签操作：$title", Modifier.size(18.dp))
        }
        DropdownMenu(expanded, onDismissRequest = { expanded = false }) {
            fun close(which: CloseTabs) {
                expanded = false
                onClose(which)
            }
            if (shortcut != null) Text("切换到此标签 · Alt + $shortcut", Modifier.padding(horizontal = 12.dp, vertical = 6.dp),
                style = MaterialTheme.typography.labelMedium)
            DropdownMenuItem(text = { Text("关闭此标签") }, onClick = { close(CloseTabs.THIS) })
            DropdownMenuItem(text = { Text("关闭其他标签") }, onClick = { close(CloseTabs.OTHERS) })
            DropdownMenuItem(text = { Text("关闭右侧标签") }, enabled = hasRight, onClick = { close(CloseTabs.RIGHT) })
        }
    }
}

@Composable
internal fun <T> WorkspaceTabs(
    tabs: List<T>,
    active: T,
    title: (T) -> String,
    pick: (T) -> Unit,
    close: (T, CloseTabs) -> Unit,
    modifier: Modifier = Modifier,
    showNumberShortcuts: Boolean = false,
) {
    BoxWithConstraints(modifier) {
        val viewportWidth = maxWidth
        val titleWidth = ((viewportWidth - 8.dp * (tabs.size - 1)) / tabs.size.coerceAtLeast(1) - 72.dp)
            .coerceIn(140.dp, 232.dp)
        Row(
            Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            tabs.forEachIndexed { index, tab ->
                key(tab) {
                    val isActive = active == tab
                    val colors = MaterialTheme.colorScheme
                    val requester = remember { BringIntoViewRequester() }
                    LaunchedEffect(isActive, viewportWidth) {
                        if (isActive) {
                            withFrameNanos { }
                            requester.bringIntoView()
                        }
                    }
                    Surface(
                        modifier = Modifier.bringIntoViewRequester(requester),
                        shape = MaterialTheme.shapes.large,
                        color = if (isActive) colors.primaryContainer else colors.surfaceContainer,
                        contentColor = if (isActive) colors.onPrimaryContainer else colors.onSurfaceVariant,
                    ) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            TextButton(
                                onClick = { pick(tab) },
                                modifier = Modifier.semantics {
                                    role = Role.Tab
                                    selected = isActive
                                },
                                colors = ButtonDefaults.textButtonColors(contentColor = LocalContentColor.current),
                            ) {
                                Text(title(tab), maxLines = 1, overflow = TextOverflow.Ellipsis,
                                    modifier = Modifier.widthIn(max = titleWidth))
                            }
                            TabActions(title(tab), hasRight = index < tabs.lastIndex, shortcut = (index + 1).takeIf { showNumberShortcuts && it <= 9 }) { close(tab, it) }
                        }
                    }
                }
            }
        }
    }
}

@Composable
internal fun <T> CompactConversationTitle(
    tabs: List<T>,
    active: T,
    title: (T) -> String,
    subtitle: String?,
    pick: (T) -> Unit,
    close: (T, CloseTabs) -> Unit,
    modifier: Modifier = Modifier,
    showNumberShortcuts: Boolean = false,
    titleLines: Int = 1,
) {
    var expanded by remember(active) { mutableStateOf(false) }
    val colors = MaterialTheme.colorScheme
    Box(modifier, contentAlignment = Alignment.CenterStart) {
        TextButton(
            onClick = { expanded = true },
            contentPadding = PaddingValues(horizontal = 4.dp, vertical = 0.dp),
            colors = ButtonDefaults.textButtonColors(contentColor = colors.onSurface),
        ) {
            Column(Modifier.weight(1f, fill = false)) {
                Text(title(active), maxLines = titleLines, overflow = TextOverflow.Ellipsis,
                    style = MaterialTheme.typography.titleMedium)
                subtitle?.let {
                    Text(it, maxLines = 1, overflow = TextOverflow.Ellipsis,
                        color = colors.onSurfaceVariant, style = MaterialTheme.typography.bodySmall)
                }
            }
            Spacer(Modifier.width(6.dp))
            StudioGlyph(StudioIcon.DOWN, "切换打开的对话", Modifier.size(16.dp))
        }
        DropdownMenu(expanded, onDismissRequest = { expanded = false }, modifier = Modifier.widthIn(min = 220.dp, max = 330.dp)) {
            tabs.forEachIndexed { index, tab ->
                val selectedTab = active == tab
                DropdownMenuItem(
                    modifier = Modifier.semantics { selected = selectedTab },
                    text = { Text(title(tab), maxLines = 1, overflow = TextOverflow.Ellipsis) },
                    leadingIcon = {
                        if (selectedTab) StudioGlyph(StudioIcon.CHECK, modifier = Modifier.size(18.dp))
                        else Spacer(Modifier.size(18.dp))
                    },
                    trailingIcon = if (tabs.size > 1) {
                        {
                            TabActions(title(tab), hasRight = index < tabs.lastIndex, shortcut = (index + 1).takeIf { showNumberShortcuts && it <= 9 }) {
                                expanded = false
                                close(tab, it)
                            }
                        }
                    } else null,
                    onClick = {
                        expanded = false
                        pick(tab)
                    },
                )
            }
        }
    }
}

@Composable
internal fun MiniAppsDialog(
    entries: List<LibraryItem>,
    save: (LibraryItem) -> Unit,
    delete: (LibraryItem) -> Unit,
    openLocal: suspend (LibraryItem) -> String,
    close: () -> Unit,
) {
    var editing by remember { mutableStateOf<LibraryItem?>(null) }
    var deletion by remember { mutableStateOf<LibraryItem?>(null) }
    var error by remember { mutableStateOf<String?>(null) }
    var page by remember { mutableStateOf<Pair<String, String>?>(null) }
    val scope = rememberCoroutineScope()
    var busy by remember { mutableStateOf(false) }

    fun run(action: suspend () -> Unit) {
        busy = true
        error = null
        scope.launch {
            try {
                action()
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (failure: Exception) {
                error = failure.message ?: "网页应用操作失败。"
            } finally {
                busy = false
            }
        }
    }
    val removable = deletion
    val draft = editing
    val opening = page
    when {
        opening != null -> MiniAppWindow(opening.first, opening.second) { page = null }
        removable != null -> ConfirmAction("删除「${removable.title}」？", "删除", { deletion = null }) {
            delete(removable)
            deletion = null
        }
        draft != null -> {
            val address = if (draft.isLocalMiniApp) null else publicWebUrl(draft.body)
            val invalidAddress = !draft.isLocalMiniApp && draft.body.isNotBlank() && address == null
            AlertDialog(
                onDismissRequest = { editing = null },
                title = { Text("编辑网页应用") },
                text = {
                    Column {
                        OutlinedTextField(draft.title, { editing = draft.copy(title = it) },
                            Modifier.fillMaxWidth(), label = { Text("名称") }, singleLine = true)
                        if (!draft.isLocalMiniApp) {
                            OutlinedTextField(draft.body, { editing = draft.copy(body = it) },
                                Modifier.fillMaxWidth(), label = { Text("HTTPS 地址") }, singleLine = true,
                                isError = invalidAddress,
                                supportingText = if (invalidAddress) {
                                    { Text("请输入有效的 HTTPS 网址（以 https:// 开头）。") }
                                } else null)
                        } else {
                            Text("单文件 HTML 应用。外部资源受浏览器的页面策略限制。")
                        }
                    }
                },
                confirmButton = {
                    TextButton(enabled = (address != null || draft.isLocalMiniApp) && draft.title.isNotBlank(), onClick = {
                        save(draft.copy(title = draft.title.trim(), body = address?.toString() ?: draft.body))
                        editing = null
                    }) { Text("保存") }
                },
                dismissButton = { TextButton(onClick = { editing = null }) { Text("取消") } },
            )
        }
        else -> AlertDialog(
            onDismissRequest = close,
            title = { Text("网页应用") },
            text = {
                Column(
                    Modifier.fillMaxWidth().settingsVerticalScroll(),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    if (entries.isEmpty()) Text("暂无网页应用", style = MaterialTheme.typography.titleMedium)
                    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        OutlinedButton(modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp), enabled = !busy, onClick = {
                            editing = LibraryItem(Uuid.random().toString(), LibraryKind.MINI_APP, "", "")
                        }) { Text("添加网址") }
                        OutlinedButton(modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp), enabled = !busy, onClick = {
                            run {
                                val (name, html) = pickTextFile("html", "htm") ?: return@run
                                require(html.isNotBlank()) { "HTML 文件为空。" }
                                editing = LibraryItem(Uuid.random().toString(), LibraryKind.MINI_APP, name, html, "LOCAL_HTML")
                            }
                        }) { Text("导入单文件 HTML") }
                    }
                    if (busy) LinearProgressIndicator(Modifier.fillMaxWidth())
                    error?.let { Text(it, color = MaterialTheme.colorScheme.error) }
                    entries.forEach { entry ->
                        Text(entry.title, style = MaterialTheme.typography.titleSmall)
                        Text(if (entry.isLocalMiniApp) "本地 HTML" else entry.body,
                            style = MaterialTheme.typography.bodySmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        FlowRow {
                            TextButton(enabled = !busy, onClick = {
                                run {
                                    val address = if (entry.isLocalMiniApp) openLocal(entry)
                                        else requireNotNull(publicWebUrl(entry.body)) { "网页应用地址无效。" }.toString()
                                    page = entry.title to address
                                }
                            }) { Text("打开") }
                            TextButton(onClick = { editing = entry }) { Text("编辑") }
                            TextButton(onClick = { deletion = entry }) { Text("删除") }
                        }
                        HorizontalDivider()
                    }
                }
            },
            confirmButton = { TextButton(onClick = close) { Text("完成") } },
        )
    }
}

@Composable
internal fun QuickChatForm(
    provider: ProviderProfile,
    key: String,
    requestMode: ModelRequestMode,
    accept: (String, String) -> Unit,
    close: (() -> Unit)? = null,
) {
    var prompt by remember { mutableStateOf("") }
    var reply by remember { mutableStateOf("") }
    var error by remember { mutableStateOf<String?>(null) }
    var request by remember { mutableStateOf<Job?>(null) }
    val busy = request != null
    var stopped by remember { mutableStateOf(false) }
    var lastPrompt by remember { mutableStateOf("") }
    var answerModel by remember { mutableStateOf("") }
    var clipboard by remember { mutableStateOf("") }
    var clipboardLimited by remember { mutableStateOf(false) }
    var clipboardError by remember { mutableStateOf<String?>(null) }
    var showingAnswer by remember { mutableStateOf(false) }
    var action by remember { mutableStateOf("回答") }
    val scope = rememberCoroutineScope()
    val submit: @Composable () -> Unit = {
        Button(enabled = !busy && (prompt.isNotBlank() || clipboard.isNotBlank()), onClick = {
            if (request != null) return@Button
            val instruction = if (clipboard.isBlank()) prompt.trim() else {
                listOf("$action 以下文字。", prompt.trim(), clipboard).filter { it.isNotBlank() }.joinToString("\n\n")
            }
            lastPrompt = instruction
            answerModel = "${provider.name} · ${provider.model}"
            reply = ""
            error = null
            stopped = false
            clipboardError = null
            showingAnswer = true
            val job = scope.launch(start = CoroutineStart.LAZY) {
                try {
                    streamReply(provider, key, listOf(Message("user", instruction)), requestMode = requestMode) { reply += it }
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (failure: Exception) {
                    error = failure.message ?: "请求失败。"
                } finally {
                    request = null
                }
            }
            request = job
            job.start()
        }) { Text("提问") }
    }
    val fields: @Composable () -> Unit = {
        Column(
            Modifier.fillMaxWidth().settingsVerticalScroll(enabled = close == null),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Text("${provider.name} · ${provider.model}", style = MaterialTheme.typography.bodySmall)
            OutlinedTextField(prompt, { prompt = it }, Modifier.fillMaxWidth(), label = { Text("问题") },
                enabled = !busy, minLines = 2, maxLines = 7)
            Row(
                Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                FlowRow(Modifier.weight(1f), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    TextButton(enabled = !busy, onClick = {
                        val text = clipboardText()
                        if (text.isNullOrBlank()) clipboardError = "剪贴板没有文字。" else {
                            clipboard = text.take(100_000)
                            clipboardLimited = text.length > clipboard.length
                            clipboardError = null
                        }
                    }) { Text("使用剪贴板") }
                    if (clipboard.isNotBlank()) {
                        TextButton(enabled = !busy, onClick = {
                            clipboard = ""
                            clipboardLimited = false
                            clipboardError = null
                        }) { Text("移除剪贴板文字") }
                    }
                }
                if (close == null) submit()
            }
            if (clipboard.isNotBlank()) {
                Surface(
                    modifier = Modifier.fillMaxWidth(),
                    shape = MaterialTheme.shapes.medium,
                    color = MaterialTheme.colorScheme.surfaceContainerLow,
                ) {
                    Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        Text(if (clipboardLimited) "剪贴板 · 仅附加前 100,000 个字符" else "剪贴板 · ${clipboard.length} 个字符",
                            Modifier.semantics { liveRegion = LiveRegionMode.Polite }, style = MaterialTheme.typography.labelMedium)
                        Text(clipboard, maxLines = 3, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.bodySmall)
                    }
                }
                FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    listOf("回答", "总结", "解释", "改写").forEach { operation ->
                        FilterChip(selected = action == operation, enabled = !busy,
                            onClick = { action = operation }, label = { Text(operation) })
                    }
                }
            }
            clipboardError?.let {
                Text(it, Modifier.semantics { liveRegion = LiveRegionMode.Polite }, color = MaterialTheme.colorScheme.error)
            }
            if (reply.isNotEmpty()) TextButton(onClick = { showingAnswer = true }) { Text("查看上次回答") }
        }
    }
    val answer: @Composable () -> Unit = {
        Column(Modifier.fillMaxWidth().heightIn(max = 520.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Column {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text(lastPrompt, style = MaterialTheme.typography.titleSmall, maxLines = 1,
                            overflow = TextOverflow.Ellipsis)
                        Text(answerModel, style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                    TextButton(enabled = !busy, onClick = { showingAnswer = false }) { Text("编辑问题") }
                }
                HorizontalDivider()
                if (busy) LinearProgressIndicator(Modifier.fillMaxWidth())
            }
            Column(
                Modifier.weight(1f).fillMaxWidth().settingsVerticalScroll(enabled = close == null),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                error?.let {
                    Text(it, Modifier.semantics { liveRegion = LiveRegionMode.Polite }, color = MaterialTheme.colorScheme.error)
                }
                if (stopped) Text("已停止生成。", Modifier.semantics { liveRegion = LiveRegionMode.Polite },
                    color = MaterialTheme.colorScheme.onSurfaceVariant)
                if (reply.isNotEmpty()) SelectionContainer { RichMarkdown(reply) }
                if (reply.isEmpty() && !busy && !stopped && error == null) Text("没有收到回答。")
            }
            if (busy) {
                TextButton(modifier = Modifier.align(Alignment.End), onClick = {
                    stopped = true
                    request?.cancel()
                }) { Text("停止生成") }
            } else if (reply.isNotEmpty() && !stopped && error == null) {
                FilledTonalButton(modifier = Modifier.align(Alignment.End), onClick = { accept(lastPrompt, reply) }) { Text("存为新对话") }
            }
        }
    }
    if (close == null) {
        if (showingAnswer) answer() else fields()
    } else {
        AlertDialog(
            onDismissRequest = close,
            title = { Text("快速问答") },
            text = { if (showingAnswer) answer() else fields() },
            confirmButton = { if (!showingAnswer) submit() },
            dismissButton = { TextButton(onClick = close) { Text("关闭") } },
        )
    }
}
