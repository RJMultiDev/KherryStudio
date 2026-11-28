package studio.kherry

import io.ktor.client.HttpClient
import io.ktor.client.plugins.HttpTimeout
import io.ktor.client.request.*
import io.ktor.client.statement.*
import io.ktor.http.*
import io.ktor.utils.io.*
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.*

@Serializable
internal data class Message(val role: String, val content: String, val incomplete: Boolean = false)

internal expect fun createHttpClient(): HttpClient

internal fun io.ktor.client.HttpClientConfig<*>.configureChatHttp() {
    followRedirects = false
    install(HttpTimeout) {
        connectTimeoutMillis = 20_000
        socketTimeoutMillis = 120_000
    }
}

private val client by lazy { createHttpClient() }

internal fun apiEndpoint(value: String): Url? {
    val text = value.trim().trimEnd('/')
    if (!text.startsWith("https://", ignoreCase = true)) return null
    val url = runCatching { Url(text) }.getOrNull() ?: return null
    return url.takeIf {
        it.protocol == URLProtocol.HTTPS && it.host.isNotBlank() &&
            it.user == null && it.password == null && it.parameters.isEmpty() && it.fragment.isEmpty()
    }
}

internal suspend fun streamReply(
    provider: ProviderProfile,
    key: String,
    messages: List<Message>,
    emit: (String) -> Unit,
) {
    val endpoint = requireNotNull(apiEndpoint(provider.endpoint)) {
        "请输入不含凭据、查询参数或片段的 HTTPS API 根地址。"
    }
    require(provider.model.isNotBlank()) { "请填写模型 ID。" }
    val payload = buildJsonObject {
        put("model", provider.model.trim())
        put("stream", true)
        putJsonArray("messages") {
            messages.forEach { message ->
                addJsonObject {
                    put("role", message.role)
                    put("content", message.content)
                }
            }
        }
    }

    client.preparePost(endpoint.toString().trimEnd('/') + "/chat/completions") {
        contentType(ContentType.Application.Json)
        accept(ContentType.Text.EventStream)
        if (key.isNotBlank()) bearerAuth(key)
        setBody(payload.toString())
    }.execute { response ->
        if (!response.status.isSuccess()) {
            val details = parseObject(response.bodyAsText())?.errorMessage()
            error(details ?: "请求失败（HTTP ${response.status.value}）。")
        }

        if (response.contentType()?.match(ContentType.Application.Json) == true) {
            // Some compatible gateways return a full JSON response even with stream enabled.
            val data = parseObject(response.bodyAsText())
            data?.errorMessage()?.let { error(it) }
            val choice = data?.firstChoice()
            val text = (choice?.get("message") as? JsonObject)?.text("content")
            emit(text?.takeIf { it.isNotBlank() } ?: error("服务未返回文本回复。"))
            return@execute
        }

        val channel = response.bodyAsChannel()
        var receivedText = false
        var finished = false
        readEventData({ channel.readLine() }) { event ->
            if (event == "[DONE]") {
                finished = true
                return@readEventData false
            }
            val data = parseObject(event) ?: error("服务返回了无法解析的流式数据。")
            data.errorMessage()?.let { error(it) }
            val choice = data.firstChoice()
            if (choice?.text("finish_reason") != null) finished = true
            val text = (choice?.get("delta") as? JsonObject)?.text("content")
            if (!text.isNullOrEmpty()) {
                if (text.isNotBlank()) receivedText = true
                emit(text)
            }
            true
        }
        check(finished) { "回复连接提前断开。" }
        check(receivedText) { "服务未返回文本回复。" }
    }
}

/** Reads SSE data fields, allowing comments and multiple data lines per event. */
internal suspend fun readEventData(readLine: suspend () -> String?, receive: (String) -> Boolean) {
    val fields = mutableListOf<String>()
    while (true) {
        val line = readLine()
        if (line == null || line.isEmpty()) {
            if (fields.isNotEmpty() && !receive(fields.joinToString("\n"))) return
            fields.clear()
            if (line == null) return
        } else if (line == "data" || line.startsWith("data:")) {
            fields.add(line.substringAfter(':', "").removePrefix(" "))
        }
    }
}

private fun parseObject(text: String) = runCatching { Json.parseToJsonElement(text) as? JsonObject }.getOrNull()

private fun JsonObject.text(key: String) = (get(key) as? JsonPrimitive)?.contentOrNull

private fun JsonObject.errorMessage() = (get("error") as? JsonObject)?.text("message")

private fun JsonObject.firstChoice(): JsonObject? {
    val choices = (get("choices") as? JsonArray)?.filterIsInstance<JsonObject>().orEmpty()
    return choices.firstOrNull { (it["index"] as? JsonPrimitive)?.intOrNull == 0 }
        ?: choices.firstOrNull { "index" !in it }
}

internal suspend fun fetchAvailableModels(endpoint: String, key: String): List<String> {
    val url = requireNotNull(apiEndpoint(endpoint)) { "请输入有效的 HTTPS API 根地址。" }
    val response = client.get(url.toString().trimEnd('/') + "/models") {
        accept(ContentType.Application.Json)
        if (key.isNotBlank()) bearerAuth(key.trim())
    }
    val data = parseObject(response.bodyAsText())
    if (!response.status.isSuccess()) {
        error(data?.errorMessage() ?: "无法获取模型列表（HTTP ${response.status.value}）。")
    }
    val models = (data?.get("data") as? JsonArray).orEmpty()
        .filterIsInstance<JsonObject>()
        .mapNotNull { it.text("id")?.takeIf(String::isNotBlank) }
        .distinct()
        .sorted()
    check(models.isNotEmpty()) { "服务未提供可用模型列表，请手动填写模型 ID。" }
    return models
}
