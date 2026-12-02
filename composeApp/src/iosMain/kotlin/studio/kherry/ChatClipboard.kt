@file:OptIn(kotlinx.cinterop.ExperimentalForeignApi::class)

package studio.kherry

import kotlinx.cinterop.addressOf
import kotlinx.cinterop.usePinned
import kotlinx.cinterop.useContents
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import platform.Foundation.NSData
import platform.UIKit.UIImagePNGRepresentation
import platform.UIKit.UIPasteboard
import platform.posix.memcpy

internal actual fun chatClipboardImageReader(shortcut: Boolean): (suspend () -> ByteArray)? {
    if (shortcut) return null
    val pasteboard = UIPasteboard.generalPasteboard
    if (!pasteboard.hasImages) return null
    return {
        val data = pasteboard.dataForPasteboardType("public.png") ?: pasteboard.dataForPasteboardType("public.jpeg")
        if (data != null) {
            withContext(Dispatchers.Default) { data.toClipboardBytes() }
        } else {
            val image = pasteboard.image ?: error("无法读取剪贴板图片。")
            withContext(Dispatchers.Default) {
                @OptIn(kotlinx.cinterop.BetaInteropApi::class)
                val size = image.size.useContents { width * height * image.scale * image.scale }
                require(size <= MAX_CLIPBOARD_IMAGE_PIXELS.toDouble()) { "剪贴板图片尺寸过大。" }
                val png = UIImagePNGRepresentation(image) ?: error("无法编码剪贴板图片。")
                png.toClipboardBytes()
            }
        }
    }
}

private fun NSData.toClipboardBytes(): ByteArray {
    require(length <= MAX_CHAT_IMAGE_BYTES.toULong()) { "聊天图片不能超过 8 MB。" }
    if (length == 0uL) return ByteArray(0)
    return ByteArray(length.toInt()).apply {
        usePinned { memcpy(it.addressOf(0), bytes, length) }
    }
}
