@file:OptIn(kotlinx.cinterop.ExperimentalForeignApi::class)

package studio.kherry

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LinuxClipboard
import androidx.compose.ui.window.Window
import androidx.compose.ui.window.application
import androidx.room.Room
import androidx.room.RoomDatabase
import io.github.vinceglb.filekit.dialogs.FileKitDialogSettings
import io.ktor.client.HttpClient
import io.ktor.client.engine.curl.Curl
import kotlinx.cinterop.toKString
import okio.FileSystem
import okio.Path.Companion.toPath
import platform.posix.getenv

fun main() = application {
    var closing by mutableStateOf(false)
    Window(title = "Kherry Studio", width = 1160, height = 780, onCloseRequest = { closing = true }) {
        Studio(closeRequested = closing) { saved ->
            if (saved) exitApplication() else closing = false
        }
    }
}

private val directory by lazy {
    val data = getenv("XDG_DATA_HOME")?.toKString()?.takeIf { it.startsWith("/") }
        ?: (checkNotNull(getenv("HOME")).toKString() + "/.local/share")
    (data.toPath() / "KherryStudio").also { FileSystem.SYSTEM.createDirectories(it) }
}

internal actual fun readStudioFile(): String? {
    val path = directory / "studio.json"
    return if (FileSystem.SYSTEM.exists(path)) FileSystem.SYSTEM.read(path) { readUtf8() } else null
}

internal actual fun studioDatabaseBuilder(): RoomDatabase.Builder<StudioDatabase> =
    Room.databaseBuilder<StudioDatabase>((directory / "studio.db").toString()) {
        StudioDatabaseConstructor.initialize()
    }

internal actual fun createHttpClient() = HttpClient(Curl) { configureChatHttp() }
internal actual fun conversationTitleComparator(): Comparator<String> = Comparator { a, b -> a.compareTo(b, ignoreCase = true) }
internal actual fun copyText(text: String) = LinuxClipboard().writeText(text)
internal actual fun clipboardText(): String? = LinuxClipboard().readText()
internal actual fun chatClipboardImageReader(shortcut: Boolean): (suspend () -> ByteArray)? = null
internal actual fun chatImageSaveDialogSettings() = FileKitDialogSettings.createDefault()
internal actual fun extractPdf(bytes: ByteArray): String = error("Linux 原生版暂不支持 PDF 提取")
internal actual fun playSpeech(bytes: ByteArray): Unit = error("Linux 原生版暂不支持语音播放")
internal actual fun stopSpeech() = Unit
internal actual suspend fun startMicrophone(): Unit = error("Linux 原生版暂不支持录音")
internal actual suspend fun finishMicrophone(): MediaFile = error("未开始录音")
internal actual fun discardMicrophone() = Unit
