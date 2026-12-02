package studio.kherry

import androidx.compose.foundation.draganddrop.dragAndDropTarget
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.Modifier
import androidx.compose.ui.draganddrop.DragAndDropEvent
import androidx.compose.ui.draganddrop.DragAndDropTarget
import androidx.compose.ui.draganddrop.DragAndDropTransferAction
import androidx.compose.ui.draganddrop.awtTransferable
import io.github.vinceglb.filekit.PlatformFile
import java.awt.datatransfer.DataFlavor
import java.awt.datatransfer.Transferable
import java.io.File

internal fun droppedLocalFiles(transferable: Transferable): List<PlatformFile>? {
    if (!transferable.isDataFlavorSupported(DataFlavor.javaFileListFlavor)) return null
    val files = transferable.getTransferData(DataFlavor.javaFileListFlavor) as? List<*> ?: return null
    if (files.isEmpty()) return null
    return files.map { file ->
        val local = file as? File ?: return null
        if (!local.isAbsolute) return null
        PlatformFile(local)
    }
}

@OptIn(ExperimentalComposeUiApi::class)
@Composable
internal actual fun Modifier.chatImageDropTarget(
    enabled: Boolean,
    onHint: (ChatImageDropHint?) -> Unit,
    onFiles: (List<PlatformFile>) -> Boolean,
): Modifier {
    val accept by rememberUpdatedState(enabled)
    val hint by rememberUpdatedState(onHint)
    val drop by rememberUpdatedState(onFiles)
    val target = remember {
        object : DragAndDropTarget {
            private fun showHint(event: DragAndDropEvent) {
                hint(when {
                    !accept -> null
                    event.action == DragAndDropTransferAction.Copy -> ChatImageDropHint.COPY
                    else -> ChatImageDropHint.NEEDS_COPY
                })
            }

            override fun onEntered(event: DragAndDropEvent) = showHint(event)
            override fun onMoved(event: DragAndDropEvent) = showHint(event)
            override fun onChanged(event: DragAndDropEvent) = showHint(event)
            override fun onExited(event: DragAndDropEvent) = hint(null)
            override fun onEnded(event: DragAndDropEvent) = hint(null)

            override fun onDrop(event: DragAndDropEvent): Boolean {
                hint(null)
                // Compose reports the negotiated action to the source. Never complete a move successfully.
                if (!accept || event.action != DragAndDropTransferAction.Copy) return false
                val files = runCatching { droppedLocalFiles(event.awtTransferable) }.getOrNull() ?: return false
                return drop(files)
            }
        }
    }
    return dragAndDropTarget(
        shouldStartDragAndDrop = { event ->
            accept && event.awtTransferable.isDataFlavorSupported(DataFlavor.javaFileListFlavor)
        },
        target = target,
    )
}
