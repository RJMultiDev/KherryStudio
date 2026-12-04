package studio.kherry

import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.layout.boundsInWindow
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.delay
import studio.kherry.windows.Win32OwnedComposeWindow
import studio.kherry.windows.currentWin32Window
import studio.kherry.windows.openWin32OwnedComposeWindow

@Composable
internal actual fun StudioMermaidDiagram(code: String, modifier: Modifier) {
    Box(modifier.horizontalScroll(rememberScrollState()).padding(12.dp)) {
        Text(code, fontFamily = FontFamily.Monospace)
    }
}

@Composable
internal actual fun EmbeddedPage(url: String, modifier: Modifier, failed: (String) -> Unit) {
    val owner = currentWin32Window()
    val reportFailure = rememberUpdatedState(failed)
    val browser = remember(owner, url) { mutableStateOf<Win32WebView?>(null) }
    val bounds = remember { mutableStateOf(Rect.Zero) }
    DisposableEffect(owner, url) {
        val view = runCatching { Win32WebView(owner, url) }.getOrElse {
            reportFailure.value(it.message ?: "无法初始化 Windows 网页预览。")
            null
        }
        browser.value = view
        onDispose {
            browser.value = null
            view?.close()
        }
    }
    val view = browser.value
    SideEffect { view?.resize(bounds.value) }
    LaunchedEffect(view) {
        if (view != null) {
            while (view.status == 0) delay(100)
            if (view.status < 0) reportFailure.value("无法打开网页预览。请检查 WebView2 Runtime，或使用浏览器。")
        }
    }
    Box(modifier.onGloballyPositioned { bounds.value = it.boundsInWindow() })
}

internal actual val canDetachWorkspaceWindow: Boolean = true
internal actual val supportsDesktopScale: Boolean = true

@Composable
internal actual fun DetachedWorkspaceWindow(
    title: String, pinned: Boolean, close: () -> Unit, content: @Composable () -> Unit,
) {
    val owner = currentWin32Window()
    val closeCallback = rememberUpdatedState(close)
    val windowContent = rememberUpdatedState(content)
    val nativeWindow = remember(owner) { mutableStateOf<Win32OwnedComposeWindow?>(null) }
    DisposableEffect(owner) {
        val child = openWin32OwnedComposeWindow(
            owner, title, pinned,
            onCloseRequest = {
                closeCallback.value()
                false
            },
        ) { windowContent.value() }
        nativeWindow.value = child
        onDispose {
            nativeWindow.value = null
            child.close()
        }
    }
    SideEffect { nativeWindow.value?.update(title, pinned) }
}
