@file:OptIn(kotlinx.cinterop.ExperimentalForeignApi::class, kotlinx.cinterop.BetaInteropApi::class)

package studio.kherry

import androidx.compose.ui.window.ComposeUIViewController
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

internal actual fun writeStudioFile(contents: String) {
    val directoryCreated = NSFileManager.defaultManager.createDirectoryAtPath(
        studioDirectory, withIntermediateDirectories = true, attributes = null, error = null,
    )
    check(directoryCreated) { "无法创建对话目录。" }
    val written = NSString.create(string = contents).writeToFile(
        "$studioDirectory/studio.json", atomically = true, encoding = NSUTF8StringEncoding, error = null,
    )
    check(written) { "无法写入对话文件。" }
}
