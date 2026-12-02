package studio.kherry

import com.sun.net.httpserver.HttpServer
import io.ktor.client.call.body
import io.ktor.client.request.bearerAuth
import io.ktor.client.request.forms.MultiPartFormDataContent
import io.ktor.client.request.forms.formData
import io.ktor.client.request.get
import io.ktor.client.request.post
import io.ktor.client.request.prepareGet
import io.ktor.client.request.setBody
import io.ktor.client.statement.bodyAsChannel
import io.ktor.http.HttpStatusCode
import io.ktor.utils.io.readLine
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assume.assumeNoException
import java.io.IOException
import java.net.InetSocketAddress
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicInteger
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class NodeModelHttpTest {
    @Test
    fun zhipuPresetStreamsFinalTextThroughBothTransports() = runBlocking {
        val profile = ProviderPreset.ZHIPU.profile(9)
        assertEquals("https://open.bigmodel.cn/api/paas/v4", profile.endpoint)
        assertEquals("glm-5.2", profile.model)
        withNodeServer { server, root ->
            val requests = java.util.concurrent.ConcurrentLinkedQueue<Pair<String?, String>>()
            server.createContext("/api/paas/v4/chat/completions") { exchange ->
                requests.add(exchange.requestHeaders.getFirst("Authorization") to
                    exchange.requestBody.bufferedReader().use { it.readText() })
                val events = listOf(
                    """{"choices":[{"delta":{"reasoning_content":"thinking"}}]}""",
                    """{"choices":[{"delta":{"content":"答"}}]}""",
                    """{"choices":[{"delta":{"content":"案"},"finish_reason":"stop"}]}""",
                ).joinToString("") { "data: $it\n\n" }.encodeToByteArray()
                exchange.responseHeaders.set("Content-Type", "text/event-stream")
                exchange.sendResponseHeaders(200, events.size.toLong())
                exchange.responseBody.use { it.write(events) }
            }
            val local = profile.copy(endpoint = root + java.net.URI(profile.endpoint).path)
            for (mode in listOf(ModelRequestMode.NATIVE, ModelRequestMode.NODE_JS)) {
                val chunks = mutableListOf<String>()
                withTimeout(10_000) {
                    streamReply(local, "fixture", listOf(Message("user", "你好")), requestMode = mode) { chunks.add(it) }
                }
                assertEquals(listOf("答", "案"), chunks)
                val (auth, body) = requests.remove()
                assertEquals("Bearer fixture", auth)
                assertEquals("glm-5.2", parseObject(body)?.text("model"))
                assertEquals("true", parseObject(body)?.text("stream"))
            }
        }
    }

    @Test
    fun chatClosesTheExternalConnectionAfterTheFinalEvent() = runBlocking {
        withNodeServer { server, root ->
            val disconnected = CompletableDeferred<Unit>()
            server.createContext("/chat/completions") { exchange ->
                exchange.requestBody.use { it.readAllBytes() }
                exchange.responseHeaders.set("Content-Type", "text/event-stream")
                exchange.sendResponseHeaders(200, 0)
                exchange.responseBody.use { output ->
                    try {
                        output.write("data: {\"choices\":[{\"delta\":{\"content\":\"last token\"},\"finish_reason\":\"stop\"}]}\n\n".encodeToByteArray())
                        output.flush()
                        val keepAlive = ": keepalive\n\n".encodeToByteArray()
                        while (true) {
                            output.write(keepAlive)
                            output.flush()
                            Thread.sleep(20)
                        }
                    } catch (_: IOException) {
                        disconnected.complete(Unit)
                    }
                }
            }
            val provider = ProviderProfile(1, "fixture", root, "test")
            val output = mutableListOf<String>()
            withTimeout(10_000) {
                streamReply(provider, "", listOf(Message("user", "hi")), requestMode = ModelRequestMode.NODE_JS) {
                    output.add(it)
                }
                assertEquals(listOf("last token"), output)
                disconnected.await()
            }
        }
    }

    @Test
    fun streamsDataBeforeCompletionAndStopsTheConnectionOnCancel() = runBlocking {
        withNodeServer { server, root ->
            val disconnected = CompletableDeferred<Unit>()
            server.createContext("/stream") { exchange ->
                exchange.responseHeaders.set("Content-Type", "text/event-stream")
                exchange.sendResponseHeaders(200, 0)
                exchange.responseBody.use { output ->
                    try {
                        output.write("data: first\n\n".encodeToByteArray())
                        output.flush()
                        val part = ByteArray(16 * 1024) { '#'.code.toByte() }
                        while (true) {
                            output.write(part)
                            output.flush()
                            Thread.sleep(20)
                        }
                    } catch (_: IOException) {
                        disconnected.complete(Unit)
                    }
                }
            }

            val firstLine = CompletableDeferred<String?>()
            val receiver = launch {
                nodeModelHttp().prepareGet("$root/stream").execute {
                    firstLine.complete(it.bodyAsChannel().readLine())
                    disconnected.await()
                }
            }
            withTimeout(10_000) {
                assertEquals("data: first", firstLine.await())
                receiver.cancelAndJoin()
                disconnected.await()
            }
        }
    }

    @Test
    fun cancellationDoesNotWaitForResponseHeaders() = runBlocking {
        withNodeServer { server, root ->
            val incoming = CompletableDeferred<Unit>()
            val release = CountDownLatch(1)
            server.createContext("/pending") { exchange ->
                incoming.complete(Unit)
                try {
                    release.await()
                } finally {
                    exchange.close()
                }
            }
            val receiver = launch { nodeModelHttp().get("$root/pending") }
            try {
                withTimeout(10_000) { incoming.await() }
                withTimeout(3_000) { receiver.cancelAndJoin() }
            } finally {
                release.countDown()
            }
        }
    }

    @Test
    fun preservesMultipartAndBinaryResponsesWithoutFollowingRedirects() = runBlocking {
        withNodeServer { server, root ->
            val binary = byteArrayOf(0, -1, 13, 10, -38, 0)
            val inbound = CompletableDeferred<Pair<String?, ByteArray>>()
            val destinationCalls = AtomicInteger()
            server.createContext("/media") { exchange ->
                val type = exchange.requestHeaders.getFirst("Content-Type")
                inbound.complete(type to exchange.requestBody.use { it.readAllBytes() })
                exchange.responseHeaders.set("Content-Type", "application/octet-stream")
                exchange.sendResponseHeaders(200, binary.size.toLong())
                exchange.responseBody.use { it.write(binary) }
            }
            server.createContext("/redirect") { exchange ->
                exchange.responseHeaders.set("Location", "$root/destination")
                exchange.sendResponseHeaders(307, -1)
                exchange.close()
            }
            server.createContext("/destination") { exchange ->
                destinationCalls.incrementAndGet()
                exchange.sendResponseHeaders(200, -1)
                exchange.close()
            }

            withTimeout(10_000) {
                val response = nodeModelHttp().post("$root/media") {
                    setBody(MultiPartFormDataContent(formData {
                        append("model", "fixture")
                        append("file", binary)
                    }))
                }
                assertEquals(HttpStatusCode.OK, response.status)
                assertContentEquals(binary, response.body<ByteArray>())
                val (type, data) = inbound.await()
                assertTrue(type.orEmpty().contains("multipart/form-data; boundary="))
                assertTrue(data.decodeToString().contains("fixture"))
                assertTrue(data.indices.any { offset ->
                    data.size - offset >= binary.size && binary.indices.all { data[offset + it] == binary[it] }
                })

                val redirect = nodeModelHttp().get("$root/redirect") { bearerAuth("local-fixture") }
                assertEquals(HttpStatusCode.TemporaryRedirect, redirect.status)
                assertEquals(0, destinationCalls.get())
            }
        }
    }

    private suspend fun withNodeServer(test: suspend (HttpServer, String) -> Unit) {
        try {
            nodeRuntimeVersion()
        } catch (failure: Exception) {
            assumeNoException(failure)
        }
        val executor = Executors.newCachedThreadPool()
        val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        server.executor = executor
        try {
            server.start()
            test(server, "http://127.0.0.1:${server.address.port}")
        } finally {
            server.stop(0)
            executor.shutdownNow()
        }
    }
}
