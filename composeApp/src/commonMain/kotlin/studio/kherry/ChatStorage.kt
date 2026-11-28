package studio.kherry

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.IO
import kotlinx.coroutines.withContext
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

@Serializable
internal data class SavedConversation(
    val id: Int,
    val title: String = "新对话",
    val draft: String = "",
    val messages: List<Message> = emptyList(),
    val pinned: Boolean = false,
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
)

@Serializable
internal data class ChatPreferences(
    val theme: StudioTheme = StudioTheme.SYSTEM,
    val systemPrompt: String = "",
)

@Serializable
internal enum class StudioTheme(val label: String) {
    SYSTEM("跟随系统"), LIGHT("浅色"), DARK("深色"),
}

private val storageJson = Json { ignoreUnknownKeys = true }
private val storage by lazy { StudioStorage(openStudioDatabase().studioDao(), ::readStudioFile) }

internal suspend fun loadStudio(): SavedStudio = withContext(Dispatchers.IO) { storage.load() }

internal suspend fun saveStudio(studio: SavedStudio) = withContext(Dispatchers.IO) { storage.save(studio) }

internal expect fun readStudioFile(): String?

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
        val legacy = readLegacy()?.let { storageJson.decodeFromString<SavedStudio>(it) } ?: SavedStudio()
        dao.save(legacy, previous = null)
        previous = legacy
        legacy
    }

    suspend fun save(studio: SavedStudio) = mutex.withLock {
        if (studio != previous) {
            dao.save(studio, previous)
            previous = studio
        }
    }
}
