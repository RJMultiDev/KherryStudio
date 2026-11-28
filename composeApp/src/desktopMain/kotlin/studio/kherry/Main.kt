package studio.kherry

import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Window
import androidx.compose.ui.window.application
import androidx.compose.ui.window.rememberWindowState
import io.ktor.client.HttpClient
import io.ktor.client.engine.java.Java
import java.nio.file.Files
import java.nio.file.NoSuchFileException
import java.nio.file.Path
import java.nio.file.StandardCopyOption

fun main() = application {
    Window(
        onCloseRequest = ::exitApplication,
        title = "Kherry Studio",
        state = rememberWindowState(width = 1100.dp, height = 760.dp),
    ) {
        Studio()
    }
}

internal actual fun createHttpClient() = HttpClient(Java) { configureChatHttp() }

private val studioDirectory: Path by lazy {
    val home = Path.of(System.getProperty("user.home"))
    val root = if (System.getProperty("os.name").startsWith("Windows", ignoreCase = true)) {
        System.getenv("LOCALAPPDATA")?.takeIf { it.isNotBlank() }?.let(Path::of)
            ?: home.resolve("AppData/Local")
    } else {
        System.getenv("XDG_DATA_HOME")?.takeIf { it.isNotBlank() }?.let(Path::of)
            ?.takeIf { it.isAbsolute } ?: home.resolve(".local/share")
    }
    root.resolve("KherryStudio")
}

internal actual fun readStudioFile(): String? = try {
    Files.readString(studioDirectory.resolve("studio.json"))
} catch (_: NoSuchFileException) {
    null
}

internal actual fun writeStudioFile(contents: String) {
    Files.createDirectories(studioDirectory)
    val temporary = Files.createTempFile(studioDirectory, "studio-", ".tmp")
    try {
        Files.writeString(temporary, contents)
        Files.move(temporary, studioDirectory.resolve("studio.json"), StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING)
    } finally {
        Files.deleteIfExists(temporary)
    }
}
