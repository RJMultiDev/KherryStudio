package studio.kherry

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.addJsonObject
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import java.io.File
import java.io.IOException
import java.net.URI
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.attribute.PosixFilePermissions
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicReference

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
    private val sessionLock = Mutex()
    private val authLock = Mutex()
    private val session = AtomicReference<CodexRpcSession?>()
    private val closed = AtomicBoolean()
    private val workingDirectory = directory.resolve("chat")

    suspend fun account(): CodexAccount? = account(connection())

    suspend fun login(present: suspend (String) -> Unit): CodexAccount = authLock.withLock {
        val rpc = connection()
        val completed = rpc.subscribe { it.text("method") == "account/login/completed" }
        var loginId: String? = null
        var settled = false
        try {
            val start = withContext(NonCancellable) {
                rpc.call("account/login/start", buildJsonObject { put("type", "chatgpt") }).also {
                    loginId = it.text("loginId")
                }
            }
            val id = checkNotNull(loginId) { "Codex 未返回 OAuth 登录标识。" }
            val url = start.text("authUrl")?.takeIf(::isCodexLoginUrl) ?: error("Codex 返回了无效的 OAuth 地址。")
            present(url)
            val notification = withTimeoutOrNull(600_000) {
                var result: JsonObject? = null
                while (result == null) {
                    val event = completed.receive()["params"] as? JsonObject
                    if (event?.text("loginId") == id) result = event
                }
                result
            } ?: error("Codex 登录已超时，请重试。")
            settled = true
            check(notification.flag("success")) { "Codex 登录未完成。请检查浏览器，再重试。" }
            checkNotNull(account(rpc)) { "登录完成，Codex 未返回 ChatGPT 账户。" }
        } finally {
            rpc.unsubscribe(completed)
            loginId?.takeUnless { settled }?.let { id ->
                cleanUp { rpc.call("account/login/cancel", buildJsonObject { put("loginId", id) }, CLEANUP_TIMEOUT) }
            }
        }
    }

    suspend fun logout() {
        authLock.withLock { connection().call("account/logout") }
    }

    suspend fun models(): List<String> {
        val rpc = connection()
        requireAccount(rpc)
        val models = linkedSetOf<String>()
        val cursors = mutableSetOf<String>()
        var cursor: String? = null
        do {
            val response = rpc.call("model/list", buildJsonObject {
                put("limit", 100)
                put("modelProvider", "openai")
                put("includeHidden", false)
                cursor?.let { put("cursor", it) }
            })
            (response["data"] as? JsonArray).orEmpty().filterIsInstance<JsonObject>().forEach { model ->
                if (!model.flag("hidden")) (model.text("model") ?: model.text("id"))?.takeIf(String::isNotBlank)?.let(models::add)
            }
            cursor = response.text("nextCursor")
            check(cursor == null || cursors.add(cursor)) { "Codex 模型列表返回了重复的分页游标。" }
        } while (cursor != null)
        check(models.isNotEmpty()) { "此 ChatGPT 账户没有可用的 Codex 模型。" }
        return models.toList()
    }

    suspend fun reply(model: String, messages: List<Message>, emit: suspend (String) -> Unit) {
        val inputs = messages.filter { it.role == "user" || it.role == "assistant" }
        val latest = inputs.lastOrNull()?.takeIf { it.role == "user" } ?: error("请提供一条用户消息。")
        val instructions = messages.filter { it.role == "system" }.joinToString("\n\n", transform = Message::content)
        require(model.isNotBlank()) { "请先选择 Codex 模型。" }
        val rpc = connection()
        requireAccount(rpc)

        var threadId: String? = null
        var turnId: String? = null
        var completed = false
        try {
            val thread = withContext(NonCancellable) {
                val newThread = rpc.call("thread/start", buildJsonObject {
                    put("model", model)
                    put("modelProvider", "openai")
                    put("allowProviderModelFallback", false)
                    put("cwd", workingDirectory.toString())
                    put("ephemeral", true)
                    put("sandbox", "read-only")
                    put("approvalPolicy", "never")
                    put("environments", JsonArray(emptyList()))
                    put("dynamicTools", JsonArray(emptyList()))
                    put("baseInstructions", "Answer the user's questions directly in chat. Use only the supplied messages and images.")
                    if (instructions.isNotBlank()) put("developerInstructions", instructions)
                })["thread"] as? JsonObject ?: error("Codex 未创建聊天会话。")
                threadId = newThread.text("id")
                newThread
            }
            val id = checkNotNull(threadId) { "Codex 未返回聊天会话标识。" }
            check(thread.flag("ephemeral") && (thread["environments"] as? JsonArray)?.isEmpty() == true) {
                "当前 Codex CLI 无法隔离聊天会话，请更新 Codex CLI。"
            }
            if (inputs.size > 1) {
                rpc.call("thread/inject_items", buildJsonObject {
                    put("threadId", id)
                    put("items", JsonArray(inputs.dropLast(1).map(::codexHistoryItem)))
                })
            }
            val events = rpc.subscribe {
                val method = it.text("method")
                method in setOf("item/agentMessage/delta", "item/completed", "turn/completed") &&
                    (it["params"] as? JsonObject)?.text("threadId") == id
            }
            try {
                val activeTurn = withContext(NonCancellable) {
                    val response = rpc.call("turn/start", buildJsonObject {
                        put("threadId", id)
                        put("environments", JsonArray(emptyList()))
                        putJsonArray("input") {
                            if (latest.content.isNotBlank() || latest.images.isEmpty()) addJsonObject {
                                put("type", "text")
                                put("text", latest.content)
                            }
                            latest.images.forEach { image -> addJsonObject {
                                put("type", "image")
                                put("url", image.dataUrl())
                            } }
                        }
                    })["turn"] as? JsonObject
                    checkNotNull(response?.text("id")) { "Codex 未启动回复。" }.also { turnId = it }
                }
                val textByItem = mutableMapOf<String, StringBuilder>()
                suspend fun finishItem(item: JsonObject) {
                    if (item.text("type") != "agentMessage") return
                    val key = item.text("id") ?: return
                    val final = item.text("text") ?: return
                    val text = textByItem.getOrPut(key, ::StringBuilder)
                    if (final.startsWith(text) && final.length > text.length) {
                        val suffix = final.substring(text.length)
                        text.append(suffix)
                        emit(suffix)
                    }
                }
                while (true) {
                    val frame = withTimeoutOrNull(120_000) { events.receive() } ?: error("Codex 回复超时。")
                    val event = frame["params"] as? JsonObject ?: continue
                    when (frame.text("method")) {
                        "item/agentMessage/delta" -> if (event.text("turnId") == activeTurn) {
                            val delta = event.text("delta") ?: continue
                            val item = event.text("itemId") ?: continue
                            if (delta.isNotEmpty()) {
                                textByItem.getOrPut(item, ::StringBuilder).append(delta)
                                emit(delta)
                            }
                        }
                        "item/completed" -> if (event.text("turnId") == activeTurn) {
                            (event["item"] as? JsonObject)?.let { finishItem(it) }
                        }
                        "turn/completed" -> {
                            val turn = event["turn"] as? JsonObject ?: continue
                            if (turn.text("id") != activeTurn) continue
                            completed = true
                            check(turn.text("status") == "completed") {
                                "Codex 回复未完成。请检查登录状态、账户用量和模型可用性。"
                            }
                            (turn["items"] as? JsonArray).orEmpty().filterIsInstance<JsonObject>().forEach { finishItem(it) }
                            check(textByItem.values.any { it.isNotBlank() }) { "Codex 未返回文本回复。" }
                            return
                        }
                    }
                }
            } finally {
                rpc.unsubscribe(events)
            }
        } finally {
            val id = threadId
            if (id != null) cleanUp {
                val activeTurn = turnId
                if (!completed && activeTurn != null) runCatching {
                    rpc.call("turn/interrupt", buildJsonObject {
                        put("threadId", id)
                        put("turnId", activeTurn)
                    }, CLEANUP_TIMEOUT)
                }
                rpc.call("thread/unsubscribe", buildJsonObject { put("threadId", id) }, CLEANUP_TIMEOUT)
            }
        }
    }

    private suspend fun connection(): CodexRpcSession = sessionLock.withLock {
        check(!closed.get()) { "Codex 服务已关闭。" }
        session.get()?.takeIf { it.isOpen }?.let { return it }
        withContext(NonCancellable) {
            val rpc = withContext(Dispatchers.IO) {
                session.getAndSet(null)?.close()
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
                CodexRpcSession(process).also { session.set(it) }
            }
            try {
                check(!closed.get()) { "Codex 服务已关闭。" }
                rpc.call("initialize", buildJsonObject {
                    put("clientInfo", buildJsonObject {
                        put("name", "kherry_studio")
                        put("title", "Kherry Studio")
                        put("version", "0.1.4")
                    })
                    put("capabilities", buildJsonObject { put("experimentalApi", true) })
                })
                rpc.initialized()
                rpc
            } catch (failure: Throwable) {
                session.compareAndSet(rpc, null)
                rpc.close()
                throw failure
            }
        }
    }

    override fun close() {
        closed.set(true)
        session.getAndSet(null)?.close()
    }
}

private const val CLEANUP_TIMEOUT = 1_500L
private val CODEX_ARGS = listOf(
    "app-server", "--stdio", "-c", "web_search=\"disabled\"", "-c", "features.shell_tool=false",
    "-c", "features.apps=false", "-c", "features.plugins=false", "-c", "features.hooks=false",
    "-c", "project_doc_max_bytes=0", "-c", "cli_auth_credentials_store=\"file\"",
)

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

private suspend fun requireAccount(rpc: CodexRpcSession) {
    check(account(rpc) != null) { "请先在模型供应商设置中登录 Codex。" }
}

private suspend fun account(rpc: CodexRpcSession): CodexAccount? {
    val response = rpc.call("account/read", buildJsonObject { put("refreshToken", false) })
    val account = response["account"] as? JsonObject ?: return null
    if (account.text("type") != "chatgpt") return null
    return CodexAccount(account.text("email"), account.text("planType"))
}

private suspend fun cleanUp(action: suspend () -> Unit) {
    withContext(NonCancellable) { runCatching { action() } }
}

internal fun isCodexLoginUrl(value: String): Boolean = runCatching {
    val url = URI(value)
    url.scheme.equals("https", ignoreCase = true) && url.userInfo == null && url.port in setOf(-1, 443) &&
        url.host?.lowercase() in setOf("auth.openai.com", "chatgpt.com")
}.getOrDefault(false)

private fun codexHistoryItem(message: Message): JsonObject = buildJsonObject {
    put("type", "message")
    put("role", message.role)
    putJsonArray("content") {
        if (message.content.isNotBlank() || message.images.isEmpty() || message.role == "assistant") addJsonObject {
            put("type", if (message.role == "assistant") "output_text" else "input_text")
            put("text", message.content)
        }
        if (message.role == "user") message.images.forEach { image -> addJsonObject {
            put("type", "input_image")
            put("image_url", image.dataUrl())
            put("detail", "auto")
        } }
    }
}

private fun ChatImage.dataUrl() = "data:$mimeType;base64,$data"

private fun JsonObject.flag(key: String) = (this[key] as? JsonPrimitive)?.booleanOrNull == true
