package studio.kherry

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.IconButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import kotlinx.serialization.Serializable

@Serializable
internal enum class ConversationSortField(val label: String) {
    ACTIVITY("最近活动"),
    CREATED("创建时间"),
    NAME("名称"),
    MANUAL("手动顺序"),
}

@Serializable
internal data class ConversationSort(
    val field: ConversationSortField = ConversationSortField.ACTIVITY,
    val descending: Boolean = true,
)

internal fun List<Conversation>.sortedConversations(sort: ConversationSort): List<Conversation> {
    val titleOrder = if (sort.field == ConversationSortField.NAME) conversationTitleComparator() else null
    return sortedWith { first, second ->
        when {
            first.pinned != second.pinned -> second.pinned.compareTo(first.pinned)
            first.pinned -> 0
            else -> when (sort.field) {
                ConversationSortField.ACTIVITY -> compareConversationTimes(first.lastActivityAt, second.lastActivityAt, sort.descending)
                ConversationSortField.CREATED -> compareConversationTimes(first.createdAt, second.createdAt, sort.descending)
                ConversationSortField.NAME -> {
                    val order = requireNotNull(titleOrder)
                    if (sort.descending) order.compare(second.title, first.title) else order.compare(first.title, second.title)
                }
                ConversationSortField.MANUAL -> 0
            }
        }
    }
}

private fun compareConversationTimes(first: Long?, second: Long?, descending: Boolean): Int = when {
    first == null -> if (second == null) 0 else 1
    second == null -> -1
    descending -> second.compareTo(first)
    else -> first.compareTo(second)
}

internal fun List<Conversation>.manualNeighbor(chat: Conversation, up: Boolean): Int {
    val index = indexOf(chat)
    if (index < 0) return -1
    val positions = if (up) (index - 1 downTo 0) else (index + 1 until size)
    return positions.firstOrNull { this[it].archivedAt == null && this[it].pinned == chat.pinned } ?: -1
}

internal expect fun conversationTitleComparator(): Comparator<String>

@Composable
internal fun ConversationSortMenu(
    sort: ConversationSort,
    change: (ConversationSort) -> Unit,
    moveUp: (() -> Unit)?,
    moveDown: (() -> Unit)?,
    showManualActions: Boolean,
    startSelection: () -> Unit,
) {
    var open by remember { mutableStateOf(false) }
    Box {
        IconButton(onClick = { open = true }) {
            StudioGlyph(StudioIcon.SORT, "对话排序和管理，${sort.field.label}")
        }
        DropdownMenu(open, onDismissRequest = { open = false }) {
            DropdownMenuItem(
                text = { Text("批量归档") },
                onClick = {
                    open = false
                    startSelection()
                },
            )
            HorizontalDivider()
            ConversationSortField.entries.forEach { field ->
                DropdownMenuItem(
                    text = { Text(field.label) },
                    trailingIcon = if (field == sort.field) {
                        { StudioGlyph(StudioIcon.CHECK, "已选", Modifier.size(16.dp)) }
                    } else null,
                    onClick = {
                        open = false
                        change(sort.copy(field = field))
                    },
                )
            }
            if (sort.field == ConversationSortField.MANUAL) {
                if (showManualActions) {
                    HorizontalDivider()
                    DropdownMenuItem(
                        text = { Text("上移当前对话") },
                        enabled = moveUp != null,
                        onClick = { open = false; moveUp?.invoke() },
                    )
                    DropdownMenuItem(
                        text = { Text("下移当前对话") },
                        enabled = moveDown != null,
                        onClick = { open = false; moveDown?.invoke() },
                    )
                }
            } else {
                HorizontalDivider()
                listOf(false, true).forEach { descending ->
                    DropdownMenuItem(
                        text = { Text(if (descending) "降序" else "升序") },
                        trailingIcon = if (descending == sort.descending) {
                            { StudioGlyph(StudioIcon.CHECK, "已选", Modifier.size(16.dp)) }
                        } else null,
                        onClick = {
                            open = false
                            change(sort.copy(descending = descending))
                        },
                    )
                }
            }
        }
    }
}
