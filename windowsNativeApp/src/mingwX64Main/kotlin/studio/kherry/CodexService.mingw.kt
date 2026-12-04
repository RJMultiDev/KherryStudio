package studio.kherry

import io.github.vinceglb.filekit.FileKit
import io.github.vinceglb.filekit.filesDir
import io.github.vinceglb.filekit.path
import io.ktor.http.URLProtocol
import io.ktor.http.Url
import kotlinx.cinterop.*
import okio.FileSystem
import okio.IOException
import okio.Path
import okio.Path.Companion.toPath
import platform.windows.GetEnvironmentVariableW
import platform.windows.WCHARVar

internal actual val codexAvailable: Boolean = true

private val codexService = lazy {
    windowsCodexService(FileKit.filesDir.path.toPath() / "codex-app-server")
}

internal actual suspend fun codexAccount(): CodexAccount? = codexService.value.account()
internal actual suspend fun loginToCodex(present: suspend (String) -> Unit): CodexAccount = codexService.value.login(present)
internal actual suspend fun logoutFromCodex() = codexService.value.logout()
internal actual suspend fun codexModels(): List<String> = codexService.value.models()
internal actual suspend fun streamCodexReply(model: String, messages: List<Message>, emit: suspend (String) -> Unit) =
    codexService.value.reply(model, messages, emit)

internal actual fun closeCodexService() {
    if (codexService.isInitialized()) codexService.value.close()
}

internal fun windowsCodexService(
    directory: Path,
    launcher: () -> List<String> = ::codexLauncher,
): CodexAppService {
    val workingDirectory = directory / "chat"
    return CodexAppService(workingDirectory.toString(), ::validCodexLoginUrl) {
        FileSystem.SYSTEM.createDirectories(workingDirectory)
        val command = launcher()
        val process = try {
            Win32Process.start(command.first(), command.drop(1) + CODEX_ARGS, workingDirectory.toString()) {
                it["CODEX_HOME"] = directory.toString()
                listOf(
                    "OPENAI_API_KEY", "CODEX_API_KEY", "CODEX_ACCESS_TOKEN", "OPENAI_BASE_URL",
                    "OPENAI_API_BASE", "CODEX_MODEL_PROVIDER", "NODE_OPTIONS",
                ).forEach(it::remove)
            }
        } catch (cause: IOException) {
            throw IllegalStateException("无法启动 Codex CLI。请安装官方客户端并将其加入 PATH。", cause)
        }
        WindowsCodexRpcSession(process)
    }
}

private fun codexLauncher(): List<String> {
    val entries = windowsEnv("PATH").orEmpty().split(';')
        .mapNotNull { runCatching { it.trim('"').toPath() }.getOrNull()?.takeIf(Path::isAbsolute) }
    val files = FileSystem.SYSTEM
    val direct = entries.map { it / "codex.exe" }.firstOrNull { files.metadataOrNull(it)?.isRegularFile == true }
    if (direct != null) return listOf(direct.toString())
    val npm = windowsEnv("APPDATA")?.toPath()?.let { it / "npm" }
    val script = (entries + listOfNotNull(npm)).map { it / "node_modules/@openai/codex/bin/codex.js" }
        .firstOrNull { files.metadataOrNull(it)?.isRegularFile == true }
    return if (script == null) listOf("codex.exe") else listOf("node.exe", script.toString())
}

internal fun windowsEnv(name: String): String? = memScoped {
    val size = GetEnvironmentVariableW(name, null, 0u)
    if (size == 0u) return@memScoped null
    val buffer = allocArray<WCHARVar>(size.toInt())
    if (GetEnvironmentVariableW(name, buffer, size) in 1u until size) buffer.toKString() else null
}

private fun validCodexLoginUrl(value: String): Boolean = runCatching {
    val url = Url(value)
    url.protocol == URLProtocol.HTTPS && url.user == null && url.password == null && url.port == 443 &&
        url.host.lowercase() in setOf("auth.openai.com", "chatgpt.com")
}.getOrDefault(false)
