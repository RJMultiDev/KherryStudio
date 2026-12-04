package androidx.compose.ui.draganddrop

import androidx.compose.ui.geometry.Offset

actual class DragAndDropTransferData(
    val files: List<String> = emptyList(),
    val plainText: String? = null,
)

actual class DragAndDropEvent(
    internal val position: Offset,
    val transferData: DragAndDropTransferData,
)

internal actual val DragAndDropEvent.positionInRoot: Offset
    get() = position
