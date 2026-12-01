package studio.kherry

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import java.nio.file.Files
import org.junit.Assume.assumeTrue
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class CodexServiceTest {
    @Test
    fun managedLoginAndCatalogRouteStreamsAndInterruptsThroughAppServer() = runBlocking {
        val node = if (System.getProperty("os.name").startsWith("Windows", ignoreCase = true)) "node.exe" else "node"
        assumeTrue("The stdio fixture requires Node.js", runCatching {
            ProcessBuilder(node, "--version").redirectOutput(ProcessBuilder.Redirect.DISCARD).start().waitFor() == 0
        }.getOrDefault(false))
        val path = Files.createTempDirectory("kherry-codex-fixture")
        try {
            val fixture = path.resolve("fixture.cjs")
            checkNotNull(javaClass.getResourceAsStream("/codex-protocol-fixture.cjs")).use { Files.copy(it, fixture) }
            DesktopCodexService(path) { listOf(node, fixture.toString()) }.use { server ->
                assertNull(server.account())
                val account = server.login { assertEquals("https://auth.openai.com/authorize?state=fixture", it) }
                assertEquals(CodexAccount("fixture@example.test", "plus"), account)
                assertEquals(listOf("gpt-6.2-astra", "gpt-6.2-sol"), server.models())

                val image = ChatImage("image.png", "image/png", "YQ==")
                val messages = listOf(
                    Message("system", "Answer in Chinese"),
                    Message("user", "first", image = image),
                    Message("assistant", "old answer"),
                    Message("user", "latest", image = image),
                )
                val emitted = mutableListOf<String>()
                server.reply("gpt-6.2-astra", messages) { emitted.add(it) }
                assertEquals(listOf("第一段", "继续"), emitted)

                val beforeCancel = CompletableDeferred<String>()
                val reply = launch { server.reply("gpt-6.2-astra", listOf(Message("user", "cancel"))) { beforeCancel.complete(it) } }
                assertEquals("等待中", withTimeout(10_000) { beforeCancel.await() })
                reply.cancelAndJoin()
                assertTrue(Files.readString(path.resolve("interrupted")).startsWith("thread-"))

                server.logout()
                assertNull(server.account())
            }
        } finally {
            path.toFile().deleteRecursively()
        }
    }

    @Test
    fun oauthBrowserUrlMustBeAnOpenAiHttpsOrigin() {
        assertTrue(isCodexLoginUrl("https://auth.openai.com/oauth/authorize?state=fixture"))
        assertFalse(isCodexLoginUrl("http://auth.openai.com/oauth/authorize"))
        assertFalse(isCodexLoginUrl("https://auth.openai.com.evil.test/oauth/authorize"))
        assertFalse(isCodexLoginUrl("https://fake-user@auth.openai.com/oauth/authorize"))
    }
}
