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

@Composable
internal fun ConversationMarkdownExportDialog(
    snapshot: SavedConversation,
    close: () -> Unit,
    export: (Boolean) -> Unit,
) {
    var embedImages by remember(snapshot) { mutableStateOf(true) }
    val imageCount = remember(snapshot) { snapshot.messages.sumOf { it.images.size } }
    AlertDialog(
        onDismissRequest = close,
        title = { Text("导出对话 Markdown") },
        text = {
            Column(Modifier.selectableGroup(), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text("这段对话包含 $imageCount 张图片。")
                for (embed in listOf(true, false)) {
                    Row(
                        Modifier.fillMaxWidth().heightIn(min = 48.dp).selectable(
                            selected = embedImages == embed, role = Role.RadioButton,
                            onClick = { embedImages = embed },
                        ),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        RadioButton(selected = embedImages == embed, onClick = null, modifier = Modifier.padding(12.dp))
                        Column(Modifier.weight(1f)) {
                            Text(if (embed) "嵌入图片" else "仅保留文件名", style = MaterialTheme.typography.bodyLarge)
                            Text(
                                if (embed) "将原图数据写入同一个 Markdown 文件" else "将附件名写入消息，文件更小",
                                style = MaterialTheme.typography.bodySmall,
                            )
                        }
                    }
                }
            }
        },
        confirmButton = { TextButton(onClick = { export(embedImages) }) { Text("保存") } },
        dismissButton = { TextButton(onClick = close) { Text("取消") } },
    )
}
