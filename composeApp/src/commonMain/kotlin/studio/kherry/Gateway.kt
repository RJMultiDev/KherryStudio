package studio.kherry

import io.ktor.http.*
import io.ktor.server.application.*
import io.ktor.server.cio.CIO
import io.ktor.server.engine.embeddedServer
import io.ktor.server.request.*
import io.ktor.server.response.*
import io.ktor.server.routing.*
import io.ktor.utils.io.*
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.sync.Semaphore
import kotlinx.io.readByteArray
import kotlinx.serialization.json.*
import kotlin.uuid.Uuid

internal data class GatewayConfiguration(
    val profiles: List<ProviderProfile>,
    val keys: Map<Int, String>,
    val miniApps: Map<String, String> = emptyMap(),
    val requestMode: ModelRequestMode = ModelRequestMode.NATIVE,
)

internal class GatewayHandle(val baseUrl: String, val key: String, val stop: suspend () -> Unit)

private val jsonContent = ContentType.Application.Json

internal suspend fun startGateway(configuration: StateFlow<GatewayConfiguration>): GatewayHandle {
    val token = Uuid.random().toHexString() + Uuid.random().toHexString()
    val requests = Semaphore(4)
    val server = embeddedServer(CIO, host = "127.0.0.1", port = 0) {
        routing {
            get("/mini/{id}") {
                val id = call.parameters["id"]
                val html = configuration.value.miniApps[id]
                if (html == null) {
                    call.respondText("Mini app not found.", status = HttpStatusCode.NotFound)
                } else {
                    call.response.headers.append(
                        "Content-Security-Policy",
                        "default-src 'none'; script-src 'self' 'unsafe-inline'; style-src 'self' 'unsafe-inline'; " +
                            "img-src 'self' data: blob:; font-src 'self' data:; connect-src 'self'; " +
                            "base-uri 'none'; form-action 'none'; frame-ancestors 'none'",
                    )
                    call.response.headers.append("X-Content-Type-Options", "nosniff")
                    call.response.headers.append(HttpHeaders.CacheControl, "no-store")
                    call.respondText(html, ContentType.Text.Html.withParameter("charset", "utf-8"))
                }
            }
            get("/v1/models") {
                if (!call.authorizeGateway(token)) return@get
                val models = configuration.value.modelRegistry()
                call.respondText(buildJsonObject {
                    put("object", "list")
                    putJsonArray("data") {
                        models.forEach { (id, profile) ->
                            addJsonObject {
                                put("id", id)
                                put("object", "model")
                                put("created", 0)
                                put("owned_by", profile.name)
                            }
                        }
                    }
                }.toString(), jsonContent)
            }
            post("/v1/chat/completions") {
                if (!call.authorizeGateway(token)) return@post
                if (!requests.tryAcquire()) {
                    call.gatewayError(HttpStatusCode.TooManyRequests, "Gateway is already processing four requests.")
                    return@post
                }
                try {
                    call.gatewayChat(configuration.value)
                } finally {
                    requests.release()
                }
            }
        }
    }

    try {
        server.startSuspend(wait = false)
        val port = server.engine.resolvedConnectors().first().port
        return GatewayHandle("http://127.0.0.1:$port/v1", token) {
            server.stopSuspend(150, 500)
        }
    } catch (failure: Exception) {
        server.stopSuspend(0, 100)
        throw failure
    }
}

private fun GatewayConfiguration.modelRegistry(): Map<String, ProviderProfile> =
    profiles.filter { it.supportedOnPlatform(codexAvailable) }.flatMap { provider ->
        provider.modelIds().map { model ->
            "${provider.id}/$model" to provider.copy(model = model)
        }
    }.toMap()

private suspend fun ApplicationCall.authorizeGateway(token: String): Boolean {
    if (request.headers[HttpHeaders.Authorization] == "Bearer $token") return true
    gatewayError(HttpStatusCode.Unauthorized, "Invalid gateway API key.")
    return false
}

private fun gatewayErrorBody(message: String) = buildJsonObject {
    putJsonObject("error") {
        put("type", "gateway_error")
        put("message", message)
    }
}.toString()

private suspend fun ApplicationCall.gatewayError(status: HttpStatusCode, message: String) =
    respondText(gatewayErrorBody(message), jsonContent, status)

private suspend fun ApplicationCall.gatewayChat(configuration: GatewayConfiguration) {
    val raw = receiveChannel().readBuffer(1_000_001L).readByteArray()
    if (raw.size > 1_000_000) {
        gatewayError(HttpStatusCode.PayloadTooLarge, "Request exceeds 1 MB.")
        return
    }
    val request = parseObject(raw.decodeToString())
    val id = request?.text("model")
    val model = configuration.modelRegistry()[id]
    val rawMessages = request?.get("messages") as? JsonArray
    val messages = rawMessages.orEmpty().mapNotNull { item ->
        val objectValue = item as? JsonObject ?: return@mapNotNull null
        val role = objectValue.text("role")?.takeIf { it in setOf("system", "user", "assistant") }
            ?: return@mapNotNull null
        val content = (objectValue["content"] as? JsonPrimitive)?.takeIf { it.isString }?.content
            ?: return@mapNotNull null
        Message(role, content)
    }
    if (model == null || id == null || messages.isEmpty() || messages.size != rawMessages?.size ||
        messages.none { it.role == "user" }
    ) {
        gatewayError(HttpStatusCode.BadRequest, "Provide a model from /v1/models and text messages.")
        return
    }
    val stream = (request["stream"] as? JsonPrimitive)?.booleanOrNull == true
    val key = configuration.keys[model.id].orEmpty()
    val completionId = "chatcmpl-${Uuid.random().toHexString()}"
    if (stream) {
        response.headers.append(HttpHeaders.CacheControl, "no-cache")
        respondBytesWriter(contentType = ContentType.Text.EventStream) {
            try {
                streamReply(model, key, messages, requestMode = configuration.requestMode) { part ->
                    writeStringUtf8("data: ${completion(completionId, id, part, stream = true)}\n\n")
                    flush()
                }
                writeStringUtf8("data: ${completion(completionId, id, "", stream = true, finished = true)}\n\n")
                writeStringUtf8("data: [DONE]\n\n")
                flush()
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                writeStringUtf8("data: ${gatewayErrorBody("Upstream chat request failed.")}\n\n")
                flush()
            }
        }
    } else {
        val output = StringBuilder()
        try {
            streamReply(model, key, messages, requestMode = configuration.requestMode) { output.append(it) }
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            gatewayError(HttpStatusCode.BadGateway, "Upstream chat request failed.")
            return
        }
        respondText(completion(completionId, id, output.toString(), stream = false, finished = true), jsonContent)
    }
}

private fun completion(id: String, model: String, text: String, stream: Boolean, finished: Boolean = false) =
    buildJsonObject {
        put("id", id)
        put("object", if (stream) "chat.completion.chunk" else "chat.completion")
        put("created", 0)
        put("model", model)
        putJsonArray("choices") {
            addJsonObject {
                put("index", 0)
                putJsonObject(if (stream) "delta" else "message") {
                    put("role", "assistant")
                    if (!finished || !stream) put("content", text)
                }
                if (finished) put("finish_reason", "stop") else put("finish_reason", JsonNull)
            }
        }
    }.toString()
