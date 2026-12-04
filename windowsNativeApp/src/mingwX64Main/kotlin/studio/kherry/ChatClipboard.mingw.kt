package studio.kherry

import kotlinx.cinterop.*
import okio.Buffer
import org.jetbrains.skia.EncodedImageFormat
import org.jetbrains.skia.Image
import org.jetbrains.skia.impl.use
import platform.windows.*

internal actual fun chatClipboardImageReader(shortcut: Boolean): (suspend () -> ByteArray)? {
    val png = RegisterClipboardFormatW("PNG")
    val dibV5 = CF_DIBV5.toUInt()
    val dib = CF_DIB.toUInt()
    val format = listOf(png, dibV5, dib).firstOrNull { it != 0u && IsClipboardFormatAvailable(it) != 0 }
        ?: return null
    return {
        val data = readClipboard(format, if (format == png) MAX_CHAT_IMAGE_BYTES.toULong() else 64uL * 1024u * 1024u)
        if (format == png) data else convertDibToPng(data)
    }
}

private fun readClipboard(format: UInt, limit: ULong): ByteArray {
    check(OpenClipboard(GetActiveWindow()) != 0) { "无法读取 Windows 剪贴板。" }
    try {
        val handle = checkNotNull(GetClipboardData(format))
        val size = GlobalSize(handle)
        require(size in 1uL..limit) { "剪贴板中的图片过大。" }
        val bytes = checkNotNull(GlobalLock(handle)).reinterpret<ByteVar>()
        return try {
            bytes.readBytes(size.toInt())
        } finally {
            GlobalUnlock(handle)
        }
    } finally {
        CloseClipboard()
    }
}

private fun convertDibToPng(dib: ByteArray): ByteArray {
    require(dib.size >= 40) { "剪贴板位图头不完整。" }
    val header = Buffer().write(dib, 0, 40)
    val headerSize = header.readIntLe()
    val width = header.readIntLe()
    val height = header.readIntLe()
    require(width > 0 && height != 0 && width.toLong() * kotlin.math.abs(height.toLong()) <= 32_000_000) {
        "剪贴板中的图片尺寸过大。"
    }
    header.readShortLe()
    val bitsPerPixel = header.readShortLe().toInt()
    val compression = header.readIntLe()
    header.skip(12)
    val colorCount = header.readIntLe().toLong() and 0xffff_ffffL
    val paletteCount = when {
        colorCount != 0L -> colorCount
        bitsPerPixel in 1..8 -> 1L shl bitsPerPixel
        else -> 0L
    }
    val masks = when {
        headerSize != 40 -> 0
        compression == 3 -> 12
        compression == 6 -> 16
        else -> 0
    }
    val pixels = headerSize + masks + paletteCount * 4
    require(headerSize >= 40 && pixels in 40 until dib.size.toLong()) { "剪贴板位图格式无效。" }
    val bmp = Buffer().writeUtf8("BM").writeIntLe(dib.size + 14).writeIntLe(0)
        .writeIntLe(pixels.toInt() + 14).write(dib).readByteArray()
    return Image.makeFromEncoded(bmp).use { image ->
        val encoded = checkNotNull(image.encodeToData(EncodedImageFormat.PNG))
        encoded.use {
            it.bytes.also { data ->
                require(data.size <= MAX_CHAT_IMAGE_BYTES) { "聊天图片不能超过 8 MB。" }
            }
        }
    }
}
