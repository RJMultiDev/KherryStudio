package studio.kherry

internal actual val codexAvailable: Boolean = false
internal actual suspend fun codexAccount(): CodexAccount? = codexDesktopOnly()
internal actual suspend fun loginToCodex(present: suspend (String) -> Unit): CodexAccount = codexDesktopOnly()
internal actual suspend fun logoutFromCodex(): Unit = codexDesktopOnly()
internal actual suspend fun codexModels(): List<String> = codexDesktopOnly()
internal actual suspend fun streamCodexReply(model: String, messages: List<Message>, emit: suspend (String) -> Unit): Unit = codexDesktopOnly()
internal actual fun closeCodexService() = Unit
