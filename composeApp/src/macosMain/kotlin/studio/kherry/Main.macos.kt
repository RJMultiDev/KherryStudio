@file:OptIn(kotlinx.cinterop.ExperimentalForeignApi::class, kotlinx.cinterop.BetaInteropApi::class)

package studio.kherry

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.window.Window
import androidx.compose.ui.window.application
import androidx.room.Room
import io.github.vinceglb.filekit.dialogs.FileKitDialogSettings
import io.ktor.client.HttpClient
import io.ktor.client.engine.darwin.Darwin
import kotlinx.cinterop.addressOf
import kotlinx.cinterop.usePinned
import platform.AVFAudio.AVAudioPlayer
import platform.AppKit.*
import platform.Foundation.*

fun main() = application {
    var closeRequested by mutableStateOf(false)
    Window(
        title = "Kherry Studio",
        width = 1160,
        height = 780,
        onCloseRequest = { closeRequested = true },
    ) {
        Studio(closeRequested = closeRequested) { saved ->
            if (saved) exitApplication() else closeRequested = false
        }
    }
}

internal actual fun createHttpClient() = HttpClient(Darwin) { configureChatHttp() }

private val studioDirectory: String by lazy {
    val support = NSSearchPathForDirectoriesInDomains(NSApplicationSupportDirectory, NSUserDomainMask, true)
        .first() as String
    "$support/KherryStudio"
}

internal actual fun readStudioFile(): String? {
    val file = "$studioDirectory/studio.json"
    if (!NSFileManager.defaultManager.fileExistsAtPath(file)) return null
    return NSString.stringWithContentsOfFile(file, NSUTF8StringEncoding, null)
        ?: error("无法读取对话文件。")
}

internal actual fun studioDatabaseBuilder(): androidx.room.RoomDatabase.Builder<StudioDatabase> {
    check(NSFileManager.defaultManager.createDirectoryAtPath(studioDirectory, true, null, null)) {
        "无法创建数据目录。"
    }
    return Room.databaseBuilder<StudioDatabase>("$studioDirectory/studio.db") {
        StudioDatabaseConstructor.initialize()
    }
}

internal actual fun copyText(text: String) {
    NSPasteboard.generalPasteboard.apply {
        clearContents()
        setString(text, forType = NSPasteboardTypeString)
    }
}

internal actual fun clipboardText(): String? = NSPasteboard.generalPasteboard.stringForType(NSPasteboardTypeString)

internal actual fun chatImageSaveDialogSettings() = FileKitDialogSettings.createDefault()

private var speechPlayer: AVAudioPlayer? = null

internal actual fun playSpeech(bytes: ByteArray) {
    stopSpeech()
    val data = bytes.usePinned { NSData.create(bytes = it.addressOf(0), length = bytes.size.toULong()) }
    val player = AVAudioPlayer(data = data, error = null)
    check(player.play()) { "无法播放音频。" }
    speechPlayer = player
}

internal actual fun stopSpeech() {
    speechPlayer?.stop()
    speechPlayer = null
}
