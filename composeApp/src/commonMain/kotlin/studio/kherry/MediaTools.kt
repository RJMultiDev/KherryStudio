package studio.kherry

import io.ktor.client.request.*
import io.ktor.client.request.forms.*
import io.ktor.client.statement.*
import io.ktor.http.*
import kotlinx.serialization.json.*
import kotlin.io.encoding.Base64

internal data class MediaFile(val name: String, val bytes: ByteArray)

private fun mediaEndpoint(provider: ProviderProfile, path: String): String {
    require(provider.protocol == ProviderProtocol.OPENAI) { "请选择支持此媒体接口的 OpenAI 兼容供应商。" }
    val root = requireNotNull(apiEndpoint(provider.endpoint)) { "模型服务地址无效。" }
    return root.toString().trimEnd('/') + path
}

private fun FormBuilder.upload(field: String, file: MediaFile) {
    val extension = file.name.substringAfterLast('.', "").lowercase()
    val contentType = when (extension) {
        "png" -> "image/png"
        "jpg", "jpeg" -> "image/jpeg"
        "webp" -> "image/webp"
        "mp3" -> "audio/mpeg"
        "wav" -> "audio/wav"
        "m4a" -> "audio/mp4"
        "ogg" -> "audio/ogg"
        "flac" -> "audio/flac"
        "webm" -> "audio/webm"
        else -> "application/octet-stream"
    }
    val safeExtension = extension.filter { it.isLetterOrDigit() }.take(8)
    append(field, file.bytes, Headers.build {
        append(HttpHeaders.ContentType, contentType)
        append(HttpHeaders.ContentDisposition, "filename=\"upload.$safeExtension\"")
    })
}

private suspend fun HttpResponse.requireMediaSuccess() {
    if (!status.isSuccess()) {
        val details = parseObject(readLimitedBody(1_000_000).decodeToString())?.errorMessage()
        error(details ?: "媒体请求失败（HTTP ${status.value}）。")
    }
}

internal suspend fun generateImage(
    provider: ProviderProfile,
    key: String,
    model: String,
    prompt: String,
    source: MediaFile?,
    requestMode: ModelRequestMode,
): MediaFile {
    val endpoint = if (source == null) "/images/generations" else "/images/edits"
    return requestMode.httpClient().preparePost(mediaEndpoint(provider, endpoint)) {
        if (key.isNotBlank()) bearerAuth(key.trim())
        if (source == null) {
            contentType(ContentType.Application.Json)
            setBody(buildJsonObject {
                put("model", model)
                put("prompt", prompt)
                put("n", 1)
            }.toString())
        } else {
            setBody(MultiPartFormDataContent(formData {
                append("model", model)
                append("prompt", prompt)
                upload("image", source)
            }))
        }
    }.execute { response ->
        response.requireMediaSuccess()
        val body = parseObject(response.readLimitedBody(24_000_000).decodeToString())
        val item = (body?.get("data") as? JsonArray)?.firstOrNull() as? JsonObject
        val base64 = item?.text("b64_json")
        val bytes = if (base64 != null) {
            Base64.Default.decode(base64)
        } else {
            val url = item?.text("url")?.let(::publicWebUrl) ?: error("服务没有返回图片。")
            requestMode.httpClient().prepareGet(url).execute { download ->
                download.requireMediaSuccess()
                download.readLimitedBody(16_000_000)
            }
        }
        val type = when {
            bytes.size > 8 && bytes[0] == 0x89.toByte() && bytes[1] == 0x50.toByte() -> "png"
            bytes.size > 3 && bytes[0] == 0xFF.toByte() && bytes[1] == 0xD8.toByte() -> "jpg"
            bytes.size > 12 && bytes.decodeToString(8, 12) == "WEBP" -> "webp"
            else -> error("服务返回的图片编码不受支持。")
        }
        MediaFile("kherry-image.$type", bytes)
    }
}

internal suspend fun transcribeAudio(provider: ProviderProfile, key: String, model: String, file: MediaFile, requestMode: ModelRequestMode): String =
    requestMode.httpClient().preparePost(mediaEndpoint(provider, "/audio/transcriptions")) {
        if (key.isNotBlank()) bearerAuth(key.trim())
        setBody(MultiPartFormDataContent(formData {
            append("model", model)
            append("response_format", "json")
            upload("file", file)
        }))
    }.execute { response ->
        response.requireMediaSuccess()
        parseObject(response.readLimitedBody(2_000_000).decodeToString())?.text("text")
            ?.takeIf { it.isNotBlank() } ?: error("未识别到文字。")
    }

internal suspend fun speechAudio(provider: ProviderProfile, key: String, model: String, voice: String, text: String, requestMode: ModelRequestMode): MediaFile =
    requestMode.httpClient().preparePost(mediaEndpoint(provider, "/audio/speech")) {
        if (key.isNotBlank()) bearerAuth(key.trim())
        contentType(ContentType.Application.Json)
        setBody(buildJsonObject {
            put("model", model)
            put("voice", voice)
            put("input", text)
            put("response_format", "wav")
        }.toString())
    }.execute { response ->
        response.requireMediaSuccess()
        MediaFile("kherry-speech.wav", response.readLimitedBody(24_000_000))
    }

internal expect fun playSpeech(bytes: ByteArray)
internal expect fun stopSpeech()

internal suspend fun recognizeImage(provider: ProviderProfile, key: String, file: MediaFile, requestMode: ModelRequestMode): String {
    val type = when (file.name.substringAfterLast('.').lowercase()) {
        "jpg", "jpeg" -> "image/jpeg"
        "png" -> "image/png"
        "webp" -> "image/webp"
        else -> error("请选择 PNG、JPEG 或 WebP 图片。")
    }
    val prompt = "逐字提取图片中的文字，尽量保留段落和换行。只输出识别结果。"
    if (provider.protocol == ProviderProtocol.CODEX) {
        val result = StringBuilder()
        val image = ChatImage(file.name, type, Base64.Default.encode(file.bytes))
        streamCodexReply(provider.model, listOf(Message("user", prompt, image = image))) { result.append(it) }
        return result.toString()
    }
    val endpoint = requireNotNull(apiEndpoint(provider.endpoint)) { "模型服务地址无效。" }
    val anthropic = provider.protocol == ProviderProtocol.ANTHROPIC
    val encoded = Base64.Default.encode(file.bytes)
    val payload = buildJsonObject {
        put("model", provider.model)
        if (anthropic) put("max_tokens", 4096)
        putJsonArray("messages") {
            addJsonObject {
                put("role", "user")
                putJsonArray("content") {
                    addJsonObject {
                        put("type", "text")
                        put("text", prompt)
                    }
                    addJsonObject {
                        if (anthropic) {
                            put("type", "image")
                            putJsonObject("source") {
                                put("type", "base64")
                                put("media_type", type)
                                put("data", encoded)
                            }
                        } else {
                            put("type", "image_url")
                            putJsonObject("image_url") { put("url", "data:$type;base64,$encoded") }
                        }
                    }
                }
            }
        }
    }
    val path = if (anthropic) "/messages" else "/chat/completions"
    return requestMode.httpClient().preparePost(endpoint.toString().trimEnd('/') + path) {
        authorize(provider, key)
        contentType(ContentType.Application.Json)
        setBody(payload.toString())
    }.execute { response ->
        response.requireMediaSuccess()
        val data = parseObject(response.readLimitedBody(2_000_000).decodeToString())
        val content = if (anthropic) {
            (data?.get("content") as? JsonArray).orEmpty().filterIsInstance<JsonObject>()
                .filter { it.text("type") == "text" }.mapNotNull { it.text("text") }.joinToString("\n")
        } else {
            val choice = (data?.get("choices") as? JsonArray)?.firstOrNull() as? JsonObject
            (choice?.get("message") as? JsonObject)?.text("content")
        }
        content?.takeIf { it.isNotBlank() } ?: error("未识别到文字，请确认当前模型支持图片。")
    }
}

internal expect suspend fun startMicrophone()
internal expect suspend fun finishMicrophone(): MediaFile
internal expect fun discardMicrophone()
