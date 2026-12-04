@file:OptIn(kotlinx.cinterop.ExperimentalForeignApi::class, kotlinx.cinterop.BetaInteropApi::class)

package studio.kherry

import androidx.compose.ui.window.ComposeUIViewController
import androidx.room.Room
import kotlinx.cinterop.addressOf
import kotlinx.cinterop.usePinned
import io.ktor.client.HttpClient
import io.ktor.client.engine.darwin.Darwin
import platform.Foundation.*

fun makeMainViewController() = ComposeUIViewController { Studio() }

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
    val created = NSFileManager.defaultManager.createDirectoryAtPath(
        studioDirectory, withIntermediateDirectories = true, attributes = null, error = null,
    )
    check(created) { "无法创建数据目录。" }
    return Room.databaseBuilder<StudioDatabase>("$studioDirectory/studio.db") {
        StudioDatabaseConstructor.initialize()
    }
}

internal actual fun copyText(text: String) {
    platform.UIKit.UIPasteboard.generalPasteboard.string = text
}

private var speechPlayer: platform.AVFAudio.AVAudioPlayer? = null

internal actual fun playSpeech(bytes: ByteArray) {
    stopSpeech()
    val data = bytes.usePinned { NSData.create(bytes = it.addressOf(0), length = bytes.size.toULong()) }
    val player = platform.AVFAudio.AVAudioPlayer(data = data, error = null)
    check(player.play()) { "无法播放音频。" }
    speechPlayer = player
}

internal actual fun stopSpeech() {
    speechPlayer?.stop()
    speechPlayer = null
}

internal actual val canDetachWorkspaceWindow: Boolean = false
internal actual val supportsDesktopScale: Boolean = false

@androidx.compose.runtime.Composable
internal actual fun DetachedWorkspaceWindow(
    title: String,
    pinned: Boolean,
    close: () -> Unit,
    content: @androidx.compose.runtime.Composable () -> Unit,
) = Unit

internal actual fun chatImageSaveDialogSettings() =
    io.github.vinceglb.filekit.dialogs.FileKitDialogSettings.createDefault()

internal actual fun clipboardText(): String? = platform.UIKit.UIPasteboard.generalPasteboard.string
