package studio.kherry

import androidx.room.Room
import androidx.room.execSQL
import androidx.room.useWriterConnection
import androidx.sqlite.SQLiteException
import androidx.sqlite.execSQL
import io.github.vinceglb.filekit.PlatformFile
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import androidx.sqlite.driver.bundled.BundledSQLiteDriver
import kotlinx.coroutines.runBlocking
import java.nio.file.Files
import java.nio.file.Path
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue

class StudioStorageTest {
    @Test
    fun batchArchiveRestoreIsAtomicAndPreservesConversationContents() = runBlocking {
        val directory = Files.createTempDirectory("kherry-archive-test")
        try {
            open(directory.resolve("studio.db")).use { db ->
                val storage = StudioStorage(db.studioDao()) { null }
                val first = SavedConversation(1, "First", draft = "unfinished", archivedAt = 10)
                val second = SavedConversation(2, "Second", messages = listOf(Message("user", "question")), archivedAt = 20)
                val untouched = SavedConversation(3, "Other", archivedAt = 30)
                val before = storage.load().copy(conversations = listOf(SavedConversation(0), first, second, untouched))
                storage.save(before)
                val restored = before.restoreArchived(setOf(1, 2))
                db.useWriterConnection { connection ->
                    connection.execSQL("""
                        CREATE TRIGGER reject_archive_restore BEFORE UPDATE ON conversations
                        WHEN NEW.id = 2 AND NEW.archivedAt IS NULL
                        BEGIN SELECT RAISE(ABORT, 'fixture rejects archive restore'); END
                    """.trimIndent())
                }
                assertFailsWith<SQLiteException> { storage.save(restored) }
                assertEquals(before, db.studioDao().load())
                db.useWriterConnection { it.execSQL("DROP TRIGGER reject_archive_restore") }
                storage.save(restored)
                assertEquals(listOf(before.conversations.first(), first.copy(archivedAt = null), second.copy(archivedAt = null), untouched),
                    db.studioDao().load()?.conversations)
                assertEquals(before.activeId, db.studioDao().load()?.activeId)
            }
        } finally {
            directory.toFile().deleteRecursively()
        }
    }

    @Test
    fun archivedActiveConversationIsReplacedWithoutDiscardingHistory() {
        val archive = SavedConversation(30, "Archived", "draft", messages = listOf(Message("user", "question")),
            draftImages = listOf(ChatImage("fixture.png", "image/png", "")), archivedAt = 100)
        val live = SavedConversation(22, "Live")
        val mixed = SavedStudio(conversations = listOf(archive, live), activeId = archive.id)
        assertEquals(mixed.copy(activeId = live.id), mixed.ensureActiveConversation())

        val archiveOnly = decodeBackup(encodeBackup(mixed.copy(conversations = listOf(archive))))
        val reopened = archiveOnly.ensureActiveConversation()
        assertEquals(archive, reopened.conversations.last())
        val fallback = reopened.conversations.first()
        assertEquals(fallback.id, reopened.activeId)
        assertTrue(fallback.id != archive.id)
        assertEquals(null, fallback.archivedAt)
        assertEquals(reopened, reopened.ensureActiveConversation())
    }

    @Test
    fun conversationSortingKeepsPinsAndUnknownTimesStableAcrossDirections() {
        val older2 = Conversation(SavedConversation(1, "Plan 2", createdAt = 100, lastActivityAt = 300))
        val newer10 = Conversation(SavedConversation(2, "Plan 10", createdAt = 200, lastActivityAt = 200))
        val legacyA = Conversation(SavedConversation(3, "Legacy A"))
        val legacyB = Conversation(SavedConversation(4, "Legacy B"))
        val pinA = Conversation(SavedConversation(5, "Z pinned", pinned = true, createdAt = 1))
        val pinB = Conversation(SavedConversation(6, "A pinned", pinned = true, createdAt = 2))
        val chats = listOf(legacyB, pinA, newer10, legacyA, pinB, older2)
        fun ids(field: ConversationSortField, descending: Boolean) =
            chats.sortedConversations(ConversationSort(field, descending)).map { it.id }

        assertEquals(listOf(5, 6, 1, 2, 4, 3), ids(ConversationSortField.ACTIVITY, true))
        assertEquals(listOf(5, 6, 2, 1, 4, 3), ids(ConversationSortField.ACTIVITY, false))
        assertEquals(listOf(5, 6, 2, 1, 4, 3), ids(ConversationSortField.CREATED, true))
        assertEquals(listOf(5, 6, 3, 4, 1, 2), ids(ConversationSortField.NAME, false))
        assertEquals(listOf(5, 6, 4, 2, 3, 1), ids(ConversationSortField.MANUAL, true))
        assertEquals(4, chats.manualNeighbor(pinA, up = false))
        assertEquals(-1, chats.manualNeighbor(pinA, up = true))
        assertEquals(0, chats.manualNeighbor(newer10, up = true))
    }

    @Test
    fun readsOnlyFilesWithinTheLimitAndAcceptsAnExactSize() = runBlocking {
        val path = Files.createTempFile("kherry-import-test", ".txt")
        try {
            val text = "\uFEFF字"
            Files.writeString(path, text)
            val file = PlatformFile(path.toFile())
            assertEquals("字", file.readLimitedText(6))
            assertFailsWith<IllegalStateException> { file.readLimitedText(5) }
            Files.writeString(path, "")
            assertEquals("文件为空。", assertFailsWith<IllegalArgumentException> { file.readMediaFile(6) }.message)
        } finally {
            Files.delete(path)
        }
    }

    @Test
    fun savedReplyCanBeRetrievedFromItsCollectionAfterReopening() = runBlocking {
        val dir = Files.createTempDirectory("kherry-reply-source")
        val path = dir.resolve("studio.db")
        try {
            val source = Message("assistant", "Mercury sample").replyLibraryDraft("new", "Test", LibraryKind.SOURCE, " Planets ")
            val stale = LibraryItem("stale", LibraryKind.VECTOR_INDEX, "Index",
                """{"providerId":0,"endpoint":"https://example.org","model":"old","revisions":{},"passages":[]}""", "Planets")
            open(path).use { db ->
                val storage = StudioStorage(db.studioDao()) { null }
                storage.save(storage.load().copy(library = listOf(stale, source)))
            }
            open(path).use { db ->
                val items = StudioStorage(db.studioDao()) { null }.load().library
                assertEquals(source, items.first { it.id == "new" })
                assertTrue(items.first { it.id == "stale" }.readKnowledgeIndex() != null)
                for (collection in listOf("Planets", "")) {
                    val (context, vector) = retrieveKnowledge("Mercury", collection, items, emptyList(), emptyMap(), ModelRequestMode.NATIVE)
                    assertTrue(context.contains(source.body))
                    assertTrue(!vector)
                }
                assertTrue(retrieveKnowledge("Mercury", "Other", items, emptyList(), emptyMap(), ModelRequestMode.NATIVE).first.isEmpty())
            }
        } finally {
            dir.toFile().deleteRecursively()
        }
    }

    @Test
    fun contextBoundariesSurviveReopenBackupAndBranching() = runBlocking<Unit> {
        val directory = Files.createTempDirectory("kherry-context")
        val file = directory.resolve("studio.db")
        val chat = Conversation(SavedConversation(0, messages = listOf(Message("user", "first"))))
        try {
            chat.toggleContextBreak()
            chat.commitDraft(Message("user", "second"))
            val branch = chat.messages.toList()
            chat.toggleContextBreak()
            chat.commitDraft(Message("user", "third"))
            chat.toggleContextBreak()
            chat.toggleContextBreak()
            open(file).use { db ->
                val storage = StudioStorage(db.studioDao()) { null }
                storage.save(storage.load().copy(conversations = listOf(chat.snapshot())))
            }
            open(file).use { db ->
                val saved = StudioStorage(db.studioDao()) { null }.load()
                val restored = decodeBackup(encodeBackup(saved)).conversations.single()
                assertEquals(chat.messages.toList(), restored.messages)
                val prompt = Message("system", "policy")
                assertEquals(listOf(prompt, Message("user", "third")), requestHistory(restored.messages, "policy", "", 8))
                assertEquals(listOf(Message("user", "second")), requestHistory(branch, "", "", null))
                val markdown = conversationMarkdown(restored)
                assertTrue(markdown.contains("first") && markdown.contains("新上下文") && markdown.contains("third"))
                val corrupt = restored.copy(messages = listOf(contextBreak.copy(content = "invalid")))
                assertFailsWith<IllegalArgumentException> { decodeBackup(encodeBackup(saved.copy(conversations = listOf(corrupt)))) }
            }
        } finally {
            directory.toFile().deleteRecursively()
        }
    }

    @Test
    fun nearLimitImportedIdsLeaveSpaceForNewEntriesAndBackups() {
        val highest = Int.MAX_VALUE - 1
        assertEquals(highest, nextWorkspaceId(listOf(0, highest - 1)))
        val next = nextWorkspaceId(listOf(0, highest))
        assertEquals(1, next)
        val workspace = SavedStudio(
            conversations = listOf(SavedConversation(0), SavedConversation(highest), SavedConversation(next)),
            providers = listOf(ProviderPreset.OPENAI.profile(0), ProviderPreset.ANTHROPIC.profile(next)),
        )
        assertEquals(workspace, decodeBackup(encodeBackup(workspace)))
    }

    @Test
    fun orphanedPresetsKeepTheirPromptAndDoNotBindToAReusedProviderId() {
        val preset = LibraryItem("preset", LibraryKind.CHAT_PRESET, "Preset",
            """{"providerId":7,"model":"former-model","prompt":"Keep this prompt","contextMessages":4}""")
        assertEquals(preset, preset.clearMissingChatProvider(setOf(0, 7)))
        val workspace = SavedStudio(library = listOf(preset))
        val restored = decodeBackup(encodeBackup(workspace)).library.single()
        assertEquals(ChatPreset(prompt = "Keep this prompt", contextMessages = 4), restored.readChatPreset())
        assertEquals(restored, restored.clearMissingChatProvider(setOf(0, 7)))
    }

    @Test
    fun failureWhileReplacingProvidersRollsBackHistoryAndCanBeRetried() = runBlocking {
        val directory = Files.createTempDirectory("kherry-restore-test")
        val databaseFile = directory.resolve("studio.db")
        try {
            open(databaseFile).use { db ->
                val storage = StudioStorage(db.studioDao()) { null }
                val current = storage.load()
                val incoming = current.copy(
                    conversations = listOf(SavedConversation(4, title = "Restored")),
                    activeId = 4,
                    providers = listOf(ProviderPreset.OPENAI.profile(7)),
                    providerId = 7,
                )
                db.useWriterConnection { connection ->
                    connection.execSQL("""
                        CREATE TRIGGER reject_provider BEFORE INSERT ON providers WHEN NEW.id = 7
                        BEGIN SELECT RAISE(ABORT, 'fixture rejects provider'); END
                    """.trimIndent())
                }
                val failure = assertFailsWith<SQLiteException> { storage.save(incoming) }
                assertTrue(failure.message.orEmpty().contains("fixture rejects provider"))
                assertEquals(current, db.studioDao().load())
                db.useWriterConnection { it.execSQL("DROP TRIGGER reject_provider") }
                storage.save(incoming)
                assertEquals(incoming, db.studioDao().load())
            }
        } finally {
            directory.toFile().deleteRecursively()
        }
    }

    @Test
    fun importsLegacyHistoryOnceAndRestoresUpdatedSettingsAfterReopen() = runBlocking {
        val directory = Files.createTempDirectory("kherry-room-test")
        val databaseFile = directory.resolve("studio.db")
        val legacy = """
            {
              "conversations": [
                {"id":4,"title":"Existing chat","draft":"草稿",
                 "draftImage":{"name":"fixture.png","mimeType":"image/png","data":"aW1hZ2U="},
                 "messages":[{"role":"user","content":"问题",
                              "image":{"name":"fixture.png","mimeType":"image/png","data":"aW1hZ2U="}}]}
              ],
              "activeId":4,
              "providers":[{"id":7,"name":"Gateway","endpoint":"https://example.com/v1","model":"test-chat"}],
              "providerId":7
            }
        """.trimIndent()

        try {
            val updated = open(databaseFile).use { db ->
                val storage = StudioStorage(db.studioDao()) { legacy }
                val imported = storage.load()
                assertEquals(4, imported.activeId)
                assertEquals(7, imported.providerId)
                assertEquals("草稿", imported.conversations.single().draft)
                assertEquals(listOf("test-chat"), imported.providers.single().models)

                val fixture = ChatImage("fixture.png", "image/png", "aW1hZ2U=")
                assertEquals(listOf(fixture), imported.conversations.single().draftImages)
                assertEquals(listOf(fixture), imported.conversations.single().messages.single().images)
                assertEquals(imported.conversations, checkNotNull(db.studioDao().load()).conversations)
                assertEquals(imported.conversations, decodeBackup("""{"version":1,"studio":$legacy}""").conversations)

                val pictures = listOf(fixture, ChatImage("second.jpg", "image/jpeg", "Yg=="))
                val changed = imported.copy(
                    conversations = listOf(
                        imported.conversations.single().copy(
                            messages = listOf(Message("user", "问题", images = pictures), Message("assistant", "**部分回复**", true)),
                            draftImages = pictures,
                            createdAt = 120, lastActivityAt = 124, archivedAt = 125,
                        ),
                    ),
                    providers = listOf(imported.providers.single().copy(
                        models = listOf("test-chat", "test-vision"), pinnedModels = setOf("test-vision"),
                        discoveredModels = setOf("test-vision"),
                    )),
                    savedKeys = mapOf(7 to "local-test-key"),
                    preferences = ChatPreferences(
                        theme = StudioTheme.DARK, systemPrompt = "使用简体中文回答。", accent = StudioAccent.OCEAN,
                        compact = true, showSidebar = false, modelRequestMode = ModelRequestMode.NODE_JS,
                        desktopScale = 150, chatFontSize = 22, codeWrapMode = CodeWrapMode.WRAP,
                        showCodeLineNumbers = true, collapseLongCode = true, renderUserMarkdown = true,
                        sendShortcut = SendShortcut.SHIFT_ENTER, scrollToLatestOnSend = false,
                        conversationSort = ConversationSort(ConversationSortField.NAME, descending = false),
                    ),
                )
                storage.save(changed)
                changed
            }

            open(databaseFile).use { db ->
                val storage = StudioStorage(db.studioDao()) { error("JSON was imported a second time") }
                assertEquals(updated, storage.load())
                val restored = decodeBackup(encodeBackup(updated))
                assertEquals(updated.preferences, restored.preferences)
                assertEquals(updated.conversations, restored.conversations)
                assertEquals(updated.providers, restored.providers)
                val trimmed = updated.copy(
                    conversations = listOf(updated.conversations.single().copy(messages = emptyList(), draftImages = emptyList())),
                    providers = listOf(updated.providers.single().copy(models = listOf("test-chat"), discoveredModels = emptySet()).withValidModelPins()),
                    savedKeys = emptyMap(),
                )
                storage.save(trimmed)
                assertEquals(trimmed, db.studioDao().load())
            }
            assertTrue(Files.size(databaseFile) > 0)
        } finally {
            directory.toFile().deleteRecursively()
        }
    }

    private fun open(path: Path): StudioDatabase = Room.databaseBuilder<StudioDatabase>(path.toString())
        .setDriver(BundledSQLiteDriver())
        .build()
}

private inline fun <T> StudioDatabase.use(block: (StudioDatabase) -> T): T =
    try {
        block(this)
    } finally {
        close()
    }

class WorkspaceMigrationTest {
    @Test
    fun upgradesRoomVersion1AndRetainsChatAndProvider() = runBlocking {
        val directory = Files.createTempDirectory("kherry-v1-db")
        val file = directory.resolve("studio.db")
        val driver = BundledSQLiteDriver()
        val schemaText = checkNotNull(javaClass.getResourceAsStream("/studio.kherry.StudioDatabase/1.json"))
            .bufferedReader().use { it.readText() }
        val database = Json.parseToJsonElement(schemaText).jsonObject.getValue("database").jsonObject
        try {
            driver.open(file.toString()).use { connection ->
                database.getValue("entities").jsonArray.forEach { entity ->
                    val table = entity.jsonObject.getValue("tableName").jsonPrimitive.content
                    val sql = entity.jsonObject.getValue("createSql").jsonPrimitive.content
                    connection.execSQL(sql.replace("\${TABLE_NAME}", table))
                }
                database.getValue("setupQueries").jsonArray.forEach { query ->
                    connection.execSQL(query.jsonPrimitive.content)
                }
                connection.execSQL("PRAGMA user_version = 1")
                connection.execSQL("INSERT INTO conversations VALUES (9, 0, 'Existing chat', 'draft')")
                connection.execSQL("INSERT INTO messages VALUES (9, 0, 'user', 'hello', 0)")
                connection.execSQL("INSERT INTO providers VALUES (6, 0, 'Existing service', 'https://example.com/v1', 'test', NULL)")
                connection.execSQL("INSERT INTO provider_models VALUES (6, 0, 'test')")
                connection.execSQL("INSERT INTO providers VALUES (0, 1, 'OpenAI', 'https://api.openai.com/v1', 'gpt-4o-mini', NULL)")
                connection.execSQL("INSERT INTO provider_models VALUES (0, 0, 'gpt-4o-mini')")
                connection.execSQL("INSERT INTO studio_settings VALUES (0, 9, 6, 'SYSTEM', '')")
            }

            Room.databaseBuilder<StudioDatabase>(file.toString()).setDriver(driver)
                .addMigrations(studioMigration1To2, studioMigration2To3, studioMigration3To4, studioMigration4To5, studioMigration5To6, studioMigration6To7, studioMigration7To8, studioMigration8To9, studioMigration9To10, studioMigration10To11, studioMigration11To12, studioMigration12To13, studioMigration13To14, studioMigration14To15, studioMigration15To16, studioMigration16To17, studioMigration17To18, studioMigration18To19, studioMigration19To20).build().use { upgraded ->
                    val storage = StudioStorage(upgraded.studioDao()) { error("Re-imported old history") }
                    val loaded = storage.load()
                    assertEquals("hello", loaded.conversations.single().messages.single().content)
                    assertEquals(false, loaded.conversations.single().pinned)
                    assertEquals(ProviderProtocol.OPENAI, loaded.providers.first { it.id == 6 }.protocol)
                    assertEquals("test", loaded.providers.first { it.id == 6 }.model)
                    assertTrue(loaded.providers.all { it.pinnedModels.isEmpty() })
                    assertTrue(loaded.providers.all { it.discoveredModels.isEmpty() })
                    assertEquals(listOf(DEFAULT_OPENAI_MODEL), loaded.providers.first { it.id == 0 }.models)
                    assertEquals(DEFAULT_OPENAI_MODEL, loaded.providers.first { it.id == 0 }.model)
                    assertEquals(false, loaded.preferences.renderUserMarkdown)
                    assertEquals(16, loaded.preferences.chatFontSize)
                    assertEquals(CodeWrapMode.AUTO, loaded.preferences.codeWrapMode)
                    assertEquals(false, loaded.preferences.showCodeLineNumbers)
                    assertEquals(false, loaded.preferences.collapseLongCode)
                    assertEquals(true, loaded.preferences.scrollToLatestOnSend)
                    assertEquals(ConversationSort(), loaded.preferences.conversationSort)
                    assertEquals(null, loaded.conversations.single().createdAt)
                    assertEquals(null, loaded.conversations.single().lastActivityAt)
                    assertEquals(null, loaded.conversations.single().archivedAt)
                    assertEquals(SendShortcut.PRIMARY_ENTER, loaded.preferences.sendShortcut)
                    assertEquals(ModelRequestMode.NATIVE, loaded.preferences.modelRequestMode)
                    val entry = TranslationRecord("translation", 12, " source ", " 结果\n", "中文", "fixture")
                    val withHistory = loaded.copy(translationHistory = listOf(entry))
                    storage.save(withHistory)
                    assertEquals(listOf(entry), upgraded.studioDao().load()?.translationHistory)
                    assertEquals(listOf(entry), decodeBackup(encodeBackup(withHistory)).translationHistory)
                    val starred = entry.copy(starred = true)
                    val favorites = withHistory.copy(translationHistory = listOf(starred))
                    storage.save(favorites)
                    assertEquals(listOf(starred), upgraded.studioDao().load()?.translationHistory)
                    assertEquals(listOf(starred), decodeBackup(encodeBackup(favorites)).translationHistory)
                    val saved = loaded.copy(library = listOf(LibraryItem("note", LibraryKind.NOTE, "Title", "Body")))
                    storage.save(saved)
                    assertEquals(saved, upgraded.studioDao().load())
                }
        } finally {
            directory.toFile().deleteRecursively()
        }
    }

    @Test
    fun backupExcludesApiKeysAndPreservesLibrary() {
        val workspace = SavedStudio(savedKeys = mapOf(0 to "private"),
            library = listOf(LibraryItem("a", LibraryKind.SOURCE, "SQLite", "Room uses SQLite.")))
        val backup = encodeBackup(workspace)
        assertTrue("private" !in backup)
        assertEquals(workspace.copy(savedKeys = emptyMap()), decodeBackup(backup))
        assertEquals(workspace.copy(savedKeys = emptyMap()), decodeBackup("\uFEFF$backup"))
        assertEquals(setOf(0), workspace.matchingProviderIds(workspace.providers))
        assertEquals(emptySet(), workspace.matchingProviderIds(listOf(ProviderPreset.ANTHROPIC.profile(0))))
        assertTrue("Room uses SQLite." in relevantPassages("SQLite", workspace.library))
    }
}
