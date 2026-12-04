package studio.kherry

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch
import androidx.compose.ui.platform.LocalUriHandler
import kotlinx.coroutines.Job

@Composable
internal fun ProviderSettings(
    profiles: List<ProviderProfile>,
    selectedId: Int,
    pickModel: (Int, String) -> Unit,
    toggleModelPin: (Int, String) -> Unit,
    select: (Int) -> Unit,
    edit: (ProviderProfile) -> Unit,
    delete: (Int) -> Unit,
) {
    var createMenu by remember { mutableStateOf(false) }
    var deleting by remember { mutableStateOf<ProviderProfile?>(null) }
    var modelProviderId by remember { mutableStateOf<Int?>(null) }
    var query by remember { mutableStateOf("") }
    val removal = deleting
    val colors = MaterialTheme.colorScheme
    val list = rememberLazyListState()
    val search = query.trim()
    val visible = profiles.filter { profile ->
        search.isEmpty() || profile.name.contains(search, true) ||
            profile.protocol.label.contains(search, true) || profile.endpoint.contains(search, true) ||
            profile.modelIds().any { it.contains(search, true) }
    }
    val filterProviders: (String) -> Unit = {
        query = it
        list.requestScrollToItem(0)
    }

    Column(Modifier.fillMaxSize(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        FlowRow(
            horizontalArrangement = Arrangement.spacedBy(12.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp),
            itemVerticalAlignment = Alignment.CenterVertically,
        ) {
            FilledTonalButton(onClick = { createMenu = true }) {
                StudioGlyph(StudioIcon.ADD, modifier = Modifier.size(18.dp))
                Spacer(Modifier.width(8.dp))
                Text("添加供应商")
            }
            if (profiles.size > 1 || query.isNotEmpty()) {
                SettingsSearchField(query, "搜索已配置的供应商", filterProviders, Modifier.widthIn(max = 320.dp))
            }
        }
        if (createMenu) {
            ProviderPresetPicker(onClose = { createMenu = false }) { preset ->
                createMenu = false
                edit(profiles.firstOrNull { preset == ProviderPreset.CODEX && it.protocol == ProviderProtocol.CODEX }
                    ?: preset.profile(nextWorkspaceId(profiles.map { it.id })))
            }
        }
        LazyColumn(
            Modifier.weight(1f).selectableGroup().settingsTouchScroll(list),
            state = list,
            contentPadding = PaddingValues(bottom = 12.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            if (visible.isEmpty()) item {
                Text(
                    if (search.isBlank()) "还没有配置模型供应商。" else "没有匹配的供应商。",
                    Modifier.padding(horizontal = 12.dp, vertical = 16.dp)
                        .semantics { liveRegion = LiveRegionMode.Polite },
                    color = colors.onSurfaceVariant,
                )
            }
            items(visible, key = { it.id }) { profile ->
                val selected = profile.id == selectedId
                val supported = profile.supportedOnPlatform(codexAvailable)
                Surface(
                    color = if (selected) colors.primaryContainer else colors.surfaceContainerLow,
                    contentColor = if (selected) colors.onPrimaryContainer else colors.onSurface,
                    shape = MaterialTheme.shapes.large,
                ) {
                    Row(
                        Modifier.fillMaxWidth().padding(start = 10.dp, end = 6.dp, top = 2.dp, bottom = 2.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Column(Modifier.weight(1f)) {
                            Row(
                                Modifier.fillMaxWidth().selectable(selected, enabled = supported,
                                    role = Role.RadioButton, onClick = { select(profile.id) }),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                RadioButton(selected = selected, onClick = null, modifier = Modifier.padding(8.dp))
                                Column(Modifier.weight(1f).padding(vertical = 8.dp)) {
                                    Text(profile.name, maxLines = 1, overflow = TextOverflow.Ellipsis,
                                        style = MaterialTheme.typography.titleMedium)
                                    Text(
                                        if (supported) profile.protocol.label else "仅适用于 Windows 和 Linux",
                                        style = MaterialTheme.typography.labelMedium,
                                    )
                                }
                            }
                            TextButton(
                                modifier = Modifier.padding(start = 36.dp).semantics {
                                    contentDescription = "选择${profile.name}的模型"
                                    stateDescription = profile.model
                                },
                                onClick = { modelProviderId = profile.id },
                                enabled = supported && profile.modelIds().isNotEmpty(),
                                contentPadding = PaddingValues(horizontal = 0.dp),
                            ) {
                                Text(profile.model, Modifier.weight(1f, fill = false),
                                    maxLines = 1, overflow = TextOverflow.Ellipsis)
                                Spacer(Modifier.width(4.dp))
                                StudioGlyph(StudioIcon.DOWN, modifier = Modifier.size(14.dp))
                            }
                        }
                        TextButton(
                            modifier = Modifier.semantics {
                                contentDescription = if (supported) "编辑${profile.name}" else "查看${profile.name}详情"
                            },
                            onClick = { edit(profile) },
                        ) { Text(if (supported) "编辑" else "详情") }
                        if (profiles.size > 1) {
                            var actionsOpen by remember { mutableStateOf(false) }
                            Box {
                                IconButton(onClick = { actionsOpen = true }) {
                                    StudioGlyph(StudioIcon.MORE, "${profile.name}供应商操作")
                                }
                                DropdownMenu(actionsOpen, onDismissRequest = { actionsOpen = false }) {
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
    profiles.firstOrNull { it.id == modelProviderId }?.let { profile ->
        ProviderModelPicker(
            "选择${profile.name}的模型", profile.modelPickerIds(), profile.model,
            pins = profile.pinnedModels,
            togglePin = { toggleModelPin(profile.id, it) },
            close = { modelProviderId = null },
        ) { model ->
            modelProviderId = null
            pickModel(profile.id, model)
        }
    }
    if (removal != null) {
        AlertDialog(
            onDismissRequest = { deleting = null },
            title = { Text("删除 ${removal.name}？") },
            text = { Text("使用此供应商的对话预设会改为跟随当前模型。") },
            confirmButton = {
                TextButton(onClick = {
                    delete(removal.id)
                    deleting = null
                }) { Text("删除") }
            },
            dismissButton = { TextButton(onClick = { deleting = null }) { Text("取消") } },
        )
    }
}

@Composable
internal fun SettingsSearchField(
    query: String,
    label: String,
    update: (String) -> Unit,
    modifier: Modifier = Modifier,
) {
    OutlinedTextField(
        query, update, modifier = modifier,
        label = { Text(label) }, singleLine = true,
        leadingIcon = { StudioGlyph(StudioIcon.SEARCH, modifier = Modifier.size(18.dp)) },
        trailingIcon = if (query.isNotEmpty()) {
            { IconButton(onClick = { update("") }) { StudioGlyph(StudioIcon.CLOSE, "清除搜索") } }
        } else null,
    )
}

@Composable
private fun ProviderModelPicker(
    title: String,
    candidates: List<String>,
    currentModel: String,
    pins: Set<String> = emptySet(),
    togglePin: ((String) -> Unit)? = null,
    close: () -> Unit,
    pick: (String) -> Unit,
) {
    var query by remember { mutableStateOf("") }
    val list = rememberLazyListState()
    val models = remember(candidates, query) { candidates.filter { it.contains(query.trim(), ignoreCase = true) } }
    AlertDialog(
        onDismissRequest = close,
        title = { Text(title, maxLines = 2, overflow = TextOverflow.Ellipsis) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                SettingsSearchField(query, "搜索模型", {
                    query = it
                    list.requestScrollToItem(0)
                }, Modifier.fillMaxWidth())
                LazyColumn(Modifier.fillMaxWidth().heightIn(max = 320.dp).settingsTouchScroll(list), state = list) {
                    if (models.isEmpty()) item {
                        Text("没有匹配的模型。", Modifier.padding(12.dp), color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                    items(models, key = { it }) { model ->
                        ModelPickerItem(model, currentModel == model, model in pins,
                            togglePin?.let { toggle -> { toggle(model) } }) { pick(model) }
                    }
                }
            }
        },
        confirmButton = { TextButton(onClick = close) { Text("关闭") } },
    )
}

@Composable
internal fun ModelPickerItem(model: String, current: Boolean, pinned: Boolean, togglePin: (() -> Unit)?, pick: () -> Unit) {
    DropdownMenuItem(
        modifier = Modifier.semantics { selected = current },
        text = { Text(model) },
        trailingIcon = if (current || togglePin != null) {
            {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    if (current) StudioGlyph(StudioIcon.CHECK, "当前模型", Modifier.size(16.dp))
                    if (togglePin != null) {
                        IconToggleButton(
                            checked = pinned,
                            onCheckedChange = { togglePin() },
                            colors = IconButtonDefaults.iconToggleButtonColors(
                                checkedContainerColor = MaterialTheme.colorScheme.secondaryContainer,
                                checkedContentColor = MaterialTheme.colorScheme.onSecondaryContainer,
                            ),
                        ) {
                            StudioGlyph(StudioIcon.PIN, if (pinned) "取消置顶 $model" else "置顶 $model", Modifier.size(18.dp))
                        }
                    }
                }
            }
        } else null,
        onClick = pick,
    )
}

private fun catalogModelIds(lines: String): List<String> =
    lines.lineSequence().map(String::trim).filter(String::isNotEmpty).distinct().toList()

@Composable
internal fun ProviderEditor(
    profile: ProviderProfile,
    requestMode: ModelRequestMode,
    initialKey: String,
    initiallyRemembered: Boolean,
    presetModels: Set<String>,
    reportDirty: (Boolean) -> Unit = {},
    save: (ProviderProfile, String, Boolean) -> Unit,
) {
    var draft by remember { mutableStateOf(profile) }
    var key by remember { mutableStateOf(initialKey) }
    var keyVisible by remember { mutableStateOf(false) }
    var keyCleared by remember { mutableStateOf(false) }
    var rememberKey by remember { mutableStateOf(initiallyRemembered) }
    var available by remember { mutableStateOf(profile.models.joinToString("\n")) }
    var fetching by remember { mutableStateOf(false) }
    var fetchStatus by remember { mutableStateOf<String?>(null) }
    var fetchFailed by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    var choosingDefault by remember { mutableStateOf(false) }
    val registeredModels = remember(available) { catalogModelIds(available) }
    if (choosingDefault) {
        ProviderModelPicker("选择默认模型", registeredModels, draft.model.trim(), close = { choosingDefault = false }) { model ->
            draft = draft.copy(model = model)
            choosingDefault = false
        }
    }
    val validEndpoint = apiEndpoint(draft.endpoint) != null
    ReportProviderDraftDirty(
        draft != profile || key != initialKey || rememberKey != initiallyRemembered ||
            available != profile.models.joinToString("\n"),
        reportDirty,
    )

    fun loadModels() {
        val selectedProfile = draft
        val startedWithKey = key
        fetching = true
        fetchStatus = null
        scope.launch {
            try {
                val models = fetchAvailableModels(selectedProfile, startedWithKey, requestMode)
                val defaultModel = draft.model.trim()
                val configured = catalogModelIds(available)
                val catalog = if (defaultModel.isNotEmpty() && defaultModel !in configured) configured + defaultModel else configured
                val refreshed = refreshModelCatalog(catalog, draft.discoveredModels, models, draft.pinnedModels + presetModels + defaultModel)
                available = refreshed.models.joinToString("\n")
                draft = draft.copy(model = draft.model.ifBlank { models.first().trim() }, discoveredModels = refreshed.discovered)
                fetchStatus = if (refreshed.removedCount == 0) {
                    "连接成功，获取到 ${models.size} 个模型。"
                } else {
                    "获取到 ${models.size} 个模型，清理了 ${refreshed.removedCount} 个本次未返回的目录项。"
                }
                fetchFailed = false
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Exception) {
                fetchStatus = "未能获取模型目录，可手动填写模型 ID。" + error.message.orEmpty()
                fetchFailed = true
            } finally {
                fetching = false
            }
        }
    }

    Column(Modifier.widthIn(max = 600.dp).fillMaxSize()) {
        Column(
            Modifier.weight(1f).fillMaxWidth().settingsVerticalScroll().padding(bottom = 8.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            PreferenceGroup("连接") {
                OutlinedTextField(
                    draft.name, { draft = draft.copy(name = it) },
                    modifier = Modifier.fillMaxWidth(), label = { Text("名称") }, singleLine = true,
                )
                val invalidEndpoint = draft.endpoint.isNotBlank() && !validEndpoint
                OutlinedTextField(
                    draft.endpoint, {
                        if (!sameProviderOrigin(draft.endpoint, it)) {
                            keyCleared = keyCleared || key.isNotBlank()
                            key = ""
                            keyVisible = false
                            rememberKey = false
                        }
                        draft = draft.copy(endpoint = it)
                        fetchStatus = null
                    },
                    enabled = !fetching,
                    modifier = Modifier.fillMaxWidth(), label = { Text("API 根地址") }, singleLine = true,
                    isError = invalidEndpoint,
                    supportingText = if (invalidEndpoint) {
                        { Text("请输入 HTTPS 或局域网 HTTP API 根地址。") }
                    } else null,
                )
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    ProviderProtocol.entries.filterNot { it == ProviderProtocol.CODEX }.forEach { protocol ->
                        FilterChip(
                            selected = draft.protocol == protocol,
                            onClick = {
                                if (draft.protocol != protocol) {
                                    draft = draft.copy(protocol = protocol)
                                    fetchStatus = null
                                }
                            },
                            enabled = !fetching,
                            label = { Text(protocol.label) },
                        )
                    }
                }
                OutlinedTextField(
                    key, {
                        key = it
                        keyCleared = false
                        if (key.isBlank()) {
                            keyVisible = false
                            rememberKey = false
                        }
                        fetchStatus = null
                    },
                    enabled = !fetching,
                    modifier = Modifier.fillMaxWidth(), label = { Text("API Key") }, singleLine = true,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
                    visualTransformation = if (keyVisible) VisualTransformation.None else PasswordVisualTransformation(),
                    supportingText = if (keyCleared) {
                        { Text("地址已更改，旧 API Key 已清除。") }
                    } else null,
                    trailingIcon = if (key.isNotBlank()) {
                        {
                            TextButton(
                                modifier = Modifier.semantics {
                                    contentDescription = if (keyVisible) "隐藏 API Key" else "显示 API Key"
                                },
                                onClick = { keyVisible = !keyVisible },
                            ) { Text(if (keyVisible) "隐藏" else "显示") }
                        }
                    } else null,
                )
                val canRememberKey = key.isNotBlank() && !fetching
                Row(
                    Modifier.fillMaxWidth().heightIn(min = 48.dp)
                        .toggleable(rememberKey, enabled = canRememberKey, role = Role.Checkbox) { rememberKey = it }
                        .padding(vertical = 4.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    Checkbox(checked = rememberKey, onCheckedChange = null, enabled = canRememberKey)
                    Column(Modifier.weight(1f)) {
                        Text("记住 API Key")
                        Text("启用后会以明文写入本机 SQLite。", style = MaterialTheme.typography.bodySmall)
                    }
                }
            }
            HorizontalDivider()
            PreferenceGroup("模型") {
                OutlinedButton(onClick = ::loadModels, enabled = validEndpoint && !fetching) {
                    Text(if (fetching) "连接中…" else "测试连接并刷新目录")
                }
                fetchStatus?.let {
                    Text(
                        it,
                        Modifier.semantics { liveRegion = LiveRegionMode.Polite },
                        style = MaterialTheme.typography.bodyMedium,
                        color = if (fetchFailed) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                OutlinedTextField(
                    draft.model, { draft = draft.copy(model = it) },
                    modifier = Modifier.fillMaxWidth(), label = { Text("默认模型 ID") }, singleLine = true,
                )
                TextButton(onClick = { choosingDefault = true }, enabled = !fetching && registeredModels.isNotEmpty()) {
                    Text("从目录选择默认模型")
                }
                OutlinedTextField(
                    available, {
                        draft = draft.copy(discoveredModels = draft.discoveredModels.intersect(catalogModelIds(it).toSet()))
                        available = it
                    },
                    modifier = Modifier.fillMaxWidth(), label = { Text("模型目录，每行一个 ID") },
                    minLines = 2, maxLines = 4, enabled = !fetching,
                )
            }
        }
        HorizontalDivider()
        Button(
            modifier = Modifier.align(Alignment.End).padding(top = 8.dp),
            enabled = !fetching && draft.name.isNotBlank() && validEndpoint && draft.model.isNotBlank(),
            onClick = {
                save(
                    draft.copy(
                        name = draft.name.trim(),
                        endpoint = draft.endpoint.trim(),
                        model = draft.model.trim(),
                        models = (listOf(draft.model.trim()) + registeredModels).distinct(),
                    ).withValidModelPins(),
                    key.trim(),
                    rememberKey,
                )
            },
        ) { Text("保存") }
    }
}

@Composable
private fun ReportProviderDraftDirty(dirty: Boolean, report: (Boolean) -> Unit) {
    val currentReport by rememberUpdatedState(report)
    SideEffect { currentReport(dirty) }
    DisposableEffect(Unit) {
        onDispose { currentReport(false) }
    }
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
                Modifier.weight(1f).fillMaxWidth().settingsVerticalScroll(),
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
                if (supportsDesktopScale) {
                    PreferenceGroup("桌面显示") {
                        SettingsChoiceField(
                            "HiDPI 缩放覆盖", desktopScaleLabel(draft.desktopScale), desktopScaleChoices, ::desktopScaleLabel,
                            isSelected = { it == draft.desktopScale },
                        ) { update(draft.copy(desktopScale = it)) }
                        Text("96 DPI 对应 100%。保存后立即应用。", style = MaterialTheme.typography.bodySmall)
                    }
                    HorizontalDivider()
                }
                PreferenceGroup("消息显示") {
                    SettingsChoiceField("聊天字号", "${draft.chatFontSize}", chatFontSizes.toList(),
                        { if (it == DEFAULT_CHAT_FONT_SIZE) "$it（默认）" else "$it" },
                        isSelected = { it == draft.chatFontSize }) { update(draft.copy(chatFontSize = it)) }
                    SettingsChoiceField(
                        "代码块长行显示", draft.codeWrapMode.label, CodeWrapMode.entries, { it.label },
                        isSelected = { it == draft.codeWrapMode },
                    ) { update(draft.copy(codeWrapMode = it)) }
                    PreferenceToggle("显示代码块行号", draft.showCodeLineNumbers) {
                        update(draft.copy(showCodeLineNumbers = it))
                    }
                    PreferenceToggle("默认折叠长代码块", draft.collapseLongCode) {
                        update(draft.copy(collapseLongCode = it))
                    }
                    PreferenceToggle("渲染我发送的 Markdown", draft.renderUserMarkdown) {
                        update(draft.copy(renderUserMarkdown = it))
                    }
                    PreferenceToggle("发送后滚动到最新消息", draft.scrollToLatestOnSend) {
                        update(draft.copy(scrollToLatestOnSend = it))
                    }
                    Text("保存后，已有和新发送的消息都会按此设置显示。",
                        style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                HorizontalDivider()
                PreferenceGroup("聊天默认值") {
                    SettingsChoiceField("实体键盘发送快捷键", draft.sendShortcut.label, SendShortcut.entries,
                        { it.label }, isSelected = { it == draft.sendShortcut }) { update(draft.copy(sendShortcut = it)) }
                    Text(if (draft.sendShortcut == SendShortcut.ENTER) "Shift + Enter 换行。" else "Enter 换行。",
                        style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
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
            PreferenceActions(
                changed = draft != current,
                reset = { update(current) },
                save = { save(draft.copy(systemPrompt = draft.systemPrompt.trim())) },
            )
        }
    }
}

@Composable
private fun PreferenceActions(changed: Boolean, reset: () -> Unit, save: () -> Unit) {
    HorizontalDivider(Modifier.padding(top = 8.dp))
    Row(
        Modifier.fillMaxWidth().padding(top = 8.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.End),
    ) {
        if (changed) TextButton(onClick = reset) { Text("撤销修改") }
        Button(onClick = save, enabled = changed) { Text("保存") }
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
        leadingIcon = if (selected || icon != null) {
            {
                Row(
                    horizontalArrangement = Arrangement.spacedBy(4.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    if (selected) {
                        CompositionLocalProvider(LocalContentColor provides MaterialTheme.colorScheme.onPrimaryContainer) {
                            StudioGlyph(StudioIcon.CHECK, modifier = Modifier.size(16.dp))
                        }
                    }
                    icon?.invoke()
                }
            }
        } else null,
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


private val desktopScaleChoices = listOf(0, 75, 100, 125, 150, 175, 200, 225, 250)
private fun desktopScaleLabel(scale: Int) = if (scale == 0) "跟随系统" else "$scale%"

@Composable
internal fun ModelRequestSettings(
    current: ModelRequestMode,
    draft: ModelRequestMode,
    update: (ModelRequestMode) -> Unit,
    save: (ModelRequestMode) -> Unit,
) {
    val colors = MaterialTheme.colorScheme
    val type = MaterialTheme.typography
    if (!nodeRequestsAvailable) {
        Column(
            Modifier.fillMaxWidth().settingsVerticalScroll(),
            verticalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            Text(ModelRequestMode.NATIVE.label, style = type.titleMedium)
            Text("iOS 和 Android 使用原生请求。Node.js 请求适用于 Windows 和 Linux。", style = type.bodyMedium)
        }
        return
    }
    var checking by remember { mutableStateOf(false) }
    var status by remember { mutableStateOf<String?>(null) }
    var checkFailed by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    Column(Modifier.fillMaxSize()) {
        Column(
            Modifier.weight(1f).fillMaxWidth().settingsVerticalScroll(),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Text("当前生效 · ${current.label}", style = type.bodyMedium, color = colors.onSurfaceVariant)
            Column(Modifier.fillMaxWidth().selectableGroup(), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                ModelRequestMode.entries.forEach { choice ->
                    val native = choice == ModelRequestMode.NATIVE
                    val selected = draft == choice
                    val top = if (native) 20.dp else 6.dp
                    val bottom = if (native) 6.dp else 20.dp
                    Surface(
                        modifier = Modifier.fillMaxWidth(),
                        shape = RoundedCornerShape(topStart = top, topEnd = top, bottomStart = bottom, bottomEnd = bottom),
                        color = if (selected) colors.primaryContainer else colors.surfaceContainer,
                        contentColor = if (selected) colors.onPrimaryContainer else colors.onSurface,
                    ) {
                        Row(
                            Modifier.fillMaxWidth().heightIn(min = 64.dp)
                                .selectable(selected, role = Role.RadioButton, onClick = { update(choice) })
                                .padding(horizontal = 14.dp, vertical = 10.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(12.dp),
                        ) {
                            RadioButton(selected = selected, onClick = null)
                            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                                FlowRow(
                                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                                    itemVerticalAlignment = Alignment.CenterVertically,
                                ) {
                                    Text(choice.label, style = type.titleMedium)
                                    if (selected && choice != current) {
                                        Text("待保存", style = type.labelMedium, color = colors.primary)
                                    }
                                }
                                Text(
                                    if (native) "使用应用内的 Ktor 客户端连接供应商。"
                                    else "每次请求启动独立进程。需要 PATH 中的 Node.js 22 或更新版本。",
                                    style = type.bodyMedium,
                                    color = if (selected) colors.onPrimaryContainer else colors.onSurfaceVariant,
                                )
                            }
                        }
                    }
                }
            }
            OutlinedButton(
                enabled = !checking,
                onClick = {
                    checking = true
                    status = null
                    scope.launch {
                        try {
                            val version = nodeRuntimeVersion()
                            status = "检测到 Node.js $version"
                            checkFailed = false
                        } catch (cancelled: CancellationException) {
                            throw cancelled
                        } catch (error: Exception) {
                            status = error.message ?: "无法启动 Node.js。"
                            checkFailed = true
                        } finally {
                            checking = false
                        }
                    }
                },
            ) { Text(if (checking) "检测中…" else "检测 Node.js") }
            status?.let {
                Text(
                    it,
                    Modifier.semantics { liveRegion = LiveRegionMode.Polite },
                    color = if (checkFailed) colors.error else colors.onSurfaceVariant,
                    style = type.bodyMedium,
                )
            }
            Text("Codex OAuth 始终由 Codex CLI 处理。", style = type.bodySmall, color = colors.onSurfaceVariant)
        }
        PreferenceActions(changed = draft != current, reset = { update(current) }, save = { save(draft) })
    }
}

@Composable
private fun ProviderPresetPicker(onClose: () -> Unit, select: (ProviderPreset) -> Unit) {
    var query by remember { mutableStateOf("") }
    val list = rememberLazyListState()
    val search = query.trim()
    val presets = ProviderPreset.entries.filter {
        (it != ProviderPreset.CODEX || codexAvailable) &&
            (it.title.contains(search, true) || it.endpoint.contains(search, true) || it.suggestedModel.contains(search, true))
    }
    AlertDialog(
        onDismissRequest = onClose,
        title = { Text("添加供应商") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                SettingsSearchField(query, "搜索供应商、地址或模型", {
                    query = it
                    list.requestScrollToItem(0)
                }, Modifier.fillMaxWidth())
                LazyColumn(Modifier.fillMaxWidth().heightIn(max = 296.dp).settingsTouchScroll(list), state = list) {
                    if (presets.isEmpty()) item {
                        Text(
                            "没有匹配的供应商。",
                            Modifier.padding(12.dp),
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    items(presets, key = { it.name }) { preset ->
                        DropdownMenuItem(
                            text = {
                                Column {
                                    Text(preset.title, style = MaterialTheme.typography.titleSmall)
                                    if (preset == ProviderPreset.CODEX) Text("使用 ChatGPT 登录", style = MaterialTheme.typography.bodySmall)
                                    else if (preset == ProviderPreset.CUSTOM) {
                                        Text("填写自有 API 根地址", style = MaterialTheme.typography.bodySmall)
                                    }
                                    else if (preset.endpoint.isNotEmpty()) {
                                        Text(preset.endpoint, style = MaterialTheme.typography.bodySmall,
                                            maxLines = 1, overflow = TextOverflow.Ellipsis)
                                    }
                                }
                            },
                            onClick = { select(preset) },
                        )
                    }
                }
            }
        },
        confirmButton = { TextButton(onClick = onClose) { Text("取消") } },
    )
}

@Composable
internal fun CodexProviderEditor(
    profile: ProviderProfile,
    reportDirty: (Boolean) -> Unit = {},
    save: (ProviderProfile) -> Unit,
) {
    if (!codexAvailable) {
        Text("Codex 登录和聊天在 Windows、Linux 桌面端可用。")
        return
    }
    val scope = rememberCoroutineScope()
    val uriHandler = LocalUriHandler.current
    var account by remember { mutableStateOf<CodexAccount?>(null) }
    var checkingAccount by remember { mutableStateOf(true) }
    var models by remember { mutableStateOf(profile.models) }
    var model by remember { mutableStateOf(profile.model) }
    var status by remember { mutableStateOf<String?>(null) }
    var job by remember { mutableStateOf<Job?>(null) }
    var authUrl by remember { mutableStateOf<String?>(null) }
    ReportProviderDraftDirty(model != profile.model || models != profile.models, reportDirty)

    suspend fun loadModels() {
        models = codexModels()
        if (model !in models) model = DEFAULT_OPENAI_MODEL.takeIf { it in models } ?: models.firstOrNull().orEmpty()
    }

    fun openAuthorization(url: String) {
        status = runCatching { uriHandler.openUri(url) }.exceptionOrNull()?.let {
            "无法打开系统浏览器。请重试或取消登录。"
        }
    }

    fun runAction(action: suspend () -> Unit) {
        status = null
        job = scope.launch {
            try {
                action()
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Exception) {
                status = error.message ?: "Codex 操作失败。"
            } finally {
                authUrl = null
                job = null
            }
        }
    }

    LaunchedEffect(Unit) {
        runAction {
            try {
                account = codexAccount()
                if (account != null && (model.isBlank() || model !in models)) loadModels()
            } finally {
                checkingAccount = false
            }
        }
    }
    Column(Modifier.widthIn(max = 600.dp).fillMaxSize()) {
        Column(
            Modifier.weight(1f).fillMaxWidth().settingsVerticalScroll(),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            val signedIn = account
            Surface(color = MaterialTheme.colorScheme.surfaceContainerHigh, shape = MaterialTheme.shapes.large) {
                Column(Modifier.fillMaxWidth().padding(16.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text(
                        when {
                            checkingAccount -> "正在检查 Codex 登录状态…"
                            signedIn == null -> "使用 ChatGPT 登录"
                            else -> signedIn.email ?: "已连接 ChatGPT"
                        },
                        Modifier.semantics { liveRegion = LiveRegionMode.Polite },
                        style = MaterialTheme.typography.titleMedium,
                    )
                    if (!checkingAccount && signedIn == null) {
                        Text(
                            "安装官方 Codex CLI 并将其加入 PATH。登录会在系统浏览器中完成。",
                            style = MaterialTheme.typography.bodySmall,
                        )
                        Button(enabled = job == null, onClick = {
                            runAction {
                                account = loginToCodex {
                                    authUrl = it
                                    openAuthorization(it)
                                }
                                status = null
                                loadModels()
                            }
                        }) { Text("登录 ChatGPT") }
                    } else if (!checkingAccount && signedIn != null) {
                        Text(
                            signedIn.plan?.let { "ChatGPT $it" } ?: "Codex OAuth",
                            style = MaterialTheme.typography.bodySmall,
                        )
                        TextButton(enabled = job == null, onClick = {
                            runAction {
                                logoutFromCodex()
                                account = null
                            }
                        }) { Text("退出登录") }
                    }
                    authUrl?.let { url ->
                        Text("正在等待浏览器完成授权。", style = MaterialTheme.typography.bodySmall)
                        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            TextButton(onClick = { openAuthorization(url) }) { Text("重新打开浏览器") }
                            TextButton(onClick = { job?.cancel() }) { Text("取消登录") }
                        }
                    }
                }
            }
            if (job != null) LinearProgressIndicator(Modifier.fillMaxWidth())
            status?.let {
                Text(it, Modifier.semantics { liveRegion = LiveRegionMode.Polite }, color = MaterialTheme.colorScheme.error)
            }
            if (!checkingAccount && signedIn != null) {
                SettingsChoiceField(
                    "默认模型", model.ifBlank { "请选择模型" }, models, { it },
                    enabled = job == null, isSelected = { it == model },
                ) { model = it }
                OutlinedButton(enabled = job == null, onClick = { runAction { loadModels() } }) { Text("刷新可用模型") }
            }
        }
        HorizontalDivider()
        Button(
            modifier = Modifier.align(Alignment.End).padding(top = 8.dp),
            enabled = !checkingAccount && account != null && model.isNotBlank() && model in models && job == null,
            onClick = { save(profile.copy(model = model, models = models).withValidModelPins()) },
        ) { Text("保存并使用") }
    }
}
