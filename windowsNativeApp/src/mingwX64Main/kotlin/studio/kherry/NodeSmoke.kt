package studio.kherry

import io.ktor.client.request.get
import io.ktor.client.statement.bodyAsText
import io.ktor.http.ContentType
import io.ktor.utils.io.writeStringUtf8
import io.ktor.server.cio.CIO
import io.ktor.server.engine.embeddedServer
import io.ktor.server.response.respondText
import io.ktor.server.response.respondBytesWriter
import io.ktor.server.routing.get
import io.ktor.server.routing.post
import io.ktor.server.routing.routing
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.withTimeout

internal suspend fun verifyWindowsNodeRequests() {
    val message = "Node.js Windows 请求"
    val firstChunk = Channel<Unit>(1)
    val server = embeddedServer(CIO, port = 0, host = "127.0.0.1") {
        routing {
            get("/smoke") { call.respondText(message) }
            post("/v1/chat/completions") {
                call.respondBytesWriter(contentType = ContentType.Text.EventStream) {
                    writeStringUtf8("data: {\"choices\":[{\"delta\":{\"content\":\"第一段\"}}]}\n\n")
                    flush()
                    withTimeout(10_000) { firstChunk.receive() }
                    writeStringUtf8("data: {\"choices\":[{\"delta\":{\"content\":\"继续\"}}]}\n\ndata: [DONE]\n\n")
                }
            }
        }
    }.start()
    try {
        val port = server.engine.resolvedConnectors().single().port
        check(nodeRuntimeVersion().startsWith("v"))
        val text = nodeModelHttp().get("http://127.0.0.1:$port/smoke").bodyAsText()
        check(text == message) { "Node.js response was not delivered to the shared HTTP client" }
        val provider = ProviderPreset.OPENAI.profile(0).copy(endpoint = "http://127.0.0.1:$port/v1", model = "fixture")
        for (mode in ModelRequestMode.entries) {
            val chunks = mutableListOf<String>()
            withTimeout(15_000) {
                streamReply(provider, "", listOf(Message("user", "Windows")), requestMode = mode) {
                    chunks.add(it)
                    if (chunks.size == 1) firstChunk.send(Unit)
                }
            }
            check(chunks == listOf("第一段", "继续")) { "$mode did not deliver two SSE chunks" }
        }
        val tlsResponse = withTimeout(20_000) { workspaceHttp.get("https://github.com/robots.txt").bodyAsText() }
        check("User-agent:" in tlsResponse) { "WinHTTP did not receive the expected HTTPS response" }
    } finally {
        firstChunk.close()
        server.stop(0, 2_000)
    }
    println("KherryStudio Windows Native verified WinHTTP TLS and streamed replies through WinHTTP and Node.js")
}
