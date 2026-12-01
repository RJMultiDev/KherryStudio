package studio.kherry

internal data class CodexAccount(val email: String?, val plan: String?)

internal expect val codexAvailable: Boolean
internal expect suspend fun codexAccount(): CodexAccount?
internal expect suspend fun loginToCodex(present: suspend (String) -> Unit): CodexAccount
internal expect suspend fun logoutFromCodex()
internal expect suspend fun codexModels(): List<String>
internal expect suspend fun streamCodexReply(model: String, messages: List<Message>, emit: suspend (String) -> Unit)
internal expect fun closeCodexService()

internal fun codexDesktopOnly(): Nothing = error("Codex 登录和聊天需要 Windows 或 Linux 上的 Codex CLI。")
