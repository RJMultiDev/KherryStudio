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
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.PasswordVisualTransformation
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
    select: (Int) -> Unit,
    edit: (ProviderProfile) -> Unit,
    delete: (Int) -> Unit,
) {
    var createMenu by remember { mutableStateOf(false) }
    var deleting by remember { mutableStateOf<ProviderProfile?>(null) }
    val removal = deleting

    Column(Modifier.fillMaxSize(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        FilledTonalButton(onClick = { createMenu = true }) {
            StudioGlyph(StudioIcon.ADD, modifier = Modifier.size(18.dp))
            Spacer(Modifier.width(8.dp))
            Text("添加供应商")
        }
        if (createMenu) {
            ProviderPresetPicker(onClose = { createMenu = false }) { preset ->
                createMenu = false
                edit(profiles.firstOrNull { preset == ProviderPreset.CODEX && it.protocol == ProviderProtocol.CODEX }
                    ?: preset.profile(nextWorkspaceId(profiles.map { it.id })))
            }
        }
        val colors = MaterialTheme.colorScheme
        val list = rememberLazyListState()
        LazyColumn(
            Modifier.weight(1f).settingsTouchScroll(list),
            state = list,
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
                            val supported = profile.supportedOnPlatform(codexAvailable)
                            Row(
                                Modifier.fillMaxWidth().selectable(selected, enabled = supported,
                                    role = Role.RadioButton, onClick = { select(profile.id) }),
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
                                    enabled = supported,
                                    contentPadding = PaddingValues(horizontal = 0.dp),
                                ) {
                                    Text(profile.model, Modifier.weight(1f, fill = false),
                                        maxLines = 1, overflow = TextOverflow.Ellipsis)
                                    Spacer(Modifier.width(4.dp))
                                    StudioGlyph(StudioIcon.DOWN, "选择模型", Modifier.size(14.dp))
                                }
                                DropdownMenu(expanded = modelsOpen, onDismissRequest = { modelsOpen = false }) {
                                    profile.modelIds().forEach { model ->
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
                                        edit(profile)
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
internal fun ProviderEditor(
    profile: ProviderProfile,
    requestMode: ModelRequestMode,
    initialKey: String,
    initiallyRemembered: Boolean,
    save: (ProviderProfile, String, Boolean) -> Unit,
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
    Column(Modifier.widthIn(max = 600.dp).fillMaxSize()) {
        Column(
            Modifier.weight(1f).fillMaxWidth().settingsVerticalScroll().padding(bottom = 8.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            OutlinedTextField(
                draft.name, { draft = draft.copy(name = it) },
                modifier = Modifier.fillMaxWidth(), label = { Text("名称") }, singleLine = true,
            )
            OutlinedTextField(
                draft.endpoint, {
                    if (!sameProviderOrigin(draft.endpoint, it)) {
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
                ProviderProtocol.entries.filterNot { it == ProviderProtocol.CODEX }.forEach { protocol ->
                    FilterChip(
                        selected = draft.protocol == protocol,
                        onClick = { draft = draft.copy(protocol = protocol) },
                        enabled = !fetching,
                        label = { Text(protocol.label) },
                    )
                }
            }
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
                draft.model, { draft = draft.copy(model = it) },
                modifier = Modifier.fillMaxWidth(), label = { Text("默认模型 ID") }, singleLine = true,
            )
            OutlinedTextField(
                available, { available = it },
                modifier = Modifier.fillMaxWidth(), label = { Text("可用模型，每行一个 ID") },
                minLines = 2, maxLines = 4, enabled = !fetching,
            )
        }
        HorizontalDivider()
        fetchStatus?.let { Text(it, Modifier.padding(top = 8.dp), style = MaterialTheme.typography.bodySmall) }
        Row(
            Modifier.fillMaxWidth().padding(top = 8.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            OutlinedButton(
                modifier = Modifier.weight(1f, fill = false),
                enabled = validEndpoint && !fetching,
                onClick = {
                    val selectedProfile = draft
                    val startedWithKey = key
                    fetching = true
                    fetchStatus = null
                    scope.launch {
                        try {
                            val models = fetchAvailableModels(selectedProfile, startedWithKey, requestMode)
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
        }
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
                if (canDetachWorkspaceWindow) {
                    PreferenceGroup("桌面显示") {
                        SettingsChoiceField(
                            "HiDPI 缩放覆盖", desktopScaleLabel(draft.desktopScale), desktopScaleChoices, ::desktopScaleLabel,
                        ) { update(draft.copy(desktopScale = it)) }
                        Text("96 DPI 对应 100%。保存后立即应用。", style = MaterialTheme.typography.bodySmall)
                    }
                    HorizontalDivider()
                }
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
    if (!canDetachWorkspaceWindow) {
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
    val presets = ProviderPreset.entries.filter {
        (it != ProviderPreset.CODEX || codexAvailable) &&
            (it.title.contains(query.trim(), true) || it.endpoint.contains(query.trim(), true))
    }
    AlertDialog(
        onDismissRequest = onClose,
        title = { Text("添加供应商") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(query, { query = it }, Modifier.fillMaxWidth(),
                    label = { Text("搜索供应商") }, singleLine = true)
                val list = rememberLazyListState()
                LazyColumn(Modifier.fillMaxWidth().height(296.dp).settingsTouchScroll(list), state = list) {
                    if (presets.isEmpty()) item { Text("没有匹配的供应商", Modifier.padding(12.dp)) }
                    items(presets, key = { it.name }) { preset ->
                        DropdownMenuItem(
                            text = {
                                Column {
                                    Text(preset.title, style = MaterialTheme.typography.titleSmall)
                                    if (preset == ProviderPreset.CODEX) Text("使用 ChatGPT 登录", style = MaterialTheme.typography.bodySmall)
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
internal fun CodexProviderEditor(profile: ProviderProfile, save: (ProviderProfile) -> Unit) {
    if (!codexAvailable) {
        Text("Codex 登录和聊天在 Windows、Linux 桌面端可用。")
        return
    }
    val scope = rememberCoroutineScope()
    val uriHandler = LocalUriHandler.current
    var account by remember { mutableStateOf<CodexAccount?>(null) }
    var models by remember { mutableStateOf(profile.models) }
    var model by remember { mutableStateOf(profile.model) }
    var status by remember { mutableStateOf<String?>(null) }
    var job by remember { mutableStateOf<Job?>(null) }
    var authUrl by remember { mutableStateOf<String?>(null) }
    suspend fun loadModels() {
        models = codexModels()
        if (model !in models) model = DEFAULT_OPENAI_MODEL.takeIf { it in models } ?: models.first()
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

    LaunchedEffect(Unit) { runAction { account = codexAccount() } }
    Column(Modifier.widthIn(max = 600.dp).fillMaxSize()) {
        Column(
            Modifier.weight(1f).fillMaxWidth().settingsVerticalScroll(),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            val signedIn = account
            Surface(color = MaterialTheme.colorScheme.surfaceContainerHigh, shape = MaterialTheme.shapes.large) {
                Column(Modifier.fillMaxWidth().padding(16.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text(if (signedIn == null) "使用 ChatGPT 登录" else signedIn.email ?: "已连接 ChatGPT",
                        style = MaterialTheme.typography.titleMedium)
                    Text(if (signedIn == null) "安装官方 Codex CLI 并将其加入 PATH。登录会在系统浏览器中完成。"
                        else signedIn.plan?.let { "ChatGPT $it" } ?: "Codex OAuth",
                        style = MaterialTheme.typography.bodySmall)
                    if (signedIn == null) {
                        Button(enabled = job == null, onClick = {
                            runAction {
                                account = loginToCodex {
                                    authUrl = it
                                    uriHandler.openUri(it)
                                }
                                loadModels()
                            }
                        }) { Text("登录 ChatGPT") }
                    } else {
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
                            TextButton(onClick = { uriHandler.openUri(url) }) { Text("重新打开浏览器") }
                            TextButton(onClick = { job?.cancel() }) { Text("取消登录") }
                        }
                    }
                }
            }
            if (job != null) LinearProgressIndicator(Modifier.fillMaxWidth())
            status?.let { Text(it, color = MaterialTheme.colorScheme.error) }
            if (signedIn != null) {
                SettingsChoiceField("默认模型", model, models, { it }, enabled = job == null) { model = it }
                OutlinedButton(enabled = job == null, onClick = { runAction { loadModels() } }) { Text("刷新可用模型") }
            }
        }
        HorizontalDivider()
        Button(
            modifier = Modifier.align(Alignment.End).padding(top = 8.dp),
            enabled = account != null && model.isNotBlank() && job == null,
            onClick = { save(profile.copy(model = model, models = models)) },
        ) { Text("保存并使用") }
    }
}
