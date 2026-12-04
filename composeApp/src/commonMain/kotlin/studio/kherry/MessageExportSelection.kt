package studio.kherry

import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp

internal fun Message.canExportSelection(streaming: Message?): Boolean =
    this !== streaming && (role == "user" || role == "assistant") && (content.isNotBlank() || images.isNotEmpty())

internal fun selectedMessageIndices(messages: List<Message>, selection: Map<Int, Message>, streaming: Message? = null): List<Int> =
    selection.mapNotNull { (index, selected) ->
        if (!selected.canExportSelection(streaming)) return@mapNotNull null
        if (messages.getOrNull(index) === selected) index
        else messages.indexOfFirst { it === selected }.takeIf { it >= 0 }
    }.distinct().sorted()


@Composable
internal fun MessageSelectionFrame(
    modifier: Modifier,
    selecting: Boolean,
    count: Int,
    exporting: Boolean,
    selectAll: () -> Unit,
    cancel: () -> Unit,
    export: () -> Unit,
    content: @Composable BoxScope.() -> Unit,
) {
    Column(modifier) {
        if (selecting) {
            Surface(color = MaterialTheme.colorScheme.surfaceContainerHigh, shape = MaterialTheme.shapes.medium) {
                FlowRow(
                    Modifier.fillMaxWidth().padding(horizontal = 8.dp),
                    horizontalArrangement = Arrangement.spacedBy(4.dp),
                    itemVerticalAlignment = Alignment.CenterVertically,
                ) {
                    Text("已选 $count 条", Modifier.padding(horizontal = 8.dp), style = MaterialTheme.typography.titleSmall)
                    TextButton(enabled = !exporting, onClick = selectAll) { Text("全选") }
                    TextButton(enabled = !exporting, onClick = cancel) { Text("取消") }
                    FilledTonalButton(enabled = !exporting && count > 0, onClick = export) { Text("导出所选消息") }
                }
            }
        }
        Box(Modifier.weight(1f).fillMaxWidth(), content = content)
    }
}
