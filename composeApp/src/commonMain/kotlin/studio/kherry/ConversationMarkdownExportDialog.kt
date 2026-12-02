package studio.kherry

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp

internal enum class ConversationMarkdownMode(val label: String, val detail: String, val extension: String) {
    EMBEDDED("嵌入图片", "将原图数据写入同一个 Markdown 文件", "md"),
    ZIP("Markdown 和图片（ZIP）", "解压后打开 conversation.md，原图位于 assets 文件夹", "zip"),
    FILENAMES("仅保留文件名", "将附件名写入消息，文件更小", "md"),
}

@Composable
internal fun ConversationMarkdownExportDialog(
    snapshot: SavedConversation,
    close: () -> Unit,
    export: (ConversationMarkdownMode) -> Unit,
) {
    var selected by remember(snapshot) { mutableStateOf(ConversationMarkdownMode.EMBEDDED) }
    val imageCount = remember(snapshot) { snapshot.messages.sumOf { it.images.size } }
    AlertDialog(
        onDismissRequest = close,
        title = { Text("导出对话 Markdown") },
        text = {
            Column(Modifier.selectableGroup(), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text("这段对话包含 $imageCount 张图片。")
                for (mode in ConversationMarkdownMode.entries) {
                    Row(
                        Modifier.fillMaxWidth().heightIn(min = 48.dp).selectable(
                            selected = selected == mode, role = Role.RadioButton,
                            onClick = { selected = mode },
                        ),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        RadioButton(selected = selected == mode, onClick = null, modifier = Modifier.padding(12.dp))
                        Column(Modifier.weight(1f)) {
                            Text(mode.label, style = MaterialTheme.typography.bodyLarge)
                            Text(
                                mode.detail,
                                style = MaterialTheme.typography.bodySmall,
                            )
                        }
                    }
                }
            }
        },
        confirmButton = { TextButton(onClick = { export(selected) }) { Text("保存") } },
        dismissButton = { TextButton(onClick = close) { Text("取消") } },
    )
}
