package studio.kherry

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.scrollBy
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.snapshots.Snapshot
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.input.nestedscroll.NestedScrollConnection
import androidx.compose.ui.input.nestedscroll.NestedScrollSource
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.key.*
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.foundation.focusable
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.Velocity
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.conflate
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlin.time.Clock
import kotlin.uuid.Uuid

internal class Conversation(saved: SavedConversation) {
    val id = saved.id
    val createdAt = saved.createdAt
    var archivedAt by mutableStateOf(saved.archivedAt)
    val canArchive get() = archivedAt == null && !pinned && request == null
    var lastActivityAt by mutableStateOf(saved.lastActivityAt ?: createdAt)
        private set
    val messages = mutableStateListOf<Message>().apply { addAll(saved.messages) }
    var title by mutableStateOf(saved.title)
    private data class InputHistory(val original: TextFieldValue, val images: List<ChatImage>, val entries: List<String>, val index: Int)
    private var inputHistory by mutableStateOf<InputHistory?>(null)
    private var fieldValue by mutableStateOf(TextFieldValue(saved.draft, TextRange(saved.draft.length)))
    var draftField: TextFieldValue
        get() = fieldValue
        set(value) {
            if (fieldValue.text != value.text || value.composition != null) inputHistory = null
            fieldValue = value
        }
    var draft: String
        get() = draftField.text
        set(value) {
            if (value != draft) draftField = TextFieldValue(value, TextRange(value.length))
        }
    private var fieldImages by mutableStateOf(saved.draftImages)
    var draftImages: List<ChatImage>
        get() = fieldImages
        set(value) {
            inputHistory = null
            fieldImages = value
        }
    val draftImagesForAppend get() = inputHistory?.images ?: draftImages

    fun addDraftImages(images: List<ChatImage>) {
        if (images.isEmpty()) return
        val updated = draftImagesForAppend.appendChatImages(images)
        restoreInputDraft()
        draftImages = updated
    }

    val browsingInputs get() = inputHistory != null
    val hasOlderInput get() = inputHistory?.let { it.index < it.entries.lastIndex } ?: messages.any { it.recallableInput }
    val inputHistoryLabel get() = inputHistory?.let { "输入历史 · ${it.index + 1}/${it.entries.size}" }.orEmpty()
    private val Message.recallableInput get() = role == "user" && images.isEmpty() && content.isNotBlank() && !incomplete

    fun useHistoryAsDraft() {
        inputHistory = null
    }

    fun restoreInputDraft() {
        val previous = inputHistory ?: return
        inputHistory = null
        fieldValue = previous.original
        fieldImages = previous.images
    }

    fun navigateInputHistory(older: Boolean): Boolean {
        if (draftField.composition != null) return false
        val current = inputHistory ?: run {
            if (!older) return false
            val entries = messages.asReversed().asSequence().filter { it.recallableInput }
                .map { it.content }.distinct().take(20).toList()
            if (entries.isEmpty()) return false
            InputHistory(draftField, draftImages, entries, -1)
        }
        val next = current.index + if (older) 1 else -1
        if (next < 0) {
            restoreInputDraft()
        } else if (next in current.entries.indices) {
            inputHistory = current.copy(index = next)
            val text = current.entries[next]
            fieldValue = TextFieldValue(text, TextRange(text.length))
            fieldImages = emptyList()
        } else return false
        return true
    }

    fun handleHistoryArrow(older: Boolean): Boolean {
        val selection = draftField.selection
        if (!selection.collapsed) return false
        val atBoundary = if (older) selection.start == 0 || (browsingInputs && selection.start == draft.length)
            else selection.end == draft.length
        return atBoundary && navigateInputHistory(older)
    }

    var pinned by mutableStateOf(saved.pinned)
    var presetId by mutableStateOf(saved.presetId)
    var request by mutableStateOf<Job?>(null)
    var requestModelLabel by mutableStateOf<String?>(null)
    var error by mutableStateOf<String?>(null)
    val readingPosition by lazy { ChatReadingPosition() }
    private var previousReplyBeingReplaced by mutableStateOf<Message?>(null)

    fun insertDraftText(original: TextFieldValue, text: String): Boolean {
        if (original.text != draft || original.composition != null || draftField.composition != null || text.isBlank()) return false
        val start = original.selection.min
        draftField = TextFieldValue(draft.replaceRange(start, original.selection.max, text), TextRange(start + text.length))
        return true
    }

    fun quoteMessage(index: Int, expected: Message, excerpt: String): Boolean {
        if (messages.getOrNull(index) !== expected || expected.role != "assistant" || expected.incomplete ||
            excerpt.isBlank() || !expected.content.contains(excerpt) || draftField.composition != null) return false
        restoreInputDraft()
        val quoted = excerpt.lineSequence().joinToString("\n") { line ->
            if (line.isEmpty()) ">" else "> $line"
        }
        val separator = when {
            draft.isEmpty() || draft.endsWith("\n\n") -> ""
            draft.endsWith('\n') -> "\n"
            else -> "\n\n"
        }
        draft = "$draft$separator$quoted\n\n"
        return true
    }

    fun handleComposerEnter(shortcut: SendShortcut, ctrl: Boolean, meta: Boolean, shift: Boolean, alt: Boolean, send: () -> Unit): Boolean {
        if (draftField.composition != null || request != null) return false
        if (shortcut == SendShortcut.ENTER && shift && !ctrl && !meta && !alt) {
            val start = draftField.selection.min
            draftField = TextFieldValue(draft.replaceRange(start, draftField.selection.max, "\n"), TextRange(start + 1))
            return true
        }
        if ((draft.isBlank() && draftImages.isEmpty()) || !shortcut.matches(ctrl, meta, shift, alt)) return false
        send()
        return true
    }

    fun draftMessage(): Message? {
        if (draft.isBlank() && draftImages.isEmpty()) return null
        val prompt = draft.ifBlank { if (draftImages.size == 1) "请分析这张图片。" else "请分析这些图片。" }
        return Message("user", prompt, images = draftImages)
    }

    val canRetryLast: Boolean
        get() = when (messages.lastOrNull()?.role) {
            "user" -> true
            "assistant" -> messages.getOrNull(messages.lastIndex - 1)?.role == "user"
            else -> false
        }

    fun replyBranchHistory(index: Int, expected: Message): List<Message>? {
        val history = messages.toList()
        if (index >= history.lastIndex || history.getOrNull(index) !== expected ||
            expected.role != "user" || expected.incomplete || (expected.content.isBlank() && expected.images.isEmpty())
        ) return null
        return history.subList(0, index + 1)
    }

    fun editMessage(index: Int, expected: Message, text: String): Boolean {
        if (request != null || messages.getOrNull(index) !== expected || expected.incomplete || text.isBlank()) return false
        if (expected.role != "user" && (expected.role != "assistant" || expected.content.isBlank())) return false
        if (text != expected.content) {
            if (expected.role == "user") restoreInputDraft()
            messages[index] = expected.copy(content = text, edited = true)
        }
        return true
    }

    fun deleteMessage(index: Int, expected: Message): Boolean {
        if (request != null || messages.getOrNull(index) !== expected ||
            (expected.role != "user" && expected.role != "assistant")) return false
        if (expected.role == "user") restoreInputDraft()
        messages.removeAt(index)
        if (index == messages.size) error = null
        return true
    }

    fun toggleContextBreak() {
        if (messages.isEmpty() || request != null) return
        if (messages.last() == contextBreak) messages.removeAt(messages.lastIndex)
        else messages.add(contextBreak)
    }

    private fun recordActivity() {
        val now = Clock.System.now().toEpochMilliseconds()
        lastActivityAt = maxOf(now, lastActivityAt ?: now)
    }

    fun commitDraft(message: Message) {
        if (messages.isEmpty() && title == "新对话") {
            title = message.content.lineSequence().firstOrNull { it.isNotBlank() }
                ?.trim()?.take(32)?.dropLastWhile { it.isHighSurrogate() } ?: title
        }
        messages.add(message)
        recordActivity()
        draft = ""
        draftImages = emptyList()
    }

    fun searchMatch(query: String): ConversationSearchMatch? {
        val term = query.trim()
        if (term.isEmpty() || title.contains(term, ignoreCase = true)) return ConversationSearchMatch("")
        fun excerpt(field: String): String? {
            val match = field.indexOf(term, ignoreCase = true)
            if (match < 0) return null
            val start = (match - 14).coerceAtLeast(0)
            val end = (match + term.length + 40).coerceAtMost(field.length)
            return buildString {
                if (start > 0) append('…')
                append(field.substring(start, end).replace('\n', ' '))
                if (end < field.length) append('…')
            }
        }
        (sequenceOf(draft) + draftImages.asSequence().map { it.name }).firstNotNullOfOrNull(::excerpt)?.let {
            return ConversationSearchMatch(it)
        }
        for (index in messages.indices.reversed()) {
            val message = messages[index]
            val snippet = (sequenceOf(message.content) + message.images.asSequence().map { it.name })
                .firstNotNullOfOrNull(::excerpt)
            if (snippet != null) return ConversationSearchMatch(snippet, index)
        }
        return null
    }

    fun snapshot(): SavedConversation {
        val history = messages.toList()
        val savedHistory = previousReplyBeingReplaced?.let { history.dropLast(1) + it } ?: history
        val browsing = inputHistory
        return SavedConversation(id, title, browsing?.original?.text ?: draft, savedHistory, pinned, presetId,
            if (browsing == null) draftImages else browsing.images, createdAt, lastActivityAt, archivedAt)
    }

    suspend fun receiveReply(
        modelLabel: String,
        replaceLast: Boolean,
        stream: suspend ((String) -> Unit) -> Unit,
    ) {
        val replyIndex = messages.size - if (replaceLast) 1 else 0
        val previous = messages.getOrNull(replyIndex)
        previousReplyBeingReplaced = previous
        val reply = StringBuilder()
        try {
            stream { delta ->
                if (delta.isNotEmpty()) {
                    reply.append(delta)
                    val partial = Message("assistant", reply.toString(), incomplete = true, modelLabel = modelLabel)
                    if (replyIndex == messages.size) messages.add(partial) else messages[replyIndex] = partial
                }
            }
            currentCoroutineContext().ensureActive()
            check(reply.isNotBlank()) { "服务未返回文本回复。" }
            messages[replyIndex] = Message("assistant", reply.toString(), modelLabel = modelLabel)
            recordActivity()
        } finally {
            if (previous != null && messages[replyIndex].incomplete) messages[replyIndex] = previous
            previousReplyBeingReplaced = null
        }
    }
}

internal data class ConversationSearchMatch(val excerpt: String, val messageIndex: Int? = null)

internal class ChatReadingPosition {
    val list = LazyListState()
    var following by mutableStateOf(true)
    var selectedQuestion by mutableStateOf<QuestionAnchor?>(null)
    var searchMatchIndex by mutableStateOf<Int?>(null)
        private set

    fun locateSearchMatch(index: Int?) {
        searchMatchIndex = index
        if (index == null) return
        selectedQuestion = null
        following = false
        list.requestScrollToItem(index)
    }

    fun followLatest() {
        selectedQuestion = null
        following = true
    }
}

@Composable
internal fun Studio(
    closeRequested: Boolean = false,
    quickRequests: Int = 0,
    numberedTabShortcut: ((KeyEvent, (Int) -> Boolean) -> Boolean)? = null,
    browserKeysSwitchTabs: Boolean = false,
    finishClose: (saved: Boolean) -> Unit = {},
) {
    var loaded by remember { mutableStateOf<SavedStudio?>(null) }
    var loadError by remember { mutableStateOf<String?>(null) }
    var loadAttempt by remember { mutableIntStateOf(0) }
    LaunchedEffect(loadAttempt) {
        loadError = null
        try {
            loaded = loadStudio()
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (error: Exception) {
            loadError = error.message ?: "无法读取对话。"
        }
    }

    val data = loaded
    if (data == null) {
        LaunchedEffect(closeRequested) {
            if (closeRequested) finishClose(true)
        }
        StudioMaterial(isSystemInDarkTheme(), StudioAccent.LEAF) {
            Surface(Modifier.fillMaxSize()) {
                Box(Modifier.safeDrawingPadding().padding(24.dp), contentAlignment = Alignment.Center) {
                    val error = loadError
                    if (error == null) {
                        CircularProgressIndicator()
                    } else {
                        Column(horizontalAlignment = Alignment.CenterHorizontally) {
                            Text("无法载入本地对话。\n$error")
                            TextButton(onClick = { loadAttempt++ }) { Text("重试") }
                        }
                    }
                }
            }
        }
        return
    }
    val scope = rememberCoroutineScope()
    val codeFileExporter = remember(scope) { CodeFileExporter(scope) }
    CompositionLocalProvider(LocalCodeFileExporter provides codeFileExporter) {
        ChatStudio(data, closeRequested, quickRequests, numberedTabShortcut, browserKeysSwitchTabs, finishClose)
    }
}

@Composable
private fun ChatStudio(
    initial: SavedStudio,
    closeRequested: Boolean,
    quickRequests: Int,
    numberedTabShortcut: ((KeyEvent, (Int) -> Boolean) -> Boolean)?,
    browserKeysSwitchTabs: Boolean,
    finishClose: (saved: Boolean) -> Unit,
) {
    val startingWorkspace = remember { initial.ensureActiveConversation() }
    val conversations = remember {
        startingWorkspace.conversations.map(::Conversation).toMutableStateList()
    }
    val liveConversations by remember { derivedStateOf { conversations.filter { it.archivedAt == null } } }
    val archivedConversations by remember {
        derivedStateOf { conversations.filter { it.archivedAt != null }.sortedByDescending { it.archivedAt } }
    }
    var active by remember {
        mutableStateOf(conversations.first { it.id == startingWorkspace.activeId })
    }
    val providers = remember {
        mutableStateListOf<ProviderProfile>().apply {
            addAll(initial.providers.ifEmpty { listOf(ProviderPreset.OPENAI.profile(0)) })
        }
    }
    var providerId by remember {
        mutableIntStateOf(providers.firstOrNull { it.id == initial.providerId }?.id ?: providers.first().id)
    }
    val tabs = remember { mutableStateListOf(active.id) }
    var detachedId by remember { mutableStateOf<Int?>(null) }
    var pinnedWindow by remember { mutableStateOf(false) }
    val defaultProvider = defaultProviderForPlatform(providers, providerId, codexAvailable)
    val savedKeys = remember { mutableStateMapOf<Int, String>().apply { putAll(initial.savedKeys) } }
    val sessionKeys = remember { mutableStateMapOf<Int, String>().apply { putAll(initial.savedKeys) } }
    var preferences by remember { mutableStateOf(initial.preferences) }
    val requestMode = preferences.modelRequestMode
    val translationHistory = remember { initial.translationHistory.toMutableStateList() }
    val library = remember {
        val providerIds = providers.map { it.id }.toSet()
        mutableStateListOf<LibraryItem>().apply {
            addAll(initial.library.map { it.clearMissingChatProvider(providerIds) })
        }
    }
    fun presetItemFor(chat: Conversation) = library.firstOrNull { it.kind == LibraryKind.CHAT_PRESET && it.id == chat.presetId }
    fun configuredProvider(preset: ChatPreset?) = providers.firstOrNull { it.id == preset?.providerId && it.supportedOnPlatform(codexAvailable) }
    fun effectiveProvider(configured: ProviderProfile?, preset: ChatPreset?): ProviderProfile {
        val model = preset?.model.orEmpty()
        return if (configured == null) defaultProvider else if (model.isBlank()) configured else configured.copy(model = model)
    }
    val presetItem = presetItemFor(active)
    val chatPreset = remember(presetItem) { presetItem?.readChatPreset() }
    val presetProvider = configuredProvider(chatPreset)
    val provider = effectiveProvider(presetProvider, chatPreset)
    val gatewayConfigs = remember { MutableStateFlow(GatewayConfiguration(emptyList(), emptyMap())) }
    var gateway by remember { mutableStateOf<GatewayHandle?>(null) }
    var gatewayBusy by remember { mutableStateOf(false) }
    var gatewayError by remember { mutableStateOf<String?>(null) }
    var searchApiKey by remember { mutableStateOf("") }
    var findOpen by remember(active) { mutableStateOf(false) }
    var questionNavigationOpen by remember(active) { mutableStateOf(false) }
    var workspaceMenu by remember { mutableStateOf(false) }
    var messageToolSource by remember { mutableStateOf<Pair<WorkspacePanel, String>?>(null) }
    var dialog by remember { mutableStateOf<WorkspacePanel?>(null) }
    var messageEditor by remember(active) { mutableStateOf<MessageEdit?>(null) }
    var quoteSource by remember(active) { mutableStateOf<Pair<Int, Message>?>(null) }
    var knowledgeSelection by remember(active) { mutableStateOf<String?>(null) }
    var knowledgeMenu by remember(active) { mutableStateOf(false) }
    var copyConversationJob by remember { mutableStateOf<Job?>(null) }
    var conversationExport by remember { mutableStateOf<SavedConversation?>(null) }
    var exportingConversation by remember { mutableStateOf(false) }
    val clipboardFeedback = remember { SnackbarHostState() }
    var workspaceError by remember { mutableStateOf<String?>(null) }
    val appearance = preferences.copy(modelRequestMode = ModelRequestMode.NATIVE)
    var settingsDraft by remember(appearance) { mutableStateOf(appearance) }
    var requestModeDraft by remember(requestMode) { mutableStateOf(requestMode) }
    var settingsOpen by remember { mutableStateOf(false) }
    var settingsSection by remember { mutableStateOf<SettingsSection?>(null) }
    var providerEditor by remember { mutableStateOf<ProviderProfile?>(null) }
    var libraryEditor by remember { mutableStateOf<LibraryItem?>(null) }

    var initialLibraryKind by remember { mutableStateOf(LibraryKind.NOTE) }
    fun openSettings(section: SettingsSection? = null, libraryKind: LibraryKind = LibraryKind.NOTE) {
        initialLibraryKind = libraryKind
        providerEditor = null
        libraryEditor = null
        settingsSection = section
        settingsOpen = true
    }
    var modelMenu by remember(active) { mutableStateOf(false) }
    var showConversations by remember { mutableStateOf(false) }
    var saveError by remember { mutableStateOf(false) }
    var saveAttempt by remember { mutableIntStateOf(0) }
    val persistenceLock = remember { Mutex() }
    var archiving by remember { mutableStateOf<Set<Conversation>>(emptySet()) }
    var restoringArchive by remember { mutableStateOf(false) }
    var reservedConversationId by remember { mutableStateOf<Int?>(null) }
    val archiveUndoTokens = remember { mutableMapOf<Conversation, Any>() }
    val scope = rememberCoroutineScope()
    fun saveConversationMarkdown(snapshot: SavedConversation, mode: MarkdownExportMode) {
        if (exportingConversation) return
        exportingConversation = true
        scope.launch(start = CoroutineStart.UNDISPATCHED) {
            val result = try {
                exportConversationMarkdown(snapshot, mode)
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Exception) {
                workspaceError = error.message ?: "导出 Markdown 失败。"
                null
            } finally {
                exportingConversation = false
            }
            if (result != null) clipboardFeedback.showSnackbar(
                when {
                    result > 0 -> "已导出，$result 张无法读取的图片仅保留文件名。"
                    mode == MarkdownExportMode.ZIP -> "已导出 Markdown 和原图压缩包。"
                    else -> "已导出对话 Markdown。"
                },
            )
        }
    }

    LaunchedEffect(quickRequests) {
        if (quickRequests > 0) dialog = WorkspacePanel.QUICK
    }

    LaunchedEffect(Unit) {
        snapshotFlow {
            GatewayConfiguration(
                providers.toList(), sessionKeys.toMap(),
                library.filter { it.isLocalMiniApp }.associate { it.id to it.body }, preferences.modelRequestMode,
            )
        }.collect { gatewayConfigs.value = it }
    }

    fun toggleGateway() {
        if (gatewayBusy) return
        gatewayBusy = true
        gatewayError = null
        scope.launch {
            try {
                val running = gateway
                if (running == null) gateway = startGateway(gatewayConfigs)
                else {
                    running.stop()
                    gateway = null
                }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (failure: Exception) {
                gatewayError = failure.message ?: "网关操作失败。"
            } finally {
                gatewayBusy = false
            }
        }
    }

    fun snapshot() = SavedStudio(
        conversations.map { it.snapshot() }, active.id, providers.toList(), providerId, savedKeys.toMap(), preferences, library.toList(), translationHistory.toList(),
    )

    suspend fun persistWorkspace(workspace: SavedStudio): Boolean {
        try {
            saveStudio(workspace)
            saveError = false
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            saveError = true
        }
        return !saveError
    }

    suspend fun persistCurrent(): Boolean = persistenceLock.withLock { persistWorkspace(snapshot()) }

    LaunchedEffect(saveAttempt, closeRequested) {
        if (closeRequested) {
            conversations.forEach { it.request?.cancel() }
            val saved = persistCurrent()
            if (saved) gateway?.stop()
            finishClose(saved)
        } else {
            snapshotFlow { snapshot() }.conflate().collect {
                persistCurrent()
                delay(200)
            }
        }
    }

    fun selectConversation(chat: Conversation) {
        if (chat.archivedAt != null || chat !in conversations) return
        if (active !== chat) {
            active.restoreInputDraft()
            active.readingPosition.locateSearchMatch(null)
            if (active.draftField.composition != null) {
                active.draftField = active.draftField.copy(composition = null)
            }
        }
        active = chat
        if (chat.id !in tabs) tabs.add(chat.id)
        showConversations = false
    }

    fun selectSearchMatch(chat: Conversation, index: Int?) {
        selectConversation(chat)
        if (active === chat && index != null) {
            findOpen = false
            questionNavigationOpen = false
            chat.readingPosition.locateSearchMatch(index)
        }
    }

    fun cycleTab(backward: Boolean): Boolean {
        val index = tabs.indexOf(active.id)
        if (index < 0 || tabs.size < 2) return false
        val offset = if (backward) tabs.size - 1 else 1
        val nextId = tabs[(index + offset) % tabs.size]
        val next = conversations.firstOrNull { it.id == nextId } ?: return false
        selectConversation(next)
        return true
    }

    fun closeTabs(anchor: Conversation, which: CloseTabs) {
        val index = tabs.indexOf(anchor.id)
        if (index < 0 || tabs.size < 2) return
        when (which) {
            CloseTabs.THIS -> tabs.removeAt(index)
            CloseTabs.OTHERS -> tabs.removeAll { it != anchor.id }
            CloseTabs.RIGHT -> tabs.removeRange(index + 1, tabs.size)
        }
        if (active.id !in tabs) {
            if (which == CloseTabs.THIS) selectConversation(conversations.first { it.id == tabs.first() })
            else selectConversation(anchor)
        }
    }

    fun openConversation(
        title: String = "新对话",
        messages: List<Message> = emptyList(),
        draft: String = "",
        presetId: String? = null,
        draftImages: List<ChatImage> = emptyList(),
    ): Conversation {
        val id = nextWorkspaceId(conversations.map { it.id } + listOfNotNull(reservedConversationId))
        val now = Clock.System.now().toEpochMilliseconds()
        val chat = Conversation(SavedConversation(
            id, title, draft, messages, presetId = presetId, draftImages = draftImages,
            createdAt = now, lastActivityAt = now,
        ))
        conversations.add(0, chat)
        selectConversation(chat)
        return chat
    }

    fun newConversation() { openConversation() }

    fun changeConversationSort(sort: ConversationSort) {
        preferences = preferences.copy(conversationSort = sort)
    }

    fun moveActiveConversation(up: Boolean) {
        if (preferences.conversationSort.field != ConversationSortField.MANUAL) return
        val index = conversations.indexOf(active)
        val neighbor = conversations.manualNeighbor(active, up)
        if (index < 0 || neighbor < 0) return
        val other = conversations[neighbor]
        Snapshot.withMutableSnapshot {
            conversations[neighbor] = active
            conversations[index] = other
        }
    }

    fun conversationAfterRemoval(ids: Set<Int>): Conversation? {
        val remaining = liveConversations.filter { it.id !in ids }
        val tabIndex = tabs.indexOf(active.id)
        val neighbors = tabs.drop(tabIndex + 1) + tabs.take(tabIndex.coerceAtLeast(0)).asReversed()
        return neighbors.firstNotNullOfOrNull { id -> remaining.firstOrNull { it.id == id } }
            ?: remaining.sortedConversations(preferences.conversationSort).firstOrNull()
    }

    fun leaveConversations(ids: Set<Int>) {
        val next = if (active.id in ids) conversationAfterRemoval(ids) else null
        tabs.removeAll { it in ids }
        if (detachedId in ids) detachedId = null
        if (active.id in ids) {
            if (next == null) newConversation() else selectConversation(next)
        }
    }

    fun deleteConversation() {
        val removed = active
        if (removed.request != null || removed.archivedAt != null || removed in archiving) return
        Snapshot.withMutableSnapshot {
            conversations.remove(removed)
            leaveConversations(setOf(removed.id))
        }
    }

    fun restoreArchivedConversations(targets: List<Conversation>, open: Boolean, complete: (String?) -> Unit) {
        if (restoringArchive) {
            complete("正在恢复归档，请稍后重试。")
            return
        }
        val reopen = targets.singleOrNull()?.takeIf { open }
        restoringArchive = true
        scope.launch {
            val error = try {
                withContext(NonCancellable) {
                    persistenceLock.withLock {
                        if (targets.isEmpty() || targets.any { it.archivedAt == null || it !in conversations }) {
                            return@withLock "归档状态已变化，请重新选择。"
                        }
                        val restored = snapshot().restoreArchived(targets.map { it.id }.toSet(), reopen?.id)
                        if (!persistWorkspace(restored)) return@withLock "恢复失败，请重试。"
                        Snapshot.withMutableSnapshot {
                            targets.forEach { it.archivedAt = null }
                            if (reopen != null) {
                                selectConversation(reopen)
                                settingsOpen = false
                            }
                        }
                        targets.forEach { archiveUndoTokens.remove(it) }
                        null
                    }
                }
            } finally {
                restoringArchive = false
            }
            complete(error)
            if (reopen != null && error == null) {
                clipboardFeedback.showSnackbar("已恢复「${reopen.title}」。")
            }
        }
    }

    fun archiveConversations(targets: List<Conversation>, complete: (String?) -> Unit) {
        val group = targets.toSet()
        if (group.isEmpty()) {
            complete("请选择要归档的对话。")
            return
        }
        if (archiving.isNotEmpty()) {
            complete("归档正在保存，请稍后重试。")
            return
        }
        archiving = group
        scope.launch {
            val token = Any()
            var previousActive: Conversation? = null
            var fallback: Conversation? = null
            val error = try {
                withContext(NonCancellable) {
                    persistenceLock.withLock {
                        if (group.any { it !in conversations || !it.canArchive }) {
                            return@withLock "对话状态已变化，请调整选择后重试。"
                        }
                        val ids = group.map { it.id }.toSet()
                        val time = Clock.System.now().toEpochMilliseconds()
                        val before = snapshot()
                        val next = if (active.id in ids) conversationAfterRemoval(ids) else active
                        val archive = before.copy(
                            activeId = next?.id ?: active.id,
                            conversations = before.conversations.map { chat ->
                                if (chat.id in ids) chat.copy(archivedAt = time) else chat
                            },
                        ).ensureActiveConversation()
                        val blank = archive.conversations.firstOrNull { saved -> before.conversations.none { it.id == saved.id } }
                        reservedConversationId = blank?.id
                        if (!persistWorkspace(archive)) return@withLock "保存归档失败，请重试。"
                        previousActive = active
                        Snapshot.withMutableSnapshot {
                            group.forEach { it.archivedAt = time }
                            if (blank != null && conversations.none { it.archivedAt == null }) {
                                conversations.add(0, Conversation(blank))
                            }
                            leaveConversations(ids)
                        }
                        fallback = active
                        group.forEach { archiveUndoTokens[it] = token }
                        null
                    }
                }
            } finally {
                reservedConversationId = null
                archiving = emptySet()
            }
            complete(error)
            if (error != null) return@launch

            val message = if (group.size == 1) "已归档「${group.single().title}」。" else "已归档 ${group.size} 条对话。"
            try {
                if (clipboardFeedback.showSnackbar(message, actionLabel = "撤销", duration = SnackbarDuration.Long) ==
                    SnackbarResult.ActionPerformed) {
                    val restored = persistenceLock.withLock {
                        val eligible = group.filter { it in conversations && it.archivedAt != null && archiveUndoTokens[it] === token }
                        if (eligible.isEmpty()) return@withLock 0
                        val ids = eligible.map { it.id }.toSet()
                        val reopen = previousActive?.takeIf { group.size == 1 && it in eligible && active === fallback }
                        val workspace = snapshot().restoreArchived(ids, reopen?.id)
                        if (!persistWorkspace(workspace)) return@withLock -1
                        Snapshot.withMutableSnapshot {
                            eligible.forEach { if (archiveUndoTokens[it] === token) it.archivedAt = null }
                            if (reopen != null && active === fallback) selectConversation(reopen)
                        }
                        eligible.size
                    }
                    when {
                        restored > 0 -> clipboardFeedback.showSnackbar("已恢复 $restored 条对话。")
                        restored < 0 -> clipboardFeedback.showSnackbar("未能保存撤销结果，可在归档对话中恢复。")
                    }
                }
            } finally {
                group.forEach { if (archiveUndoTokens[it] === token) archiveUndoTokens.remove(it) }
            }
        }
    }

    fun insertFromSettings(text: String) {
        active.draft = listOf(active.draft, text).filter { it.isNotBlank() }.joinToString("\n\n")
        settingsOpen = false
    }

    fun requestReply(chat: Conversation, replaceLast: Boolean = false, group: String? = knowledgeSelection) {
        if (chat.archivedAt != null || chat !in conversations || chat in archiving) return
        val targetPreset = presetItemFor(chat)?.readChatPreset()
        val selectedProvider = effectiveProvider(configuredProvider(targetPreset), targetPreset)
        val selectedKey = sessionKeys[selectedProvider.id].orEmpty()
        val rawMessages = chat.messages.toList()
        val messages = if (replaceLast) rawMessages.dropLast(1) else rawMessages
        val contextLimit = targetPreset?.contextMessages
        val temperature = targetPreset?.temperature
        val systemPrompt = targetPreset?.prompt?.takeIf { it.isNotBlank() } ?: preferences.systemPrompt
        val availableLibrary = if (group == null) emptyList() else library.toList()
        val indexProviders = providers.toList()
        val indexKeys = sessionKeys.toMap()
        val modelLabel = "${selectedProvider.name} · ${selectedProvider.model}"
        chat.error = null
        chat.requestModelLabel = modelLabel
        chat.request = scope.launch(start = CoroutineStart.LAZY) {
            try {
                val query = messages.lastOrNull { it.role == "user" }?.content.orEmpty()
                val context = if (group == null) "" else retrieveKnowledge(query, group, availableLibrary, indexProviders, indexKeys, requestMode).first
                val history = requestHistory(messages, systemPrompt, context, contextLimit)
                chat.receiveReply(modelLabel, replaceLast) { receive ->
                    streamReply(selectedProvider, selectedKey, history, temperature, requestMode) { receive(it) }
                }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Exception) {
                chat.error = error.message ?: "请求失败。"
            } finally {
                chat.request = null
                chat.requestModelLabel = null
            }
        }
        chat.request?.start()
    }

    var pickingChatImage by remember { mutableStateOf(false) }

    suspend fun addChatImages(chat: Conversation, read: suspend () -> List<ChatImage>) {
        if (pickingChatImage) return
        pickingChatImage = true
        val previousMessage = chat.messages.lastOrNull()
        try {
            val images = read()
            if (chat in conversations && chat.archivedAt == null && chat.request == null && chat !in archiving &&
                previousMessage === chat.messages.lastOrNull()
            ) chat.addDraftImages(images)
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (error: Exception) {
            workspaceError = error.message ?: "无法读取图片。"
        } finally {
            pickingChatImage = false
        }
    }

    fun pasteChatImage(chat: Conversation, shortcut: Boolean): Boolean {
        if (pickingChatImage || chat.request != null || chat.archivedAt != null || chat in archiving ||
            chat.draftImagesForAppend.size >= MAX_CHAT_IMAGES
        ) return false
        val read = try {
            chatClipboardImageReader(shortcut)
        } catch (error: Exception) {
            if (!shortcut) workspaceError = error.message ?: "无法读取剪贴板图片。"
            return false
        }
        if (read == null) {
            if (!shortcut) workspaceError = "剪贴板中没有图片。"
            return false
        }
        scope.launch(start = CoroutineStart.UNDISPATCHED) { addChatImages(chat) { listOf(clipboardChatImage(read())) } }
        return true
    }

    fun sendDraft(chat: Conversation, group: String?): Boolean {
        if (chat.request != null || chat.archivedAt != null || chat !in conversations || chat in archiving) return false
        val message = chat.draftMessage() ?: return false
        chat.commitDraft(message)
        requestReply(chat, group = group)
        return true
    }

    fun send() {
        val chat = active
        if (sendDraft(chat, knowledgeSelection) && preferences.scrollToLatestOnSend) {
            findOpen = false
            chat.readingPosition.locateSearchMatch(null)
            chat.readingPosition.followLatest()
        }
    }

    fun retry() {
        val chat = active
        if (chat.request == null && chat.canRetryLast && chat !in archiving) requestReply(chat, chat.messages.last().role == "assistant")
    }

    fun replyInBranch(origin: Conversation, index: Int, question: Message) {
        if (origin !== active || origin.request != null || origin.archivedAt != null || origin in archiving) return
        val history = origin.replyBranchHistory(index, question) ?: return
        val branch = openConversation("${origin.title} · 分支", history, presetId = origin.presetId)
        requestReply(branch, group = null)
    }

    fun pickModel(id: Int, model: String) {
        val index = providers.indexOfFirst { it.id == id }
        if (index >= 0) {
            providers[index] = providers[index].copy(model = model)
            providerId = id
        }
    }

    fun toggleProviderModelPin(id: Int, model: String) {
        val index = providers.indexOfFirst { it.id == id }
        if (index >= 0) providers[index] = providers[index].toggleModelPin(model)
    }

    val useDark = preferences.theme == StudioTheme.DARK ||
        (preferences.theme == StudioTheme.SYSTEM && isSystemInDarkTheme())
    StudioMaterial(useDark, preferences.accent, preferences.desktopScale, preferences.codeWrapMode,
            preferences.showCodeLineNumbers, preferences.collapseLongCode) {
        val colors = MaterialTheme.colorScheme
        WorkspaceFeedbackSurface(clipboardFeedback, color = colors.surfaceContainer) {
            BoxWithConstraints(Modifier.fillMaxSize().safeDrawingPadding().imePadding()
                .onPreviewKeyEvent { event ->
                    val canNavigateTabs = event.type == KeyEventType.KeyDown && dialog == null && !settingsOpen &&
                        !showConversations && !workspaceMenu && !modelMenu && !knowledgeMenu && !questionNavigationOpen && messageEditor == null &&
                        workspaceError == null && quoteSource == null && active.draftField.composition == null
                    val selectedByNumber = canNavigateTabs && numberedTabShortcut?.invoke(event) { index ->
                        val id = tabs.getOrNull(index)
                        val target = id?.let { conversations.firstOrNull { chat -> chat.id == it } }
                        if (target != null) selectConversation(target)
                        target != null
                    } == true
                    if (selectedByNumber) {
                        true
                    } else if (canNavigateTabs && event.key == Key.Tab && event.isCtrlPressed &&
                        !event.isMetaPressed && !event.isAltPressed) {
                        cycleTab(backward = event.isShiftPressed)
                    } else if (canNavigateTabs && browserKeysSwitchTabs && (event.key == Key.Back || event.key == Key.Forward) &&
                        !event.isCtrlPressed && !event.isMetaPressed && !event.isAltPressed && !event.isShiftPressed) {
                        cycleTab(backward = event.key == Key.Back)
                    } else if (event.type == KeyEventType.KeyDown && (event.isCtrlPressed || event.isMetaPressed) &&
                        event.key == Key.F && dialog == null && !settingsOpen && active.messages.isNotEmpty()) {
                        findOpen = true
                        true
                    } else if (event.type == KeyEventType.KeyDown && (event.isCtrlPressed || event.isMetaPressed) && event.key == Key.K) {
                        dialog = WorkspacePanel.QUICK
                        true
                    } else false
                }.focusable()) {
                val wide = maxWidth >= 720.dp
                val centerComposer = wide && maxHeight >= 460.dp && active.messages.isEmpty()
                val sidebar = wide && preferences.showSidebar
                val roomForInlineTabs = wide && (maxWidth - if (sidebar) 286.dp else 24.dp) >= 700.dp
                val edge = if (wide) 12.dp else 0.dp
                Row(Modifier.fillMaxSize().padding(edge), horizontalArrangement = Arrangement.spacedBy(edge)) {
                    if (sidebar) {
                        Column(
                            Modifier.width(250.dp).fillMaxHeight().padding(start = 6.dp, end = 4.dp, top = 10.dp, bottom = 4.dp),
                            verticalArrangement = Arrangement.spacedBy(14.dp),
                        ) {
                            Row(
                                Modifier.padding(horizontal = 8.dp),
                                horizontalArrangement = Arrangement.spacedBy(10.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                StudioMark()
                                Text("Kherry Studio", style = MaterialTheme.typography.titleLarge)
                            }
                            ConversationList(
                                liveConversations, active, ::selectSearchMatch, ::newConversation, Modifier.weight(1f),
                                preferences.conversationSort, ::changeConversationSort, ::moveActiveConversation,
                                ::archiveConversations,
                            )
                            WorkspaceShortcut(
                                "设置", StudioIcon.SETTINGS,
                                onClick = { openSettings() },
                                modifier = Modifier.fillMaxWidth(),
                            )
                        }
                    } else if (wide) {
                        Box(Modifier.width(48.dp).fillMaxHeight(), contentAlignment = Alignment.BottomCenter) {
                            FilledTonalIconButton(onClick = { openSettings() }) {
                                StudioGlyph(StudioIcon.SETTINGS, "设置")
                            }
                        }
                    }
                    Column(
                        Modifier.weight(1f).fillMaxHeight()
                            .clip(if (wide) MaterialTheme.shapes.extraLarge else RoundedCornerShape(0.dp))
                            .background(colors.surface),
                    ) {
                        val openChats = tabs.mapNotNull { id -> conversations.firstOrNull { it.id == id } }
                        val inlineTabs = roomForInlineTabs && openChats.size > 1
                        Row(
                            Modifier.fillMaxWidth().background(colors.surfaceContainerLow)
                                .padding(horizontal = if (wide) 24.dp else 8.dp, vertical = 8.dp),
                            horizontalArrangement = Arrangement.spacedBy(if (wide) 12.dp else 4.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            if (!sidebar) {
                                IconButton(onClick = { showConversations = true }) {
                                    StudioGlyph(StudioIcon.CHAT, "对话列表")
                                }
                            }
                            if (inlineTabs) {
                                WorkspaceTabs(
                                    openChats, active, { it.title }, ::selectConversation, ::closeTabs,
                                    Modifier.weight(1f), showNumberShortcuts = numberedTabShortcut != null,
                                )
                            } else if (openChats.size > 1) {
                                CompactConversationTitle(
                                    openChats, active, { it.title }, presetItem?.title,
                                    ::selectConversation, ::closeTabs, Modifier.weight(1f),
                                    showNumberShortcuts = numberedTabShortcut != null,
                                    titleLines = if (!wide && presetItem == null) 2 else 1,
                                )
                            } else {
                                Column(Modifier.weight(1f)) {
                                    Text(
                                        active.title, maxLines = if (!wide && presetItem == null) 2 else 1,
                                        overflow = TextOverflow.Ellipsis, style = if (wide) MaterialTheme.typography.titleLarge else MaterialTheme.typography.titleMedium,
                                    )
                                    presetItem?.let {
                                        Text(it.title, maxLines = 1, overflow = TextOverflow.Ellipsis,
                                            style = MaterialTheme.typography.bodySmall, color = colors.onSurfaceVariant)
                                    }
                                }
                            }
                            Box {
                                FilledTonalButton(
                                    onClick = { modelMenu = true },
                                    modifier = Modifier.widthIn(max = when {
                                        inlineTabs -> 220.dp
                                        roomForInlineTabs -> 320.dp
                                        wide -> 180.dp
                                        else -> 132.dp
                                    }),
                                    contentPadding = PaddingValues(horizontal = if (wide) 14.dp else 8.dp),
                                    colors = ButtonDefaults.filledTonalButtonColors(
                                        containerColor = colors.primaryContainer, contentColor = colors.onPrimaryContainer,
                                    ),
                                ) {
                                    if (wide) {
                                        StudioGlyph(StudioIcon.MODELS, modifier = Modifier.size(18.dp))
                                        Spacer(Modifier.width(8.dp))
                                    }
                                    Text(if (wide) "${provider.name} · ${provider.model}" else provider.model,
                                        style = if (wide) MaterialTheme.typography.labelLarge else MaterialTheme.typography.labelMedium,
                                        maxLines = 1, overflow = TextOverflow.Ellipsis)
                                }
                                if (modelMenu) {
                                    ChatModelPicker(
                                        provider,
                                        profiles = providers.filter { it.supportedOnPlatform(codexAvailable) },
                                        pick = { id, model ->
                                            pickModel(id, model)
                                            modelMenu = false
                                        },
                                        togglePin = ::toggleProviderModelPin,
                                        manage = {
                                            modelMenu = false
                                            openSettings(SettingsSection.PROVIDERS)
                                        },
                                        close = { modelMenu = false },
                                        openPreset = if (presetProvider != null) {
                                            {
                                                modelMenu = false
                                                dialog = WorkspacePanel.PRESETS
                                            }
                                        } else null,
                                    )
                                }
                            }
                            Box {
                                IconButton(onClick = { workspaceMenu = true }) {
                                    StudioGlyph(StudioIcon.MORE, "更多操作")
                                }
                                DropdownMenu(
                                    expanded = workspaceMenu,
                                    onDismissRequest = { workspaceMenu = false },
                                    modifier = Modifier.widthIn(min = 216.dp).heightIn(max = 360.dp),
                                ) {
                                    val available = active.request == null && active !in archiving
                                    fun panel(value: WorkspacePanel) {
                                        workspaceMenu = false
                                        dialog = value
                                    }
                                    if (!wide) {
                                        DropdownMenuItem(text = { Text("设置") }, onClick = {
                                            workspaceMenu = false
                                            openSettings()
                                        })
                                        HorizontalDivider()
                                    }
                                    DropdownMenuItem(
                                        text = { Text(if (active.messages.lastOrNull() == contextBreak) "撤销上下文分隔" else "从此处开始新上下文") },
                                        enabled = available && active.messages.isNotEmpty(),
                                        onClick = { workspaceMenu = false; active.toggleContextBreak() },
                                    )
                                    DropdownMenuItem(text = { Text("对话预设") }, onClick = { panel(WorkspacePanel.PRESETS) })
                                    DropdownMenuItem(text = { Text("取回历史输入") }, enabled = active.hasOlderInput, onClick = {
                                        workspaceMenu = false
                                        active.navigateInputHistory(older = true)
                                    })
                                    DropdownMenuItem(
                                        text = { Text("提问导航") },
                                        enabled = active.messages.any { it.isQuestion },
                                        onClick = {
                                            workspaceMenu = false
                                            questionNavigationOpen = true
                                        },
                                    )
                                    DropdownMenuItem(text = { Text("在此对话查找") }, enabled = active.messages.isNotEmpty(), onClick = {
                                        workspaceMenu = false
                                        findOpen = true
                                    })
                                    DropdownMenuItem(text = { Text("重命名对话") }, onClick = { panel(WorkspacePanel.RENAME) })
                                    DropdownMenuItem(
                                        text = { Text(if (active.pinned) "取消置顶" else "置顶对话") },
                                        enabled = active !in archiving,
                                        onClick = {
                                            if (active !in archiving) active.pinned = !active.pinned
                                            workspaceMenu = false
                                        },
                                    )
                                    DropdownMenuItem(text = { Text("复制对话为 Markdown") }, enabled = active.messages.isNotEmpty(), onClick = {
                                        workspaceMenu = false
                                        val title = active.title
                                        val messages = active.messages.toList()
                                        copyConversationJob?.cancel()
                                        copyConversationJob = scope.launch {
                                            try {
                                                val markdown = withContext(kotlinx.coroutines.Dispatchers.Default) {
                                                    conversationMarkdown(title, messages)
                                                }
                                                copyText(markdown)
                                            } catch (cancelled: CancellationException) {
                                                throw cancelled
                                            } catch (failure: Exception) {
                                                workspaceError = "无法写入剪贴板，可使用「导出 Markdown」。"
                                                return@launch
                                            }
                                            clipboardFeedback.showSnackbar("已复制对话 Markdown")
                                        }
                                    })
                                    DropdownMenuItem(
                                        text = { Text("导出 Markdown") },
                                        enabled = active.messages.isNotEmpty() && !exportingConversation,
                                        onClick = {
                                            workspaceMenu = false
                                            val snapshot = active.snapshot()
                                            if (snapshot.messages.any { it.images.isNotEmpty() }) conversationExport = snapshot
                                            else saveConversationMarkdown(snapshot, MarkdownExportMode.FILENAMES)
                                        },
                                    )
                                    HorizontalDivider()
                                    DropdownMenuItem(text = { Text("多模型对比当前草稿") }, enabled = available && (active.draft.isNotBlank() || active.draftImages.isNotEmpty()),
                                        onClick = { panel(WorkspacePanel.COMPARE) })
                                    DropdownMenuItem(text = { Text("提取附件文本") }, enabled = available, onClick = {
                                        workspaceMenu = false
                                        val target = active
                                        scope.launch {
                                            try {
                                                val (name, text) = pickDocument(provider, sessionKeys[provider.id].orEmpty(), requestMode) ?: return@launch
                                                require(text.length <= 100_000) { "文本附件最多支持 100,000 个字符。" }
                                                if (target.request == null && target.archivedAt == null && target in conversations) {
                                                    target.draft = listOf(target.draft, "附件：$name\n$text")
                                                        .filter { it.isNotBlank() }.joinToString("\n\n")
                                                }
                                            } catch (cancelled: CancellationException) {
                                                throw cancelled
                                            } catch (error: Exception) {
                                                workspaceError = error.message ?: "打开附件失败。"
                                            }
                                        }
                                    })
                                    if (canDetachWorkspaceWindow) {
                                        DropdownMenuItem(text = { Text("在独立窗口查看") }, onClick = {
                                            detachedId = active.id
                                            workspaceMenu = false
                                        })
                                    }
                                    HorizontalDivider()
                                    if (!active.pinned) {
                                        DropdownMenuItem(
                                            text = { Text("归档对话") },
                                            enabled = active.canArchive && archiving.isEmpty(),
                                            onClick = {
                                                workspaceMenu = false
                                                archiveConversations(listOf(active)) { error ->
                                                    if (error != null) workspaceError = error
                                                }
                                            },
                                        )
                                    }
                                    DropdownMenuItem(
                                        text = { Text("删除对话", color = if (available) colors.error else Color.Unspecified) },
                                        enabled = available,
                                        onClick = { panel(WorkspacePanel.DELETE) },
                                    )

                                }
                            }
                        }
                        if (saveError) {
                            TextButton(onClick = { saveAttempt++ }) { Text("保存对话失败，点此重试") }
                        }
                        key(active) {
                            val position = active.readingPosition
                            if (findOpen) ConversationFindBar(active, locate = position::locateSearchMatch, close = {
                                findOpen = false
                                position.locateSearchMatch(null)
                            })
                            if (active.messages.isEmpty()) {
                                if (centerComposer) {
                                    Spacer(Modifier.weight(1f))
                                    ChatWelcome(Modifier.fillMaxWidth())
                                    Spacer(Modifier.height(30.dp))
                                } else {
                                    ChatWelcome(Modifier.weight(1f).fillMaxWidth())
                                }
                            } else Box(Modifier.weight(1f).fillMaxWidth(), contentAlignment = Alignment.TopCenter) {
                                MessageList(
                                    active,
                                    edit = { messageEditor = it },
                                    quote = { index, message ->
                                        if (active.draftField.composition == null) quoteSource = index to message
                                        else workspaceError = "请先确认输入法正在编辑的文字。"
                                    },
                                    branch = { index ->
                                        val messages = active.messages.take(index + 1)
                                        openConversation("${active.title} · 分支", messages, presetId = active.presetId)
                                    },
                                    openMessageTool = { tool, text ->
                                        openSettings(SettingsSection.TOOLS)
                                        messageToolSource = tool to text
                                        dialog = tool
                                    },
                                    createLibraryDraft = { reply, kind ->
                                        openSettings(SettingsSection.LIBRARY)
                                        libraryEditor = reply.replyLibraryDraft(Uuid.random().toString(), active.title, kind, knowledgeSelection.orEmpty())
                                    },
                                    foundMessage = position.searchMatchIndex,
                                    questionNavigationOpen = questionNavigationOpen,
                                    closeQuestionNavigation = { questionNavigationOpen = false },
                                    retry = ::retry,
                                    replyInBranch = ::replyInBranch,
                                    delete = { index, expected ->
                                        if (active.deleteMessage(index, expected)) {
                                            findOpen = false
                                            position.locateSearchMatch(null)
                                        }
                                    },
                                    modifier = Modifier.widthIn(max = 860.dp).fillMaxSize(),
                                    compact = preferences.compact,
                                    renderUserMarkdown = preferences.renderUserMarkdown, chatFontSize = preferences.chatFontSize,
                                    position = active.readingPosition,
                                )
                            }
                        }
                        active.error?.let { error ->
                            Surface(Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 4.dp),
                                shape = MaterialTheme.shapes.medium, color = colors.errorContainer) {
                                Row(Modifier.padding(start = 12.dp), verticalAlignment = Alignment.CenterVertically) {
                                    Text(error, Modifier.weight(1f).semantics { liveRegion = LiveRegionMode.Polite },
                                        maxLines = 2, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.bodyMedium)
                                    TextButton(onClick = { workspaceError = error }) { Text("详情") }
                                    IconButton(onClick = { active.error = null }) {
                                        StudioGlyph(StudioIcon.CLOSE, "关闭请求错误")
                                    }
                                }
                            }
                        }
                        val requesting = active.request != null
                        val draftImages = active.draftImages
                        var draftPreview by remember(active) { mutableStateOf<Pair<List<ChatImage>, Int>?>(null) }
                        draftPreview?.let { (images, start) ->
                            val originalStillAttached = images.indices.all { draftImages.getOrNull(it) === images[it] }
                            if (originalStillAttached && active.archivedAt == null) {
                                ChatImageViewer(images, start, close = { draftPreview = null })
                            } else {
                                LaunchedEffect(images) { draftPreview = null }
                            }
                        }
                        val composerFocus = remember { FocusRequester() }
                        var selectionBeforeBlur by remember(active) { mutableStateOf<TextFieldValue?>(null) }
                        var phraseTarget by remember(active) { mutableStateOf<TextFieldValue?>(null) }
                        var pickingDraftText by remember { mutableStateOf(false) }
                        var draftTextPreview by remember(active) {
                            mutableStateOf<DraftTextFileInsertion?>(null)
                        }
                        var returnFocus by remember(active) { mutableStateOf(false) }
                        LaunchedEffect(returnFocus) {
                            if (returnFocus) {
                                composerFocus.requestFocus()
                                returnFocus = false
                            }
                        }
                        quoteSource?.let { (index, message) ->
                            val chat = active
                            QuoteReplyDialog(message.content, close = { quoteSource = null }) { excerpt ->
                                quoteSource = null
                                if (active === chat && chat.quoteMessage(index, message, excerpt)) {
                                    returnFocus = true
                                } else {
                                    workspaceError = "消息或草稿已变化，请重新选择引用。"
                                }
                            }
                        }
                        phraseTarget?.let { target ->
                            val chat = active
                            QuickPhrasePicker(library, close = { phraseTarget = null; returnFocus = true },
                                insert = { phrase ->
                                    phraseTarget = null
                                    if (chat.insertDraftText(target, phrase.body)) returnFocus = true
                                    else workspaceError = "草稿已更改，请重新选择插入位置。"
                                },
                                manage = { create ->
                                    phraseTarget = null
                                    openSettings(SettingsSection.LIBRARY, LibraryKind.PROMPT)
                                    if (create) libraryEditor = LibraryItem(Uuid.random().toString(), LibraryKind.PROMPT, "", "")
                                })
                        }
                        draftTextPreview?.let { (file, target, previousUserMessage) ->
                            val chat = active
                            DraftTextFileDialog(file, close = { draftTextPreview = null }) {
                                if (draftTextPreview != null) {
                                    draftTextPreview = null
                                    if (active === chat && chat in conversations && chat !in archiving &&
                                        chat.archivedAt == null && !chat.browsingInputs &&
                                        chat.messages.lastOrNull { it.role == "user" } === previousUserMessage &&
                                        chat.insertDraftText(target, file.text)
                                    ) returnFocus = true
                                    else workspaceError = "草稿已变化，请重新选择插入位置。"
                                }
                            }
                        }
                        var composerFocused by remember { mutableStateOf(false) }
                        val captureDraftSelection = Modifier.pointerInput(active) {
                            awaitEachGesture {
                                // Toolbar buttons can collapse the editor selection when taking focus.
                                awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial)
                                if (composerFocused) selectionBeforeBlur = active.draftField
                            }
                        }
                        var imageDropHint by remember(active) { mutableStateOf<ChatImageDropHint?>(null) }
                        val canDropImages = !requesting && !pickingChatImage && active !in archiving &&
                            active.archivedAt == null && active.draftImagesForAppend.size < MAX_CHAT_IMAGES
                        val currentDropHint = imageDropHint.takeIf { canDropImages }
                        val imageDropTarget = key(active) {
                            Modifier.chatImageDropTarget(canDropImages, onHint = { imageDropHint = it }) { files ->
                                val chat = active
                                if (pickingChatImage || chat.request != null || chat.archivedAt != null ||
                                    chat in archiving || chat !in conversations || chat.draftImagesForAppend.size >= MAX_CHAT_IMAGES
                                ) false else {
                                    scope.launch(start = CoroutineStart.UNDISPATCHED) {
                                        addChatImages(chat) { readDroppedChatImages(files, chat.draftImagesForAppend) }
                                    }
                                    true
                                }
                            }
                        }
                        Box(Modifier.fillMaxWidth().padding(horizontal = if (wide) 24.dp else 10.dp)
                            .padding(bottom = if (centerComposer) 0.dp else if (wide) 20.dp else 8.dp),
                            contentAlignment = Alignment.Center,
                        ) {
                            Surface(
                                modifier = Modifier.widthIn(max = if (centerComposer) 640.dp else 800.dp).fillMaxWidth()
                                    .then(imageDropTarget),
                                shape = MaterialTheme.shapes.extraLarge,
                                color = colors.surfaceContainerHigh,
                                border = BorderStroke(
                                    if (composerFocused || currentDropHint != null) 2.dp else 1.dp,
                                    when {
                                        currentDropHint != null -> colors.tertiary
                                        composerFocused -> colors.primary
                                        useDark -> colors.outline
                                        else -> colors.outlineVariant
                                    },
                                ),
                            ) {
                                Column(Modifier.padding(start = 12.dp, end = 12.dp, bottom = 5.dp)) {
                                    if (active.browsingInputs) {
                                        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                                            Text(active.inputHistoryLabel, Modifier.weight(1f), style = MaterialTheme.typography.labelMedium)
                                            IconButton(enabled = active.hasOlderInput, onClick = { active.navigateInputHistory(true) }) {
                                                StudioGlyph(StudioIcon.BACK, "更早的输入")
                                            }
                                            IconButton(onClick = { active.navigateInputHistory(false) }) {
                                                StudioGlyph(StudioIcon.NEXT, "更新的输入")
                                            }
                                            TextButton(onClick = { active.useHistoryAsDraft() }) { Text("采用") }
                                            TextButton(onClick = { active.restoreInputDraft() }) { Text("恢复草稿") }
                                        }
                                    }
                                    Row(verticalAlignment = Alignment.CenterVertically) {
                                        val transparent = Color.Transparent
                                        ChatFontScale(preferences.chatFontSize) {
                                            TextField(
                                                value = active.draftField,
                                                onValueChange = { active.draftField = it },
                                                modifier = Modifier.weight(1f).focusRequester(composerFocus).onFocusChanged {
                                                    composerFocused = it.hasFocus
                                                    if (it.hasFocus) selectionBeforeBlur = null
                                                }
                                                    .onPreviewKeyEvent { event ->
                                                        if (event.type == KeyEventType.KeyDown && event.key == Key.V &&
                                                            event.isCtrlPressed && !event.isMetaPressed && !event.isAltPressed &&
                                                            !event.isShiftPressed && active.draftField.composition == null &&
                                                            pasteChatImage(active, shortcut = true)
                                                        ) return@onPreviewKeyEvent true
                                                        if (event.type == KeyEventType.KeyDown && !event.isAltPressed && !event.isMetaPressed &&
                                                            !event.isCtrlPressed && !event.isShiftPressed &&
                                                            (event.key == Key.DirectionUp || event.key == Key.DirectionDown) &&
                                                            active.handleHistoryArrow(event.key == Key.DirectionUp)
                                                        ) return@onPreviewKeyEvent true
                                                        if (event.type == KeyEventType.KeyDown && event.key == Key.Tab) {
                                                            selectionBeforeBlur = active.draftField
                                                        }
                                                        event.type == KeyEventType.KeyDown &&
                                                            (event.key == Key.Enter || event.key == Key.NumPadEnter) &&
                                                            active.handleComposerEnter(preferences.sendShortcut, event.isCtrlPressed,
                                                                event.isMetaPressed, event.isShiftPressed, event.isAltPressed, ::send)
                                                    },
                                                placeholder = { Text(if (requesting) "起草下一条消息" else "输入消息") },
                                                textStyle = MaterialTheme.typography.bodyLarge,
                                                maxLines = 5,
                                                colors = TextFieldDefaults.colors(
                                                    focusedContainerColor = transparent, unfocusedContainerColor = transparent,
                                                    disabledContainerColor = transparent, focusedIndicatorColor = transparent,
                                                    unfocusedIndicatorColor = transparent, disabledIndicatorColor = transparent,
                                                ),
                                                keyboardOptions = KeyboardOptions(imeAction = if (requesting) ImeAction.Default else ImeAction.Send),
                                                keyboardActions = KeyboardActions(onSend = { if (active.draftField.composition == null) send() }),
                                            )
                                        }
                                        if (requesting) {
                                            FilledTonalIconButton(onClick = { active.request?.cancel() }) {
                                                StudioGlyph(StudioIcon.STOP, "停止生成")
                                            }
                                        } else {
                                            FilledIconButton(
                                                onClick = ::send,
                                                enabled = active !in archiving && (active.draft.isNotBlank() || draftImages.isNotEmpty()),
                                            ) { StudioGlyph(StudioIcon.SEND, "发送消息") }
                                        }
                                    }
                                    if (draftImages.isNotEmpty()) FlowRow(
                                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                                        verticalArrangement = Arrangement.spacedBy(4.dp),
                                    ) {
                                        draftImages.forEachIndexed { index, image ->
                                            val name = image.name
                                            val extensionStart = name.lastIndexOf('.').takeIf { it > 0 && name.length - it in 2..8 }
                                                ?: name.length
                                            Surface(Modifier.widthIn(max = 228.dp), shape = MaterialTheme.shapes.medium,
                                                color = colors.surfaceContainer) {
                                                Row(verticalAlignment = Alignment.CenterVertically) {
                                                    Row(
                                                        Modifier.weight(1f).heightIn(min = 48.dp)
                                                            .clickable(
                                                                role = Role.Button,
                                                                onClickLabel = "预览草稿图片 ${index + 1}",
                                                                onClick = {
                                                                    val images = active.draftImages
                                                                    if (images.getOrNull(index) === image) draftPreview = images to index
                                                                },
                                                            )
                                                            .semantics { contentDescription = name }
                                                            .padding(start = 12.dp, end = 4.dp),
                                                        verticalAlignment = Alignment.CenterVertically,
                                                    ) {
                                                        StudioGlyph(StudioIcon.IMAGE, modifier = Modifier.size(18.dp))
                                                        Spacer(Modifier.width(8.dp))
                                                        Text(
                                                            name.take(extensionStart), Modifier.weight(1f, fill = false),
                                                            maxLines = 1, overflow = TextOverflow.Ellipsis,
                                                            style = MaterialTheme.typography.bodyMedium,
                                                        )
                                                        if (extensionStart < name.length) {
                                                            Text(name.substring(extensionStart), style = MaterialTheme.typography.bodyMedium)
                                                        }
                                                    }
                                                    IconButton(enabled = !requesting, onClick = {
                                                        val images = active.draftImages
                                                        if (images.getOrNull(index) === image) {
                                                            active.draftImages = images.filterIndexed { at, _ -> at != index }
                                                        }
                                                    }) {
                                                        StudioGlyph(StudioIcon.CLOSE, "移除图片 ${index + 1}：$name", Modifier.size(18.dp))
                                                    }
                                                }
                                            }
                                        }
                                    }
                                    FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                        AssistChip(enabled = active.draftField.composition == null,
                                            modifier = captureDraftSelection,
                                            onClick = {
                                                phraseTarget = selectionBeforeBlur?.takeIf { it.text == active.draft } ?: active.draftField
                                                selectionBeforeBlur = null
                                            }, label = { Text("快捷短语") })
                                        AssistChip(
                                            enabled = !requesting && !pickingChatImage && active.draftImagesForAppend.size < MAX_CHAT_IMAGES,
                                            onClick = {
                                                val chat = active
                                                scope.launch(start = CoroutineStart.UNDISPATCHED) {
                                                    addChatImages(chat) { pickChatImages(chat.draftImagesForAppend) }
                                                }
                                            },
                                            label = { Text("添加图片") },
                                            leadingIcon = { StudioGlyph(StudioIcon.IMAGE, modifier = Modifier.size(16.dp)) },
                                        )
                                        AssistChip(
                                            enabled = !requesting && !pickingChatImage && active.draftImagesForAppend.size < MAX_CHAT_IMAGES,
                                            onClick = { pasteChatImage(active, shortcut = false) },
                                            label = { Text("粘贴图片") },
                                        )
                                        AssistChip(
                                            enabled = !pickingDraftText && !active.browsingInputs &&
                                                active.draftField.composition == null,
                                            modifier = captureDraftSelection,
                                            label = { Text("插入文本文件") },
                                            onClick = {
                                                val chat = active
                                                val target = selectionBeforeBlur?.takeIf { it.text == chat.draft } ?: chat.draftField
                                                selectionBeforeBlur = null
                                                val previousUserMessage = chat.messages.lastOrNull { it.role == "user" }
                                                pickingDraftText = true
                                                scope.launch(start = CoroutineStart.UNDISPATCHED) {
                                                    try {
                                                        val file = pickDraftTextFile() ?: return@launch
                                                        if (active === chat && chat in conversations && chat !in archiving &&
                                                            chat.archivedAt == null && !chat.browsingInputs &&
                                                            chat.messages.lastOrNull { it.role == "user" } === previousUserMessage
                                                        ) draftTextPreview = DraftTextFileInsertion(file, target, previousUserMessage)
                                                    } catch (cancelled: CancellationException) {
                                                        throw cancelled
                                                    } catch (error: Exception) {
                                                        workspaceError = error.message ?: "无法读取文本文件。"
                                                    } finally {
                                                        pickingDraftText = false
                                                    }
                                                }
                                            },
                                        )
                                        if (library.any { it.kind == LibraryKind.SOURCE }) {
                                            Box {
                                                FilterChip(
                                                    selected = knowledgeSelection != null, onClick = { knowledgeMenu = true },
                                                    enabled = !requesting,
                                                    label = { Text(knowledgeSelection?.ifBlank { "全部知识资料" } ?: "引用知识资料") },
                                                )
                                                DropdownMenu(knowledgeMenu, { knowledgeMenu = false }) {
                                                    val groups = library.filter { it.kind == LibraryKind.SOURCE }
                                                        .map { it.collection }.filter { it.isNotBlank() }.distinct().sorted()
                                                    val options = listOf(null, "") + groups
                                                    options.forEach { group ->
                                                        DropdownMenuItem(
                                                            text = { Text(group?.ifBlank { "全部知识资料" } ?: "关闭引用") },
                                                            onClick = {
                                                                knowledgeSelection = group
                                                                knowledgeMenu = false
                                                            },
                                                        )
                                                    }
                                                }
                                            }
                                        }
                                    }
                                }
                            }
                            currentDropHint?.let { hint ->
                                Surface(
                                    Modifier.align(Alignment.Center),
                                    shape = MaterialTheme.shapes.large,
                                    color = colors.tertiaryContainer,
                                    contentColor = colors.onTertiaryContainer,
                                ) {
                                    Text(
                                        hint.label, Modifier.padding(horizontal = 16.dp, vertical = 8.dp),
                                        style = MaterialTheme.typography.labelLarge,
                                    )
                                }
                            }
                        }
                        if (centerComposer) Spacer(Modifier.weight(1f))
                    }
                }
                conversationExport?.let { snapshot ->
                    MarkdownExportDialog(snapshot.messages.sumOf { it.images.size }, singleMessage = false, close = { conversationExport = null }) { mode ->
                        conversationExport = null
                        saveConversationMarkdown(snapshot, mode)
                    }
                }
                if (showConversations && !sidebar) {
                    ConversationPicker(
                        liveConversations, active, ::selectSearchMatch, ::newConversation,
                        preferences.conversationSort, ::changeConversationSort, ::moveActiveConversation,
                        ::archiveConversations,
                        close = { showConversations = false },
                    )
                }
                messageEditor?.let { editor ->
                    val (index, message, branchDraft) = editor
                    val origin = active
                    fun finishEdit(text: String, sendBranch: Boolean) {
                        if (messageEditor !== editor) return
                        messageEditor = null
                        if (origin !== active || origin.request != null || origin.messages.getOrNull(index) !== message) {
                            workspaceError = "消息已变化，请重新打开编辑器。"
                        } else if (branchDraft) {
                            val branch = openConversation("${origin.title} · 分支", origin.messages.take(index), text, origin.presetId, message.images)
                            if (sendBranch) sendDraft(branch, null)
                        } else if (!origin.editMessage(index, message, text)) {
                            workspaceError = "无法保存此消息。"
                        }
                    }
                    val title = when {
                        branchDraft -> "编辑消息并另建分支"
                        message.role == "user" -> "编辑提问原文"
                        else -> "编辑回复正文"
                    }
                    val hint = if (!branchDraft && message.role == "user" && index < origin.messages.lastIndex)
                        "已有回复会保留，后续请求将使用修改后的提问。" else null
                    EditTextDialog(title, message.content, 4, close = { messageEditor = null }, hint = hint,
                        extraAction = if (branchDraft) { text ->
                            OutlinedButton(onClick = { finishEdit(text, true) }, enabled = text.isNotBlank()) {
                                Text("创建分支并发送")
                            }
                        } else null,
                        saveLabel = if (branchDraft) "仅创建分支草稿" else "保存") { finishEdit(it, false) }
                }
                workspaceError?.let { error ->
                    AlertDialog(
                        onDismissRequest = { workspaceError = null },
                        title = { Text("操作失败") },
                        text = {
                            Column(Modifier.fillMaxWidth().settingsVerticalScroll()) {
                                SelectionContainer { Text(error) }
                            }
                        },
                        confirmButton = { TextButton(onClick = { workspaceError = null }) { Text("关闭") } },
                    )
                }
                val closePanel = {
                    messageToolSource = null
                    dialog = null
                }
                val settingsTool = dialog?.takeIf {
                    settingsOpen && settingsSection == SettingsSection.TOOLS &&
                        (it == WorkspacePanel.QUICK || it == WorkspacePanel.BACKUP ||
                            it == WorkspacePanel.TRANSLATE || it == WorkspacePanel.WEB ||
                            it == WorkspacePanel.IMAGE || it == WorkspacePanel.VOICE || it == WorkspacePanel.GATEWAY)
                }
                val restoreFromBackup: suspend (SavedStudio) -> Unit = { restored ->
                    persistenceLock.withLock {
                        val matchingIds = restored.matchingProviderIds(providers)
                        val restoredWithKeys = restored.copy(savedKeys = savedKeys.filterKeys { it in matchingIds })
                            .ensureActiveConversation()
                        withContext(NonCancellable) {
                            saveStudio(restoredWithKeys)
                            saveError = false
                            conversations.forEach { it.request?.cancel() }
                            savedKeys.keys.retainAll(restoredWithKeys.savedKeys.keys)
                            sessionKeys.keys.retainAll(matchingIds)
                            conversations.clear()
                            conversations.addAll(restoredWithKeys.conversations.map(::Conversation))
                            active = conversations.first { it.id == restoredWithKeys.activeId }
                            tabs.clear()
                            tabs.add(active.id)
                            detachedId = null
                            providers.clear()
                            providers.addAll(restored.providers)
                            providerId = restored.providerId
                            preferences = restored.preferences
                            settingsDraft = restored.preferences.copy(modelRequestMode = ModelRequestMode.NATIVE)
                            requestModeDraft = restored.preferences.modelRequestMode
                            translationHistory.clear()
                            translationHistory.addAll(restored.translationHistory)
                            library.clear()
                            library.addAll(restored.library)
                        }
                    }
                }
                val editingProvider = providerEditor?.takeIf { settingsSection == SettingsSection.PROVIDERS }
                val editingDocument = libraryEditor?.takeIf { settingsSection == SettingsSection.LIBRARY }
                val settingsDetailTitle = when {
                    settingsTool == WorkspacePanel.TRANSLATE -> "文本翻译"
                    settingsTool != null -> settingsTool.label
                    editingProvider != null -> "供应商配置"
                    editingDocument?.kind == LibraryKind.FILE -> "文件预览"
                    editingDocument != null -> "编辑${editingDocument.kind.label}"
                    else -> null
                }
                val leaveSettingsDetail: (() -> Unit)? = when {
                    settingsTool != null -> closePanel
                    editingProvider != null -> ({ providerEditor = null })
                    editingDocument != null -> ({ libraryEditor = null })
                    else -> null
                }
                val acceptQuickReply: (String, String) -> Unit = { prompt, reply ->
                    openConversation(prompt.take(32), listOf(
                        Message("user", prompt),
                        Message("assistant", reply, modelLabel = "${provider.name} · ${provider.model}"),
                    ))
                    settingsOpen = false
                    closePanel()
                }
                if (settingsOpen) {
                    var editorDirty by remember { mutableStateOf(false) }
                    var pendingDiscard by remember { mutableStateOf<(() -> Unit)?>(null) }
                    fun navigate(discardRequired: Boolean, action: () -> Unit) {
                        if (discardRequired) pendingDiscard = action else action()
                    }
                    WorkspaceSettingsDialog(
                        section = settingsSection,
                        compact = maxWidth < 690.dp,
                        select = { next ->
                            navigate(editorDirty) {
                                leaveSettingsDetail?.invoke()
                                settingsSection = next
                            }
                        },
                        close = {
                            navigate(editorDirty || settingsDraft != appearance || requestModeDraft != requestMode) {
                                settingsDraft = appearance
                                requestModeDraft = requestMode
                                leaveSettingsDetail?.invoke()
                                settingsOpen = false
                            }
                        },
                        detailTitle = settingsDetailTitle,
                        leaveDetail = leaveSettingsDetail?.let { leave -> { navigate(editorDirty, leave) } },
                    ) { section ->
                        when (section) {
                            SettingsSection.APPEARANCE -> StudioPreferences(
                                current = appearance,
                                draft = settingsDraft,
                                update = { settingsDraft = it },
                                save = {
                                    preferences = it.copy(modelRequestMode = preferences.modelRequestMode)
                                    settingsDraft = it
                                },
                            )
                            SettingsSection.MODEL_REQUEST -> ModelRequestSettings(
                                current = requestMode,
                                draft = requestModeDraft,
                                update = { requestModeDraft = it },
                                save = {
                                    preferences = preferences.copy(modelRequestMode = it)
                                    requestModeDraft = it
                                },
                            )
                            SettingsSection.PROVIDERS -> if (editingProvider != null) {
                                if (editingProvider.protocol == ProviderProtocol.CODEX) {
                                    CodexProviderEditor(editingProvider, reportDirty = { editorDirty = it }) { profile ->
                                        val index = providers.indexOfFirst { it.id == profile.id }
                                        if (index == -1) providers.add(profile) else providers[index] = profile
                                        providerId = profile.id
                                        providerEditor = null
                                    }
                                } else ProviderEditor(
                                    profile = editingProvider,
                                    requestMode = requestMode,
                                    initialKey = sessionKeys[editingProvider.id].orEmpty(),
                                    initiallyRemembered = editingProvider.id in savedKeys,
                                    presetModels = library.asSequence().filter { it.kind == LibraryKind.CHAT_PRESET }
                                        .mapNotNull { it.readChatPreset() }.filter { it.providerId == editingProvider.id }
                                        .map { it.model.trim() }.filter(String::isNotEmpty).toSet(),
                                    reportDirty = { editorDirty = it },
                                    save = { profile, apiKey, rememberKey ->
                                        val index = providers.indexOfFirst { it.id == profile.id }
                                        if (index == -1) {
                                            providers.add(profile)
                                            providerId = profile.id
                                        } else {
                                            providers[index] = profile
                                        }
                                        if (apiKey.isBlank()) sessionKeys.remove(profile.id)
                                        else sessionKeys[profile.id] = apiKey
                                        if (rememberKey && apiKey.isNotBlank()) savedKeys[profile.id] = apiKey
                                        else savedKeys.remove(profile.id)
                                        providerEditor = null
                                    },
                                )
                            } else ProviderSettings(
                                profiles = providers,
                                selectedId = defaultProvider.id,
                                pickModel = ::pickModel,
                                toggleModelPin = ::toggleProviderModelPin,
                                select = { providerId = it },
                                edit = { providerEditor = it },
                                delete = { id ->
                                    val fallback = providers.firstOrNull { it.id != id }
                                    if (fallback != null) {
                                        if (providerId == id) providerId = fallback.id
                                        providers.removeAll { it.id == id }
                                        sessionKeys.remove(id)
                                        savedKeys.remove(id)
                                        val remainingIds = providers.map { it.id }.toSet()
                                        library.indices.forEach { index ->
                                            library[index] = library[index].clearMissingChatProvider(remainingIds)
                                        }
                                    }
                                },
                            )
                            SettingsSection.LIBRARY -> WorkspaceLibrary(
                                library,
                                provider = provider,
                                apiKey = sessionKeys[provider.id].orEmpty(),
                                requestMode = requestMode,
                                save = { item ->
                                    val index = library.indexOfFirst { it.id == item.id }
                                    if (index < 0) library.add(item) else library[index] = item
                                },
                                remove = { item ->
                                    library.remove(item)
                                    if (item.kind == LibraryKind.SOURCE) {
                                        library.removeAll {
                                            it.kind == LibraryKind.VECTOR_INDEX &&
                                                (it.collection.isBlank() || it.collection == item.collection)
                                        }
                                    }
                                },
                                onInsert = ::insertFromSettings,
                                initialSection = initialLibraryKind,
                                editing = libraryEditor,
                                edit = { libraryEditor = it },
                                reportDocumentDirty = { editorDirty = it },
                            )
                            SettingsSection.ARCHIVE -> ArchivedConversations(
                                archivedConversations, saveError, { saveAttempt++ }, restoringArchive, ::restoreArchivedConversations,
                            )
                            SettingsSection.TOOLS -> when (settingsTool) {
                                WorkspacePanel.QUICK -> QuickChatForm(provider, sessionKeys[provider.id].orEmpty(), requestMode, acceptQuickReply)
                                WorkspacePanel.BACKUP -> BackupSettings(::snapshot, restoreFromBackup)
                                WorkspacePanel.GATEWAY -> GatewaySettings(gateway, gatewayBusy, gatewayError, ::toggleGateway)
                                WorkspacePanel.TRANSLATE -> TranslationSettings(
                                    provider, sessionKeys[provider.id].orEmpty(), requestMode,
                                    initialSource = messageToolSource?.takeIf { it.first == WorkspacePanel.TRANSLATE }?.second.orEmpty(),
                                    history = translationHistory.toList(), record = { translationHistory.add(0, it) },
                                    setStarred = { id, starred ->
                                        val index = translationHistory.indexOfFirst { it.id == id }
                                        if (index >= 0) translationHistory[index] = translationHistory[index].copy(starred = starred)
                                    },
                                    remove = { id -> translationHistory.removeAll { it.id == id } }, insert = {
                                        insertFromSettings(it)
                                        closePanel()
                                    },
                                )
                                WorkspacePanel.WEB -> WebToolsSettings(
                                    searchApiKey,
                                    updateKey = { searchApiKey = it },
                                    saveSource = { page ->
                                        library.add(LibraryItem(Uuid.random().toString(), LibraryKind.SOURCE, page.title,
                                            "${page.url}\n\n${page.summary}"))
                                    },
                                    insert = {
                                        insertFromSettings(it)
                                        closePanel()
                                    },
                                )
                                WorkspacePanel.IMAGE -> ImageStudioSettings(
                                    provider, sessionKeys[provider.id].orEmpty(), requestMode,
                                    store = { library.add(it.asLibraryItem(Uuid.random().toString())) },
                                )
                                WorkspacePanel.VOICE -> VoiceStudioSettings(
                                    provider, sessionKeys[provider.id].orEmpty(), requestMode,
                                    initialText = messageToolSource?.takeIf { it.first == WorkspacePanel.VOICE }?.second
                                        ?: active.messages.lastOrNull { it.role == "assistant" }?.content.orEmpty(),
                                    insert = {
                                        insertFromSettings(it)
                                        closePanel()
                                    },
                                    store = { library.add(it.asLibraryItem(Uuid.random().toString())) },
                                )
                                else -> WorkspaceToolSections {
                                    messageToolSource = null
                                    dialog = it
                                }
                            }
                        }
                    }
                    pendingDiscard?.let { proceed ->
                        ConfirmAction(
                            title = "放弃未保存的修改？",
                            action = "放弃修改",
                            close = { pendingDiscard = null },
                            confirm = {
                                pendingDiscard = null
                                proceed()
                            },
                        )
                    }
                }
                when (dialog) {
                    WorkspacePanel.QUICK -> if (settingsTool != WorkspacePanel.QUICK) {
                        QuickChatForm(provider, sessionKeys[provider.id].orEmpty(), requestMode, acceptQuickReply, closePanel)
                    }
                    WorkspacePanel.GATEWAY -> Unit
                    WorkspacePanel.MINI_APPS -> MiniAppsDialog(
                        library.filter { it.kind == LibraryKind.MINI_APP }, save = { app ->
                            val index = library.indexOfFirst { it.id == app.id }
                            if (index >= 0) library[index] = app else library.add(app)
                        }, delete = { library.remove(it) }, openLocal = { app ->
                            check(!gatewayBusy) { "正在切换本地服务，请稍后再试。" }
                            val listening = gateway ?: try {
                                gatewayBusy = true
                                startGateway(gatewayConfigs).also { gateway = it }
                            } finally {
                                gatewayBusy = false
                            }
                            val id = requireNotNull(Uuid.parseOrNull(app.id)) { "网页应用 ID 无效。" }
                            listening.baseUrl.removeSuffix("/v1") + "/mini/$id"
                        }, close = closePanel,
                    )
                    WorkspacePanel.RENAME -> EditTextDialog("重命名对话", active.title, close = closePanel) {
                        active.title = it
                        closePanel()
                    }
                    WorkspacePanel.DELETE -> ConfirmAction("删除「${active.title}」？", "删除", closePanel) {
                        deleteConversation()
                        closePanel()
                    }
                    WorkspacePanel.PRESETS -> ChatPresetsDialog(
                        library.filter { it.kind == LibraryKind.CHAT_PRESET }, providers, active.presetId,
                        select = {
                            active.presetId = it
                            settingsOpen = false
                        },
                        save = { item ->
                            val index = library.indexOfFirst { it.id == item.id }
                            if (index < 0) library.add(item) else library[index] = item
                        },
                        delete = { item ->
                            library.remove(item)
                            conversations.filter { it.presetId == item.id }.forEach { it.presetId = null }
                        },
                        close = closePanel,
                    )
                    WorkspacePanel.INDEX -> KnowledgeIndexDialog(
                        library, providers, sessionKeys, requestMode, save = { item ->
                            val index = library.indexOfFirst { it.id == item.id }
                            if (index < 0) library.add(item) else library[index] = item
                        }, remove = { library.remove(it) }, close = closePanel,
                    )
                    WorkspacePanel.TRANSLATE -> Unit
                    WorkspacePanel.WEB -> Unit
                    WorkspacePanel.IMAGE -> Unit
                    WorkspacePanel.VOICE -> Unit
                    WorkspacePanel.COMPARE -> {
                        val chat = active
                        val message = remember(chat.id) { chat.draftMessage() }
                        if (message != null) {
                            val history = remember(chat.id, message) {
                                val group = knowledgeSelection
                                val context = if (group == null) "" else relevantPassages(
                                    message.content, library.filter { group.isBlank() || it.collection == group },
                                )
                                val messages = chat.messages + message
                                requestHistory(messages, chatPreset?.prompt?.takeIf { it.isNotBlank() }
                                    ?: preferences.systemPrompt, context, chatPreset?.contextMessages)
                            }
                            CompareDialog(providers.filter { it.supportedOnPlatform(codexAvailable) }, sessionKeys, history, requestMode, adopt = { answer ->
                                if (chat in conversations && chat.archivedAt == null && chat !in archiving) {
                                    chat.commitDraft(message)
                                    chat.messages.add(answer)
                                }
                                closePanel()
                            }, close = closePanel)
                        }
                    }
                    WorkspacePanel.BACKUP -> Unit
                    null -> Unit
                }
            }
        }
        val detached = detachedId?.let { id -> liveConversations.firstOrNull { it.id == id } }
        if (canDetachWorkspaceWindow && detached != null) {
            DetachedWorkspaceWindow(detached.title, pinnedWindow, close = { detachedId = null }) {
                StudioMaterial(useDark, preferences.accent, preferences.desktopScale, preferences.codeWrapMode,
                    preferences.showCodeLineNumbers, preferences.collapseLongCode) {
                    WorkspaceFeedbackSurface(remember { SnackbarHostState() }) {
                        var showQuestions by remember(detached) { mutableStateOf(false) }
                        Column(Modifier.fillMaxSize()) {
                            Surface(color = MaterialTheme.colorScheme.surfaceContainer) {
                                Row(
                                    Modifier.fillMaxWidth().heightIn(min = 56.dp).padding(horizontal = 16.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                                ) {
                                    Text(detached.title, Modifier.weight(1f).semantics { heading() },
                                        maxLines = 2, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.titleLarge)
                                    TextButton(
                                        enabled = detached.messages.any { it.isQuestion },
                                        onClick = { showQuestions = true },
                                    ) { Text("提问导航") }
                                    FilterChip(
                                        selected = pinnedWindow, onClick = { pinnedWindow = !pinnedWindow },
                                        label = { Text("窗口置顶") },
                                        leadingIcon = if (pinnedWindow) {
                                            { StudioGlyph(StudioIcon.CHECK, modifier = Modifier.size(16.dp)) }
                                        } else null,
                                    )
                                }
                            }
                            HorizontalDivider()
                            MessageList(
                                detached, edit = null, branch = null,
                                renderUserMarkdown = preferences.renderUserMarkdown, chatFontSize = preferences.chatFontSize,
                                questionNavigationOpen = showQuestions, closeQuestionNavigation = { showQuestions = false },
                                modifier = Modifier.weight(1f).fillMaxWidth(),
                            )
                        }
                    }
                }
            }
        }
    }
}

private enum class WorkspacePanel(val label: String = "") {
    RENAME, DELETE, COMPARE, PRESETS("对话预设"), TRANSLATE("翻译"), BACKUP("备份与恢复"),
    WEB("网页搜索与阅读"), IMAGE("图像创作"), VOICE("语音工具"), QUICK("快速问答"),
    GATEWAY("本机 API 网关"), MINI_APPS("网页应用"), INDEX("知识库向量索引");

}

@Composable
private fun WorkspaceToolSections(open: (WorkspacePanel) -> Unit) {
    val groups = listOf(
        "对话与知识" to listOf(WorkspacePanel.QUICK, WorkspacePanel.PRESETS, WorkspacePanel.INDEX),
        "内容与创作" to listOf(WorkspacePanel.TRANSLATE, WorkspacePanel.WEB, WorkspacePanel.IMAGE, WorkspacePanel.VOICE),
        "集成与数据" to listOf(WorkspacePanel.MINI_APPS, WorkspacePanel.GATEWAY, WorkspacePanel.BACKUP),
    )
    BoxWithConstraints(Modifier.fillMaxSize()) {
        val columns = if (maxWidth >= 520.dp) 3 else 2
        val colors = MaterialTheme.colorScheme
        Column(
            Modifier.fillMaxSize().settingsVerticalScroll(),
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            groups.forEach { (title, tools) ->
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text(
                        title,
                        Modifier.padding(start = 4.dp).semantics { heading() },
                        color = colors.onSurfaceVariant,
                        style = MaterialTheme.typography.titleSmall,
                    )
                    tools.chunked(columns).forEach { row ->
                        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            row.forEach { tool ->
                                Surface(
                                    onClick = { open(tool) },
                                    modifier = Modifier.weight(1f),
                                    shape = MaterialTheme.shapes.medium,
                                    color = colors.surfaceContainerHigh,
                                ) {
                                    Row(
                                        Modifier.heightIn(min = 48.dp).padding(horizontal = 12.dp, vertical = 6.dp),
                                        horizontalArrangement = Arrangement.spacedBy(4.dp),
                                        verticalAlignment = Alignment.CenterVertically,
                                    ) {
                                        Text(tool.label, Modifier.weight(1f), style = MaterialTheme.typography.labelLarge)
                                        StudioGlyph(StudioIcon.NEXT, modifier = Modifier.size(14.dp))
                                    }
                                }
                            }
                            repeat(columns - row.size) { Spacer(Modifier.weight(1f)) }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun ConversationPicker(
    conversations: List<Conversation>,
    active: Conversation,
    select: (Conversation, Int?) -> Unit,
    create: () -> Unit,
    sort: ConversationSort,
    changeSort: (ConversationSort) -> Unit,
    moveActive: (Boolean) -> Unit,
    archive: (List<Conversation>, (String?) -> Unit) -> Unit,
    close: () -> Unit,
) {
    Dialog(onDismissRequest = close, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        BoxWithConstraints(Modifier.fillMaxSize().safeDrawingPadding().imePadding().padding(8.dp)) {
            val alignment = if (maxHeight < 440.dp) Alignment.TopCenter else Alignment.Center
            Surface(
                Modifier.align(alignment).widthIn(max = 520.dp).fillMaxWidth().heightIn(max = 560.dp),
                shape = MaterialTheme.shapes.extraLarge,
                color = MaterialTheme.colorScheme.surface,
            ) {
                Column(Modifier.fillMaxWidth()) {
                    Row(
                        Modifier.fillMaxWidth().heightIn(min = 56.dp).padding(start = 16.dp, end = 8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text("对话", Modifier.weight(1f).semantics { heading() },
                            style = MaterialTheme.typography.headlineSmall)
                        TextButton(onClick = create) {
                            StudioGlyph(StudioIcon.ADD, modifier = Modifier.size(16.dp))
                            Spacer(Modifier.width(4.dp))
                            Text("新建")
                        }
                        IconButton(onClick = close) { StudioGlyph(StudioIcon.CLOSE, "关闭对话列表") }
                    }
                    HorizontalDivider()
                    ConversationList(
                        conversations, active, select, create = null,
                        modifier = Modifier.fillMaxWidth().padding(start = 12.dp, end = 12.dp, top = 8.dp, bottom = 20.dp),
                        sort = sort, changeSort = changeSort, moveActive = moveActive, archive = archive,
                    )
                }
            }
        }
    }
}

@Composable
private fun ConversationList(
    conversations: List<Conversation>,
    active: Conversation,
    select: (Conversation, Int?) -> Unit,
    create: (() -> Unit)?,
    modifier: Modifier,
    sort: ConversationSort,
    changeSort: (ConversationSort) -> Unit,
    moveActive: (Boolean) -> Unit,
    archive: (List<Conversation>, (String?) -> Unit) -> Unit,
) {
    var query by remember { mutableStateOf("") }
    var selecting by remember { mutableStateOf(false) }
    var selectedChats by remember { mutableStateOf<Set<Conversation>>(emptySet()) }
    var archivingSelection by remember { mutableStateOf(false) }
    var archiveError by remember { mutableStateOf<String?>(null) }
    var searchFocused by remember { mutableStateOf(false) }
    fun leaveSelection() {
        selecting = false
        selectedChats = emptySet()
        archiveError = null
    }
    val colors = MaterialTheme.colorScheme
    val listState = rememberLazyListState()
    fun filter(value: String) {
        query = value
        if (selecting) selectedChats = selectedChats.filterTo(mutableSetOf()) { it.searchMatch(value) != null }
        archiveError = null
        listState.requestScrollToItem(0)
    }
    val ordered by remember(conversations, sort) { derivedStateOf { conversations.sortedConversations(sort) } }
    val matching = ordered.mapNotNull { chat ->
        chat.searchMatch(query)?.let { chat to it.excerpt }
    }
    val visibleSelected = if (selecting) matching.mapNotNull { (chat, _) -> chat.takeIf { it in selectedChats } } else emptyList()
    val eligible = if (selecting) matching.mapNotNull { (chat, _) -> chat.takeIf { it.canArchive } } else emptyList()
    val allSelected = eligible.isNotEmpty() && eligible.all { it in selectedChats }
    Column(
        modifier.onPreviewKeyEvent { event ->
            if (!selecting || archivingSelection || searchFocused || event.type != KeyEventType.KeyDown ||
                event.isShiftPressed || event.isAltPressed || !(event.isCtrlPressed xor event.isMetaPressed) || event.key != Key.A) {
                false
            } else {
                selectedChats = eligible.toSet()
                archiveError = null
                true
            }
        },
        verticalArrangement = Arrangement.spacedBy(if (create == null) 6.dp else 10.dp),
    ) {
        if (create != null) {
            Button(onClick = create, modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp)) {
                StudioGlyph(StudioIcon.ADD, modifier = Modifier.size(18.dp))
                Spacer(Modifier.width(8.dp))
                Text("新建对话")
            }
        }
        Row(verticalAlignment = Alignment.CenterVertically) {
            OutlinedTextField(
                query, ::filter, modifier = Modifier.weight(1f).onFocusChanged { searchFocused = it.hasFocus },
                enabled = !archivingSelection,
                leadingIcon = { StudioGlyph(StudioIcon.SEARCH, modifier = Modifier.size(18.dp)) },
                trailingIcon = if (query.isNotEmpty()) {
                    { IconButton(onClick = { filter("") }) { StudioGlyph(StudioIcon.CLOSE, "清除搜索", Modifier.size(18.dp)) } }
                } else null,
                placeholder = { Text("搜索对话") }, singleLine = true,
                shape = RoundedCornerShape(50),
                colors = OutlinedTextFieldDefaults.colors(unfocusedBorderColor = colors.outline),
            )
            if (selecting) {
                IconButton(onClick = ::leaveSelection, enabled = !archivingSelection) {
                    StudioGlyph(StudioIcon.CLOSE, "退出多选")
                }
            } else {
                val manualActions = sort.field == ConversationSortField.MANUAL && query.isBlank()
                ConversationSortMenu(
                    sort, change = {
                        changeSort(it)
                        listState.requestScrollToItem(0)
                    },
                    moveUp = if (manualActions && conversations.manualNeighbor(active, up = true) >= 0) ({ moveActive(true) }) else null,
                    moveDown = if (manualActions && conversations.manualNeighbor(active, up = false) >= 0) ({ moveActive(false) }) else null,
                    showManualActions = manualActions,
                    startSelection = { selecting = true },
                )
            }
        }
        if (selecting) {
            FlowRow(horizontalArrangement = Arrangement.spacedBy(4.dp), itemVerticalAlignment = Alignment.CenterVertically) {
                TextButton(
                    enabled = !archivingSelection && (eligible.isNotEmpty() || visibleSelected.isNotEmpty()),
                    onClick = {
                        selectedChats = if (allSelected || eligible.isEmpty()) emptySet() else eligible.toSet()
                        archiveError = null
                    },
                ) { Text(if (allSelected || eligible.isEmpty()) "清除选择" else "全选结果") }
                Button(
                    enabled = !archivingSelection && visibleSelected.isNotEmpty() && visibleSelected.all { it.canArchive },
                    onClick = {
                        if (visibleSelected.any { it !in conversations || it.searchMatch(query) == null }) {
                            archiveError = "筛选结果已变化，请调整选择后重试。"
                        } else {
                            archivingSelection = true
                            archiveError = null
                            archive(visibleSelected) { error ->
                                archivingSelection = false
                                if (error == null) leaveSelection() else archiveError = error
                            }
                        }
                    },
                ) {
                    Text(when {
                        archivingSelection -> "正在保存"
                        visibleSelected.isEmpty() -> "归档所选"
                        else -> "归档 ${visibleSelected.size} 条"
                    })
                }
            }
            archiveError?.let {
                Text(it, Modifier.semantics { liveRegion = LiveRegionMode.Polite }, color = colors.error,
                    style = MaterialTheme.typography.bodySmall)
            }
        }
        LazyColumn(
            Modifier.weight(1f, fill = false).settingsTouchScroll(listState),
            state = listState,
            verticalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            if (matching.isEmpty()) item {
                Text("没有匹配的对话", Modifier.padding(12.dp), color = colors.onSurfaceVariant)
            }
            items(matching, key = { it.first.id }) { (chat, excerpt) ->
                val selected = if (selecting) chat in selectedChats else chat == active
                val allowSelection = !archivingSelection && (chat.canArchive || selected)
                val shape = RoundedCornerShape(if (selected) 24.dp else 14.dp)
                val interaction = if (selecting) {
                    Modifier.toggleable(selected, enabled = allowSelection, role = Role.Checkbox) { checked ->
                        selectedChats = if (checked) selectedChats + chat else selectedChats - chat
                        archiveError = null
                    }
                } else {
                    Modifier.selectable(selected, role = Role.Button, onClick = { select(chat, chat.searchMatch(query)?.messageIndex) })
                }
                Surface(
                    modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp).clip(shape).then(interaction),
                    shape = shape,
                    color = if (selected) colors.primaryContainer else Color.Transparent,
                    contentColor = if (selected) colors.onPrimaryContainer else colors.onSurfaceVariant,
                ) {
                    Row(
                        Modifier.heightIn(min = 44.dp).padding(horizontal = 12.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        if (selecting) {
                            Checkbox(checked = selected, enabled = allowSelection, onCheckedChange = null)
                        } else {
                            StudioGlyph(if (chat.pinned) StudioIcon.PIN else StudioIcon.CHAT,
                                if (chat.pinned) "置顶" else null, Modifier.size(16.dp))
                        }
                        Column(Modifier.weight(1f).padding(vertical = 6.dp)) {
                            Text(chat.title, maxLines = 1,
                                overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.labelLarge)
                            val supporting = when {
                                selecting && chat.pinned -> "已置顶"
                                selecting && chat.request != null -> "正在回复…"
                                excerpt.isNotEmpty() -> excerpt
                                chat.request != null -> "正在回复…"
                                chat.draft.isNotBlank() -> "草稿 · ${chat.draft.trimStart()}"
                                chat.draftImages.isNotEmpty() -> "待发送图片 · ${chat.draftImages.joinToString { it.name }}"
                                else -> null
                            }
                            if (supporting != null) {
                                Text(supporting, maxLines = if (excerpt.isEmpty()) 1 else 2,
                                    overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.bodySmall)
                            }
                        }
                    }
                }
            }
        }
    }
}

private data class MessageEdit(val index: Int, val message: Message, val branchDraft: Boolean = false)

@Composable
private fun MessageList(
    chat: Conversation,
    edit: ((MessageEdit) -> Unit)?,
    quote: ((Int, Message) -> Unit)? = null,
    branch: ((Int) -> Unit)?,
    modifier: Modifier,
    renderUserMarkdown: Boolean,
    chatFontSize: Int,
    compact: Boolean = false,
    openMessageTool: ((WorkspacePanel, String) -> Unit)? = null,
    createLibraryDraft: ((Message, LibraryKind) -> Unit)? = null,
    foundMessage: Int? = null,
    questionNavigationOpen: Boolean = false,
    closeQuestionNavigation: () -> Unit = {},
    retry: (() -> Unit)? = null,
    replyInBranch: ((Conversation, Int, Message) -> Unit)? = null,
    delete: ((Int, Message) -> Unit)? = null,
    position: ChatReadingPosition = remember(chat) { ChatReadingPosition() },
) {
    var pendingDelete by remember(chat) { mutableStateOf<Pair<Int, Message>?>(null) }
    pendingDelete?.let { (index, message) ->
        AlertDialog(
            onDismissRequest = { pendingDelete = null },
            title = { Text("删除这条消息？") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(message.content.ifBlank { message.images.joinToString { it.name } }, maxLines = 3, overflow = TextOverflow.Ellipsis)
                    Text("仅移除所选消息。后续请求将使用剩余的对话内容。")
                }
            },
            confirmButton = {
                TextButton(enabled = chat.request == null, onClick = {
                    pendingDelete = null
                    delete?.invoke(index, message)
                }) { Text("删除", color = MaterialTheme.colorScheme.error) }
            },
            dismissButton = { TextButton(onClick = { pendingDelete = null }) { Text("取消") } },
        )
    }
    val exportScope = rememberCoroutineScope()
    val exportFeedback = LocalCodeFileFeedback.current
    var exporting by remember { mutableStateOf(false) }
    var selecting by remember(chat) { mutableStateOf(false) }
    val selected = remember(chat) { mutableStateMapOf<Int, Message>() }
    fun streamingReply() = chat.messages.lastOrNull()?.takeIf { it.incomplete && chat.request != null }
    val selectedIndices by remember(chat) { derivedStateOf { selectedMessageIndices(chat.messages, selected, streamingReply()) } }
    val selectionCount = selectedIndices.size
    var pendingExport by remember(chat) { mutableStateOf<Pair<String, Message>?>(null) }
    var pendingBatch by remember(chat) { mutableStateOf<SavedConversation?>(null) }
    var exportError by remember { mutableStateOf<String?>(null) }

    fun runMessageExport(batch: Boolean = false, export: suspend () -> Int?) {
        if (exporting) return
        exporting = true
        exportScope.launch(start = CoroutineStart.UNDISPATCHED) {
            val result = try {
                export()
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (failure: Exception) {
                exportError = failure.message ?: "无法保存 Markdown 文件。"
                null
            } finally {
                exporting = false
            }
            if (result != null) {
                if (batch) {
                    selected.clear()
                    selecting = false
                }
                exportFeedback?.showSnackbar(when {
                    result > 0 -> "已导出，$result 张无法读取的图片仅保留文件名。"
                    batch -> "已导出所选消息。"
                    else -> "已导出消息。"
                })
            }
        }
    }

    fun exportSelection(snapshot: SavedConversation, mode: MarkdownExportMode) {
        runMessageExport(batch = true) { exportConversationMarkdown(snapshot, mode, "kherry-selected-messages") }
    }

    fun prepareSelectionExport() {
        val indices = selectedMessageIndices(chat.messages, selected, streamingReply())
        if (indices.isEmpty() || indices.size != selected.size) {
            exportError = "已选消息发生变化，请重新选择。"
            val remaining = indices.associateWith { chat.messages[it] }
            selected.clear()
            selected.putAll(remaining)
            return
        }
        val snapshot = SavedConversation(chat.id, "所选消息", messages = indices.map { chat.messages[it] })
        if (snapshot.messages.any { it.images.isNotEmpty() }) pendingBatch = snapshot
        else exportSelection(snapshot, MarkdownExportMode.FILENAMES)
    }

    pendingBatch?.let { snapshot ->
        MarkdownExportDialog(snapshot.messages.sumOf { it.images.size }, singleMessage = false, close = { pendingBatch = null }) { mode ->
            pendingBatch = null
            exportSelection(snapshot, mode)
        }
    }
    pendingExport?.let { (name, message) ->
        MarkdownExportDialog(message.images.size, singleMessage = true, close = { pendingExport = null }) { mode ->
            pendingExport = null
            runMessageExport { exportMessageMarkdown(name, message, mode) }
        }
    }
    exportError?.let { error ->
        AlertDialog(onDismissRequest = { exportError = null }, title = { Text("消息导出失败") },
            text = { SelectionContainer { Text(error) } },
            confirmButton = { TextButton(onClick = { exportError = null }) { Text("关闭") } })
    }
    var imageViewer by remember(chat) { mutableStateOf<Pair<Message, Int>?>(null) }
    imageViewer?.let { (message, start) ->
        if (chat.messages.any { it === message }) {
            ChatImageViewer(message.images, start, close = { imageViewer = null })
        } else {
            LaunchedEffect(message) { imageViewer = null }
        }
    }
    val state = position.list
    var outlineMessage by remember(chat) { mutableStateOf<Message?>(null) }
    var outlineJump by remember(chat) { mutableStateOf<Pair<Message, MarkdownHeadingJump>?>(null) }
    LaunchedEffect(position.following) {
        if (position.following) outlineJump = null
    }
    var locatedQuestion by remember(chat) { mutableStateOf<QuestionAnchor?>(null) }
    LaunchedEffect(locatedQuestion) {
        if (locatedQuestion != null) {
            delay(1600)
            locatedQuestion = null
        }
    }
    if (questionNavigationOpen) {
        QuestionNavigationDialog(chat, position, closeQuestionNavigation) navigate@{ question ->
            closeQuestionNavigation()
            val index = question.locateIn(chat.messages)
            if (index < 0) return@navigate
            outlineJump = null
            position.following = false
            val target = QuestionAnchor(index, question.message)
            position.selectedQuestion = target
            locatedQuestion = target
            state.requestScrollToItem(index)
        }
    }
    var messageViewport by remember(position) { mutableStateOf<LayoutCoordinates?>(null) }
    val headingTopMargin = with(LocalDensity.current) { 16.dp.toPx() }
    outlineMessage?.let { message ->
        MessageOutlineDialog(message.content, close = { outlineMessage = null }) navigate@{ anchor ->
            outlineMessage = null
            val index = chat.messages.indexOfFirst { it === message }
            if (index < 0 || message.incomplete) return@navigate
            position.selectedQuestion = null
            position.following = false
            if (state.layoutInfo.visibleItemsInfo.none { it.index == index }) state.requestScrollToItem(index)
            outlineJump = message to MarkdownHeadingJump(anchor) { request, heading ->
                try {
                    val viewport = messageViewport
                    if (!position.following && outlineJump?.second === request && viewport?.isAttached == true &&
                        heading.isAttached && chat.messages.getOrNull(index) === message) {
                        val offset = viewport.localPositionOf(heading, Offset.Zero).y
                        if (offset.isFinite()) state.scrollBy(offset - headingTopMargin)
                        delay(1600)
                    }
                } finally {
                    if (outlineJump?.second === request) outlineJump = null
                }
            }
        }
    }

    if (chat.messages.isEmpty()) {
        Box(modifier, contentAlignment = Alignment.Center) {
            Text("暂无消息", style = MaterialTheme.typography.titleLarge)
        }
        return
    }
    val selectedQuestion = position.selectedQuestion
    LaunchedEffect(state, selectedQuestion) {
        if (selectedQuestion == null) return@LaunchedEffect
        // Near the end, an earlier Markdown reply can finish measuring after the initial jump.
        snapshotFlow {
            val index = selectedQuestion.locateIn(chat.messages)
            index.takeIf { it >= 0 && !state.layoutInfo.isQuestionVisible(it) }
        }.filterNotNull().collect { index ->
            if (position.selectedQuestion === selectedQuestion && chat.messages.getOrNull(index) === selectedQuestion.message) {
                state.scrollToItem(index)
            }
        }
    }
    val waiting = chat.request != null && chat.messages.lastOrNull()?.incomplete == false
    val setDragging = remember(position) {
        { dragging: Boolean ->
            if (dragging) position.selectedQuestion = null
            position.following = !dragging && !state.canScrollForward
        }
    }
    val scrollObserver = remember(state) {
        object : NestedScrollConnection {
            override fun onPreScroll(available: Offset, source: NestedScrollSource): Offset {
                if (source == NestedScrollSource.UserInput && available.y != 0f) position.selectedQuestion = null
                if (source == NestedScrollSource.UserInput && available.y > 0f &&
                    (state.canScrollBackward || state.canScrollForward)) {
                    position.following = false
                }
                return Offset.Zero
            }

            override fun onPostScroll(consumed: Offset, available: Offset, source: NestedScrollSource): Offset {
                if (source == NestedScrollSource.UserInput && consumed.y + available.y < 0f && !state.canScrollForward) {
                    position.following = true
                }
                return Offset.Zero
            }

            override suspend fun onPostFling(consumed: Velocity, available: Velocity): Velocity {
                if (consumed.y + available.y < 0f && !state.canScrollForward) position.following = true
                return Velocity.Zero
            }
        }
    }
    LaunchedEffect(state) {
        // Follow the measured tail as Markdown grows, including a reply taller than the viewport.
        snapshotFlow {
            val layout = state.layoutInfo
            val index = layout.totalItemsCount - 2
            val height = layout.visibleItemsInfo.firstOrNull { it.index == index }?.size
            Triple(position.following && state.canScrollForward, index, height)
        }.collect { (follow, index, height) ->
            if (follow && position.following && index >= 0) {
                if (height == null) state.scrollToItem(index)
                val layout = state.layoutInfo
                val tailItem = layout.visibleItemsInfo.firstOrNull { it.index == index }
                if (tailItem != null) {
                    val bottom = tailItem.offset + tailItem.size.toLong() +
                        layout.afterContentPadding + layout.mainAxisItemSpacing + 1
                    val remaining = (bottom - layout.viewportEndOffset).coerceAtLeast(0)
                    if (position.following && remaining > 0) state.scrollBy(remaining.toFloat())
                }
            }
        }
    }
    MessageSelectionFrame(
        modifier, selecting, selectionCount, exporting,
        selectAll = {
            selected.clear()
            val streaming = streamingReply()
            chat.messages.forEachIndexed { index, message ->
                if (message.canExportSelection(streaming)) selected[index] = message
            }
        },
        cancel = {
            selected.clear()
            selecting = false
        },
        export = ::prepareSelectionExport,
    ) {
        LazyColumn(
            Modifier.fillMaxSize().nestedScroll(scrollObserver).settingsTouchScroll(state, setDragging)
                .onGloballyPositioned { messageViewport = it },
            state = state,
            contentPadding = PaddingValues(if (compact) 12.dp else 20.dp),
            verticalArrangement = Arrangement.spacedBy(if (compact) 6.dp else 16.dp),
        ) {
            itemsIndexed(chat.messages) { index, message ->
                if (message == contextBreak) {
                    Row(Modifier.fillMaxWidth().padding(vertical = 8.dp), verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                        HorizontalDivider(Modifier.weight(1f))
                        Text("新上下文", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        HorizontalDivider(Modifier.weight(1f))
                    }
                    return@itemsIndexed
                }
                val sent = message.role == "user"
                Column(Modifier.fillMaxWidth(), horizontalAlignment = if (sent) Alignment.End else Alignment.Start) {
                    val colors = MaterialTheme.colorScheme
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        if (foundMessage == index) StudioGlyph(StudioIcon.SEARCH, "查找命中", Modifier.size(18.dp))
                        Text(if (sent) "你" else "助手", style = MaterialTheme.typography.titleSmall)
                        if (!sent || message.edited) {
                            val status = when {
                                !message.incomplete -> null
                                chat.request != null && index == chat.messages.lastIndex -> "正在生成"
                                else -> "未完成"
                            }
                            val source = listOfNotNull(status, "已编辑".takeIf { message.edited }, message.modelLabel.takeUnless { sent }).joinToString(" · ")
                            if (source.isNotBlank()) {
                                Text(
                                    source, modifier = Modifier.widthIn(max = 232.dp).weight(1f, fill = false),
                                    maxLines = 1, overflow = TextOverflow.Ellipsis,
                                    color = colors.onSurfaceVariant, style = MaterialTheme.typography.labelMedium,
                                )
                            }
                        }
                        val canExportMessage = message.canExportSelection(streamingReply())
                        if (selecting && canExportMessage) {
                            Checkbox(
                                checked = index in selectedIndices,
                                enabled = !exporting,
                                onCheckedChange = { checked ->
                                    if (chat.messages.getOrNull(index) === message) {
                                        val remaining = selectedMessageIndices(chat.messages, selected, streamingReply())
                                            .associateWith { chat.messages[it] }
                                        selected.clear()
                                        selected.putAll(remaining)
                                        if (checked) selected[index] = message else selected.remove(index)
                                    }
                                },
                                modifier = Modifier.semantics { contentDescription = "选择第 ${index + 1} 条消息" },
                            )
                        }
                        var actions by remember { mutableStateOf(false) }
                        if (!selecting) Box {
                            IconButton(onClick = { actions = true }) {
                                StudioGlyph(StudioIcon.MORE, "消息操作", Modifier.size(16.dp))
                            }
                            DropdownMenu(actions, { actions = false }) {
                                DropdownMenuItem(text = { Text("复制") }, onClick = {
                                    copyText(message.content)
                                    actions = false
                                })
                                DropdownMenuItem(text = { Text("导出此消息为 Markdown") },
                                    enabled = !exporting && canExportMessage,
                                    onClick = {
                                        actions = false
                                        val name = "kherry-chat-${chat.id}-message-${index + 1}"
                                        if (message.images.isEmpty()) runMessageExport {
                                            exportMessageMarkdown(name, message, MarkdownExportMode.FILENAMES)
                                        } else pendingExport = name to message
                                    })
                                DropdownMenuItem(
                                    text = { Text("选择消息导出") },
                                    enabled = !exporting && canExportMessage,
                                    onClick = {
                                        actions = false
                                        position.following = false
                                        selected.clear()
                                        selected[index] = message
                                        selecting = true
                                    },
                                )
                                if (message.role == "assistant" && !message.incomplete && message.content.isNotBlank()) {
                                    if (quote != null) {
                                        DropdownMenuItem(text = { Text("引用到草稿") }, onClick = {
                                            actions = false
                                            quote(index, message)
                                        })
                                    }
                                    DropdownMenuItem(text = { Text("消息大纲") }, onClick = {
                                        actions = false
                                        outlineMessage = message
                                    })
                                }
                                if (openMessageTool != null && message.role == "assistant" && !message.incomplete && message.content.isNotBlank()) {
                                    DropdownMenuItem(text = { Text("在翻译工具中打开正文") }, onClick = {
                                        actions = false
                                        openMessageTool(WorkspacePanel.TRANSLATE, message.content)
                                    })
                                    DropdownMenuItem(text = { Text("在朗读工具中打开正文") }, onClick = {
                                        actions = false
                                        openMessageTool(WorkspacePanel.VOICE, message.content)
                                    })
                                }
                                if (createLibraryDraft != null && message.canSaveReplyText) {
                                    DropdownMenuItem(text = { Text("将回复存为笔记") }, onClick = {
                                        actions = false
                                        createLibraryDraft(message, LibraryKind.NOTE)
                                    })
                                    DropdownMenuItem(text = { Text("将回复加入知识资料") }, onClick = {
                                        actions = false
                                        createLibraryDraft(message, LibraryKind.SOURCE)
                                    })
                                }
                                if (edit != null && (sent || (message.role == "assistant" && !message.incomplete && message.content.isNotBlank()))) {
                                    DropdownMenuItem(text = { Text(if (sent) "编辑提问原文" else "编辑回复正文") }, enabled = chat.request == null, onClick = {
                                        actions = false
                                        edit(MessageEdit(index, message))
                                    })
                                }
                                if (edit != null && sent) {
                                    DropdownMenuItem(text = { Text("编辑并另建分支") }, enabled = chat.request == null, onClick = {
                                        actions = false
                                        edit(MessageEdit(index, message, branchDraft = true))
                                    })
                                }
                                if (branch != null) {
                                    DropdownMenuItem(text = { Text("创建分支") }, enabled = chat.request == null, onClick = {
                                        actions = false
                                        branch(index)
                                    })
                                }
                                if (replyInBranch != null && chat.replyBranchHistory(index, message) != null) {
                                    DropdownMenuItem(text = { Text("在新分支中回答此提问") }, enabled = chat.request == null, onClick = {
                                        actions = false
                                        replyInBranch(chat, index, message)
                                    })
                                }
                                if (delete != null) {
                                    DropdownMenuItem(text = { Text("删除此消息") }, enabled = chat.request == null,
                                        colors = MenuDefaults.itemColors(textColor = colors.error), onClick = {
                                            actions = false
                                            pendingDelete = index to message
                                        })
                                }
                            }
                        }
                    }
                    val questionLocated = locatedQuestion?.let { it.index == index && it.message === message } == true
                    Surface(
                        color = when {
                            questionLocated -> colors.secondaryContainer
                            sent -> colors.primaryContainer
                            else -> Color.Transparent
                        },
                        contentColor = when {
                            questionLocated -> colors.onSecondaryContainer
                            sent -> colors.onPrimaryContainer
                            else -> colors.onSurface
                        },
                        shape = if (sent) RoundedCornerShape(20.dp, 20.dp, 6.dp, 20.dp) else MaterialTheme.shapes.extraSmall,
                        modifier = Modifier.widthIn(max = 720.dp),
                    ) {
                        Column(
                            Modifier.padding(horizontal = if (sent) 14.dp else 0.dp, vertical = if (sent) 10.dp else 0.dp),
                            verticalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            message.images.forEachIndexed { attachmentIndex, attachment ->
                                val bytes = remember(attachment) { runCatching { attachment.bytes() }.getOrNull() }
                                Column(
                                    Modifier.clip(MaterialTheme.shapes.medium).clickable(
                                        role = Role.Button,
                                        onClickLabel = "查看图片 ${attachmentIndex + 1}",
                                        onClick = { imageViewer = message to attachmentIndex },
                                    ),
                                    verticalArrangement = Arrangement.spacedBy(4.dp),
                                ) {
                                    Text(attachment.name, style = MaterialTheme.typography.labelMedium)
                                    if (bytes == null) Text("无法读取此图片。") else ImagePreview(bytes)
                                }
                            }
                            ChatFontScale(chatFontSize) {
                                SelectionContainer {
                                    if (sent && !renderUserMarkdown) {
                                        Text(message.content)
                                    } else {
                                        val jump = outlineJump?.takeIf { it.first === message }?.second
                                        RichMarkdown(message.content, jump)
                                    }
                                }
                            }
                        }
                    }
                    if (retry != null && chat.request == null && index == chat.messages.lastIndex && chat.canRetryLast) {
                        TextButton(
                            onClick = retry,
                            contentPadding = PaddingValues(horizontal = if (sent) 12.dp else 0.dp),
                        ) { Text(if (sent) "重试回复" else "重新生成") }
                    }
                }
            }
            if (waiting) item(key = "waiting") {
                Column(Modifier.fillMaxWidth()) {
                    Row(
                        Modifier.heightIn(min = 48.dp),
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text("助手", style = MaterialTheme.typography.titleSmall)
                        chat.requestModelLabel?.let {
                            Text(it, modifier = Modifier.widthIn(max = 232.dp).weight(1f, fill = false),
                                maxLines = 1, overflow = TextOverflow.Ellipsis, color = MaterialTheme.colorScheme.onSurfaceVariant,
                                style = MaterialTheme.typography.labelMedium)
                        }
                    }
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                        CircularProgressIndicator(Modifier.size(16.dp), strokeWidth = 2.dp)
                        Text("正在等待回复…", Modifier.semantics { liveRegion = LiveRegionMode.Polite })
                    }
                }
            }
            item(key = "end") { Spacer(Modifier.height(1.dp)) }
        }
        if (!position.following && state.canScrollForward) {
            FilledTonalIconButton(
                onClick = position::followLatest,
                modifier = Modifier.align(Alignment.BottomEnd).padding(end = 18.dp, bottom = 8.dp),
            ) { StudioGlyph(StudioIcon.DOWN, "回到最新消息") }
        }
        if (state.canScrollBackward || state.canScrollForward) {
            ChatScrollbar(state, Modifier.align(Alignment.CenterEnd).fillMaxHeight().padding(vertical = 8.dp), setDragging)
        }
    }
}
