package studio.kherry

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlin.uuid.Uuid

@Serializable
internal data class ChatPreset(
    val prompt: String = "",
    val providerId: Int? = null,
    val model: String = "",
    val temperature: Double? = null,
    val contextMessages: Int? = null,
)

private val presetsJson = Json { ignoreUnknownKeys = true }

internal fun LibraryItem.readChatPreset(): ChatPreset? =
    runCatching { presetsJson.decodeFromString<ChatPreset>(body) }.getOrNull()

@Composable
internal fun ChatPresetsDialog(
    items: List<LibraryItem>,
    providers: List<ProviderProfile>,
    activePresetId: String?,
    select: (String?) -> Unit,
    save: (LibraryItem) -> Unit,
    delete: (LibraryItem) -> Unit,
    close: () -> Unit,
) {
    var editing by remember { mutableStateOf<LibraryItem?>(null) }
    var deleting by remember { mutableStateOf<LibraryItem?>(null) }
    val editor = editing
    val removal = deleting

    if (removal != null) {
        ConfirmAction("删除预设「${removal.title}」？", "删除", { deleting = null }) {
            delete(removal)
            deleting = null
        }
        return
    }
    if (editor != null) {
        var title by remember(editor.id) { mutableStateOf(editor.title) }
        var preset by remember(editor.id) { mutableStateOf(editor.readChatPreset() ?: ChatPreset()) }
        var temperature by remember(editor.id) { mutableStateOf(preset.temperature?.toString().orEmpty()) }
        var context by remember(editor.id) { mutableStateOf(preset.contextMessages?.toString().orEmpty()) }
        val numericTemperature = temperature.toDoubleOrNull()?.takeIf { it in 0.0..1.0 }
        val numericContext = context.toIntOrNull()?.takeIf { it in 2..1000 }
        val selectedProvider = providers.firstOrNull { it.id == preset.providerId }
        AlertDialog(
            onDismissRequest = { editing = null },
            title = { Text("编辑对话预设") },
            text = {
                Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState())) {
                    OutlinedTextField(title, { title = it }, Modifier.fillMaxWidth(), label = { Text("名称") }, singleLine = true)
                    OutlinedTextField(preset.prompt, { preset = preset.copy(prompt = it) }, Modifier.fillMaxWidth(),
                        label = { Text("系统提示词") }, minLines = 3, maxLines = 7)
                    Text("供应商", Modifier.padding(top = 8.dp))
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        FilterChip(selected = preset.providerId == null, onClick = {
                            preset = preset.copy(providerId = null, model = "")
                        }, label = { Text("跟随当前") })
                        providers.forEach { provider ->
                            FilterChip(selected = preset.providerId == provider.id, onClick = {
                                preset = preset.copy(providerId = provider.id, model = provider.model)
                            }, label = { Text(provider.name) })
                        }
                    }
                    if (selectedProvider != null) {
                        OutlinedTextField(preset.model, { preset = preset.copy(model = it) }, Modifier.fillMaxWidth(),
                            label = { Text("模型 ID") }, singleLine = true)
                    }
                    OutlinedTextField(temperature, { temperature = it }, Modifier.fillMaxWidth(),
                        label = { Text("温度（0–1，可留空）") }, singleLine = true,
                        isError = temperature.isNotBlank() && numericTemperature == null)
                    OutlinedTextField(context, { context = it }, Modifier.fillMaxWidth(),
                        label = { Text("上下文消息数（2–1000，可留空）") }, singleLine = true,
                        isError = context.isNotBlank() && numericContext == null)
                }
            },
            confirmButton = {
                TextButton(enabled = title.isNotBlank() && (temperature.isBlank() || numericTemperature != null) &&
                    (context.isBlank() || numericContext != null), onClick = {
                    val savedPreset = preset.copy(prompt = preset.prompt.trim(), model = preset.model.trim(),
                        temperature = numericTemperature, contextMessages = numericContext)
                    save(editor.copy(title = title.trim(), body = presetsJson.encodeToString(savedPreset)))
                    editing = null
                }) { Text("保存") }
            },
            dismissButton = { TextButton(onClick = { editing = null }) { Text("取消") } },
        )
    } else {
        AlertDialog(
            onDismissRequest = close,
            title = { Text("对话预设") },
            text = {
                Column(
                    Modifier.fillMaxWidth().verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    if (items.isEmpty()) {
                        Text("暂无预设", style = MaterialTheme.typography.titleMedium)
                        Text("保存常用的提示词、模型和对话参数。")
                    }
                    Button(onClick = {
                        editing = LibraryItem(Uuid.random().toString(), LibraryKind.CHAT_PRESET, "", "")
                    }) { Text("新建预设") }
                    if (activePresetId != null) TextButton(onClick = { select(null); close() }) { Text("清除此对话的预设") }
                    items.forEach { item ->
                        Text(item.title, style = MaterialTheme.typography.titleSmall)
                        FlowRow {
                            TextButton(onClick = { select(item.id); close() }) {
                                Text(if (activePresetId == item.id) "当前预设" else "应用到当前对话")
                            }
                            TextButton(onClick = { editing = item }) { Text("编辑") }
                            TextButton(onClick = { deleting = item }) { Text("删除") }
                        }
                        HorizontalDivider()
                    }
                }
            },
            confirmButton = { TextButton(onClick = close) { Text("完成") } },
        )
    }
}
