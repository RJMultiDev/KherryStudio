package studio.kherry

import kotlinx.serialization.Serializable
import org.intellij.markdown.MarkdownElementTypes
import org.intellij.markdown.MarkdownTokenTypes
import org.intellij.markdown.flavours.gfm.GFMFlavourDescriptor
import org.intellij.markdown.parser.MarkdownParser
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
    get() = role == "assistant" && !incomplete && images.isEmpty() && content.isNotBlank()

internal fun Message.replyLibraryDraft(id: String, conversationTitle: String, kind: LibraryKind, collection: String = ""): LibraryItem {
    require(canSaveReplyText)
    require(kind == LibraryKind.NOTE || kind == LibraryKind.SOURCE)
    return LibraryItem(id, kind, conversationTitle, content, if (kind == LibraryKind.SOURCE) collection.trim() else "")
}

internal fun writeMessageMarkdown(
    message: Message,
    embedImages: Boolean,
    saveImage: ((ByteArray, String) -> String)? = null,
    write: (String) -> Unit,
): Int {
    if (message.incomplete) write("> 此回复未完成。\n\n")
    if (message.images.isEmpty()) {
        write(message.content)
        return 0
    }
    val skipped = if (embedImages) writeMarkdownImages(message.images, saveImage, write, separateFirst = false) else {
        for (image in message.images) write("图片附件：${image.name.replace('\n', ' ').replace('\r', ' ')}\n")
        0
    }
    if (message.content.isNotEmpty()) {
        write("\n")
        write(message.content)
    }
    return skipped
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
    writeConversationMarkdown(title, messages, embedImages = false) { append(it) }
}

private fun String.markdownImageAlt(): String =
    replace("\\", "\\\\").replace("[", "\\[").replace("]", "\\]").replace('\r', ' ').replace('\n', ' ')

/** Returns the number of unreadable images whose filenames were preserved in the export. */
internal fun writeConversationMarkdown(
    title: String,
    messages: List<Message>,
    embedImages: Boolean,
    saveImage: ((ByteArray, String) -> String)? = null,
    write: (String) -> Unit,
): Int {
    write("# ${title.replace('\r', ' ').replace('\n', ' ')}\n")
    var skippedImages = 0
    if (embedImages && messages.any { it.images.isNotEmpty() }) {
        // Generated markup goes before raw Markdown, which may end mid-fence while streaming.
        write(if (saveImage == null) "\n## 内嵌图片\n" else "\n## 图片附件\n")
        var messageNumber = 0
        for (message in messages) {
            if (message == contextBreak) continue
            messageNumber++
            if (message.images.isEmpty()) continue
            write("\n### 第 $messageNumber 条消息\n")
            skippedImages += writeMarkdownImages(message.images, saveImage, write)
        }
        write("\n## 对话记录\n")
    }
    for ((index, message) in messages.withIndex()) {
        if (message == contextBreak) {
            write("\n---\n\n新上下文\n")
            continue
        }
        val label = if (message.role == "user") "用户" else message.modelLabel ?: "助手"
        val state = when {
            message.incomplete -> "（未完成）"
            message.edited -> "（已编辑）"
            else -> ""
        }
        write("\n## $label$state\n\n")
        write(message.content)
        write("\n")
        if (index < messages.lastIndex || message.images.isNotEmpty()) {
            message.content.markdownFenceCloser()?.let { write("$it\n") }
        }
        for (image in message.images) write("\n图片附件：${image.name.replace('\n', ' ')}\n")
    }
    return skippedImages
}

private fun String.markdownFenceCloser(): String? {
    if ("```" !in this && "~~~" !in this) return null
    val document = MarkdownParser(GFMFlavourDescriptor()).buildMarkdownTreeFromString(this)
    // Only a top-level fence can absorb the next heading at the start of a line.
    val fence = document.children.lastOrNull { it.type == MarkdownElementTypes.CODE_FENCE } ?: return null
    if (fence.children.any { it.type == MarkdownTokenTypes.CODE_FENCE_END }) return null
    val start = fence.children.firstOrNull { it.type == MarkdownTokenTypes.CODE_FENCE_START } ?: return null
    val marker = substring(start.startOffset, start.endOffset).trimStart()
    val character = marker.firstOrNull() ?: return null
    return marker.takeWhile { it == character }.takeIf { it.length >= 3 }
}

private fun writeMarkdownImages(
    images: List<ChatImage>,
    saveImage: ((ByteArray, String) -> String)?,
    write: (String) -> Unit,
    separateFirst: Boolean = true,
): Int {
    var skippedImages = 0
    for ((index, image) in images.withIndex()) {
        if (index > 0 || separateFirst) write("\n")
        val bytes = try {
            image.bytes()
        } catch (_: IllegalArgumentException) {
            null
        }
        val format = bytes?.let(::supportedImageMimeType)
        val name = image.name.markdownImageAlt()
        if (bytes == null || format == null) {
            skippedImages++
            write("无法读取图片：$name\n")
        } else if (saveImage != null) {
            write("![$name](${saveImage(bytes, format)})\n")
        } else {
            write("![$name](data:$format;base64,")
            write(image.data)
            write(")\n")
        }
    }
    return skippedImages
}

internal fun LibraryItem.mediaFile(): MediaFile = MediaFile(title, Base64.Default.decode(body))

internal fun MediaFile.asLibraryItem(id: String): LibraryItem =
    LibraryItem(id, LibraryKind.FILE, name, Base64.Default.encode(bytes))

internal val LibraryItem.isLocalMiniApp: Boolean
    get() = kind == LibraryKind.MINI_APP && collection == "LOCAL_HTML"
