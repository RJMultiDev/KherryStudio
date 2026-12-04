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
import io.ktor.utils.io.InternalAPI
import io.ktor.utils.io.jvm.javaio.copyTo
import io.ktor.utils.io.jvm.javaio.toByteReadChannel
import io.ktor.utils.io.writer
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.InternalCoroutinesApi
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.job
import kotlinx.coroutines.runInterruptible
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import java.io.ByteArrayOutputStream
import java.io.FilterInputStream
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.nio.file.Files
import java.util.concurrent.TimeUnit

private const val MIN_NODE_VERSION = 22
private const val NODE_HEADER_LIMIT = 128 * 1024
private val nodeBinary = if (System.getProperty("os.name").startsWith("Windows", ignoreCase = true)) "node.exe" else "node"

private val nodeScript by lazy {
    val path = Files.createTempFile("kherry-node-http-", ".cjs")
    path.toFile().deleteOnExit()
    val resource = checkNotNull(NodeHttpEngine::class.java.getResourceAsStream("node-model-http.cjs")) {
        "找不到内置 Node.js 请求脚本。"
    }
    resource.use { from -> Files.newOutputStream(path).use { from.copyTo(it) } }
    path.toAbsolutePath().toString()
}

private val desktopNodeHttp by lazy { HttpClient(NodeHttpEngine()) { configureChatHttp() } }

internal actual val nodeRequestsAvailable: Boolean = true

internal actual fun nodeModelHttp(): HttpClient = desktopNodeHttp

internal actual suspend fun nodeRuntimeVersion(): String = runInterruptible(Dispatchers.IO) {
    val process = startNode("--version")
    try {
        check(process.waitFor(8, TimeUnit.SECONDS)) { "启动 Node.js 超时，请检查 PATH 中的 Node.js。" }
        val version = process.inputStream.bufferedReader(Charsets.UTF_8).use { it.readLine().orEmpty() }
        val major = version.removePrefix("v").substringBefore('.').toIntOrNull()
        check(process.exitValue() == 0 && major != null && major >= MIN_NODE_VERSION) {
            "请安装 Node.js $MIN_NODE_VERSION 或更新版本，并将其加入 PATH。"
        }
        version
    } finally {
        if (process.isAlive) process.destroyForcibly()
    }
}

private fun startNode(vararg arguments: String): Process = try {
    ProcessBuilder(listOf(nodeBinary) + arguments)
        .redirectError(ProcessBuilder.Redirect.DISCARD)
        .apply {
            environment().remove("NODE_OPTIONS")
            environment()["NODE_USE_ENV_PROXY"] = "1"
        }
        .start()
} catch (failure: IOException) {
    throw IOException("无法启动 Node.js。请安装 Node.js $MIN_NODE_VERSION 或更新版本，并将其加入 PATH。", failure)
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

private val nodeWire = Json { ignoreUnknownKeys = true }

private class NodeHttpEngine : HttpClientEngineBase("kherry-node") {
    override val config = HttpClientEngineConfig()
    override val supportedCapabilities = setOf(HttpTimeoutCapability)

    @OptIn(InternalAPI::class, InternalCoroutinesApi::class)
    override suspend fun execute(data: HttpRequestData): HttpResponseData {
        val call = callContext()
        val requestTime = GMTDate()
        val requestJob = call.job
        val timeouts = data.getCapabilityOrNull(HttpTimeoutCapability)
        val httpHeaders = buildList {
            mergeHeaders(data.headers, data.body) { name, value -> add(listOf(name, value)) }
        }
        val request = NodeRequest(
            data.method.value,
            data.url.toString(),
            httpHeaders,
            timeouts?.connectTimeoutMillis?.takeUnless { it == Long.MAX_VALUE },
            timeouts?.socketTimeoutMillis?.takeUnless { it == Long.MAX_VALUE },
        )
        val process = startNode(nodeScript)
        // Cancellation must kill the subprocess before waiting for a blocked pipe read/write.
        requestJob.invokeOnCompletion(onCancelling = true, invokeImmediately = true) {
            if (process.isAlive) process.destroyForcibly()
        }
        try {
            process.outputStream.buffered().use { toNode ->
                toNode.write(nodeWire.encodeToString(request).encodeToByteArray())
                toNode.write('\n'.code)
                data.body.writeToProcess(toNode)
            }
            val input = NodeBodyStream(process)
            val response = nodeWire.decodeFromString<NodeResponse>(input.readNodeHeader())
            response.error?.let { throw IOException(nodeRequestError(it)) }
            val status = response.status?.takeIf { it in 100..599 }
                ?: throw IOException("Node.js 返回了无效的 HTTP 状态。")
            val headers = Headers.build {
                response.headers.forEach { (name, values) -> appendAll(name, values) }
            }
            val body = input.toByteReadChannel(call + Dispatchers.IO)
            val protocol = if (response.protocol == "1.0") HttpProtocolVersion.HTTP_1_0 else HttpProtocolVersion.HTTP_1_1
            return HttpResponseData(HttpStatusCode.fromValue(status), requestTime, headers, protocol, body, call)
        } catch (failure: Throwable) {
            if (process.isAlive) process.destroyForcibly()
            requestJob.ensureActive()
            throw failure
        }
    }
}

private suspend fun OutgoingContent.writeToProcess(output: OutputStream) {
    when (this) {
        is OutgoingContent.NoContent -> Unit
        is OutgoingContent.ByteArrayContent -> output.write(bytes())
        is OutgoingContent.ReadChannelContent -> {
            val source = readFrom()
            try {
                source.copyTo(output)
            } finally {
                source.cancel(null)
            }
        }
        is OutgoingContent.WriteChannelContent -> coroutineScope {
            val body = writer(Dispatchers.IO, autoFlush = true) { writeTo(channel) }
            try {
                body.channel.copyTo(output)
            } finally {
                body.channel.cancel(null)
            }
        }
        is OutgoingContent.ContentWrapper -> delegate().writeToProcess(output)
        is OutgoingContent.ProtocolUpgrade -> throw IOException("Node.js 请求方式仅支持 HTTP 请求。")
    }
}

private fun InputStream.readNodeHeader(): String {
    val head = ByteArrayOutputStream(512)
    while (head.size() < NODE_HEADER_LIMIT) {
        when (val byte = read()) {
            -1 -> throw IOException("Node.js 请求进程退出，请检查本机 Node.js。")
            '\n'.code -> return head.toString(Charsets.UTF_8)
            else -> head.write(byte)
        }
    }
    throw IOException("Node.js 返回的响应头过大。")
}

private class NodeBodyStream(private val process: Process) : FilterInputStream(process.inputStream.buffered()) {
    override fun read(): Int = verifyEnd(super.read())

    override fun read(bytes: ByteArray, offset: Int, length: Int): Int =
        verifyEnd(super.read(bytes, offset, length))

    private fun verifyEnd(result: Int): Int {
        if (result == -1 && (!process.waitFor(3, TimeUnit.SECONDS) || process.exitValue() != 0)) {
            throw IOException("Node.js 请求连接提前断开。")
        }
        return result
    }

    override fun close() {
        if (process.isAlive) process.destroyForcibly()
        super.close()
    }
}

private fun nodeRequestError(code: String): String = when (code) {
    "NODE_VERSION" -> "请安装 Node.js $MIN_NODE_VERSION 或更新版本。"
    "CONNECT_TIMEOUT", "SOCKET_TIMEOUT", "ETIMEDOUT" -> "Node.js 请求超时。"
    "ENOTFOUND", "EAI_AGAIN" -> "Node.js 无法解析模型服务地址。"
    "ECONNREFUSED" -> "Node.js 无法连接模型服务。"
    else -> "Node.js 请求失败（$code）。"
}
