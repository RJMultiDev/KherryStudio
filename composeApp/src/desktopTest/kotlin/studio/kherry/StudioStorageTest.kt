package studio.kherry

import androidx.room.Room
import androidx.sqlite.execSQL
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
import kotlin.test.assertTrue

class StudioStorageTest {
    @Test
    fun importsLegacyHistoryOnceAndRestoresUpdatedSettingsAfterReopen() = runBlocking {
        val directory = Files.createTempDirectory("kherry-room-test")
        val databaseFile = directory.resolve("studio.db")
        val legacy = """
            {
              "conversations": [
                {"id":4,"title":"Existing chat","draft":"草稿","messages":[{"role":"user","content":"问题"}]}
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
                val changed = imported.copy(
                    conversations = listOf(
                        imported.conversations.single().copy(
                            messages = listOf(Message("user", "问题", image = fixture), Message("assistant", "**部分回复**", true)),
                            draftImage = fixture,
                        ),
                    ),
                    providers = listOf(imported.providers.single().copy(models = listOf("test-chat", "test-vision"))),
                    savedKeys = mapOf(7 to "local-test-key"),
                    preferences = ChatPreferences(StudioTheme.DARK, "使用简体中文回答。", StudioAccent.OCEAN, compact = true, showSidebar = false,
                        modelRequestMode = ModelRequestMode.NODE_JS, desktopScale = 150),
                )
                storage.save(changed)
                changed
            }

            open(databaseFile).use { db ->
                val storage = StudioStorage(db.studioDao()) { error("JSON was imported a second time") }
                assertEquals(updated, storage.load())
                val trimmed = updated.copy(
                    conversations = listOf(updated.conversations.single().copy(messages = emptyList(), draftImage = null)),
                    providers = listOf(updated.providers.single().copy(models = listOf("test-chat"))),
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
                .addMigrations(studioMigration1To2, studioMigration2To3, studioMigration3To4, studioMigration4To5, studioMigration5To6).build().use { upgraded ->
                    val storage = StudioStorage(upgraded.studioDao()) { error("Re-imported old history") }
                    val loaded = storage.load()
                    assertEquals("hello", loaded.conversations.single().messages.single().content)
                    assertEquals(false, loaded.conversations.single().pinned)
                    assertEquals(ProviderProtocol.OPENAI, loaded.providers.first { it.id == 6 }.protocol)
                    assertEquals("test", loaded.providers.first { it.id == 6 }.model)
                    assertEquals(listOf(DEFAULT_OPENAI_MODEL), loaded.providers.first { it.id == 0 }.models)
                    assertEquals(DEFAULT_OPENAI_MODEL, loaded.providers.first { it.id == 0 }.model)
                    assertEquals(ModelRequestMode.NATIVE, loaded.preferences.modelRequestMode)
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
        assertTrue("Room uses SQLite." in relevantPassages("SQLite", workspace.library))
    }
}
