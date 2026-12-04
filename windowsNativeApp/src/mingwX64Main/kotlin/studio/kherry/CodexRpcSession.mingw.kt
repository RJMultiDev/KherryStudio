package studio.kherry

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.IO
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
import kotlinx.atomicfu.atomic
import kotlinx.atomicfu.locks.SynchronizedObject
import kotlinx.atomicfu.locks.synchronized
import okio.Buffer
import okio.IOException

internal class WindowsCodexRpcSession(private val process: Win32Process) : CodexRpc {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val writeLock = Mutex()
    private val closed = atomic(false)
    private val nextId = atomic(0L)
    private val state = SynchronizedObject()
    private val pending = mutableMapOf<Long, CompletableDeferred<JsonObject>>()
    private val subscriptions = mutableMapOf<Channel<JsonObject>, (JsonObject) -> Boolean>()

    override val isOpen: Boolean get() = !closed.value && process.isAlive

    init {
        scope.launch {
            try {
                readFrames()

            } catch (_: IOException) {
                // An exited or closed server is reported to all pending calls below.
            } finally {
                close()
            }
        }
    }

    private fun readFrames() {
        val bytes = ByteArray(8192)
        val buffer = Buffer()
        while (true) {
            val size = process.read(bytes)
            if (size < 0) return
            buffer.write(bytes, 0, size)
            if (buffer.size > 32 * 1024 * 1024) throw IOException("Codex 响应过大。")
            while (true) {
                if (buffer.indexOf(10) < 0) break
                val line = buffer.readUtf8LineStrict()
                parseObject(line)?.let(::dispatch)
            }
        }
    }

    override suspend fun call(method: String, params: JsonObject, timeoutMs: Long): JsonObject {
        val id = nextId.incrementAndGet()
        val response = CompletableDeferred<JsonObject>()
        synchronized(state) {
            check(!closed.value) { disconnected().message.orEmpty() }
            pending[id] = response
        }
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
            synchronized(state) { pending.remove(id) }
        }
    }

    override suspend fun initialized() = send(buildJsonObject { put("method", "initialized") })

    override fun subscribe(filter: (JsonObject) -> Boolean): Channel<JsonObject> {
        val channel = Channel<JsonObject>(capacity = 1024)
        synchronized(state) {
            if (closed.value) channel.close(disconnected()) else subscriptions[channel] = filter
        }
        return channel
    }

    override fun unsubscribe(channel: Channel<JsonObject>) {
        synchronized(state) { subscriptions.remove(channel) }
        channel.cancel()
    }

    private suspend fun send(frame: JsonObject) = writeLock.withLock {
        check(isOpen) { disconnected().message.orEmpty() }
        val write = scope.async {
            process.write((frame.toString() + "\n").encodeToByteArray())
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
            (id as? JsonPrimitive)?.longOrNull?.let { responseId ->
                synchronized(state) { pending[responseId] }?.complete(frame)
            }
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

        val active = synchronized(state) { subscriptions.toMap() }
        active.forEach { (channel, filter) ->
            if (filter(frame) && channel.trySend(frame).isFailure) {
                synchronized(state) { subscriptions.remove(channel) }
                channel.close(IllegalStateException("Codex 推送过快，无法继续接收此回复。"))
            }
        }
    }

    override fun close() {
        if (!closed.compareAndSet(false, true)) return
        val failure = disconnected()
        val (waiting, channels) = synchronized(state) {
            Pair(pending.values.toList(), subscriptions.keys.toList()).also {
                pending.clear()
                subscriptions.clear()
            }
        }
        waiting.forEach { it.completeExceptionally(failure) }
        channels.forEach { it.close(failure) }
        scope.cancel()
        process.close()
    }

    private fun disconnected(cause: Throwable? = null) =
        IllegalStateException("Codex 进程已退出。请检查本机 Codex CLI 安装。", cause)
}
