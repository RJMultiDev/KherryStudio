package studio.kherry

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.style.TextOverflow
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
    val paragraphs = remember(preview) { preview?.summary?.split("\n\n").orEmpty() }
    var results by remember { mutableStateOf<Pair<String, List<WebResult>>?>(null) }
    val savedUrls = remember { mutableStateSetOf<String>() }
    val currentAddress = remember(url) { publicWebUrl(url) }
    var error by remember { mutableStateOf<String?>(null) }
    var busy by remember { mutableStateOf(false) }
    val uriHandler = LocalUriHandler.current
    val scope = rememberCoroutineScope()
    fun run(block: suspend () -> Unit) {
        if (busy) return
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
    fun read(address: String) {
        if (busy) return
        preview = null
        run { preview = readWebPage(address) }
    }
    fun search() {
        val term = query.trim()
        val searchKey = key.trim()
        if (term.isNotEmpty() && searchKey.isNotEmpty()) {
            run { results = term to searchWeb(term, searchKey).distinctBy(WebResult::url) }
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
                                url, { url = it; error = null }, Modifier.fillMaxWidth(), label = { Text("网页 HTTPS 地址") },
                                singleLine = true, enabled = !busy,
                                isError = url.isNotBlank() && currentAddress == null,
                                supportingText = if (url.isNotBlank() && currentAddress == null) {
                                    { Text("请输入公开网页的 HTTPS 地址。") }
                                } else null,
                                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Go),
                                keyboardActions = KeyboardActions(onGo = { currentAddress?.let { read(it.toString()) } }),
                            )
                            Button(enabled = !busy && currentAddress != null, onClick = {
                                currentAddress?.let { read(it.toString()) }
                            }) { Text("提取网页正文") }
                        } else {
                            OutlinedTextField(
                                query, { query = it }, Modifier.fillMaxWidth(), label = { Text("搜索词") },
                                singleLine = true, enabled = !busy,
                                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                                keyboardActions = KeyboardActions(onSearch = { search() }),
                            )
                            OutlinedTextField(
                                key, updateKey, Modifier.fillMaxWidth(), label = { Text("Brave Search API Key") },
                                singleLine = true, enabled = !busy, visualTransformation = PasswordVisualTransformation(),
                                supportingText = { Text("仅在本次应用会话中使用。") },
                            )
                            Button(enabled = !busy && key.isNotBlank() && query.isNotBlank(), onClick = ::search) { Text("搜索") }
                        }
                        if (busy) {
                            LinearProgressIndicator(Modifier.fillMaxWidth())
                            Text(if (reading) "正在提取正文…" else "正在搜索…",
                                Modifier.semantics { liveRegion = LiveRegionMode.Polite },
                                style = MaterialTheme.typography.labelMedium)
                        }
                        error?.let { Text(it, Modifier.semantics { liveRegion = LiveRegionMode.Polite },
                            color = MaterialTheme.colorScheme.error) }
                    }
                }
                if (reading) {
                    preview?.let { page ->
                        item {
                            Surface(shape = MaterialTheme.shapes.large, color = MaterialTheme.colorScheme.surfaceContainerLow) {
                                Column(Modifier.fillMaxWidth().padding(12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                                    Text(page.title, Modifier.semantics { heading() }, style = MaterialTheme.typography.titleMedium)
                                    SelectionContainer { Text(page.url, style = MaterialTheme.typography.bodySmall) }
                                    FlowRow(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                                        TextButton(enabled = page.url !in savedUrls, onClick = {
                                            saveSource(page)
                                            savedUrls.add(page.url)
                                        }) { Text(if (page.url in savedUrls) "已存入知识资料" else "存入知识资料") }
                                        TextButton(onClick = { insert("${page.title}\n${page.url}\n\n${page.summary}") }) { Text("插入对话") }
                                    }
                                }
                            }
                        }
                        items(paragraphs) { paragraph -> SelectionContainer { Text(paragraph) } }
                    }
                } else {
                    results?.let { (term, hits) ->
                        item {
                            Text("“$term” · ${hits.size} 条结果",
                                Modifier.semantics { heading(); liveRegion = LiveRegionMode.Polite },
                                style = MaterialTheme.typography.titleSmall)
                            if (hits.isEmpty()) Text("试试缩短搜索词，或换用主题中的关键词。",
                                style = MaterialTheme.typography.bodyMedium)
                        }
                        items(hits, key = { it.url }) { hit ->
                            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                                Text(hit.title, style = MaterialTheme.typography.titleSmall)
                                Text(publicWebUrl(hit.url)?.host ?: hit.url, style = MaterialTheme.typography.labelMedium,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                if (hit.summary.isNotBlank()) Text(hit.summary, style = MaterialTheme.typography.bodySmall)
                                FlowRow {
                                    TextButton(enabled = !busy, onClick = {
                                        url = hit.url
                                        reading = true
                                        read(hit.url)
                                    }) { Text("阅读正文") }
                                    TextButton(enabled = !busy, onClick = {
                                        error = null
                                        try {
                                            uriHandler.openUri(hit.url)
                                        } catch (_: Exception) {
                                            error = "无法打开浏览器。可点按「阅读正文」。"
                                        }
                                    }) { Text("浏览器打开") }
                                }
                                HorizontalDivider()
                            }
                        }
                    }
                }
            }
        }
    }
}
