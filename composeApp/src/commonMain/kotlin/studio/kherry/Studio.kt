package studio.kherry

import androidx.compose.foundation.background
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
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch

private class Conversation(val id: Int) {
    val messages = mutableStateListOf<Message>()
    var title by mutableStateOf("新对话")
    var loading by mutableStateOf(false)
    var error by mutableStateOf<String?>(null)
    var draft by mutableStateOf("")
}

@Composable
internal fun Studio() {
    val conversations = remember { mutableStateListOf(Conversation(0)) }
    var nextId by remember { mutableStateOf(1) }
    var active by remember { mutableStateOf(conversations.first()) }
    var provider by remember { mutableStateOf(Provider()) }
    var showSettings by remember { mutableStateOf(false) }
    var showConversations by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()

    fun newConversation() {
        active = Conversation(nextId++)
        conversations.add(0, active)
        showConversations = false
    }

    fun send() {
        val chat = active
        val prompt = chat.draft.trim()
        if (chat.loading || prompt.isEmpty()) return
        val selectedProvider = provider
        chat.draft = ""
        chat.error = null
        if (chat.messages.isEmpty()) chat.title = prompt.take(32)
        chat.messages.add(Message("user", prompt))
        val history = chat.messages.toList()
        chat.loading = true
        scope.launch {
            try {
                chat.messages.add(Message("assistant", complete(selectedProvider, history)))
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Exception) {
                chat.messages.removeAt(chat.messages.lastIndex)
                if (chat.messages.isEmpty()) chat.title = "新对话"
                chat.draft = prompt
                chat.error = error.message ?: "请求失败。"
            } finally {
                chat.loading = false
            }
        }
    }

    MaterialTheme(
        colorScheme = lightColorScheme(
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
                            TextButton(onClick = { showSettings = true }) { Text("模型服务设置") }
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
                            TextButton(onClick = { showSettings = true }) {
                                Text(provider.model.ifBlank { "设置模型" }, maxLines = 1)
                            }
                        }
                        HorizontalDivider()
                        key(active.id) {
                            MessageList(active, Modifier.weight(1f).fillMaxWidth())
                        }
                        active.error?.let {
                            Text(it, Modifier.padding(horizontal = 16.dp, vertical = 8.dp), color = MaterialTheme.colorScheme.error)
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
                                enabled = !active.loading,
                                shape = RoundedCornerShape(16.dp),
                                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Send),
                                keyboardActions = KeyboardActions(onSend = { send() }),
                            )
                            Button(onClick = ::send, enabled = !active.loading && active.draft.isNotBlank()) {
                                Text("发送")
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
                    ProviderDialog(provider, { showSettings = false }, {
                        provider = it
                        showSettings = false
                    })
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
    LaunchedEffect(chat.messages.size, chat.loading) {
        state.scrollToItem(chat.messages.lastIndex + if (chat.loading) 1 else 0)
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
                    if (sent) "你" else "助手",
                    style = MaterialTheme.typography.labelMedium,
                    modifier = Modifier.padding(bottom = 4.dp),
                )
                Surface(
                    color = if (sent) MaterialTheme.colorScheme.primaryContainer else MaterialTheme.colorScheme.surfaceVariant,
                    shape = RoundedCornerShape(16.dp),
                    modifier = Modifier.widthIn(max = 720.dp),
                ) {
                    androidx.compose.foundation.text.selection.SelectionContainer {
                        Text(message.content, Modifier.padding(horizontal = 16.dp, vertical = 12.dp))
                    }
                }
            }
        }
        if (chat.loading) item { Text("正在等待回复…") }
    }
}

@Composable
private fun ProviderDialog(provider: Provider, close: () -> Unit, save: (Provider) -> Unit) {
    var draft by remember { mutableStateOf(provider) }
    AlertDialog(
        onDismissRequest = close,
        title = { Text("模型服务设置") },
        text = {
            Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(draft.endpoint, { draft = draft.copy(endpoint = it) }, label = { Text("OpenAI 兼容地址") }, singleLine = true)
                OutlinedTextField(draft.model, { draft = draft.copy(model = it) }, label = { Text("模型 ID") }, singleLine = true)
                OutlinedTextField(
                    draft.key,
                    { draft = draft.copy(key = it) },
                    label = { Text("API Key") },
                    singleLine = true,
                    visualTransformation = PasswordVisualTransformation(),
                )
            }
        },
        confirmButton = { TextButton(onClick = { save(draft) }) { Text("应用") } },
        dismissButton = { TextButton(onClick = close) { Text("取消") } },
    )
}
