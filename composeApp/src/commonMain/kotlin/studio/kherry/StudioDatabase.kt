package studio.kherry

import androidx.room.*
import androidx.room.migration.Migration
import androidx.sqlite.SQLiteConnection
import androidx.sqlite.execSQL
import androidx.sqlite.driver.bundled.BundledSQLiteDriver
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.IO
import kotlinx.serialization.json.Json

@Entity(tableName = "conversations")
internal data class ConversationRow(
    @PrimaryKey val id: Int,
    val position: Int,
    val title: String,
    val draft: String,
    @ColumnInfo(defaultValue = "0") val pinned: Boolean,
    val presetId: String?,
    val draftImageJson: String?,
    val createdAt: Long?,
    val lastActivityAt: Long?,
    val archivedAt: Long?,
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
    val modelLabel: String?,
    val imageJson: String?,
    @ColumnInfo(defaultValue = "0") val edited: Boolean,
)

@Entity(tableName = "providers")
internal data class ProviderRow(
    @PrimaryKey val id: Int,
    val position: Int,
    val name: String,
    val endpoint: String,
    val model: String,
    val savedKey: String?,
    @ColumnInfo(defaultValue = "'OPENAI'") val protocol: String,
    val pinnedModelsJson: String?,
    val discoveredModelsJson: String?,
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
    @ColumnInfo(defaultValue = "'LEAF'") val accent: String,
    @ColumnInfo(defaultValue = "0") val compact: Boolean,
    @ColumnInfo(defaultValue = "1") val showSidebar: Boolean,
    @ColumnInfo(defaultValue = "'NATIVE'") val modelRequestMode: String,
    @ColumnInfo(defaultValue = "0") val desktopScale: Int,
    @ColumnInfo(defaultValue = "0") val renderUserMarkdown: Boolean,
    @ColumnInfo(defaultValue = "16") val chatFontSize: Int,
    @ColumnInfo(defaultValue = "'AUTO'") val codeWrapMode: String,
    @ColumnInfo(defaultValue = "0") val showCodeLineNumbers: Boolean,
    @ColumnInfo(defaultValue = "0") val collapseLongCode: Boolean,
    @ColumnInfo(defaultValue = "1") val scrollToLatestOnSend: Boolean,
    @ColumnInfo(defaultValue = "'ACTIVITY'") val conversationSortField: String,
    @ColumnInfo(defaultValue = "1") val conversationSortDescending: Boolean,
    @ColumnInfo(defaultValue = "'PRIMARY_ENTER'") val sendShortcut: String,
)

@Entity(tableName = "library_items")
internal data class LibraryRow(
    @PrimaryKey val id: String,
    val kind: String,
    val title: String,
    val body: String,
    @ColumnInfo(defaultValue = "''") val collection: String,
)

@kotlinx.serialization.Serializable
@Entity(tableName = "translation_history")
internal data class TranslationRecord(
    @PrimaryKey val id: String,
    val createdAt: Long,
    val source: String,
    val output: String,
    val language: String,
    val modelLabel: String,
    @ColumnInfo(defaultValue = "0") val starred: Boolean = false,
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

    @Query("SELECT * FROM library_items")
    abstract suspend fun library(): List<LibraryRow>

    @Query("SELECT * FROM translation_history ORDER BY createdAt DESC, id DESC")
    abstract suspend fun translationHistory(): List<TranslationRecord>

    @Upsert
    abstract suspend fun putTranslations(entries: List<TranslationRecord>)

    @Query("DELETE FROM translation_history WHERE id = :id")
    abstract suspend fun deleteTranslation(id: String)

    @Upsert
    abstract suspend fun putLibrary(items: List<LibraryRow>)

    @Query("DELETE FROM library_items WHERE id = :id")
    abstract suspend fun deleteLibraryItem(id: String)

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
                    allMessages[chat.id].orEmpty().map {
                        Message(it.role, it.content, it.incomplete, it.modelLabel, it.imageJson?.let(::decodeChatImages).orEmpty(), it.edited)
                    },
                    chat.pinned,
                    chat.presetId,
                    chat.draftImageJson?.let(::decodeChatImages).orEmpty(),
                    chat.createdAt,
                    chat.lastActivityAt,
                    chat.archivedAt,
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
                    ProviderProtocol.entries.firstOrNull { it.name == provider.protocol } ?: ProviderProtocol.OPENAI,
                    decodeModelIds(provider.pinnedModelsJson),
                    decodeModelIds(provider.discoveredModelsJson),
                )
            },
            providerId = settings.providerId,
            savedKeys = storedProviders.mapNotNull { provider ->
                provider.savedKey?.let { provider.id to it }
            }.toMap(),
            preferences = ChatPreferences(
                theme = StudioTheme.entries.firstOrNull { it.name == settings.theme } ?: StudioTheme.SYSTEM,
                systemPrompt = settings.systemPrompt,
                accent = StudioAccent.entries.firstOrNull { it.name == settings.accent } ?: StudioAccent.LEAF,
                compact = settings.compact,
                showSidebar = settings.showSidebar,
                modelRequestMode = ModelRequestMode.entries.firstOrNull { it.name == settings.modelRequestMode }
                    ?: ModelRequestMode.NATIVE,
                desktopScale = settings.desktopScale,
                renderUserMarkdown = settings.renderUserMarkdown,
                chatFontSize = settings.chatFontSize.validChatFontSize(),
                codeWrapMode = CodeWrapMode.entries.firstOrNull { it.name == settings.codeWrapMode } ?: CodeWrapMode.AUTO,
                showCodeLineNumbers = settings.showCodeLineNumbers,
                collapseLongCode = settings.collapseLongCode,
                scrollToLatestOnSend = settings.scrollToLatestOnSend,
                conversationSort = ConversationSort(
                    ConversationSortField.entries.firstOrNull { it.name == settings.conversationSortField } ?: ConversationSortField.ACTIVITY,
                    settings.conversationSortDescending,
                ),
                sendShortcut = SendShortcut.entries.firstOrNull { it.name == settings.sendShortcut } ?: SendShortcut.PRIMARY_ENTER,
            ),
            translationHistory = translationHistory(),
            library = library().mapNotNull { row ->
                LibraryKind.entries.firstOrNull { it.name == row.kind }?.let { kind ->
                    LibraryItem(row.id, kind, row.title, row.body, row.collection)
                }
            }.sortedBy { it.title },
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
            if (old == null || old.index != index || old.value.title != chat.title || old.value.draft != chat.draft ||
                old.value.pinned != chat.pinned || old.value.presetId != chat.presetId || old.value.draftImages != chat.draftImages ||
                old.value.createdAt != chat.createdAt || old.value.lastActivityAt != chat.lastActivityAt ||
                old.value.archivedAt != chat.archivedAt
            ) {
                putConversation(ConversationRow(
                    chat.id, index, chat.title, chat.draft, chat.pinned, chat.presetId,
                    encodeChatImages(chat.draftImages), chat.createdAt, chat.lastActivityAt, chat.archivedAt,
                ))
            }
            val previousMessages = old?.value?.messages.orEmpty()
            if (previousMessages.size > chat.messages.size) trimMessages(chat.id, chat.messages.size)
            val changed = chat.messages.mapIndexedNotNull { position, message ->
                if (message == previousMessages.getOrNull(position)) null
                else MessageRow(
                    chat.id, position, message.role, message.content, message.incomplete,
                    message.modelLabel, encodeChatImages(message.images), message.edited,
                )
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
                putProvider(ProviderRow(
                    provider.id, index, provider.name, provider.endpoint, provider.model, savedKey, provider.protocol.name,
                    encodeModelIds(provider.pinnedModels), encodeModelIds(provider.discoveredModels),
                ))
            }
            val previousModels = old?.value?.models.orEmpty()
            if (previousModels.size > provider.models.size) trimModels(provider.id, provider.models.size)
            val changed = provider.models.mapIndexedNotNull { position, model ->
                if (model == previousModels.getOrNull(position)) null else ProviderModelRow(provider.id, position, model)
            }
            if (changed.isNotEmpty()) putModels(changed)
        }

        if (previous?.translationHistory != studio.translationHistory) {
            val oldRecords = previous?.translationHistory.orEmpty().associateBy { it.id }
            val currentIds = studio.translationHistory.mapTo(mutableSetOf()) { it.id }
            oldRecords.keys.filterNot { it in currentIds }.forEach { deleteTranslation(it) }
            val changed = studio.translationHistory.filter { oldRecords[it.id] != it }
            if (changed.isNotEmpty()) putTranslations(changed)
        }

        val previousLibrary = previous?.library.orEmpty().associateBy { it.id }
        val libraryIds = studio.library.map { it.id }.toSet()
        previousLibrary.keys.filterNot { it in libraryIds }.forEach { deleteLibraryItem(it) }
        val changedItems = studio.library.filter { it != previousLibrary[it.id] }
            .map { LibraryRow(it.id, it.kind.name, it.title, it.body, it.collection) }
        if (changedItems.isNotEmpty()) putLibrary(changedItems)

        if (previous == null || previous.activeId != studio.activeId || previous.providerId != studio.providerId ||
            previous.preferences != studio.preferences
        ) {
            putSettings(
                StudioSettingsRow(
                    activeId = studio.activeId,
                    providerId = studio.providerId,
                    theme = studio.preferences.theme.name,
                    systemPrompt = studio.preferences.systemPrompt,
                    accent = studio.preferences.accent.name,
                    compact = studio.preferences.compact,
                    showSidebar = studio.preferences.showSidebar,
                    modelRequestMode = studio.preferences.modelRequestMode.name,
                    desktopScale = studio.preferences.desktopScale,
                    renderUserMarkdown = studio.preferences.renderUserMarkdown,
                    chatFontSize = studio.preferences.chatFontSize.validChatFontSize(),
                    codeWrapMode = studio.preferences.codeWrapMode.name,
                    showCodeLineNumbers = studio.preferences.showCodeLineNumbers,
                    collapseLongCode = studio.preferences.collapseLongCode,
                    scrollToLatestOnSend = studio.preferences.scrollToLatestOnSend,
                    conversationSortField = studio.preferences.conversationSort.field.name,
                    conversationSortDescending = studio.preferences.conversationSort.descending,
                    sendShortcut = studio.preferences.sendShortcut.name,
                ),
            )
        }
    }
}

@Database(
    entities = [ConversationRow::class, MessageRow::class, ProviderRow::class, ProviderModelRow::class, StudioSettingsRow::class, LibraryRow::class, TranslationRecord::class],
    version = 20,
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

internal val studioMigration1To2 = object : Migration(1, 2) {
    override fun migrate(connection: SQLiteConnection) {
        connection.execSQL("ALTER TABLE conversations ADD COLUMN pinned INTEGER NOT NULL DEFAULT 0")
        connection.execSQL("ALTER TABLE messages ADD COLUMN modelLabel TEXT")
        connection.execSQL("ALTER TABLE providers ADD COLUMN protocol TEXT NOT NULL DEFAULT 'OPENAI'")
        connection.execSQL(
            "CREATE TABLE library_items (id TEXT NOT NULL PRIMARY KEY, kind TEXT NOT NULL, title TEXT NOT NULL, body TEXT NOT NULL)",
        )
    }
}

internal val studioMigration2To3 = object : Migration(2, 3) {
    override fun migrate(connection: SQLiteConnection) {
        connection.execSQL("ALTER TABLE library_items ADD COLUMN collection TEXT NOT NULL DEFAULT ''")
        connection.execSQL("ALTER TABLE studio_settings ADD COLUMN accent TEXT NOT NULL DEFAULT 'LEAF'")
        connection.execSQL("ALTER TABLE studio_settings ADD COLUMN compact INTEGER NOT NULL DEFAULT 0")
        connection.execSQL("ALTER TABLE studio_settings ADD COLUMN showSidebar INTEGER NOT NULL DEFAULT 1")
    }
}

internal val studioMigration3To4 = object : Migration(3, 4) {
    override fun migrate(connection: SQLiteConnection) {
        connection.execSQL("ALTER TABLE conversations ADD COLUMN presetId TEXT")
    }
}

internal val studioMigration4To5 = object : Migration(4, 5) {
    override fun migrate(connection: SQLiteConnection) {
        connection.execSQL("ALTER TABLE conversations ADD COLUMN draftImageJson TEXT")
        connection.execSQL("ALTER TABLE messages ADD COLUMN imageJson TEXT")
    }
}

internal val studioMigration5To6 = object : Migration(5, 6) {
    override fun migrate(connection: SQLiteConnection) {
        connection.execSQL("ALTER TABLE studio_settings ADD COLUMN modelRequestMode TEXT NOT NULL DEFAULT 'NATIVE'")
        connection.execSQL("ALTER TABLE studio_settings ADD COLUMN desktopScale INTEGER NOT NULL DEFAULT 0")
        connection.execSQL(
            """
            UPDATE providers SET model = '$DEFAULT_OPENAI_MODEL'
            WHERE id = 0 AND name = 'OpenAI' AND endpoint = 'https://api.openai.com/v1'
                AND protocol = 'OPENAI' AND model = 'gpt-4o-mini'
                AND (SELECT count(*) FROM provider_models WHERE providerId = 0) = 1
                AND EXISTS (SELECT 1 FROM provider_models WHERE providerId = 0 AND model = 'gpt-4o-mini')
            """.trimIndent(),
        )
        connection.execSQL(
            """
            UPDATE provider_models SET model = '$DEFAULT_OPENAI_MODEL'
            WHERE providerId = 0 AND model = 'gpt-4o-mini' AND changes() = 1
            """.trimIndent(),
        )
    }
}

internal val studioMigration6To7 = object : Migration(6, 7) {
    override fun migrate(connection: SQLiteConnection) {
        connection.execSQL("ALTER TABLE studio_settings ADD COLUMN sendShortcut TEXT NOT NULL DEFAULT 'PRIMARY_ENTER'")
    }
}

internal val studioMigration7To8 = object : Migration(7, 8) {
    override fun migrate(connection: SQLiteConnection) {
        connection.execSQL("ALTER TABLE studio_settings ADD COLUMN renderUserMarkdown INTEGER NOT NULL DEFAULT 0")
    }
}

internal val studioMigration8To9 = object : Migration(8, 9) {
    override fun migrate(connection: SQLiteConnection) {
        connection.execSQL("""CREATE TABLE IF NOT EXISTS translation_history (
            id TEXT NOT NULL PRIMARY KEY, createdAt INTEGER NOT NULL, source TEXT NOT NULL,
            output TEXT NOT NULL, language TEXT NOT NULL, modelLabel TEXT NOT NULL)""")
    }
}

internal val studioMigration9To10 = object : Migration(9, 10) {
    override fun migrate(connection: SQLiteConnection) {
        connection.execSQL("ALTER TABLE translation_history ADD COLUMN starred INTEGER NOT NULL DEFAULT 0")
    }
}

internal val studioMigration10To11 = object : Migration(10, 11) {
    override fun migrate(connection: SQLiteConnection) {
        connection.execSQL("ALTER TABLE messages ADD COLUMN edited INTEGER NOT NULL DEFAULT 0")
    }
}

internal val studioMigration11To12 = object : Migration(11, 12) {
    override fun migrate(connection: SQLiteConnection) {
        connection.execSQL("ALTER TABLE studio_settings ADD COLUMN chatFontSize INTEGER NOT NULL DEFAULT 16")
    }
}

internal val studioMigration12To13 = object : Migration(12, 13) {
    override fun migrate(connection: SQLiteConnection) {
        connection.execSQL("ALTER TABLE studio_settings ADD COLUMN codeWrapMode TEXT NOT NULL DEFAULT 'AUTO'")
    }
}

internal val studioMigration13To14 = object : Migration(13, 14) {
    override fun migrate(connection: SQLiteConnection) {
        connection.execSQL("ALTER TABLE studio_settings ADD COLUMN showCodeLineNumbers INTEGER NOT NULL DEFAULT 0")
    }
}

internal val studioMigration14To15 = object : Migration(14, 15) {
    override fun migrate(connection: SQLiteConnection) {
        connection.execSQL("ALTER TABLE studio_settings ADD COLUMN collapseLongCode INTEGER NOT NULL DEFAULT 0")
    }
}

internal val studioMigration15To16 = object : Migration(15, 16) {
    override fun migrate(connection: SQLiteConnection) {
        connection.execSQL("ALTER TABLE studio_settings ADD COLUMN scrollToLatestOnSend INTEGER NOT NULL DEFAULT 1")
    }
}

internal val studioMigration16To17 = object : Migration(16, 17) {
    override fun migrate(connection: SQLiteConnection) {
        connection.execSQL("ALTER TABLE conversations ADD COLUMN createdAt INTEGER")
        connection.execSQL("ALTER TABLE conversations ADD COLUMN lastActivityAt INTEGER")
        connection.execSQL("ALTER TABLE studio_settings ADD COLUMN conversationSortField TEXT NOT NULL DEFAULT 'ACTIVITY'")
        connection.execSQL("ALTER TABLE studio_settings ADD COLUMN conversationSortDescending INTEGER NOT NULL DEFAULT 1")
    }
}

internal val studioMigration17To18 = object : Migration(17, 18) {
    override fun migrate(connection: SQLiteConnection) {
        connection.execSQL("ALTER TABLE conversations ADD COLUMN archivedAt INTEGER")
    }
}

internal val studioMigration18To19 = object : Migration(18, 19) {
    override fun migrate(connection: SQLiteConnection) {
        connection.execSQL("ALTER TABLE providers ADD COLUMN pinnedModelsJson TEXT")
    }
}

internal val studioMigration19To20 = object : Migration(19, 20) {
    override fun migrate(connection: SQLiteConnection) {
        connection.execSQL("ALTER TABLE providers ADD COLUMN discoveredModelsJson TEXT")
    }
}

private fun encodeModelIds(ids: Set<String>): String? = if (ids.isEmpty()) null else Json.encodeToString(ids.sorted())

private fun decodeModelIds(contents: String?): Set<String> = contents?.let { Json.decodeFromString<Set<String>>(it) }.orEmpty()

private val chatImageJson = Json { ignoreUnknownKeys = true }

private fun encodeChatImages(images: List<ChatImage>): String? =
    if (images.isEmpty()) null else chatImageJson.encodeToString(ChatImageListSerializer, images)

private fun decodeChatImages(contents: String): List<ChatImage> = chatImageJson.decodeFromString(ChatImageListSerializer, contents)

internal fun openStudioDatabase() = studioDatabaseBuilder()
    .addMigrations(studioMigration1To2, studioMigration2To3, studioMigration3To4, studioMigration4To5, studioMigration5To6, studioMigration6To7, studioMigration7To8, studioMigration8To9, studioMigration9To10, studioMigration10To11, studioMigration11To12, studioMigration12To13, studioMigration13To14, studioMigration14To15, studioMigration15To16, studioMigration16To17, studioMigration17To18, studioMigration18To19, studioMigration19To20)
    .setDriver(BundledSQLiteDriver())
    .setQueryCoroutineContext(Dispatchers.IO)
    .build()
