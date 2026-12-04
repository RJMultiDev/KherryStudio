package studio.kherry

import java.io.File
import java.io.IOException
import java.net.URI
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.attribute.PosixFilePermissions

internal actual val codexAvailable: Boolean = true

private val codexService = lazy { DesktopCodexService(studioDirectory.resolve("codex-app-server")) }

internal actual suspend fun codexAccount(): CodexAccount? = codexService.value.account()
internal actual suspend fun loginToCodex(present: suspend (String) -> Unit): CodexAccount = codexService.value.login(present)
internal actual suspend fun logoutFromCodex() = codexService.value.logout()
internal actual suspend fun codexModels(): List<String> = codexService.value.models()
internal actual suspend fun streamCodexReply(model: String, messages: List<Message>, emit: suspend (String) -> Unit) =
    codexService.value.reply(model, messages, emit)

internal actual fun closeCodexService() {
    if (codexService.isInitialized()) codexService.value.close()
}

internal class DesktopCodexService(
    private val directory: Path,
    private val launcher: () -> List<String> = ::codexLauncher,
) : AutoCloseable {
    private val workingDirectory = directory.resolve("chat")
    private val service = CodexAppService(workingDirectory.toString(), ::isCodexLoginUrl, ::launchRpc)

    suspend fun account() = service.account()
    suspend fun login(present: suspend (String) -> Unit) = service.login(present)
    suspend fun logout() = service.logout()
    suspend fun models() = service.models()
    suspend fun reply(model: String, messages: List<Message>, emit: suspend (String) -> Unit) =
        service.reply(model, messages, emit)

    override fun close() = service.close()

    private fun launchRpc(): CodexRpcSession {
        Files.createDirectories(workingDirectory)
        if (Files.getFileStore(directory).supportsFileAttributeView("posix")) {
            Files.setPosixFilePermissions(directory, PosixFilePermissions.fromString("rwx------"))
        }
        val process = try {
            ProcessBuilder(launcher() + CODEX_ARGS).directory(workingDirectory.toFile())
                .redirectError(ProcessBuilder.Redirect.DISCARD).apply {
                    environment().apply {
                        put("CODEX_HOME", directory.toString())
                        listOf("OPENAI_API_KEY", "CODEX_API_KEY", "CODEX_ACCESS_TOKEN", "OPENAI_BASE_URL",
                            "OPENAI_API_BASE", "CODEX_MODEL_PROVIDER").forEach { remove(it) }
                    }
                }.start()
        } catch (cause: IOException) {
            throw IllegalStateException("无法启动 Codex CLI。请安装官方客户端并将其加入 PATH。", cause)
        }
        return CodexRpcSession(process)
    }
}

private fun codexLauncher(): List<String> {
    if (!System.getProperty("os.name").startsWith("Windows", ignoreCase = true)) return listOf("codex")
    val entries = System.getenv("PATH").orEmpty().split(File.pathSeparatorChar).filter(String::isNotBlank)
        .mapNotNull { runCatching { Path.of(it.trim('"')) }.getOrNull() }.filter(Path::isAbsolute)
    val direct = entries.map { it.resolve("codex.exe") }.firstOrNull { Files.isRegularFile(it) }
    if (direct != null) return listOf(direct.toString())
    val npmDirectory = System.getenv("APPDATA")?.let { Path.of(it).resolve("npm") }
    val npmEntry = (entries + listOfNotNull(npmDirectory)).map { it.resolve("node_modules/@openai/codex/bin/codex.js") }
        .firstOrNull { Files.isRegularFile(it) }
    return if (npmEntry == null) listOf("codex.exe") else listOf("node.exe", npmEntry.toString())
}

internal fun isCodexLoginUrl(value: String): Boolean = runCatching {
    val url = URI(value)
    url.scheme.equals("https", ignoreCase = true) && url.userInfo == null && url.port in setOf(-1, 443) &&
        url.host?.lowercase() in setOf("auth.openai.com", "chatgpt.com")
}.getOrDefault(false)
