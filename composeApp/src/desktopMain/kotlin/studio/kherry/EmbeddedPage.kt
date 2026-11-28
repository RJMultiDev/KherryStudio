package studio.kherry

import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.awt.SwingPanel
import javafx.application.Platform
import javafx.concurrent.Worker
import javafx.embed.swing.JFXPanel
import javafx.scene.Scene
import javafx.scene.web.WebEngine
import javafx.scene.web.WebView
import java.awt.BorderLayout
import java.awt.EventQueue
import java.util.concurrent.atomic.AtomicBoolean
import javax.swing.JPanel

private var webEngineStarted = false

internal fun stopEmbeddedWebEngine() {
    if (webEngineStarted) Platform.exit()
}

@Composable
internal actual fun EmbeddedPage(url: String, modifier: Modifier, failed: (String) -> Unit) {
    val active = remember { AtomicBoolean(true) }
    val session = remember { BrowserSession() }
    val fail by rememberUpdatedState(failed)

    DisposableEffect(Unit) {
        onDispose {
            active.set(false)
            session.close()
        }
    }
    SwingPanel(
        modifier = modifier,
        factory = {
            val root = JPanel(BorderLayout())
            try {
                val panel = JFXPanel()
                webEngineStarted = true
                Platform.setImplicitExit(false)
                root.add(panel, BorderLayout.CENTER)
                session.open(panel, url, active) { problem -> fail(problem) }
            } catch (problem: Exception) {
                EventQueue.invokeLater { fail(problem.message ?: "无法启动内置浏览器。") }
            } catch (problem: LinkageError) {
                EventQueue.invokeLater { fail(problem.message ?: "内置浏览器组件不可用。") }
            }
            root
        },
    )
}

private class BrowserSession {
    // Read and written exclusively on the JavaFX application thread.
    private var engine: WebEngine? = null

    fun open(panel: JFXPanel, url: String, active: AtomicBoolean, fail: (String) -> Unit) {
        Platform.runLater {
            if (!active.get()) return@runLater
            fun report(message: String) {
                EventQueue.invokeLater { if (active.get()) fail(message) }
            }
            try {
                val view = WebView()
                val browser = view.engine
                engine = browser
                browser.createPopupHandler = javafx.util.Callback { null }
                browser.locationProperty().addListener { _, _, address ->
                    if (address.isNullOrBlank() || address == "about:blank" || isEmbeddedPageAllowed(address)) return@addListener
                    browser.loadWorker.cancel()
                    report("此导航地址不受支持，可使用外部浏览器打开。")
                }
                browser.loadWorker.stateProperty().addListener { _, _, state ->
                    if (state == Worker.State.FAILED) report(browser.loadWorker.exception?.message ?: "网页加载失败。")
                }
                panel.scene = Scene(view)
                browser.load(url)
            } catch (problem: Exception) {
                report(problem.message ?: "网页加载失败。")
            } catch (problem: LinkageError) {
                report(problem.message ?: "内置浏览器组件不可用。")
            }
        }
    }

    fun close() {
        if (!webEngineStarted) return
        Platform.runLater {
            engine?.loadWorker?.cancel()
            engine?.load("about:blank")
            engine = null
        }
    }
}
