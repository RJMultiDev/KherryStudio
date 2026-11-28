package studio.kherry

import androidx.compose.foundation.background
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.gestures.scrollBy
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.dp
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.platform.UriHandler
import com.mikepenz.markdown.m3.Markdown
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.conflate
import kotlinx.coroutines.launch

private class Conversation(saved: SavedConversation) {
    val id = saved.id
    val messages = mutableStateListOf<Message>().apply { addAll(saved.messages) }
    var title by mutableStateOf(saved.title)
    var draft by mutableStateOf(saved.draft)
    var request by mutableStateOf<Job?>(null)
    var error by mutableStateOf<String?>(null)

    fun snapshot() = SavedConversation(id, title, draft, messages.toList())
}

@Composable
internal fun Studio(closeRequested: Boolean = false, finishClose: (saved: Boolean) -> Unit = {}) {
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
        MaterialTheme {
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
    ChatStudio(data, closeRequested, finishClose)
}

@Composable
private fun ChatStudio(initial: SavedStudio, closeRequested: Boolean, finishClose: (saved: Boolean) -> Unit) {
    val conversations = remember {
        mutableStateListOf<Conversation>().apply {
            addAll(initial.conversations.ifEmpty { listOf(SavedConversation(0)) }.map(::Conversation))
        }
    }
    var nextId by remember { mutableIntStateOf(conversations.maxOf { it.id } + 1) }
    var active by remember {
        mutableStateOf(conversations.firstOrNull { it.id == initial.activeId } ?: conversations.first())
    }
    val providers = remember {
        mutableStateListOf<ProviderProfile>().apply {
            addAll(initial.providers.ifEmpty { listOf(ProviderPreset.OPENAI.profile(0)) })
        }
    }
    var providerId by remember {
        mutableIntStateOf(providers.firstOrNull { it.id == initial.providerId }?.id ?: providers.first().id)
    }
    val provider = providers.firstOrNull { it.id == providerId } ?: providers.first()
    val savedKeys = remember { mutableStateMapOf<Int, String>().apply { putAll(initial.savedKeys) } }
    val sessionKeys = remember { mutableStateMapOf<Int, String>().apply { putAll(initial.savedKeys) } }
    var preferences by remember { mutableStateOf(initial.preferences) }
    var showPreferences by remember { mutableStateOf(false) }
    var showSettings by remember { mutableStateOf(false) }
    var showConversations by remember { mutableStateOf(false) }
    var saveError by remember { mutableStateOf(false) }
    var saveAttempt by remember { mutableIntStateOf(0) }
    val scope = rememberCoroutineScope()

    fun snapshot() = SavedStudio(
        conversations.map { it.snapshot() }, active.id, providers.toList(), providerId, savedKeys.toMap(), preferences,
    )

    suspend fun persist(snapshot: SavedStudio): Boolean {
        try {
            saveStudio(snapshot)
            saveError = false
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            saveError = true
        }
        return !saveError
    }

    LaunchedEffect(saveAttempt, closeRequested) {
        if (closeRequested) {
            conversations.forEach { it.request?.cancel() }
            finishClose(persist(snapshot()))
        } else {
            snapshotFlow { snapshot() }.conflate().collect {
                persist(it)
                delay(200)
            }
        }
    }

    fun newConversation() {
        active = Conversation(SavedConversation(nextId++))
        conversations.add(0, active)
        showConversations = false
    }

    fun requestReply(chat: Conversation) {
        val selectedProvider = provider
        val selectedKey = sessionKeys[selectedProvider.id].orEmpty()
        val history = buildList {
            if (preferences.systemPrompt.isNotBlank()) add(Message("system", preferences.systemPrompt))
            addAll(chat.messages.filterNot { it.incomplete })
        }
        chat.error = null
        chat.request = scope.launch(start = CoroutineStart.LAZY) {
            val reply = StringBuilder()
            try {
                streamReply(selectedProvider, selectedKey, history) { delta ->
                    val firstDelta = reply.isEmpty()
                    reply.append(delta)
                    val partial = Message("assistant", reply.toString(), incomplete = true)
                    if (firstDelta) chat.messages.add(partial)
                    else chat.messages[chat.messages.lastIndex] = partial
                }
                if (reply.isNotEmpty()) {
                    chat.messages[chat.messages.lastIndex] = Message("assistant", reply.toString())
                }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Exception) {
                chat.error = error.message ?: "请求失败。"
            } finally {
                chat.request = null
            }
        }
        chat.request?.start()
    }

    fun send() {
        val chat = active
        val prompt = chat.draft.trim()
        if (chat.request != null || prompt.isEmpty()) return
        chat.draft = ""
        if (chat.messages.isEmpty()) chat.title = prompt.take(32)
        chat.messages.add(Message("user", prompt))
        requestReply(chat)
    }

    fun retry() {
        val chat = active
        if (chat.request != null) return
        if (chat.messages.lastOrNull()?.incomplete == true) chat.messages.removeAt(chat.messages.lastIndex)
        if (chat.messages.lastOrNull()?.role == "user") requestReply(chat)
    }

    val useDark = preferences.theme == StudioTheme.DARK ||
        (preferences.theme == StudioTheme.SYSTEM && isSystemInDarkTheme())
    MaterialTheme(
        colorScheme = if (useDark) {
            darkColorScheme(
                primary = Color(0xFFAADBBD),
                primaryContainer = Color(0xFF234D38),
                onPrimaryContainer = Color(0xFFDDF2E4),
                surfaceVariant = Color(0xFF26362D),
            )
        } else lightColorScheme(
            primary = Color(0xFF30674B),
            background = Color(0xFFFCFDFB),
            surface = Color(0xFFFCFDFB),
            surfaceVariant = Color(0xFFEAF0EA),
            primaryContainer = Color(0xFFDDF2E4),
            onPrimaryContainer = Color(0xFF173C2A),
        ),
    ) {
        Surface(Modifier.fillMaxSize()) {
            BoxWithConstraints(Modifier.fillMaxSize().safeDrawingPadding().imePadding()) {
                val wide = maxWidth >= 720.dp
                Row(Modifier.fillMaxSize()) {
                    if (wide) {
                        Column(
                            Modifier.width(248.dp).fillMaxHeight()
                                .background(MaterialTheme.colorScheme.surfaceVariant).padding(16.dp),
                        ) {
                            Text("Kherry Studio", style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold)
                            Spacer(Modifier.height(16.dp))
                            ConversationList(conversations, active, { active = it }, ::newConversation, Modifier.weight(1f))
                            TextButton(onClick = { showSettings = true }) { Text("模型供应商") }
                            TextButton(onClick = { showPreferences = true }) { Text("聊天与外观") }
                        }
                    }
                    Column(Modifier.weight(1f).fillMaxHeight()) {
                        Row(
                            Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            if (!wide) {
                                TextButton(onClick = { showConversations = true }) { Text("对话") }
                            }
                            Text(active.title, Modifier.weight(1f), maxLines = 1, style = MaterialTheme.typography.titleMedium)
                            TextButton(
                                onClick = { showSettings = true },
                                modifier = Modifier.widthIn(max = if (wide) 360.dp else 156.dp),
                            ) {
                                Text("${provider.name} · ${provider.model}", maxLines = 1, overflow = TextOverflow.Ellipsis)
                            }
                        }
                        HorizontalDivider()
                        if (saveError) {
                            TextButton(onClick = { saveAttempt++ }) { Text("保存对话失败，点此重试") }
                        }
                        key(active.id) {
                            MessageList(active, Modifier.weight(1f).fillMaxWidth())
                        }
                        active.error?.let {
                            Text(it, Modifier.padding(horizontal = 16.dp, vertical = 8.dp), color = MaterialTheme.colorScheme.error)
                        }
                        val requesting = active.request != null
                        val last = active.messages.lastOrNull()
                        if (!requesting && (last?.role == "user" || last?.incomplete == true)) {
                            TextButton(onClick = ::retry, modifier = Modifier.padding(horizontal = 16.dp)) {
                                Text("重新生成")
                            }
                        }
                        Row(
                            Modifier.fillMaxWidth().padding(16.dp),
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            OutlinedTextField(
                                value = active.draft,
                                onValueChange = { active.draft = it },
                                modifier = Modifier.weight(1f),
                                placeholder = { Text("输入消息") },
                                maxLines = 5,
                                enabled = !requesting,
                                shape = RoundedCornerShape(16.dp),
                                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Send),
                                keyboardActions = KeyboardActions(onSend = { send() }),
                            )
                            if (requesting) {
                                OutlinedButton(onClick = { active.request?.cancel() }) { Text("停止") }
                            } else {
                                Button(onClick = ::send, enabled = active.draft.isNotBlank()) { Text("发送") }
                            }
                        }
                    }
                }
                if (showConversations && !wide) {
                    AlertDialog(
                        onDismissRequest = { showConversations = false },
                        title = { Text("对话") },
                        text = {
                            ConversationList(conversations, active, {
                                active = it
                                showConversations = false
                            }, ::newConversation, Modifier.heightIn(max = 330.dp))
                        },
                        confirmButton = {
                            TextButton(onClick = { showConversations = false }) { Text("关闭") }
                        },
                    )
                }
                if (showSettings) {
                    ProviderSettings(
                        profiles = providers,
                        selectedId = providerId,
                        sessionKeys = sessionKeys,
                        savedKeys = savedKeys,
                        preferences = {
                            showSettings = false
                            showPreferences = true
                        },
                        pickModel = { id, model ->
                            val index = providers.indexOfFirst { it.id == id }
                            if (index >= 0) {
                                providers[index] = providers[index].copy(model = model)
                                providerId = id
                            }
                        },
                        select = { providerId = it },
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
                        },
                        delete = { id ->
                            val fallback = providers.firstOrNull { it.id != id }
                            if (fallback != null) {
                                if (providerId == id) providerId = fallback.id
                                providers.removeAll { it.id == id }
                                sessionKeys.remove(id)
                                savedKeys.remove(id)
                            }
                        },
                        close = { showSettings = false },
                    )
                }
                if (showPreferences) {
                    StudioPreferences(
                        current = preferences,
                        save = {
                            preferences = it
                            showPreferences = false
                        },
                        close = { showPreferences = false },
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
    select: (Conversation) -> Unit,
    create: () -> Unit,
    modifier: Modifier,
) {
    LazyColumn(modifier, verticalArrangement = Arrangement.spacedBy(6.dp)) {
        item {
            Button(onClick = create, modifier = Modifier.fillMaxWidth()) { Text("＋ 新建对话") }
        }
        items(conversations, key = { it.id }) { chat ->
            FilterChip(
                selected = chat == active,
                onClick = { select(chat) },
                label = { Text(chat.title, maxLines = 1) },
                modifier = Modifier.fillMaxWidth(),
            )
        }
    }
}

@Composable
private fun MessageList(chat: Conversation, modifier: Modifier) {
    if (chat.messages.isEmpty()) {
        Box(modifier, contentAlignment = Alignment.Center) {
            Text("今天想聊些什么？", style = MaterialTheme.typography.headlineMedium)
        }
        return
    }
    val state = rememberLazyListState()
    val waiting = chat.request != null && chat.messages.lastOrNull()?.role == "user"
    val tail = chat.messages.lastOrNull()
    LaunchedEffect(chat.messages.size, waiting) {
        state.scrollToItem(chat.messages.lastIndex + if (waiting) 1 else 0)
        state.scrollBy(Float.MAX_VALUE)
    }
    LaunchedEffect(tail?.content?.length) {
        if (chat.request != null && state.layoutInfo.visibleItemsInfo.lastOrNull()?.index == chat.messages.lastIndex) {
            withFrameNanos { }
            state.scrollBy(Float.MAX_VALUE)
        }
    }
    val uriHandler = LocalUriHandler.current
    val webLinks = remember(uriHandler) {
        object : UriHandler {
            override fun openUri(uri: String) {
                if (uri.startsWith("https://", ignoreCase = true) || uri.startsWith("http://", ignoreCase = true)) {
                    runCatching { uriHandler.openUri(uri) }
                }
            }
        }
    }
    LazyColumn(
        modifier,
        state = state,
        contentPadding = PaddingValues(20.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        items(chat.messages) { message ->
            val sent = message.role == "user"
            Column(Modifier.fillMaxWidth(), horizontalAlignment = if (sent) Alignment.End else Alignment.Start) {
                Text(
                    when {
                        sent -> "你"
                        message.incomplete -> "助手 · 未完成"
                        else -> "助手"
                    },
                    style = MaterialTheme.typography.labelMedium,
                    modifier = Modifier.padding(bottom = 4.dp),
                )
                Surface(
                    color = if (sent) MaterialTheme.colorScheme.primaryContainer else MaterialTheme.colorScheme.surfaceVariant,
                    shape = RoundedCornerShape(16.dp),
                    modifier = Modifier.widthIn(max = 720.dp),
                ) {
                    Box(Modifier.padding(horizontal = 16.dp, vertical = 12.dp)) {
                        CompositionLocalProvider(LocalUriHandler provides webLinks) {
                            SelectionContainer {
                                if (sent) Text(message.content) else Markdown(message.content)
                            }
                        }
                    }
                }
            }
        }
        if (waiting) item { Text("正在等待回复…") }
    }
}
