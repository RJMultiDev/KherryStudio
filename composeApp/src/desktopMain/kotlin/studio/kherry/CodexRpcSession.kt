package studio.kherry

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.cancel
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.longOrNull
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonObject
import java.io.IOException
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicLong

internal class CodexRpcSession(private val process: Process) : CodexRpc {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val writer = process.outputStream.bufferedWriter(Charsets.UTF_8)
    private val writeLock = Mutex()
    private val closed = AtomicBoolean()
    private val nextId = AtomicLong()
    private val pending = ConcurrentHashMap<Long, CompletableDeferred<JsonObject>>()
    private val subscriptions = ConcurrentHashMap<Channel<JsonObject>, (JsonObject) -> Boolean>()

    override val isOpen: Boolean get() = !closed.get() && process.isAlive

    init {
        scope.launch {
            try {
                process.inputStream.bufferedReader(Charsets.UTF_8).useLines { lines ->
                    for (line in lines) parseObject(line)?.let(::dispatch)
                }
            } catch (_: IOException) {
                // An exited or closed server is reported to all pending calls below.
            } finally {
                close()
            }
        }
    }

    override suspend fun call(method: String, params: JsonObject, timeoutMs: Long): JsonObject {
        val id = nextId.incrementAndGet()
        val response = CompletableDeferred<JsonObject>()
        pending[id] = response
        try {
            return withTimeoutOrNull(timeoutMs) {
                send(buildJsonObject {
                    put("id", id)
                    put("method", method)
                    put("params", params)
                })
                val frame = response.await()
                val failure = frame["error"] as? JsonObject
                if (failure != null) {
                    error("Codex $method 请求失败（${failure.text("code") ?: "未知错误"}）。请检查 Codex CLI 版本和登录状态。")
                }
                frame["result"] as? JsonObject ?: error("Codex 返回了无法解析的响应。")
            } ?: error("Codex 服务响应超时。")
        } finally {
            pending.remove(id)
        }
    }

    override suspend fun initialized() = send(buildJsonObject { put("method", "initialized") })

    override fun subscribe(filter: (JsonObject) -> Boolean): Channel<JsonObject> {
        val channel = Channel<JsonObject>(capacity = 1024)
        subscriptions[channel] = filter
        if (closed.get()) {
            subscriptions.remove(channel)
            channel.close(disconnected())
        }
        return channel
    }

    override fun unsubscribe(channel: Channel<JsonObject>) {
        subscriptions.remove(channel)
        channel.cancel()
    }

    private suspend fun send(frame: JsonObject) = writeLock.withLock {
        check(isOpen) { disconnected().message.orEmpty() }
        val write = scope.async {
            writer.write(frame.toString())
            writer.newLine()
            writer.flush()
        }
        try {
            write.await()
        } catch (cancelled: CancellationException) {
            // A blocked process pipe can ignore thread interrupts. Kill it if a whole frame could not be sent.
            if (!write.isCompleted) close()
            currentCoroutineContext().ensureActive()
            throw disconnected(cancelled)
        } catch (failure: IOException) {
            close()
            throw disconnected(failure)
        }
    }

    private fun dispatch(frame: JsonObject) {
        val id = frame["id"]
        if (frame.text("method") == null) {
            (id as? JsonPrimitive)?.longOrNull?.let { pending[it]?.complete(frame) }
            return
        }
        if (id != null && id != JsonNull) {
            scope.launch {
                try {
                    send(buildJsonObject {
                        put("id", id)
                        putJsonObject("error") {
                            put("code", -32601)
                            put("message", "Interactive tools are unavailable in Kherry Studio chat.")
                        }
                    })
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (_: Exception) {
                    close()
                }
            }
            return
        }

        subscriptions.forEach { (channel, filter) ->
            if (filter(frame) && channel.trySend(frame).isFailure) {
                subscriptions.remove(channel)
                channel.close(IllegalStateException("Codex 推送过快，无法继续接收此回复。"))
            }
        }
    }

    override fun close() {
        if (!closed.compareAndSet(false, true)) return
        val failure = disconnected()
        pending.values.forEach { it.completeExceptionally(failure) }
        subscriptions.keys.forEach { it.close(failure) }
        scope.cancel()
        // The npm CLI launcher can have a separate native app-server child.
        runCatching { process.descendants().use { it.forEach(ProcessHandle::destroyForcibly) } }
        process.destroyForcibly()
    }

    private fun disconnected(cause: Throwable? = null) =
        IllegalStateException("Codex 进程已退出。请检查本机 Codex CLI 安装。", cause)
}
