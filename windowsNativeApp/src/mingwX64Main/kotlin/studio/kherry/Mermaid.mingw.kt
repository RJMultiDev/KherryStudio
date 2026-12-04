package studio.kherry

import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import io.ktor.http.ContentType
import io.ktor.http.HttpStatusCode
import io.ktor.server.cio.CIO
import io.ktor.server.engine.embeddedServer
import io.ktor.server.response.respond
import io.ktor.server.response.respondBytes
import io.ktor.server.response.respondText
import io.ktor.server.routing.get
import io.ktor.server.routing.post
import io.ktor.server.routing.routing
import kotlinx.atomicfu.atomic
import kotlinx.atomicfu.locks.SynchronizedObject
import kotlinx.atomicfu.locks.synchronized
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.delay
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import okio.FileSystem
import kotlin.uuid.Uuid

@Composable
internal actual fun StudioMermaidDiagram(code: String, modifier: Modifier) {
    val dark = MaterialTheme.colorScheme.background.luminance() < 0.4f
    var graphUrl by remember(code, dark) { mutableStateOf<String?>(null) }
    var failed by remember(code, dark) { mutableStateOf(false) }
    LaunchedEffect(code, dark) {
        try {
            openMermaidGraph(code, dark).use { graph ->
                graphUrl = graph.url
                while (graph.status == 0) delay(100)
                if (graph.status < 0) failed = true
                awaitCancellation()
            }
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            failed = true
        }
    }
    val url = graphUrl
    if (url != null && !failed) {
        EmbeddedPage(url, modifier) { failed = true }
    } else {
        Box(modifier.horizontalScroll(rememberScrollState()).padding(12.dp)) {
            Text(code, fontFamily = FontFamily.Monospace)
        }
    }
}

internal class MermaidGraph internal constructor(
    val url: String,
    private val entry: MermaidEntry,
    private val dispose: () -> Unit,
) : AutoCloseable {
    val status: Int get() = entry.state.value
    override fun close() = dispose()
}

internal class MermaidEntry(val html: String) {
    val state = atomic(0)
}

private val pagesLock = SynchronizedObject()
private val pages = mutableMapOf<String, MermaidEntry>()
private val serverLock = Mutex()
private var server: MermaidServer? = null

internal suspend fun openMermaidGraph(code: String, dark: Boolean): MermaidGraph {
    val renderer = serverLock.withLock {
        server ?: createServer().also { server = it }
    }
    val id = Uuid.random().toString()
    val entry = MermaidEntry(mermaidHtml(code, dark, id))
    synchronized(pagesLock) { pages[id] = entry }
    return MermaidGraph("http://127.0.0.1:${renderer.port}/graphs/$id", entry) {
        synchronized(pagesLock) { pages.remove(id) }
    }
}

internal suspend fun stopWindowsMermaidServer() {
    serverLock.withLock {
        server?.stop?.invoke()
        server = null
        synchronized(pagesLock) { pages.clear() }
    }
}

private data class MermaidServer(val port: Int, val stop: () -> Unit)

private suspend fun createServer(): MermaidServer {
    val script = FileSystem.SYSTEM.read(windowsApplicationDirectory() / "mermaid.min.js") { readByteArray() }
    val app = embeddedServer(CIO, port = 0, host = "127.0.0.1") {
        routing {
            get("/mermaid.min.js") { call.respondBytes(script, ContentType.Application.JavaScript) }
            get("/graphs/{id}") {
                val entry = synchronized(pagesLock) { pages[call.parameters["id"]] }
                if (entry == null) {
                    call.respond(HttpStatusCode.NotFound)
                } else {
                    call.respondText(entry.html, ContentType.Text.Html)
                }
            }
            post("/graphs/{id}/{result}") {
                val entry = synchronized(pagesLock) { pages[call.parameters["id"]] }
                if (entry == null) {
                    call.respond(HttpStatusCode.NotFound)
                } else {
                    entry.state.value = if (call.parameters["result"] == "rendered") 1 else -1
                    call.respond(HttpStatusCode.NoContent)
                }
            }
        }
    }.start()
    try {
        return MermaidServer(app.engine.resolvedConnectors().single().port) { app.stop(0, 2_000) }
    } catch (failure: Throwable) {
        app.stop(0, 2_000)
        throw failure
    }
}

private fun mermaidHtml(code: String, dark: Boolean, id: String): String {
    val palette = if (dark) "dark" else "default"
    val background = if (dark) "#141414" else "#fff"
    val foreground = if (dark) "#f0f0f0" else "#222"
    val escaped = code.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;")
    return """
        <!doctype html><html lang="en"><head><meta charset="utf-8">
        <meta http-equiv="Content-Security-Policy" content="default-src 'none'; script-src 'self' 'unsafe-inline'; style-src 'unsafe-inline'; connect-src 'self'; img-src data:">
        <meta name="viewport" content="width=device-width,initial-scale=1">
        <style>body{margin:12px;background:$background;color:$foreground}svg{max-width:100%;height:auto}pre{white-space:pre-wrap}</style>
        </head><body><pre class="mermaid">$escaped</pre>
        <script src="/mermaid.min.js"></script>
        <script>
        (async function () {
            let result = 'failed';
            try {
                mermaid.initialize({startOnLoad:false,securityLevel:'strict',theme:'$palette'});
                await mermaid.run({querySelector:'.mermaid'});
                if (document.querySelector('.mermaid svg')) result = 'rendered';
            } finally {
                await fetch('/graphs/$id/' + result, {method:'POST'});
            }
        })();
        </script></body></html>
    """.trimIndent()
}
