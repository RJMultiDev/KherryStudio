package studio.kherry

import io.ktor.client.HttpClient
import io.ktor.client.engine.HttpClientEngineBase
import io.ktor.client.engine.HttpClientEngineConfig
import io.ktor.client.engine.callContext
import io.ktor.client.engine.mergeHeaders
import io.ktor.client.plugins.HttpTimeoutCapability
import io.ktor.client.request.HttpRequestData
import io.ktor.client.request.HttpResponseData
import io.ktor.http.Headers
import io.ktor.http.HttpProtocolVersion
import io.ktor.http.HttpStatusCode
import io.ktor.http.content.OutgoingContent
import io.ktor.util.date.GMTDate
import io.ktor.utils.io.*
import kotlinx.cinterop.*
import kotlinx.coroutines.*
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import okio.Buffer
import okio.IOException
import okio.Path.Companion.toPath
import platform.windows.*

internal actual val nodeRequestsAvailable: Boolean = true

private const val minNodeVersion = 22
private const val nodeHeaderLimit = 128 * 1024

private val wire = Json { ignoreUnknownKeys = true }
private val client by lazy { HttpClient(WindowsNodeEngine()) { configureChatHttp() } }

internal actual fun nodeModelHttp(): HttpClient = client

internal actual suspend fun nodeRuntimeVersion(): String = withContext(Dispatchers.IO) {
    startNode("--version").use { child ->
        child.finishInput()
        check(child.waitFor(8_000u) == 0) { "无法启动 Node.js，请检查 PATH 中的 Node.js。" }
        val bytes = ByteArray(128)
        val size = child.read(bytes)
        check(size > 0) { "Node.js 没有返回版本号。" }
        val version = bytes.decodeToString(0, size).trim()
        val major = version.removePrefix("v").substringBefore('.').toIntOrNull()
        check(major != null && major >= minNodeVersion) { "请安装 Node.js $minNodeVersion 或更新版本。" }
        version
    }
}

private fun startNode(vararg arguments: String): Win32Process =
    Win32Process.start("node.exe", arguments.toList()) {
        it.remove("NODE_OPTIONS")
        it["NODE_USE_ENV_PROXY"] = "1"
    }

private fun nodeScript(): String = memScoped {
    val buffer = allocArray<WCHARVar>(32_768)
    val length = GetModuleFileNameW(null, buffer, 32_768u)
    check(length in 1u..32767u) { "无法找到 KherryStudio 安装目录。" }
    val application = buffer.toKString().toPath()
    (checkNotNull(application.parent) / "node-model-http.cjs").toString()
}

@Serializable
private data class NodeRequest(
    val method: String,
    val url: String,
    val headers: List<List<String>>,
    val connectTimeoutMillis: Long?,
    val socketTimeoutMillis: Long?,
)

@Serializable
private data class NodeResponse(
    val status: Int? = null,
    val headers: Map<String, List<String>> = emptyMap(),
    val protocol: String? = null,
    val error: String? = null,
)

private class WindowsNodeEngine : HttpClientEngineBase("kherry-windows-node") {
    override val config = HttpClientEngineConfig()
    override val supportedCapabilities = setOf(HttpTimeoutCapability)

    @OptIn(InternalAPI::class, InternalCoroutinesApi::class)
    override suspend fun execute(data: HttpRequestData): HttpResponseData = withContext(Dispatchers.IO) {
        val call = callContext()
        val requestTime = GMTDate()
        val requestJob = call.job
        val timeouts = data.getCapabilityOrNull(HttpTimeoutCapability)
        val request = NodeRequest(
            data.method.value,
            data.url.toString(),
            buildList { mergeHeaders(data.headers, data.body) { name, value -> add(listOf(name, value)) } },
            timeouts?.connectTimeoutMillis?.takeUnless { it == Long.MAX_VALUE },
            timeouts?.socketTimeoutMillis?.takeUnless { it == Long.MAX_VALUE },
        )
        val child = startNode(nodeScript())
        val cancellation = requestJob.invokeOnCompletion(onCancelling = true, invokeImmediately = true) { cause ->
            if (cause != null) child.terminate()
        }
        try {
            child.write((wire.encodeToString(request) + "\n").encodeToByteArray())
            data.body.writeTo(child)
            child.finishInput()
            val buffer = ByteArray(8192)
            val head = Buffer()
            var bodyStart = 0
            var bodyEnd: Int
            while (true) {
                bodyEnd = child.read(buffer)
                if (bodyEnd < 0) throw IOException("Node.js 请求进程退出，请检查本机 Node.js。")
                val newline = buffer.indexOf('\n'.code.toByte()).takeIf { it in 0 until bodyEnd }
                val headerBytes = newline ?: bodyEnd
                if (head.size + headerBytes > nodeHeaderLimit) throw IOException("Node.js 返回的响应头过大。")
                head.write(buffer, 0, headerBytes)
                if (newline != null) {
                    bodyStart = newline + 1
                    break
                }
            }
            val response = wire.decodeFromString<NodeResponse>(head.readUtf8())
            response.error?.let { throw IOException("Node.js 请求失败（$it）。") }
            val status = response.status?.takeIf { it in 100..599 }
                ?: throw IOException("Node.js 返回了无效的 HTTP 状态。")
            val headers = Headers.build {
                response.headers.forEach { (name, values) -> appendAll(name, values) }
            }
            val body = CoroutineScope(call).writer(Dispatchers.IO, autoFlush = true) {
                try {
                    if (bodyStart < bodyEnd) channel.writeFully(buffer, bodyStart, bodyEnd - bodyStart)
                    while (true) {
                        val count = child.read(buffer)
                        if (count < 0) break
                        channel.writeFully(buffer, 0, count)
                    }
                    if (child.waitFor(3_000u) != 0) throw IOException("Node.js 请求连接提前断开。")
                } finally {
                    cancellation.dispose()
                    child.close()
                }
            }.channel
            val protocol = if (response.protocol == "1.0") HttpProtocolVersion.HTTP_1_0 else HttpProtocolVersion.HTTP_1_1
            HttpResponseData(HttpStatusCode.fromValue(status), requestTime, headers, protocol, body, call)
        } catch (failure: Throwable) {
            cancellation.dispose()
            child.close()
            requestJob.ensureActive()
            throw failure
        }
    }
}

private suspend fun OutgoingContent.writeTo(process: Win32Process) {
    when (this) {
        is OutgoingContent.NoContent -> Unit
        is OutgoingContent.ByteArrayContent -> process.write(bytes())
        is OutgoingContent.ReadChannelContent -> readFrom().writeTo(process)
        is OutgoingContent.WriteChannelContent -> coroutineScope {
            writer(Dispatchers.IO, autoFlush = true) { writeTo(channel) }.channel.writeTo(process)
        }
        is OutgoingContent.ContentWrapper -> delegate().writeTo(process)
        is OutgoingContent.ProtocolUpgrade -> throw IOException("Node.js 请求方式仅支持 HTTP 请求。")
    }
}

private suspend fun ByteReadChannel.writeTo(process: Win32Process) {
    try {
        val bytes = ByteArray(8192)
        while (true) {
            val count = readAvailable(bytes)
            if (count < 0) break
            process.write(bytes, count)
        }
    } finally {
        cancel(null)
    }
}
