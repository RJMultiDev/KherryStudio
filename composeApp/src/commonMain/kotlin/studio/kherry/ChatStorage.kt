package studio.kherry

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.IO
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.withContext
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlin.time.Clock

@Serializable
internal data class SavedConversation(
    val id: Int,
    val title: String = "新对话",
    val draft: String = "",
    val messages: List<Message> = emptyList(),
    val pinned: Boolean = false,
    val presetId: String? = null,
    @SerialName("draftImage")
    @Serializable(with = ChatImageListSerializer::class)
    val draftImages: List<ChatImage> = emptyList(),
    val createdAt: Long? = null,
    val lastActivityAt: Long? = null,
    val archivedAt: Long? = null,
)

@Serializable
internal data class SavedStudio(
    val conversations: List<SavedConversation> = listOf(SavedConversation(0)),
    val activeId: Int = 0,
    val providers: List<ProviderProfile> = listOf(ProviderPreset.OPENAI.profile(0)),
    val providerId: Int = 0,
    val savedKeys: Map<Int, String> = emptyMap(),
    val preferences: ChatPreferences = ChatPreferences(),
    val library: List<LibraryItem> = emptyList(),
    val translationHistory: List<TranslationRecord> = emptyList(),
)

@Serializable
internal data class ChatPreferences(
    val theme: StudioTheme = StudioTheme.SYSTEM,
    val systemPrompt: String = "",
    val accent: StudioAccent = StudioAccent.LEAF,
    val compact: Boolean = false,
    val showSidebar: Boolean = true,
    val modelRequestMode: ModelRequestMode = ModelRequestMode.NATIVE,
    val desktopScale: Int = 0,
    val renderUserMarkdown: Boolean = false,
    val sendShortcut: SendShortcut = SendShortcut.PRIMARY_ENTER,
    val chatFontSize: Int = DEFAULT_CHAT_FONT_SIZE,
    val codeWrapMode: CodeWrapMode = CodeWrapMode.AUTO,
    val showCodeLineNumbers: Boolean = false,
    val collapseLongCode: Boolean = false,
    val scrollToLatestOnSend: Boolean = true,
    val conversationSort: ConversationSort = ConversationSort(),
)

internal const val DEFAULT_CHAT_FONT_SIZE = 16
internal val chatFontSizes = 12..22
internal fun Int.validChatFontSize() = takeIf { it in chatFontSizes } ?: DEFAULT_CHAT_FONT_SIZE

@Serializable
internal enum class CodeWrapMode(val label: String) {
    AUTO("自适应"), WRAP("自动换行"), SCROLL("横向滚动"),
}

@Serializable
internal enum class SendShortcut(val label: String) {
    PRIMARY_ENTER("Ctrl / ⌘ + Enter"), ENTER("Enter"), SHIFT_ENTER("Shift + Enter"), ALT_ENTER("Alt + Enter");

    fun matches(ctrl: Boolean, meta: Boolean, shift: Boolean, alt: Boolean): Boolean = when (this) {
        PRIMARY_ENTER -> (ctrl xor meta) && !shift && !alt
        ENTER -> !ctrl && !meta && !shift && !alt
        SHIFT_ENTER -> !ctrl && !meta && shift && !alt
        ALT_ENTER -> !ctrl && !meta && !shift && alt
    }
}

@Serializable
internal enum class ModelRequestMode(val label: String) {
    NATIVE("原生请求"), NODE_JS("Node.js 请求"),
}

@Serializable
internal enum class StudioTheme(val label: String) {
    SYSTEM("跟随系统"), LIGHT("浅色"), DARK("深色"),
}

@Serializable
internal enum class StudioAccent(val label: String, val light: Long, val dark: Long) {
    LEAF("绿", 0xFF30674B, 0xFFAADBBD),
    OCEAN("蓝", 0xFF285A87, 0xFFA4CBF6),
    VIOLET("紫", 0xFF694C89, 0xFFD7BAF5),
    ROSE("玫红", 0xFF873D59, 0xFFF8B2C9),
}

private val storageJson = Json { ignoreUnknownKeys = true }
private val storage by lazy { StudioStorage(openStudioDatabase().studioDao(), ::readStudioFile) }

internal suspend fun loadStudio(): SavedStudio = withContext(Dispatchers.IO) { storage.load() }

internal suspend fun saveStudio(studio: SavedStudio) = withContext(Dispatchers.IO) { storage.save(studio) }

internal expect fun readStudioFile(): String?

internal fun SavedStudio.restoreArchived(ids: Set<Int>, reopenId: Int? = null): SavedStudio = copy(
    activeId = reopenId ?: activeId,
    conversations = conversations.map { if (it.id in ids) it.copy(archivedAt = null) else it },
)

internal fun SavedStudio.ensureActiveConversation(): SavedStudio {
    val live = conversations.filter { it.archivedAt == null }
    if (live.any { it.id == activeId }) return this
    live.firstOrNull()?.let { return copy(activeId = it.id) }
    val id = nextWorkspaceId(conversations.map { it.id })
    val now = Clock.System.now().toEpochMilliseconds()
    val newConversation = SavedConversation(id, createdAt = now, lastActivityAt = now)
    return copy(conversations = listOf(newConversation) + conversations, activeId = id)
}

internal fun nextWorkspaceId(ids: List<Int>): Int {
    val highest = ids.maxOrNull() ?: return 0
    if (highest in 0 until (Int.MAX_VALUE - 1)) return highest + 1
    val used = ids.toSet()
    return (0 until Int.MAX_VALUE).first { it !in used }
}

internal class StudioStorage(
    private val dao: StudioDao,
    private val readLegacy: () -> String?,
) {
    private val mutex = Mutex()
    private var previous: SavedStudio? = null

    suspend fun load(): SavedStudio = mutex.withLock {
        val existing = dao.load()
        if (existing != null) {
            previous = existing
            return existing
        }
        val legacy = readLegacy()?.let { storageJson.decodeFromString<SavedStudio>(it) } ?: run {
            val now = Clock.System.now().toEpochMilliseconds()
            SavedStudio(conversations = listOf(SavedConversation(0, createdAt = now, lastActivityAt = now)))
        }
        dao.save(legacy, previous = null)
        previous = legacy
        legacy
    }

    suspend fun save(studio: SavedStudio) = mutex.withLock {
        if (studio != previous) {
            // Keep the diff baseline in sync with the committed transaction even if the UI cancels its save.
            withContext(NonCancellable) {
                dao.save(studio, previous)
                previous = studio
            }
        }
    }
}
