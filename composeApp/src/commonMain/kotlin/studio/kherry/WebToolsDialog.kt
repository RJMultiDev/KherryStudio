package studio.kherry

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch

@Composable
internal fun WebToolsSettings(
    key: String,
    updateKey: (String) -> Unit,
    saveSource: (WebResult) -> Unit,
    insert: (String) -> Unit,
) {
    var query by remember { mutableStateOf("") }
    var reading by remember { mutableStateOf(false) }
    var url by remember { mutableStateOf("") }
    var preview by remember { mutableStateOf<WebResult?>(null) }
    var results by remember { mutableStateOf(emptyList<WebResult>()) }
    var error by remember { mutableStateOf<String?>(null) }
    var busy by remember { mutableStateOf(false) }
    var hasSearched by remember { mutableStateOf(false) }
    val uriHandler = LocalUriHandler.current
    val scope = rememberCoroutineScope()
    fun run(block: suspend () -> Unit) {
        error = null
        busy = true
        scope.launch {
            try {
                block()
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (failure: Exception) {
                error = failure.message ?: "网页操作失败。"
            } finally {
                busy = false
            }
        }
    }

    Column(Modifier.fillMaxSize(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        SingleChoiceSegmentedButtonRow(Modifier.widthIn(max = 300.dp).fillMaxWidth()) {
            SegmentedButton(
                selected = !reading, enabled = !busy,
                onClick = { reading = false; error = null },
                shape = SegmentedButtonDefaults.itemShape(0, 2),
            ) { Text("搜索网页") }
            SegmentedButton(
                selected = reading, enabled = !busy,
                onClick = { reading = true; error = null },
                shape = SegmentedButtonDefaults.itemShape(1, 2),
            ) { Text("阅读网址") }
        }
        key(reading) {
            val list = rememberLazyListState()
            LazyColumn(
                Modifier.weight(1f).fillMaxWidth().settingsTouchScroll(list),
                state = list,
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                item {
                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        if (reading) {
                            OutlinedTextField(
                                url, { url = it }, Modifier.fillMaxWidth(), label = { Text("网页 HTTPS 地址") },
                                singleLine = true, enabled = !busy,
                            )
                            Button(enabled = !busy && url.isNotBlank(), onClick = {
                                run { preview = readWebPage(url) }
                            }) { Text("提取网页正文") }
                        } else {
                            OutlinedTextField(
                                query, { query = it }, Modifier.fillMaxWidth(), label = { Text("搜索词") },
                                singleLine = true, enabled = !busy,
                            )
                            OutlinedTextField(
                                key, updateKey, Modifier.fillMaxWidth(), label = { Text("Brave Search API Key") },
                                singleLine = true, enabled = !busy, visualTransformation = PasswordVisualTransformation(),
                                supportingText = { Text("仅在本次应用会话中使用。") },
                            )
                            Button(enabled = !busy && key.isNotBlank() && query.isNotBlank(), onClick = {
                                run {
                                    results = searchWeb(query.trim(), key.trim())
                                    hasSearched = true
                                }
                            }) { Text("搜索") }
                        }
                        if (busy) LinearProgressIndicator(Modifier.fillMaxWidth())
                        error?.let { Text(it, color = MaterialTheme.colorScheme.error) }
                    }
                }
                if (reading) {
                    preview?.let { page ->
                        item {
                            Text(page.title, style = MaterialTheme.typography.titleSmall)
                            SelectionContainer { Text(page.summary.take(5000)) }
                            FlowRow {
                                TextButton(onClick = { saveSource(page) }) { Text("存入知识资料") }
                                TextButton(onClick = { insert("${page.title}\n${page.url}\n\n${page.summary}") }) { Text("插入对话") }
                            }
                        }
                    }
                } else {
                    if (hasSearched && results.isEmpty()) item { Text("没有搜索结果。") }
                    items(results) { hit ->
                        Text(hit.title, style = MaterialTheme.typography.titleSmall)
                        Text(hit.summary, style = MaterialTheme.typography.bodySmall)
                        FlowRow {
                            TextButton(enabled = !busy, onClick = {
                                url = hit.url
                                reading = true
                                preview = null
                                run { preview = readWebPage(hit.url) }
                            }) { Text("阅读正文") }
                            TextButton(onClick = { runCatching { uriHandler.openUri(hit.url) } }) { Text("浏览器打开") }
                        }
                    }
                }
            }
        }
    }
}
