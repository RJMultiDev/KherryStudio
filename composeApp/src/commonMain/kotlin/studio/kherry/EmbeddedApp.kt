package studio.kherry

import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.DialogProperties
import io.ktor.http.URLProtocol
import io.ktor.http.Url

@Composable
internal expect fun EmbeddedPage(url: String, modifier: Modifier, failed: (String) -> Unit)

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun MiniAppWindow(title: String, url: String, close: () -> Unit) {
    var loadId by remember { mutableIntStateOf(0) }
    var error by remember { mutableStateOf<String?>(null) }
    val handler = LocalUriHandler.current
    BasicAlertDialog(onDismissRequest = close, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Surface(
            Modifier.padding(12.dp).widthIn(max = 1200.dp).heightIn(max = 880.dp).fillMaxSize(),
            shape = MaterialTheme.shapes.large,
            tonalElevation = 6.dp,
        ) {
            Column {
                Row(Modifier.fillMaxWidth().padding(horizontal = 12.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text(title, Modifier.weight(1f), maxLines = 1, overflow = TextOverflow.Ellipsis,
                        style = MaterialTheme.typography.titleMedium)
                    TextButton(onClick = { error = null; loadId++ }) { Text("刷新") }
                    TextButton(onClick = {
                        runCatching { handler.openUri(url) }.onFailure { error = it.message ?: "无法打开浏览器。" }
                    }) { Text("浏览器") }
                    TextButton(onClick = close) { Text("关闭") }
                }
                error?.let { Text(it, Modifier.padding(12.dp), color = MaterialTheme.colorScheme.error) }
                key(loadId) { EmbeddedPage(url, Modifier.fillMaxWidth().weight(1f)) { error = it } }
            }
        }
    }
}

internal fun isEmbeddedPageAllowed(url: String): Boolean {
    if (publicWebUrl(url) != null) return true
    if (!url.startsWith("http://", ignoreCase = true)) return false
    val address = runCatching { Url(url) }.getOrNull() ?: return false
    return address.protocol == URLProtocol.HTTP && address.host == "127.0.0.1" &&
        address.user == null && address.password == null
}
