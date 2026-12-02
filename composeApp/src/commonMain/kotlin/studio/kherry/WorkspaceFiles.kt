package studio.kherry

import io.github.vinceglb.filekit.FileKit
import io.github.vinceglb.filekit.PlatformFile
import io.github.vinceglb.filekit.dialogs.FileKitDialogSettings
import io.github.vinceglb.filekit.dialogs.FileKitType
import io.github.vinceglb.filekit.dialogs.openFilePicker
import io.github.vinceglb.filekit.dialogs.openFileSaver
import io.github.vinceglb.filekit.name
import io.github.vinceglb.filekit.sink
import io.github.vinceglb.filekit.source
import io.github.vinceglb.filekit.write
import io.github.vinceglb.filekit.writeString
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.IO
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import kotlinx.io.buffered
import kotlinx.io.readByteArray
import kotlinx.io.writeString
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

internal suspend fun exportText(
    name: String,
    extension: String,
    contents: String,
    dialogSettings: FileKitDialogSettings = FileKitDialogSettings.createDefault(),
): Boolean {
    val file = FileKit.openFileSaver(
        suggestedName = name, defaultExtension = extension, dialogSettings = dialogSettings,
    ) ?: return false
    file.writeString(contents)
    return true
}

internal suspend fun exportConversationMarkdown(
    snapshot: SavedConversation,
    mode: MarkdownExportMode,
    name: String = "kherry-conversation",
): Int? =
    saveMarkdown(name, mode) { output, checkActive ->
        if (mode == MarkdownExportMode.ZIP) writeConversationMarkdownZip(snapshot, output, checkActive)
        else writeConversationMarkdown(snapshot.title, snapshot.messages, mode == MarkdownExportMode.EMBEDDED) {
            checkActive()
            output.writeString(it)
        }
    }

internal suspend fun exportMessageMarkdown(name: String, message: Message, mode: MarkdownExportMode): Int? =
    saveMarkdown(name, mode) { output, checkActive ->
        if (mode == MarkdownExportMode.ZIP) writeMessageMarkdownZip(message, output, checkActive)
        else writeMessageMarkdown(message, mode == MarkdownExportMode.EMBEDDED) {
            checkActive()
            output.writeString(it)
        }
    }

private val markdownSaveMutex = kotlinx.coroutines.sync.Mutex()

private suspend fun saveMarkdown(
    name: String,
    mode: MarkdownExportMode,
    write: (kotlinx.io.Sink, () -> Unit) -> Int,
): Int? {
    check(markdownSaveMutex.tryLock()) { "已有 Markdown 保存窗口打开。" }
    try {
        val file = FileKit.openFileSaver(suggestedName = name, defaultExtension = mode.extension) ?: return null
        return withContext(Dispatchers.IO) {
            val checkActive = { coroutineContext.ensureActive() }
            file.sink().buffered().use { output -> write(output, checkActive) }
        }
    } finally {
        markdownSaveMutex.unlock()
    }
}

internal suspend fun pickTextFile(vararg extensions: String): Pair<String, String>? {
    val file = FileKit.openFilePicker(type = FileKitType.File(*extensions)) ?: return null
    return file.name to file.readLimitedText(2_000_000)
}

internal suspend fun PlatformFile.readLimitedBytes(maxBytes: Long): ByteArray = withContext(Dispatchers.IO) {
    source().buffered().use { input ->
        check(!input.request(maxBytes + 1)) { "文件过大，最多支持 ${maxBytes / 1_000_000} MB。" }
        input.readByteArray()
    }
}

internal suspend fun PlatformFile.readLimitedText(maxBytes: Long): String =
    readLimitedBytes(maxBytes).decodeToString().removePrefix("\uFEFF")

@Serializable
private data class WorkspaceBackup(val version: Int, val studio: SavedStudio)

private val backupJson = Json { ignoreUnknownKeys = true }

internal fun encodeBackup(studio: SavedStudio): String {
    val json = backupJson.encodeToString(WorkspaceBackup(1, studio.copy(savedKeys = emptyMap())))
    check(json.encodeToByteArray().size.toLong() <= MAX_BACKUP_BYTES) { "备份超过 32 MB。" }
    return json
}

internal fun decodeBackup(contents: String): SavedStudio {
    val backup = backupJson.decodeFromString<WorkspaceBackup>(contents.removePrefix("\uFEFF"))
    require(backup.version == 1) { "备份版本不受支持。" }
    val studio = backup.studio
    require(studio.conversations.isNotEmpty() && studio.providers.isNotEmpty() &&
        studio.conversations.map { it.id }.toSet().size == studio.conversations.size &&
        studio.providers.map { it.id }.toSet().size == studio.providers.size &&
        studio.translationHistory.all { it.id.isNotBlank() && it.source.isNotBlank() && it.output.isNotBlank() && it.language.isNotBlank() } &&
        studio.translationHistory.distinctBy { it.id }.size == studio.translationHistory.size &&
        studio.library.map { it.id }.toSet().size == studio.library.size &&
        studio.conversations.any { it.id == studio.activeId } &&
        studio.providers.any { it.id == studio.providerId } &&
        studio.conversations.all { it.id in 0 until Int.MAX_VALUE && it.messages.all { msg -> msg.role in setOf("user", "assistant") || msg == contextBreak } } &&
        studio.providers.all { it.id in 0 until Int.MAX_VALUE && (it.protocol == ProviderProtocol.CODEX || apiEndpoint(it.endpoint) != null) && it.model.isNotBlank() }
    ) { "备份中的工作区数据不完整。" }
    val providerIds = studio.providers.map { it.id }.toSet()
    return studio.copy(
        savedKeys = emptyMap(),
        preferences = studio.preferences.copy(chatFontSize = studio.preferences.chatFontSize.validChatFontSize()),
        library = studio.library.map { it.clearMissingChatProvider(providerIds) },
    )
}

internal fun SavedStudio.matchingProviderIds(current: List<ProviderProfile>): Set<Int> {
    val byId = current.associateBy { it.id }
    return providers.filter { incoming ->
        val old = byId[incoming.id]
        old != null && old.endpoint == incoming.endpoint && old.protocol == incoming.protocol
    }.map { it.id }.toSet()
}

internal const val MAX_BACKUP_BYTES = 32_000_000L

internal suspend fun pickBackupFile(): String? =
    FileKit.openFilePicker(type = FileKitType.File("json"))?.readLimitedText(MAX_BACKUP_BYTES)

internal expect fun copyText(text: String)

internal suspend fun pickMediaFile(maxBytes: Long, vararg extensions: String): MediaFile? {
    val file = FileKit.openFilePicker(type = FileKitType.File(*extensions)) ?: return null
    return file.readMediaFile(maxBytes)
}

internal suspend fun PlatformFile.readMediaFile(maxBytes: Long): MediaFile {
    val bytes = readLimitedBytes(maxBytes)
    require(bytes.isNotEmpty()) { "文件为空。" }
    return MediaFile(name, bytes)
}

internal suspend fun exportMedia(
    file: MediaFile,
    dialogSettings: FileKitDialogSettings = FileKitDialogSettings.createDefault(),
): Boolean {
    val name = file.name.substringBeforeLast('.')
    val extension = file.name.substringAfterLast('.')
    val destination = FileKit.openFileSaver(
        suggestedName = name, defaultExtension = extension, dialogSettings = dialogSettings,
    ) ?: return false
    destination.write(file.bytes)
    return true
}

internal expect fun clipboardText(): String?
