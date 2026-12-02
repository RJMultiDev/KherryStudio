package studio.kherry

import io.github.vinceglb.filekit.FileKit
import io.github.vinceglb.filekit.PlatformFile
import io.github.vinceglb.filekit.dialogs.FileKitMode
import io.github.vinceglb.filekit.dialogs.FileKitType
import io.github.vinceglb.filekit.dialogs.openFilePicker
import kotlinx.io.RawSource
import kotlinx.io.buffered
import kotlinx.io.readByteArray
import kotlinx.serialization.Serializable
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.json.*
import kotlin.io.encoding.Base64

internal const val MAX_CHAT_IMAGES = 4
private const val MAX_CHAT_IMAGE_TOTAL_BYTES = 16_000_000L
internal const val MAX_CLIPBOARD_IMAGE_PIXELS = 16_000_000L
internal const val MAX_CHAT_IMAGE_BYTES = 8_000_000L
private val pngSignature = byteArrayOf(0x89.toByte(), 0x50, 0x4E, 0x47, 0x0D, 0x0A, 0x1A, 0x0A)

@Serializable
internal data class ChatImage(val name: String, val mimeType: String, val data: String) {
    init {
        require(mimeType in setOf("image/png", "image/jpeg", "image/webp")) { "图片格式不受支持。" }
        require(data.length <= 4 * ((MAX_CHAT_IMAGE_BYTES + 2) / 3)) { "聊天图片不能超过 8 MB。" }
    }

    val decodedSize: Long
        get() = data.length.toLong() * 3 / 4 - when {
            data.endsWith("==") -> 2
            data.endsWith("=") -> 1
            else -> 0
        }

    fun bytes(): ByteArray = Base64.Default.decode(data)
}

// A one-image value keeps the original JSON shape used in Room and workspace backups.
internal object ChatImageListSerializer : JsonTransformingSerializer<List<ChatImage>>(ListSerializer(ChatImage.serializer())) {
    override fun transformDeserialize(element: JsonElement): JsonElement = when (element) {
        is JsonObject -> JsonArray(listOf(element))
        JsonNull -> JsonArray(emptyList())
        else -> element
    }

    override fun transformSerialize(element: JsonElement): JsonElement = element.jsonArray.singleOrNull() ?: element
}

internal fun checkChatImageCount(count: Int) {
    require(count <= MAX_CHAT_IMAGES) { "每条消息最多可添加 $MAX_CHAT_IMAGES 张图片。" }
}

internal fun List<ChatImage>.appendChatImages(images: List<ChatImage>): List<ChatImage> {
    checkChatImageCount(size + images.size)
    require(sumOf { it.decodedSize } + images.sumOf { it.decodedSize } <= MAX_CHAT_IMAGE_TOTAL_BYTES) {
        "每条消息的图片总大小不能超过 16 MB。"
    }
    return this + images
}

internal expect fun chatClipboardImageReader(shortcut: Boolean): (suspend () -> ByteArray)?

internal fun RawSource.readChatClipboardImage(): ByteArray = buffered().use { input ->
    require(!input.request(MAX_CHAT_IMAGE_BYTES + 1)) { "聊天图片不能超过 8 MB。" }
    input.readByteArray()
}

internal fun clipboardChatImage(bytes: ByteArray): ChatImage {
    require(bytes.size <= MAX_CHAT_IMAGE_BYTES) { "聊天图片不能超过 8 MB。" }
    val type = supportedImageMimeType(bytes) ?: error("剪贴板图片必须是 PNG、JPEG 或 WebP。")
    val extension = if (type == "image/jpeg") "jpg" else type.substringAfter('/')
    return ChatImage("剪贴板图片.$extension", type, Base64.Default.encode(bytes))
}

internal fun ChatImage.originalMediaFile(): MediaFile {
    val raw = bytes()
    val type = supportedImageMimeType(raw) ?: error("无法读取图片原文件。")
    val filename = name.substringAfterLast('/').substringAfterLast('\\').trim()
    val oldExtension = filename.substringAfterLast('.', "").lowercase()
    val extension = when (type) {
        "image/jpeg" -> if (oldExtension == "jpeg") "jpeg" else "jpg"
        else -> type.substringAfter('/')
    }
    val stem = filename.substringBeforeLast('.').map { character ->
        if (character.code < 32 || character in "<>:\"/\\|?*") '_' else character
    }.joinToString("").trim(' ', '.')
    val safeStem = if (stem.isBlank() || windowsReservedImageName.matches(stem.substringBefore('.'))) "图片" else stem
    return MediaFile("$safeStem.$extension", raw)
}

private val windowsReservedImageName = Regex("CON|PRN|AUX|NUL|COM[1-9]|LPT[1-9]", RegexOption.IGNORE_CASE)

internal suspend fun pickChatImages(existing: List<ChatImage>): List<ChatImage> {
    // FileKit can silently trim a result when given maxItems. Validate the complete selection here.
    val files = FileKit.openFilePicker(
        type = FileKitType.File("png", "jpg", "jpeg", "webp"),
        mode = FileKitMode.Multiple(),
    ).orEmpty()
    return readPickedChatImages(files, existing)
}

internal suspend fun readPickedChatImages(files: List<PlatformFile>, existing: List<ChatImage>): List<ChatImage> {
    checkChatImageCount(existing.size + files.size)
    var bytesRemaining = MAX_CHAT_IMAGE_TOTAL_BYTES - existing.sumOf { it.decodedSize }
    return files.map { selected ->
        val file = selected.readMediaFile(MAX_CHAT_IMAGE_BYTES)
        val type = supportedImageMimeType(file.bytes)
            ?: error("「${file.name.take(160)}」不是有效的 PNG、JPEG 或 WebP 图片。")
        bytesRemaining -= file.bytes.size
        require(bytesRemaining >= 0) { "每条消息的图片总大小不能超过 16 MB。" }
        ChatImage(file.name.take(160), type, Base64.Default.encode(file.bytes))
    }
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
    if (message.images.isEmpty()) {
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
        for (image in message.images) addJsonObject {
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
