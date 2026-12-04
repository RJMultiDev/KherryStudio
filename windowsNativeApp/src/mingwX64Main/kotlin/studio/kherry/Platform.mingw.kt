package studio.kherry

import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.platform.Win32Clipboard
import androidx.room.Room
import io.github.vinceglb.filekit.FileKit
import io.github.vinceglb.filekit.dialogs.FileKitDialogSettings
import io.github.vinceglb.filekit.filesDir
import io.github.vinceglb.filekit.path
import io.ktor.client.HttpClient
import io.ktor.client.engine.cio.CIO
import kotlinx.cinterop.memScoped
import kotlinx.cinterop.ptr
import kotlinx.cinterop.wcstr
import kotlinx.coroutines.runBlocking
import okio.FileSystem
import okio.Path.Companion.toPath
import platform.windows.*
import studio.kherry.windows.closeWin32ComposeApplication
import studio.kherry.windows.win32ComposeApplication

fun main(args: Array<String>) {
    FileKit.init("KherryStudio")
    if (GetEnvironmentVariableW("KHERRY_WINDOWS_STORAGE_SMOKE", null, 0u) != 0u) when (args.singleOrNull()) {
        "--seed-storage-smoke" -> return runBlocking { seedStorageSmoke() }
        "--verify-storage-smoke" -> return runBlocking { verifyStorageSmoke() }
        "--verify-node-smoke" -> return runBlocking { verifyWindowsNodeRequests() }
        "--verify-codex-smoke" -> return runBlocking { verifyWindowsCodexTransport() }
        "--verify-pdf-smoke" -> return verifyWindowsPdfExtraction()
        "--verify-detached-smoke" -> return verifyWindowsDetachedWindow()
        "--verify-webview-smoke" -> return verifyWindowsWebView()
        "--verify-mermaid-smoke" -> return verifyWindowsMermaid()
    }
    val closeRequested = mutableStateOf(false)
    val apartment = CoInitializeEx(null, COINIT_APARTMENTTHREADED.toUInt())
    try {
        win32ComposeApplication(
            title = "Kherry Studio",
            width = 1160,
            height = 780,
            onCloseRequest = {
                closeRequested.value = true
                false
            },
        ) {
            Studio(closeRequested = closeRequested.value) { saved ->
                if (saved) closeWin32ComposeApplication() else closeRequested.value = false
            }
        }
    } finally {
        closeCodexService()
        stopSpeech()
        discardMicrophone()
        runBlocking { stopWindowsMermaidServer() }
        if (apartment >= 0) CoUninitialize()
    }
}

internal actual fun createHttpClient(): HttpClient = HttpClient(CIO) { configureChatHttp() }

internal actual fun readStudioFile(): String? {
    val file = FileKit.filesDir.path.toPath() / "studio.json"
    val files = FileSystem.SYSTEM
    return if (files.exists(file)) files.read(file) { readUtf8() } else null
}

internal actual fun studioDatabaseBuilder(): androidx.room.RoomDatabase.Builder<StudioDatabase> {
    val path = FileKit.filesDir.path.toPath() / "studio.db"
    return Room.databaseBuilder<StudioDatabase>(path.toString()) { StudioDatabaseConstructor.initialize() }
}

internal actual fun copyText(text: String) = Win32Clipboard().writeText(text)

internal actual fun clipboardText(): String? = Win32Clipboard().readText()

internal actual fun chatImageSaveDialogSettings(): FileKitDialogSettings = FileKitDialogSettings.createDefault()

internal actual fun conversationTitleComparator(): Comparator<String> = Comparator { first, second ->
    val order = memScoped {
        CompareStringEx(
            null as String?, SORT_DIGITSASNUMBERS.toUInt(),
            first.wcstr.ptr, first.length, second.wcstr.ptr, second.length, null, null, 0L,
        )
    }
    if (order == 0) first.compareTo(second, ignoreCase = true) else order - CSTR_EQUAL
}


private const val storageSmokeMessage = "Kherry Windows 对话持久化"

private suspend fun seedStorageSmoke() {
    val existing = loadStudio()
    check(existing.conversations.all { it.messages.isEmpty() }) { "The database should be empty for this smoke check" }
    val seeded = SavedConversation(id = 0, title = "Windows Native smoke", messages = listOf(Message("user", storageSmokeMessage)))
    saveStudio(existing.copy(conversations = listOf(seeded), activeId = 0))
}

private suspend fun verifyStorageSmoke() {
    check(loadStudio().conversations.single().messages.single().content == storageSmokeMessage)
    println("KherryStudio Windows Native reopened a persisted chat")
}
