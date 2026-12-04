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
import kotlinx.coroutines.delay

internal suspend fun verifyWindowsNodeRequests() {
    val message = "Node.js Windows 请求"
    val server = embeddedServer(CIO, port = 0, host = "127.0.0.1") {
        routing {
            get("/smoke") { call.respondText(message) }
            post("/v1/chat/completions") {
                call.respondBytesWriter(contentType = ContentType.Text.EventStream) {
                    writeStringUtf8("data: {\"choices\":[{\"delta\":{\"content\":\"第一段\"}}]}\n\n")
                    flush()
                    delay(50)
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
            streamReply(provider, "", listOf(Message("user", "Windows")), requestMode = mode) { chunks.add(it) }
            check(chunks == listOf("第一段", "继续")) { "$mode did not deliver two SSE chunks" }
        }
    } finally {
        server.stop(0, 2_000)
    }
    println("KherryStudio Windows Native streamed replies through both native Ktor and external Node.js")
}
