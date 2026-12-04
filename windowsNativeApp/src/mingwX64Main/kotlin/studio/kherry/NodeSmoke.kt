package studio.kherry

import io.ktor.client.request.get
import io.ktor.client.statement.bodyAsText
import io.ktor.server.cio.CIO
import io.ktor.server.engine.embeddedServer
import io.ktor.server.response.respondText
import io.ktor.server.routing.get
import io.ktor.server.routing.routing

internal suspend fun verifyWindowsNodeRequests() {
    val message = "Node.js Windows 请求"
    val server = embeddedServer(CIO, port = 0, host = "127.0.0.1") {
        routing {
            get("/smoke") { call.respondText(message) }
        }
    }.start()
    try {
        val port = server.engine.resolvedConnectors().single().port
        check(nodeRuntimeVersion().startsWith("v"))
        val text = nodeModelHttp().get("http://127.0.0.1:$port/smoke").bodyAsText()
        check(text == message) { "Node.js response was not delivered to the shared HTTP client" }
    } finally {
        server.stop(0, 2_000)
    }
    println("KherryStudio Windows Native made a loopback request via external Node.js")
}
