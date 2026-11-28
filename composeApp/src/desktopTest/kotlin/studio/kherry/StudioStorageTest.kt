package studio.kherry

import androidx.room.Room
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

                val changed = imported.copy(
                    conversations = listOf(
                        imported.conversations.single().copy(
                            messages = listOf(Message("user", "问题"), Message("assistant", "**部分回复**", true)),
                        ),
                    ),
                    providers = listOf(imported.providers.single().copy(models = listOf("test-chat", "test-vision"))),
                    savedKeys = mapOf(7 to "local-test-key"),
                    preferences = ChatPreferences(StudioTheme.DARK, "使用简体中文回答。"),
                )
                storage.save(changed)
                changed
            }

            open(databaseFile).use { db ->
                val storage = StudioStorage(db.studioDao()) { error("JSON was imported a second time") }
                assertEquals(updated, storage.load())
                val trimmed = updated.copy(
                    conversations = listOf(updated.conversations.single().copy(messages = emptyList())),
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
