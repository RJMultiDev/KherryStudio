package studio.kherry

import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp

@Composable
internal actual fun StudioMermaidDiagram(code: String, modifier: Modifier) {
    Box(modifier.horizontalScroll(rememberScrollState()).padding(12.dp)) {
        Text(code, fontFamily = FontFamily.Monospace)
    }
}

@Composable
internal actual fun EmbeddedPage(url: String, modifier: Modifier, failed: (String) -> Unit) {
    Box(modifier, contentAlignment = Alignment.Center) {
        Text("请使用顶部的「浏览器」打开此页面。", style = MaterialTheme.typography.bodyMedium)
    }
}

internal actual val canDetachWorkspaceWindow: Boolean = false
internal actual val supportsDesktopScale: Boolean = true

@Composable
internal actual fun DetachedWorkspaceWindow(
    title: String, pinned: Boolean, close: () -> Unit, content: @Composable () -> Unit,
) = Unit
