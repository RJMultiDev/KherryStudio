package studio.kherry

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.foundation.selection.selectable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch

@Composable
internal fun ProviderSettings(
    profiles: List<ProviderProfile>,
    selectedId: Int,
    sessionKeys: Map<Int, String>,
    savedKeys: Map<Int, String>,
    preferences: () -> Unit,
    pickModel: (Int, String) -> Unit,
    select: (Int) -> Unit,
    save: (ProviderProfile, String, Boolean) -> Unit,
    delete: (Int) -> Unit,
    close: () -> Unit,
) {
    var editing by remember { mutableStateOf<ProviderProfile?>(null) }
    var createMenu by remember { mutableStateOf(false) }
    var deleting by remember { mutableStateOf<ProviderProfile?>(null) }
    val draft = editing
    val removal = deleting

    when {
        removal != null -> AlertDialog(
            onDismissRequest = { deleting = null },
            title = { Text("删除 ${removal.name}？") },
            confirmButton = {
                TextButton(onClick = {
                    delete(removal.id)
                    deleting = null
                }) { Text("删除") }
            },
            dismissButton = { TextButton(onClick = { deleting = null }) { Text("取消") } },
        )
        draft != null -> ProviderEditor(
            profile = draft,
            initialKey = sessionKeys[draft.id].orEmpty(),
            initiallyRemembered = draft.id in savedKeys,
            close = { editing = null },
            save = { profile, key, rememberKey ->
                save(profile, key, rememberKey)
                editing = null
            },
        )
        else -> AlertDialog(
            onDismissRequest = close,
            title = { Text("模型供应商") },
            text = {
                Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Box {
                        FilledTonalButton(onClick = { createMenu = true }) {
                            StudioGlyph(StudioIcon.ADD, modifier = Modifier.size(18.dp))
                            Spacer(Modifier.width(8.dp))
                            Text("添加供应商")
                        }
                        DropdownMenu(expanded = createMenu, onDismissRequest = { createMenu = false }) {
                            ProviderPreset.entries.forEach { preset ->
                                DropdownMenuItem(
                                    text = { Text(preset.title) },
                                    onClick = {
                                        createMenu = false
                                        editing = preset.profile((profiles.maxOfOrNull { it.id } ?: -1) + 1)
                                    },
                                )
                            }
                        }
                    }
                    val colors = MaterialTheme.colorScheme
                    LazyColumn(
                        Modifier.heightIn(max = 340.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        items(profiles, key = { it.id }) { profile ->
                            val selected = profile.id == selectedId
                            Surface(
                                color = if (selected) colors.primaryContainer else colors.surfaceContainerHigh,
                                contentColor = if (selected) colors.onPrimaryContainer else colors.onSurface,
                                shape = MaterialTheme.shapes.medium,
                            ) {
                                Column(Modifier.fillMaxWidth().padding(horizontal = 10.dp, vertical = 6.dp)) {
                                    Row(
                                        Modifier.fillMaxWidth().selectable(selected, role = Role.RadioButton,
                                            onClick = { select(profile.id) }),
                                        verticalAlignment = Alignment.CenterVertically,
                                    ) {
                                        RadioButton(selected = selected, onClick = null, modifier = Modifier.padding(8.dp))
                                        Column(Modifier.weight(1f).padding(vertical = 8.dp)) {
                                            Text(profile.name, maxLines = 1, overflow = TextOverflow.Ellipsis,
                                                style = MaterialTheme.typography.titleMedium)
                                            Text(profile.protocol.label, style = MaterialTheme.typography.labelMedium)
                                        }
                                    }
                                    FlowRow(horizontalArrangement = Arrangement.spacedBy(2.dp)) {
                                        var modelsOpen by remember { mutableStateOf(false) }
                                        Box {
                                            TextButton(onClick = { modelsOpen = true }, modifier = Modifier.widthIn(max = 180.dp)) {
                                                Text(profile.model, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                            }
                                            DropdownMenu(expanded = modelsOpen, onDismissRequest = { modelsOpen = false }) {
                                                profile.models.forEach { model ->
                                                    DropdownMenuItem(
                                                        text = { Text(model) },
                                                        onClick = {
                                                            pickModel(profile.id, model)
                                                            modelsOpen = false
                                                        },
                                                    )
                                                }
                                            }
                                        }
                                        TextButton(onClick = { editing = profile }) { Text("编辑") }
                                        if (profiles.size > 1) {
                                            TextButton(onClick = { deleting = profile }) { Text("删除") }
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
            },
            confirmButton = { Button(onClick = close) { Text("完成") } },
            dismissButton = { TextButton(onClick = preferences) { Text("聊天与外观") } },
        )
    }
}

@Composable
private fun ProviderEditor(
    profile: ProviderProfile,
    initialKey: String,
    initiallyRemembered: Boolean,
    save: (ProviderProfile, String, Boolean) -> Unit,
    close: () -> Unit,
) {
    var draft by remember { mutableStateOf(profile) }
    var key by remember { mutableStateOf(initialKey) }
    var rememberKey by remember { mutableStateOf(initiallyRemembered) }
    var available by remember { mutableStateOf(profile.models.joinToString("\n")) }
    var fetching by remember { mutableStateOf(false) }
    var fetchStatus by remember { mutableStateOf<String?>(null) }
    val scope = rememberCoroutineScope()
    val registeredModels = available.lineSequence().map(String::trim).filter(String::isNotEmpty).distinct().toList()
    val validEndpoint = apiEndpoint(draft.endpoint) != null
    AlertDialog(
        onDismissRequest = close,
        title = { Text("供应商配置") },
        text = {
            Column(
                Modifier.fillMaxWidth().verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                OutlinedTextField(
                    draft.name, { draft = draft.copy(name = it) },
                    modifier = Modifier.fillMaxWidth(), label = { Text("名称") }, singleLine = true,
                )
                OutlinedTextField(
                    draft.endpoint, {
                        if (apiEndpoint(draft.endpoint)?.host != apiEndpoint(it)?.host) {
                            key = ""
                            rememberKey = false
                        }
                        draft = draft.copy(endpoint = it)
                    },
                    enabled = !fetching,
                    modifier = Modifier.fillMaxWidth(), label = { Text("API 根地址") }, singleLine = true,
                    isError = draft.endpoint.isNotBlank() && !validEndpoint,
                )
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    ProviderProtocol.entries.forEach { protocol ->
                        FilterChip(
                            selected = draft.protocol == protocol,
                            onClick = { draft = draft.copy(protocol = protocol) },
                            enabled = !fetching,
                            label = { Text(protocol.label) },
                        )
                    }
                }
                OutlinedTextField(
                    draft.model, { draft = draft.copy(model = it) },
                    modifier = Modifier.fillMaxWidth(), label = { Text("默认模型 ID") }, singleLine = true,
                )
                OutlinedTextField(
                    key, { key = it },
                    enabled = !fetching,
                    modifier = Modifier.fillMaxWidth(), label = { Text("API Key") }, singleLine = true,
                    visualTransformation = PasswordVisualTransformation(),
                )
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Checkbox(checked = rememberKey, onCheckedChange = { rememberKey = it }, enabled = key.isNotBlank())
                    Column {
                        Text("记住 API Key")
                        Text("启用后会以明文写入本机 SQLite。", style = MaterialTheme.typography.bodySmall)
                    }
                }
                OutlinedTextField(
                    available, { available = it },
                    modifier = Modifier.fillMaxWidth(), label = { Text("可用模型，每行一个 ID") },
                    minLines = 2, maxLines = 4, enabled = !fetching,
                )
                Row(verticalAlignment = Alignment.CenterVertically) {
                    OutlinedButton(
                        enabled = validEndpoint && !fetching,
                        onClick = {
                            val selectedProfile = draft
                            val startedWithKey = key
                            fetching = true
                            fetchStatus = null
                            scope.launch {
                                try {
                                    val models = fetchAvailableModels(selectedProfile, startedWithKey)
                                    available = (registeredModels + models).distinct().joinToString("\n")
                                    if (draft.model.isBlank()) draft = draft.copy(model = models.first())
                                    fetchStatus = "连接成功，获取到 ${models.size} 个模型。"
                                } catch (cancelled: CancellationException) {
                                    throw cancelled
                                } catch (error: Exception) {
                                    fetchStatus = error.message ?: "连接失败。"
                                } finally {
                                    fetching = false
                                }
                            }
                        },
                    ) { Text(if (fetching) "连接中…" else "测试连接并获取模型") }
                }
                fetchStatus?.let { Text(it, style = MaterialTheme.typography.bodySmall) }
            }
        },
        confirmButton = {
            Button(
                enabled = !fetching && draft.name.isNotBlank() && validEndpoint && draft.model.isNotBlank(),
                onClick = {
                    save(
                        draft.copy(
                            name = draft.name.trim(),
                            endpoint = draft.endpoint.trim(),
                            model = draft.model.trim(),
                            models = (listOf(draft.model.trim()) + registeredModels).distinct(),
                        ),
                        key.trim(),
                        rememberKey,
                    )
                },
            ) { Text("保存") }
        },
        dismissButton = { TextButton(onClick = close) { Text("取消") } },
    )
}

@Composable
internal fun StudioPreferences(current: ChatPreferences, save: (ChatPreferences) -> Unit, close: () -> Unit) {
    var draft by remember { mutableStateOf(current) }
    AlertDialog(
        onDismissRequest = close,
        title = { Text("聊天与外观") },
        text = {
            Column(
                Modifier.fillMaxWidth().verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                PreferenceGroup("主题") {
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        StudioTheme.entries.forEach { theme ->
                            FilterChip(
                                selected = draft.theme == theme,
                                onClick = { draft = draft.copy(theme = theme) },
                                label = { Text(theme.label) },
                            )
                        }
                    }
                }
                PreferenceGroup("强调色") {
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        StudioAccent.entries.forEach { accent ->
                            FilterChip(
                                selected = draft.accent == accent,
                                onClick = { draft = draft.copy(accent = accent) },
                                leadingIcon = {
                                    Surface(Modifier.size(14.dp), shape = MaterialTheme.shapes.small, color = Color(accent.light)) {}
                                },
                                label = { Text(accent.label) },
                            )
                        }
                    }
                }
                PreferenceGroup("布局") {
                    PreferenceToggle("宽窗口显示侧边栏", draft.showSidebar) { draft = draft.copy(showSidebar = it) }
                    PreferenceToggle("紧凑聊天布局", draft.compact) { draft = draft.copy(compact = it) }
                }
                OutlinedTextField(
                    draft.systemPrompt, { draft = draft.copy(systemPrompt = it) },
                    modifier = Modifier.fillMaxWidth(),
                    label = { Text("默认系统提示词") },
                    supportingText = { Text("发送给当前供应商，应用于接下来的生成。") },
                    minLines = 3,
                    maxLines = 6,
                )
            }
        },
        confirmButton = { Button(onClick = { save(draft.copy(systemPrompt = draft.systemPrompt.trim())) }) { Text("保存") } },
        dismissButton = { TextButton(onClick = close) { Text("取消") } },
    )
}

@Composable
private fun PreferenceGroup(title: String, content: @Composable ColumnScope.() -> Unit) {
    Surface(color = MaterialTheme.colorScheme.surfaceContainerHigh, shape = MaterialTheme.shapes.medium) {
        Column(Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 10.dp)) {
            Text(title, style = MaterialTheme.typography.titleSmall)
            content()
        }
    }
}

@Composable
private fun PreferenceToggle(label: String, checked: Boolean, change: (Boolean) -> Unit) {
    Row(
        Modifier.fillMaxWidth().padding(vertical = 4.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(label, Modifier.weight(1f))
        Switch(checked, onCheckedChange = change,
            modifier = Modifier.semantics { contentDescription = label })
    }
}
