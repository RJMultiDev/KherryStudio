package studio.kherry

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.toggleable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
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
    pickModel: (Int, String) -> Unit,
    select: (Int) -> Unit,
    save: (ProviderProfile, String, Boolean) -> Unit,
    delete: (Int) -> Unit,
) {
    var editing by remember { mutableStateOf<ProviderProfile?>(null) }
    var createMenu by remember { mutableStateOf(false) }
    var deleting by remember { mutableStateOf<ProviderProfile?>(null) }
    val draft = editing
    val removal = deleting

    Column(Modifier.fillMaxSize(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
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
            Modifier.weight(1f),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            items(profiles, key = { it.id }) { profile ->
                val selected = profile.id == selectedId
                Surface(
                    color = if (selected) colors.primaryContainer else colors.surfaceContainerHigh,
                    contentColor = if (selected) colors.onPrimaryContainer else colors.onSurface,
                    shape = MaterialTheme.shapes.medium,
                ) {
                    Row(
                        Modifier.fillMaxWidth().padding(start = 10.dp, end = 6.dp, top = 2.dp, bottom = 2.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Column(Modifier.weight(1f)) {
                            Row(
                                Modifier.fillMaxWidth().selectable(selected, role = Role.RadioButton, onClick = { select(profile.id) }),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                RadioButton(selected = selected, onClick = null, modifier = Modifier.padding(8.dp))
                                Column(Modifier.weight(1f).padding(vertical = 8.dp)) {
                                    Text(profile.name, maxLines = 1, overflow = TextOverflow.Ellipsis,
                                        style = MaterialTheme.typography.titleMedium)
                                    Text(profile.protocol.label, style = MaterialTheme.typography.labelMedium)
                                }
                            }
                            var modelsOpen by remember { mutableStateOf(false) }
                            Box(Modifier.padding(start = 36.dp)) {
                                TextButton(
                                    onClick = { modelsOpen = true },
                                    contentPadding = PaddingValues(horizontal = 0.dp),
                                ) {
                                    Text(profile.model, Modifier.weight(1f, fill = false),
                                        maxLines = 1, overflow = TextOverflow.Ellipsis)
                                    Spacer(Modifier.width(4.dp))
                                    StudioGlyph(StudioIcon.DOWN, "选择模型", Modifier.size(14.dp))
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
                        }
                        var actionsOpen by remember { mutableStateOf(false) }
                        Box {
                            IconButton(onClick = { actionsOpen = true }) {
                                StudioGlyph(StudioIcon.MORE, "${profile.name}供应商操作")
                            }
                            DropdownMenu(actionsOpen, onDismissRequest = { actionsOpen = false }) {
                                DropdownMenuItem(
                                    text = { Text("编辑") },
                                    onClick = {
                                        actionsOpen = false
                                        editing = profile
                                    },
                                )
                                if (profiles.size > 1) {
                                    DropdownMenuItem(
                                        text = { Text("删除") },
                                        colors = MenuDefaults.itemColors(textColor = colors.error),
                                        onClick = {
                                            actionsOpen = false
                                            deleting = profile
                                        },
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }
    }
    if (removal != null) {
        AlertDialog(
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
    } else if (draft != null) {
        ProviderEditor(
            profile = draft,
            initialKey = sessionKeys[draft.id].orEmpty(),
            initiallyRemembered = draft.id in savedKeys,
            close = { editing = null },
            save = { profile, key, rememberKey ->
                save(profile, key, rememberKey)
                editing = null
            },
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
internal fun StudioPreferences(
    current: ChatPreferences,
    draft: ChatPreferences,
    update: (ChatPreferences) -> Unit,
    save: (ChatPreferences) -> Unit,
) {
    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.TopStart) {
        Column(Modifier.widthIn(max = 570.dp).fillMaxSize()) {
            Column(
                Modifier.weight(1f).fillMaxWidth().verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(16.dp),
            ) {
                PreferenceGroup("外观") {
                    Text("主题", style = MaterialTheme.typography.labelLarge)
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        StudioTheme.entries.forEach { theme ->
                            PreferenceChip(draft.theme == theme, theme.label, { update(draft.copy(theme = theme)) })
                        }
                    }
                    Text("强调色", style = MaterialTheme.typography.labelLarge)
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        StudioAccent.entries.forEach { accent ->
                            PreferenceChip(draft.accent == accent, accent.label, { update(draft.copy(accent = accent)) }) {
                                Surface(Modifier.size(14.dp), shape = MaterialTheme.shapes.small, color = Color(accent.light)) {}
                            }
                        }
                    }
                }
                HorizontalDivider()
                PreferenceGroup("布局") {
                    Column(Modifier.fillMaxWidth()) {
                        PreferenceToggle("宽窗口显示侧边栏", draft.showSidebar) { update(draft.copy(showSidebar = it)) }
                        HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                        PreferenceToggle("紧凑聊天布局", draft.compact) { update(draft.copy(compact = it)) }
                    }
                }
                HorizontalDivider()
                PreferenceGroup("聊天默认值") {
                    Text(
                        "系统提示词将发送给当前供应商，并应用于接下来的生成。",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    OutlinedTextField(
                        draft.systemPrompt, { update(draft.copy(systemPrompt = it)) },
                        modifier = Modifier.fillMaxWidth(),
                        label = { Text("默认系统提示词") },
                        minLines = 1,
                        maxLines = 6,
                    )
                }
            }
            HorizontalDivider(Modifier.padding(top = 8.dp))
            Row(
                Modifier.fillMaxWidth().padding(top = 8.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.End),
            ) {
                if (draft != current) TextButton(onClick = { update(current) }) { Text("撤销修改") }
                Button(
                    onClick = { save(draft.copy(systemPrompt = draft.systemPrompt.trim())) },
                    enabled = draft != current,
                ) { Text("保存") }
            }
        }
    }
}

@Composable
private fun PreferenceChip(
    selected: Boolean,
    label: String,
    onClick: () -> Unit,
    icon: (@Composable () -> Unit)? = null,
) {
    FilterChip(
        selected = selected,
        onClick = onClick,
        label = { Text(label) },
        leadingIcon = icon,
        border = FilterChipDefaults.filterChipBorder(
            enabled = true,
            selected = selected,
            borderColor = MaterialTheme.colorScheme.outline,
        ),
    )
}

@Composable
private fun PreferenceGroup(title: String, content: @Composable ColumnScope.() -> Unit) {
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Text(title, Modifier.semantics { heading() }, style = MaterialTheme.typography.titleMedium)
        content()
    }
}

@Composable
private fun PreferenceToggle(label: String, checked: Boolean, change: (Boolean) -> Unit) {
    Row(
        Modifier.fillMaxWidth().heightIn(min = 48.dp).toggleable(checked, role = Role.Switch, onValueChange = change),
        horizontalArrangement = Arrangement.spacedBy(12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(label, Modifier.weight(1f))
        Switch(checked, onCheckedChange = null)
    }
}
