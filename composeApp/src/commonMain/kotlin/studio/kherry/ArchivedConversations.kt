package studio.kherry

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp

@Composable
internal fun ArchivedConversations(
    conversations: List<Conversation>,
    saveFailed: Boolean,
    retrySave: () -> Unit,
    restore: (Conversation, Boolean) -> Boolean,
) {
    var query by remember { mutableStateOf("") }
    var notice by remember { mutableStateOf<String?>(null) }
    val list = rememberLazyListState()
    val colors = MaterialTheme.colorScheme
    val matching = conversations.mapNotNull { chat -> chat.searchMatch(query)?.let { chat to it.excerpt } }

    Column(Modifier.fillMaxSize(), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        if (conversations.isNotEmpty() || query.isNotEmpty()) {
            OutlinedTextField(
                query, {
                    query = it
                    list.requestScrollToItem(0)
                },
                label = { Text("搜索归档对话") },
                modifier = Modifier.fillMaxWidth(),
                singleLine = true,
            )
        }
        if (saveFailed) {
            TextButton(onClick = retrySave) { Text("保存对话失败，点此重试") }
        }
        notice?.let {
            Text(it, Modifier.semantics { liveRegion = LiveRegionMode.Polite },
                color = colors.onSurfaceVariant, style = MaterialTheme.typography.bodyMedium)
        }
        LazyColumn(
            Modifier.weight(1f).fillMaxWidth().settingsTouchScroll(list),
            state = list,
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            if (matching.isEmpty()) {
                item { Text(if (conversations.isEmpty()) "暂无归档对话" else "没有匹配的归档对话") }
            }
            items(matching, key = { it.first.id }) { (chat, excerpt) ->
                Surface(color = colors.surfaceContainerLow, shape = MaterialTheme.shapes.medium) {
                    Column(Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 10.dp)) {
                        Text(chat.title, style = MaterialTheme.typography.titleMedium, maxLines = 2, overflow = TextOverflow.Ellipsis)
                        val summary = excerpt.ifBlank {
                            chat.messages.asReversed().firstOrNull { it.role == "user" || it.role == "assistant" }
                                ?.let { message ->
                                    message.content.take(160).dropLastWhile { it.isHighSurrogate() }
                                        .ifBlank { message.images.joinToString { it.name } }
                                }
                                .orEmpty()
                        }
                        if (summary.isNotBlank()) {
                            Text(summary, style = MaterialTheme.typography.bodyMedium, color = colors.onSurfaceVariant,
                                maxLines = 2, overflow = TextOverflow.Ellipsis)
                        }
                        FlowRow(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                            TextButton(onClick = {
                                if (restore(chat, false)) notice = "已恢复「${chat.title}」。"
                            }) { Text("恢复") }
                            TextButton(onClick = { restore(chat, true) }) { Text("恢复并打开") }
                        }
                    }
                }
            }
        }
    }
}
