package studio.kherry

import kotlinx.serialization.Serializable
import kotlin.io.encoding.Base64

@Serializable
internal enum class LibraryKind(val label: String) {
    NOTE("笔记"), SOURCE("知识资料"), PROMPT("提示词"), FILE("文件库"), MINI_APP("网页应用"), VECTOR_INDEX("向量索引"), CHAT_PRESET("对话预设"),
}

@Serializable
internal data class LibraryItem(
    val id: String,
    val kind: LibraryKind,
    val title: String,
    val body: String,
    val collection: String = "",
)

internal val Message.canSaveReplyText: Boolean
    get() = role == "assistant" && !incomplete && image == null && content.isNotBlank()

internal fun Message.replyLibraryDraft(id: String, conversationTitle: String, kind: LibraryKind, collection: String = ""): LibraryItem {
    require(canSaveReplyText)
    require(kind == LibraryKind.NOTE || kind == LibraryKind.SOURCE)
    return LibraryItem(id, kind, conversationTitle, content, if (kind == LibraryKind.SOURCE) collection.trim() else "")
}

internal fun Message.standaloneMarkdown(): String {
    val attachment = image ?: return content
    val alt = attachment.name.replace("\\", "\\\\").replace("[", "\\[").replace("]", "\\]")
        .replace('\r', ' ').replace('\n', ' ')
    return buildString {
        if (content.isNotEmpty()) {
            append(content)
            append("\n\n")
        }
        append("![$alt](data:${attachment.mimeType};base64,${attachment.data})")
    }
}

/** Ranks local passages by query term matches and keeps the context bounded. */
internal fun relevantPassages(query: String, sources: List<LibraryItem>): String {
    val words = Regex("[\\p{L}\\p{N}]+").findAll(query.lowercase())
        .flatMap {
            // Overlapping pairs support CJK text without requiring a language-specific tokenizer.
            val word = it.value
            if (word.any { char -> char in '\u3400'..'\u9fff' }) word.windowed(2).ifEmpty { listOf(word) }.asSequence()
            else sequenceOf(word)
        }.filter { it.length > 1 }.take(64).toSet()
    if (words.isEmpty()) return ""
    return sources.asSequence().filter { it.kind == LibraryKind.SOURCE }
        .flatMap { source ->
            source.body.chunked(1800).asSequence().map { paragraph ->
                val lower = paragraph.lowercase()
                Triple(words.count { it in lower }, source.title, paragraph)
            }
        }
        .filter { it.first > 0 }
        .sortedByDescending { it.first }
        .take(4)
        .joinToString("\n\n") { (_, title, text) -> "资料：$title\n$text" }
}

internal fun conversationMarkdown(chat: SavedConversation): String = conversationMarkdown(chat.title, chat.messages)

internal fun conversationMarkdown(title: String, messages: List<Message>): String = buildString {
    appendLine("# ${title.replace('\n', ' ')}")
    messages.forEach { message ->
        appendLine()
        if (message == contextBreak) {
            appendLine("---")
            appendLine()
            appendLine("新上下文")
            return@forEach
        }
        val label = if (message.role == "user") "用户" else message.modelLabel ?: "助手"
        val state = when {
            message.incomplete -> "（未完成）"
            message.edited -> "（已编辑）"
            else -> ""
        }
        appendLine("## $label$state")
        appendLine()
        appendLine(message.content)
        message.image?.let { appendLine("\n图片附件：${it.name.replace('\n', ' ')}") }
    }
}

internal fun LibraryItem.mediaFile(): MediaFile = MediaFile(title, Base64.Default.decode(body))

internal fun MediaFile.asLibraryItem(id: String): LibraryItem =
    LibraryItem(id, LibraryKind.FILE, name, Base64.Default.encode(bytes))

internal val LibraryItem.isLocalMiniApp: Boolean
    get() = kind == LibraryKind.MINI_APP && collection == "LOCAL_HTML"
