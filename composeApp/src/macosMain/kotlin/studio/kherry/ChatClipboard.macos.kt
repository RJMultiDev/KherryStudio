@file:OptIn(kotlinx.cinterop.ExperimentalForeignApi::class)

package studio.kherry

import kotlinx.cinterop.addressOf
import kotlinx.cinterop.usePinned
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import platform.AppKit.NSPasteboard
import platform.posix.memcpy

internal actual fun chatClipboardImageReader(shortcut: Boolean): (suspend () -> ByteArray)? {
    if (shortcut) return null
    val pasteboard = NSPasteboard.generalPasteboard
    val type = listOf("public.png", "public.jpeg", "org.webmproject.webp").firstOrNull {
        it in pasteboard.types.orEmpty()
    } ?: return null
    val data = pasteboard.dataForType(type) ?: return null
    return {
        withContext(Dispatchers.Default) {
            require(data.length in 1uL..MAX_CHAT_IMAGE_BYTES.toULong()) { "聊天图片不能超过 8 MB。" }
            val bytes = ByteArray(data.length.toInt())
            bytes.usePinned { memcpy(it.addressOf(0), data.bytes, data.length) }
            bytes
        }
    }
}
