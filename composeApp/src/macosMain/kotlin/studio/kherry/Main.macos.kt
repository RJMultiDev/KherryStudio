@file:OptIn(kotlinx.cinterop.ExperimentalForeignApi::class, kotlinx.cinterop.BetaInteropApi::class)

package studio.kherry

import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Window
import androidx.room.Room
import io.github.vinceglb.filekit.dialogs.FileKitDialogSettings
import io.ktor.client.HttpClient
import io.ktor.client.engine.darwin.Darwin
import kotlinx.cinterop.addressOf
import kotlinx.cinterop.usePinned
import platform.AVFAudio.AVAudioPlayer
import platform.AppKit.*
import platform.Foundation.*
import platform.darwin.NSObject

fun main() {
    val app = NSApplication.sharedApplication()
    app.setActivationPolicy(NSApplicationActivationPolicy.NSApplicationActivationPolicyRegular)
    Window("Kherry Studio", DpSize(1160.dp, 780.dp)) {
        var closeRequested by remember { mutableStateOf(false) }
        val delegate = remember {
            object : NSObject(), NSWindowDelegateProtocol {
                override fun windowShouldClose(sender: NSWindow): Boolean {
                    closeRequested = true
                    return false
                }
            }
        }
        DisposableEffect(window) {
            window.delegate = delegate
            onDispose { window.delegate = null }
        }
        Studio(closeRequested = closeRequested) { saved ->
            if (saved) app.terminate(null) else closeRequested = false
        }
    }
    app.activateIgnoringOtherApps(true)
    app.run()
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
