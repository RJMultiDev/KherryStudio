package studio.kherry

import androidx.compose.material3.Text
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.geometry.Rect
import io.ktor.server.cio.CIO
import io.ktor.server.engine.embeddedServer
import io.ktor.server.response.respondText
import io.ktor.server.routing.get
import io.ktor.server.routing.routing
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import platform.windows.*
import studio.kherry.windows.closeWin32ComposeApplication
import studio.kherry.windows.currentWin32Window
import studio.kherry.windows.win32ComposeApplication

internal fun verifyWindowsDetachedWindow() {
    val visible = mutableStateOf(true)
    val title = "Kherry owned conversation smoke"
    win32ComposeApplication("Kherry detached window test", width = 500, height = 350) {
        if (visible.value) {
            DetachedWorkspaceWindow(title, pinned = true, close = { visible.value = false }) {
                Text("Detached conversation")
            }
        }
        LaunchedEffect(Unit) {
            withTimeout(10_000) {
                var child = FindWindowW(null, title)
                while (child == null) {
                    delay(75)
                    child = FindWindowW(null, title)
                }
                check(PostMessageW(child, WM_CLOSE.toUInt(), 0u, 0) != 0)
                while (IsWindow(child) != 0) delay(75)
            }
            check(!visible.value)
            closeWin32ComposeApplication()
        }
    }
    println("KherryStudio Windows Native opened and closed a detached Compose window")
}

internal fun verifyWindowsWebView() {
    val apartment = CoInitializeEx(null, COINIT_APARTMENTTHREADED.toUInt())
    val server = embeddedServer(CIO, port = 0, host = "127.0.0.1") {
        routing { get("/webview-smoke") { call.respondText("Kherry loopback WebView") } }
    }.start()
    try {
        val port = runBlocking { server.engine.resolvedConnectors().single().port }
        win32ComposeApplication("Kherry WebView2 test", width = 500, height = 350) {
            val window = currentWin32Window()
            LaunchedEffect(window) {
                Win32WebView(window, "http://127.0.0.1:$port/webview-smoke").use {
                    it.resize(Rect(10f, 10f, 400f, 260f))
                    withTimeout(30_000) {
                        while (it.status == 0) delay(100)
                    }
                    check(it.status == 1) { "WebView2 did not load the localhost preview" }
                }
                closeWin32ComposeApplication()
            }
        }
    } finally {
        server.stop(0, 2_000)
        if (apartment >= 0) CoUninitialize()
    }
    println("KherryStudio Windows Native loaded a loopback page in WebView2")
}

internal fun verifyWindowsMermaid() {
    val apartment = CoInitializeEx(null, COINIT_APARTMENTTHREADED.toUInt())
    val graph = runBlocking { openMermaidGraph("flowchart LR\nHello --> Windows", dark = false) }
    try {
        win32ComposeApplication("Kherry Mermaid test", width = 500, height = 350) {
            val owner = currentWin32Window()
            LaunchedEffect(owner) {
                Win32WebView(owner, graph.url).use { view ->
                    view.resize(Rect(10f, 10f, 400f, 260f))
                    withTimeout(30_000) {
                        while (graph.status == 0 && view.status >= 0) delay(100)
                    }
                    check(graph.status == 1) { "Mermaid did not produce an SVG" }
                }
                closeWin32ComposeApplication()
            }
        }
    } finally {
        graph.close()
        runBlocking { stopWindowsMermaidServer() }
        if (apartment >= 0) CoUninitialize()
    }
    println("KherryStudio Windows Native rendered a Mermaid graph to SVG")
}
