package studio.kherry

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.IO
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

@Serializable
internal data class SavedConversation(
    val id: Int,
    val title: String = "新对话",
    val draft: String = "",
    val messages: List<Message> = emptyList(),
)

@Serializable
internal data class SavedStudio(
    val conversations: List<SavedConversation> = listOf(SavedConversation(0)),
    val activeId: Int = 0,
    val providers: List<ProviderProfile> = listOf(ProviderPreset.OPENAI.profile(0)),
    val providerId: Int = 0,
)

private val storageJson = Json { ignoreUnknownKeys = true }

internal suspend fun loadStudio(): SavedStudio = withContext(Dispatchers.IO) {
    readStudioFile()?.let { storageJson.decodeFromString<SavedStudio>(it) } ?: SavedStudio()
}

internal suspend fun saveStudio(studio: SavedStudio) = withContext(Dispatchers.IO) {
    writeStudioFile(storageJson.encodeToString(studio))
}

internal expect fun readStudioFile(): String?

internal expect fun writeStudioFile(contents: String)
