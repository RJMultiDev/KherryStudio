package studio.kherry

import kotlinx.cinterop.*
import platform.windows.*

internal actual fun chatClipboardImageReader(shortcut: Boolean): (suspend () -> ByteArray)? {
    val pngFormat = RegisterClipboardFormatW("PNG")
    if (pngFormat == 0u || IsClipboardFormatAvailable(pngFormat) == 0) return null
    return {
        check(OpenClipboard(GetActiveWindow()) != 0) { "无法读取 Windows 剪贴板。" }
        try {
            val handle = checkNotNull(GetClipboardData(pngFormat))
            val size = GlobalSize(handle)
            require(size in 1uL..MAX_CHAT_IMAGE_BYTES.toULong()) { "聊天图片不能超过 8 MB。" }
            val bytes = checkNotNull(GlobalLock(handle)).reinterpret<ByteVar>()
            try {
                bytes.readBytes(size.toInt())
            } finally {
                GlobalUnlock(handle)
            }
        } finally {
            CloseClipboard()
        }
    }
}
