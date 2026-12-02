package studio.kherry

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListLayoutInfo
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp

internal val Message.isQuestion: Boolean
    get() = role == "user" && !incomplete

internal data class QuestionAnchor(val index: Int, val message: Message) {
    fun locateIn(messages: List<Message>): Int {
        return if (messages.getOrNull(index) === message) index else messages.indexOfFirst { it === message }
    }
}

internal fun List<Message>.questionAnchors(): List<QuestionAnchor> =
    mapIndexedNotNull { index, message -> if (message.isQuestion) QuestionAnchor(index, message) else null }

internal fun List<Message>.questionAt(readingIndex: Int): Int? {
    for (index in minOf(readingIndex, lastIndex) downTo 0) {
        val message = this[index]
        if (message == contextBreak) return null
        if (message.isQuestion) return index
    }
    return null
}

internal fun LazyListLayoutInfo.isQuestionVisible(index: Int): Boolean =
    visibleItemsInfo.any { it.index == index && it.offset < viewportEndOffset && it.offset + it.size > viewportStartOffset }

@Composable
internal fun QuestionNavigationDialog(
    chat: Conversation,
    position: ChatReadingPosition,
    close: () -> Unit,
    navigate: (QuestionAnchor) -> Unit,
) {
    val questions by remember(chat) { derivedStateOf { chat.messages.questionAnchors() } }
    val currentQuestion by remember(chat, position) {
        derivedStateOf {
            val list = position.list
            val explicit = position.selectedQuestion?.locateIn(chat.messages)
            if (explicit != null && explicit >= 0 && list.layoutInfo.isQuestionVisible(explicit)) {
                explicit
            } else {
                val readingIndex = if (list.canScrollForward) list.firstVisibleItemIndex else chat.messages.lastIndex
                chat.messages.questionAt(readingIndex)
            }
        }
    }
    val currentRow = questions.indexOfFirst { it.index == currentQuestion }
    val list = rememberLazyListState(initialFirstVisibleItemIndex = (currentRow - 2).coerceAtLeast(0))
    AlertDialog(
        onDismissRequest = close,
        title = { Text("提问导航") },
        text = {
            if (questions.isEmpty()) {
                Text("这段对话还没有已发送的提问。")
            } else {
                LazyColumn(Modifier.fillMaxWidth().heightIn(max = 420.dp).settingsTouchScroll(list), state = list) {
                    itemsIndexed(questions, key = { _, question -> question.index }) { ordinal, question ->
                        val selected = question.index == currentQuestion
                        val message = question.message
                        val caption = remember(message.content) {
                            val line = message.content.lineSequence().firstOrNull { it.isNotBlank() }?.trim().orEmpty()
                            if (line.length <= 180) line else line.take(180).dropLastWhile { it.isHighSurrogate() } + "…"
                        }
                        val attachment = message.images.joinToString { it.name }.takeIf { it.isNotBlank() }
                        DropdownMenuItem(
                            modifier = if (selected) {
                                Modifier.clip(MaterialTheme.shapes.small)
                                    .background(MaterialTheme.colorScheme.secondaryContainer)
                                    .semantics { this.selected = true }
                            } else Modifier,
                            leadingIcon = { Text("${ordinal + 1}", style = MaterialTheme.typography.labelMedium) },
                            text = {
                                Column {
                                    Text(caption.ifBlank { attachment ?: "空白提问" }, maxLines = 2, overflow = TextOverflow.Ellipsis)
                                    if (attachment != null && caption.isNotBlank()) {
                                        Text(attachment, style = MaterialTheme.typography.bodySmall,
                                            maxLines = 1, overflow = TextOverflow.Ellipsis)
                                    }
                                }
                            },
                            onClick = { navigate(question) },
                        )
                    }
                }
            }
        },
        confirmButton = { TextButton(onClick = close) { Text("关闭") } },
    )
}
