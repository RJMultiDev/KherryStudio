package studio.kherry

import androidx.room.*
import androidx.sqlite.driver.bundled.BundledSQLiteDriver
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.IO

@Entity(tableName = "conversations")
internal data class ConversationRow(
    @PrimaryKey val id: Int,
    val position: Int,
    val title: String,
    val draft: String,
)

@Entity(
    tableName = "messages",
    primaryKeys = ["conversationId", "position"],
    foreignKeys = [
        ForeignKey(
            entity = ConversationRow::class,
            parentColumns = ["id"],
            childColumns = ["conversationId"],
            onDelete = ForeignKey.CASCADE,
        ),
    ],
)
internal data class MessageRow(
    val conversationId: Int,
    val position: Int,
    val role: String,
    val content: String,
    val incomplete: Boolean,
)

@Entity(tableName = "providers")
internal data class ProviderRow(
    @PrimaryKey val id: Int,
    val position: Int,
    val name: String,
    val endpoint: String,
    val model: String,
    val savedKey: String?,
)

@Entity(
    tableName = "provider_models",
    primaryKeys = ["providerId", "position"],
    foreignKeys = [
        ForeignKey(
            entity = ProviderRow::class,
            parentColumns = ["id"],
            childColumns = ["providerId"],
            onDelete = ForeignKey.CASCADE,
        ),
    ],
)
internal data class ProviderModelRow(val providerId: Int, val position: Int, val model: String)

@Entity(tableName = "studio_settings")
internal data class StudioSettingsRow(
    @PrimaryKey val id: Int = 0,
    val activeId: Int,
    val providerId: Int,
    val theme: String,
    val systemPrompt: String,
)

@Dao
internal abstract class StudioDao {
    @Query("SELECT * FROM studio_settings WHERE id = 0")
    abstract suspend fun settings(): StudioSettingsRow?

    @Query("SELECT * FROM conversations ORDER BY position")
    abstract suspend fun conversations(): List<ConversationRow>

    @Query("SELECT * FROM messages ORDER BY conversationId, position")
    abstract suspend fun messages(): List<MessageRow>

    @Query("SELECT * FROM providers ORDER BY position")
    abstract suspend fun providers(): List<ProviderRow>

    @Query("SELECT * FROM provider_models ORDER BY providerId, position")
    abstract suspend fun providerModels(): List<ProviderModelRow>

    @Upsert
    abstract suspend fun putSettings(settings: StudioSettingsRow)

    @Upsert
    abstract suspend fun putConversation(conversation: ConversationRow)

    @Upsert
    abstract suspend fun putMessages(messages: List<MessageRow>)

    @Upsert
    abstract suspend fun putProvider(provider: ProviderRow)

    @Upsert
    abstract suspend fun putModels(models: List<ProviderModelRow>)

    @Query("DELETE FROM conversations WHERE id = :id")
    abstract suspend fun deleteConversation(id: Int)

    @Query("DELETE FROM messages WHERE conversationId = :id AND position >= :firstRemoved")
    abstract suspend fun trimMessages(id: Int, firstRemoved: Int)

    @Query("DELETE FROM providers WHERE id = :id")
    abstract suspend fun deleteProvider(id: Int)

    @Query("DELETE FROM provider_models WHERE providerId = :id AND position >= :firstRemoved")
    abstract suspend fun trimModels(id: Int, firstRemoved: Int)

    @Transaction
    open suspend fun load(): SavedStudio? {
        val settings = settings() ?: return null
        val allMessages = messages().groupBy { it.conversationId }
        val allModels = providerModels().groupBy { it.providerId }
        val storedProviders = providers()
        return SavedStudio(
            conversations = conversations().map { chat ->
                SavedConversation(
                    chat.id,
                    chat.title,
                    chat.draft,
                    allMessages[chat.id].orEmpty().map { Message(it.role, it.content, it.incomplete) },
                )
            },
            activeId = settings.activeId,
            providers = storedProviders.map { provider ->
                ProviderProfile(
                    provider.id,
                    provider.name,
                    provider.endpoint,
                    provider.model,
                    allModels[provider.id].orEmpty().map { it.model },
                )
            },
            providerId = settings.providerId,
            savedKeys = storedProviders.mapNotNull { provider ->
                provider.savedKey?.let { provider.id to it }
            }.toMap(),
            preferences = ChatPreferences(
                theme = StudioTheme.entries.firstOrNull { it.name == settings.theme } ?: StudioTheme.SYSTEM,
                systemPrompt = settings.systemPrompt,
            ),
        )
    }

    @Transaction
    open suspend fun save(studio: SavedStudio, previous: SavedStudio?) {
        val oldChats = previous?.conversations.orEmpty()
        val chatsById = oldChats.withIndex().associateBy { it.value.id }
        val currentChatIds = studio.conversations.map { it.id }.toSet()
        oldChats.filter { it.id !in currentChatIds }.forEach { deleteConversation(it.id) }
        studio.conversations.forEachIndexed { index, chat ->
            val old = chatsById[chat.id]
            if (old == null || old.index != index || old.value.title != chat.title || old.value.draft != chat.draft) {
                putConversation(ConversationRow(chat.id, index, chat.title, chat.draft))
            }
            val previousMessages = old?.value?.messages.orEmpty()
            if (previousMessages.size > chat.messages.size) trimMessages(chat.id, chat.messages.size)
            val changed = chat.messages.mapIndexedNotNull { position, message ->
                if (message == previousMessages.getOrNull(position)) null
                else MessageRow(chat.id, position, message.role, message.content, message.incomplete)
            }
            if (changed.isNotEmpty()) putMessages(changed)
        }

        val oldProviders = previous?.providers.orEmpty()
        val providersById = oldProviders.withIndex().associateBy { it.value.id }
        val currentProviderIds = studio.providers.map { it.id }.toSet()
        oldProviders.filter { it.id !in currentProviderIds }.forEach { deleteProvider(it.id) }
        studio.providers.forEachIndexed { index, provider ->
            val old = providersById[provider.id]
            val savedKey = studio.savedKeys[provider.id]
            if (old?.value != provider || old.index != index || savedKey != previous?.savedKeys?.get(provider.id)) {
                putProvider(ProviderRow(provider.id, index, provider.name, provider.endpoint, provider.model, savedKey))
            }
            val previousModels = old?.value?.models.orEmpty()
            if (previousModels.size > provider.models.size) trimModels(provider.id, provider.models.size)
            val changed = provider.models.mapIndexedNotNull { position, model ->
                if (model == previousModels.getOrNull(position)) null else ProviderModelRow(provider.id, position, model)
            }
            if (changed.isNotEmpty()) putModels(changed)
        }

        if (previous == null || previous.activeId != studio.activeId || previous.providerId != studio.providerId ||
            previous.preferences != studio.preferences
        ) {
            putSettings(
                StudioSettingsRow(
                    activeId = studio.activeId,
                    providerId = studio.providerId,
                    theme = studio.preferences.theme.name,
                    systemPrompt = studio.preferences.systemPrompt,
                ),
            )
        }
    }
}

@Database(
    entities = [ConversationRow::class, MessageRow::class, ProviderRow::class, ProviderModelRow::class, StudioSettingsRow::class],
    version = 1,
)
@ConstructedBy(StudioDatabaseConstructor::class)
internal abstract class StudioDatabase : RoomDatabase() {
    abstract fun studioDao(): StudioDao
}

@Suppress("KotlinNoActualForExpect")
internal expect object StudioDatabaseConstructor : RoomDatabaseConstructor<StudioDatabase> {
    override fun initialize(): StudioDatabase
}

internal expect fun studioDatabaseBuilder(): RoomDatabase.Builder<StudioDatabase>

internal fun openStudioDatabase() = studioDatabaseBuilder()
    .setDriver(BundledSQLiteDriver())
    .setQueryCoroutineContext(Dispatchers.IO)
    .build()
