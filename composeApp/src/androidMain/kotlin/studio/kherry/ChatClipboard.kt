package studio.kherry

import android.content.ClipboardManager
import android.content.ClipDescription
import android.content.ContentResolver
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.io.asSource

internal actual fun chatClipboardImageReader(shortcut: Boolean): (suspend () -> ByteArray)? {
    if (shortcut) return null
    val context = androidAppContext
    val clip = context.getSystemService(ClipboardManager::class.java).primaryClip ?: return null
    if (!clip.description.hasMimeType("image/*") &&
        !clip.description.hasMimeType(ClipDescription.MIMETYPE_TEXT_URILIST)) return null
    val uri = (0 until clip.itemCount).firstNotNullOfOrNull { index ->
        clip.getItemAt(index).uri?.takeIf { it.scheme == ContentResolver.SCHEME_CONTENT }
    } ?: return null
    return {
        withContext(Dispatchers.IO) {
            val resolver = context.contentResolver
            val type = resolver.getType(uri)
            require(type?.startsWith("image/") == true || (type == null && clip.description.hasMimeType("image/*"))) {
                "剪贴板中没有图片。"
            }
            val input = resolver.openInputStream(uri) ?: error("无法读取剪贴板图片。")
            input.asSource().readChatClipboardImage()
        }
    }
}
