package studio.kherry

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp

@Composable
internal fun ProviderSettings(
    profiles: List<ProviderProfile>,
    selectedId: Int,
    sessionKeys: Map<Int, String>,
    select: (Int) -> Unit,
    save: (ProviderProfile, String) -> Unit,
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
            close = { editing = null },
            save = { profile, key ->
                save(profile, key)
                editing = null
            },
        )
        else -> AlertDialog(
            onDismissRequest = close,
            title = { Text("模型供应商") },
            text = {
                Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Box {
                        OutlinedButton(onClick = { createMenu = true }) { Text("添加供应商") }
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
                    LazyColumn(Modifier.heightIn(max = 340.dp)) {
                        items(profiles, key = { it.id }) { profile ->
                            Row(
                                Modifier.fillMaxWidth(),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                RadioButton(selected = profile.id == selectedId, onClick = { select(profile.id) })
                                Column(Modifier.weight(1f)) {
                                    Text(profile.name, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                    Text(
                                        profile.model,
                                        style = MaterialTheme.typography.bodySmall,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                }
                                TextButton(onClick = { editing = profile }) { Text("编辑") }
                                if (profiles.size > 1) {
                                    TextButton(onClick = { deleting = profile }) { Text("删除") }
                                }
                            }
                        }
                    }
                }
            },
            confirmButton = { TextButton(onClick = close) { Text("完成") } },
        )
    }
}

@Composable
private fun ProviderEditor(
    profile: ProviderProfile,
    initialKey: String,
    save: (ProviderProfile, String) -> Unit,
    close: () -> Unit,
) {
    var draft by remember { mutableStateOf(profile) }
    var key by remember { mutableStateOf(initialKey) }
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
                    draft.endpoint, { draft = draft.copy(endpoint = it) },
                    modifier = Modifier.fillMaxWidth(), label = { Text("HTTPS API 根地址") }, singleLine = true,
                    isError = draft.endpoint.isNotBlank() && !validEndpoint,
                )
                OutlinedTextField(
                    draft.model, { draft = draft.copy(model = it) },
                    modifier = Modifier.fillMaxWidth(), label = { Text("模型 ID") }, singleLine = true,
                )
                OutlinedTextField(
                    key, { key = it },
                    modifier = Modifier.fillMaxWidth(), label = { Text("API Key") }, singleLine = true,
                    visualTransformation = PasswordVisualTransformation(),
                    supportingText = { Text("密钥仅在当前应用会话中保留。") },
                )
            }
        },
        confirmButton = {
            TextButton(
                enabled = draft.name.isNotBlank() && validEndpoint && draft.model.isNotBlank(),
                onClick = {
                    save(
                        draft.copy(name = draft.name.trim(), endpoint = draft.endpoint.trim(), model = draft.model.trim()),
                        key.trim(),
                    )
                },
            ) { Text("保存") }
        },
        dismissButton = { TextButton(onClick = close) { Text("取消") } },
    )
}
