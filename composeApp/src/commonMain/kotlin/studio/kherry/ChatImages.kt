package studio.kherry

import kotlinx.serialization.Serializable
import kotlinx.serialization.json.*
import kotlin.io.encoding.Base64

private const val MAX_CHAT_IMAGE_BYTES = 8_000_000L
private val pngSignature = byteArrayOf(0x89.toByte(), 0x50, 0x4E, 0x47, 0x0D, 0x0A, 0x1A, 0x0A)

@Serializable
internal data class ChatImage(val name: String, val mimeType: String, val data: String) {
    init {
        require(mimeType in setOf("image/png", "image/jpeg", "image/webp")) { "图片格式不受支持。" }
        require(data.length <= 4 * ((MAX_CHAT_IMAGE_BYTES + 2) / 3)) { "聊天图片不能超过 8 MB。" }
    }

    fun bytes(): ByteArray = Base64.Default.decode(data)
}

internal suspend fun pickChatImage(): ChatImage? {
    val file = pickMediaFile(MAX_CHAT_IMAGE_BYTES, "png", "jpg", "jpeg", "webp") ?: return null
    val type = supportedImageMimeType(file.bytes) ?: error("请选择有效的 PNG、JPEG 或 WebP 图片。")
    return ChatImage(file.name.take(160), type, Base64.Default.encode(file.bytes))
}

internal fun supportedImageMimeType(bytes: ByteArray): String? =
    when {
        bytes.size >= pngSignature.size && pngSignature.indices.all { bytes[it] == pngSignature[it] } -> "image/png"
        bytes.size >= 3 && bytes[0] == 0xFF.toByte() && bytes[1] == 0xD8.toByte() && bytes[2] == 0xFF.toByte() ->
            "image/jpeg"
        bytes.size >= 12 && bytes.decodeToString(0, 4) == "RIFF" && bytes.decodeToString(8, 12) == "WEBP" ->
            "image/webp"
        else -> null
    }

internal fun JsonObjectBuilder.putMessageContent(message: Message, anthropic: Boolean) {
    val image = message.image
    if (image == null) {
        put("content", message.content)
        return
    }
    putJsonArray("content") {
        if (message.content.isNotBlank()) {
            addJsonObject {
                put("type", "text")
                put("text", message.content)
            }
        }
        addJsonObject {
            if (anthropic) {
                put("type", "image")
                putJsonObject("source") {
                    put("type", "base64")
                    put("media_type", image.mimeType)
                    put("data", image.data)
                }
            } else {
                put("type", "image_url")
                putJsonObject("image_url") {
                    put("url", "data:${image.mimeType};base64,${image.data}")
                }
            }
        }
    }
}
