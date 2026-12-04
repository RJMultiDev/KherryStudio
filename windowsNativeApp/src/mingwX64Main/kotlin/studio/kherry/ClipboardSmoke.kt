package studio.kherry

import androidx.compose.runtime.LaunchedEffect
import kotlinx.cinterop.*
import okio.Buffer
import org.jetbrains.skia.Image
import org.jetbrains.skia.impl.use
import platform.windows.*
import studio.kherry.windows.closeWin32ComposeApplication
import studio.kherry.windows.currentWin32Window
import studio.kherry.windows.win32ComposeApplication

internal fun verifyWindowsImageClipboard() {
    win32ComposeApplication("Kherry bitmap clipboard test", width = 400, height = 240) {
        val window = currentWin32Window()
        LaunchedEffect(window) {
            // A one-pixel, bottom-up 24-bit Windows DIB with a DWORD-aligned row.
            val dib = Buffer().writeIntLe(40).writeIntLe(1).writeIntLe(1)
                .writeShortLe(1).writeShortLe(24).writeIntLe(0).writeIntLe(4)
                .writeLongLe(0).writeLongLe(0).writeIntLe(0x00f45b28).readByteArray()
            val memory = checkNotNull(GlobalAlloc(GMEM_MOVEABLE.toUInt(), dib.size.toULong()))
            var transferred = false
            try {
                val target = checkNotNull(GlobalLock(memory)).reinterpret<ByteVar>()
                try {
                    dib.forEachIndexed { index, value -> target[index] = value }
                } finally {
                    GlobalUnlock(memory)
                }
                check(OpenClipboard(window) != 0)
                try {
                    check(EmptyClipboard() != 0)
                    checkNotNull(SetClipboardData(CF_DIB.toUInt(), memory))
                    transferred = true
                } finally {
                    CloseClipboard()
                }
                val png = checkNotNull(chatClipboardImageReader(shortcut = false)).invoke()
                check(png.take(8) == listOf(-119, 80, 78, 71, 13, 10, 26, 10).map(Int::toByte))
                Image.makeFromEncoded(png).use { check(it.width == 1 && it.height == 1) }
            } finally {
                if (!transferred) GlobalFree(memory)
                else if (OpenClipboard(window) != 0) {
                    EmptyClipboard()
                    CloseClipboard()
                }
            }
            closeWin32ComposeApplication()
        }
    }
    println("KherryStudio Windows Native converted a Win32 bitmap clipboard image to PNG")
}
