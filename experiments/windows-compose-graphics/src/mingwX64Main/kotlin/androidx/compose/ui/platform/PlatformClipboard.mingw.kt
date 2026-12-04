@file:Suppress("DEPRECATION")

package androidx.compose.ui.platform

import androidx.compose.ui.text.AnnotatedString
import kotlinx.cinterop.*
import platform.windows.*

actual typealias NativeClipboard = Win32Clipboard

actual class ClipEntry internal constructor(private val text: String) {
    actual val clipMetadata: ClipMetadata = ClipMetadata()

    fun getPlainText(): String = text

    companion object {
        fun withPlainText(text: String): ClipEntry = ClipEntry(text)
    }
}

/** Reads and writes the Windows Unicode clipboard format on the window thread. */
class Win32Clipboard internal constructor(private val owner: () -> HWND? = { GetActiveWindow() }) {
    fun readText(): String? {
        if (OpenClipboard(owner()) == 0) return null
        try {
            val handle = GetClipboardData(CF_UNICODETEXT.toUInt()) ?: return null
            val units = (GlobalSize(handle) / sizeOf<WCHARVar>().toULong())
                .coerceAtMost(Int.MAX_VALUE.toULong()).toInt()
            val chars = GlobalLock(handle)?.reinterpret<WCHARVar>() ?: return null
            try {
                var length = 0
                while (length < units && chars[length] != 0.toUShort()) length++
                return CharArray(length) { chars[it].toInt().toChar() }.concatToString()
            } finally {
                GlobalUnlock(handle)
            }
        } finally {
            CloseClipboard()
        }
    }

    fun writeText(text: String?) {
        val window = checkNotNull(owner()) { "Windows clipboard writes need an active window" }
        val handle = text?.let(::encodeText)
        var transferred = false
        try {
            check(OpenClipboard(window) != 0) { "Windows clipboard is busy" }
            try {
                check(EmptyClipboard() != 0) { "Could not clear Windows clipboard" }
                if (handle != null) {
                    checkNotNull(SetClipboardData(CF_UNICODETEXT.toUInt(), handle)) {
                        "Could not write Windows clipboard text"
                    }
                    transferred = true
                }
            } finally {
                CloseClipboard()
            }
        } finally {
            if (handle != null && !transferred) GlobalFree(handle)
        }
    }

    private fun encodeText(text: String): HGLOBAL {
        require('\u0000' !in text) { "Windows clipboard text cannot contain NUL" }
        val size = (text.length.toULong() + 1uL) * sizeOf<WCHARVar>().toULong()
        val handle = checkNotNull(GlobalAlloc(GMEM_MOVEABLE.toUInt(), size))
        val target = GlobalLock(handle)?.reinterpret<WCHARVar>()
        if (target == null) {
            GlobalFree(handle)
            error("Could not lock Windows clipboard memory")
        }
        try {
            text.forEachIndexed { index, char -> target[index] = char.code.toUShort() }
            target[text.length] = 0.toUShort()
        } finally {
            GlobalUnlock(handle)
        }
        return handle
    }
}

internal actual fun createPlatformClipboard(): Clipboard {
    val clipboard = Win32Clipboard()
    return object : Clipboard {
        override val nativeClipboard: NativeClipboard = clipboard

        override suspend fun getClipEntry(): ClipEntry? = clipboard.readText()?.let(ClipEntry::withPlainText)

        override suspend fun setClipEntry(clipEntry: ClipEntry?) {
            clipboard.writeText(clipEntry?.getPlainText())
        }
    }
}

internal actual fun createPlatformClipboardManager(): ClipboardManager {
    val clipboard = Win32Clipboard()
    return object : ClipboardManager {
        override val nativeClipboard: NativeClipboard = clipboard

        override fun getText(): AnnotatedString? = clipboard.readText()?.let(::AnnotatedString)

        override fun setText(annotatedString: AnnotatedString) = clipboard.writeText(annotatedString.text)

        override fun getClip(): ClipEntry? = clipboard.readText()?.let(ClipEntry::withPlainText)

        override fun setClip(clipEntry: ClipEntry?) = clipboard.writeText(clipEntry?.getPlainText())
    }
}
