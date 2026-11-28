package studio.kherry

import kotlinx.serialization.json.*

internal data class Provider(
    val endpoint: String = "https://api.openai.com/v1",
    val model: String = "gpt-4o-mini",
    val key: String = "",
)

internal data class Message(val role: String, val content: String)

internal suspend fun complete(provider: Provider, messages: List<Message>): String {
    val endpoint = provider.endpoint.trim().trimEnd('/')
    require(endpoint.startsWith("https://")) { "服务地址必须使用 HTTPS。" }
    require(provider.model.isNotBlank()) { "请填写模型 ID。" }
    val payload = buildJsonObject {
        put("model", provider.model.trim())
        putJsonArray("messages") {
            messages.forEach { message ->
                addJsonObject {
                    put("role", message.role)
                    put("content", message.content)
                }
            }
        }
    }
    val (status, body) = postJson("$endpoint/chat/completions", provider.key.trim(), payload.toString())
    val response = runCatching { Json.parseToJsonElement(body) as? JsonObject }.getOrNull()
    if (status !in 200..299) {
        val message = ((response?.get("error") as? JsonObject)?.get("message") as? JsonPrimitive)?.contentOrNull
        error(message ?: "请求失败（HTTP $status）。")
    }
    val choice = (response?.get("choices") as? JsonArray)?.firstOrNull() as? JsonObject
    val content = ((choice?.get("message") as? JsonObject)?.get("content") as? JsonPrimitive)?.contentOrNull
    return content?.takeIf { it.isNotBlank() } ?: error("服务未返回文本回复。")
}

internal expect suspend fun postJson(url: String, key: String, body: String): Pair<Int, String>
