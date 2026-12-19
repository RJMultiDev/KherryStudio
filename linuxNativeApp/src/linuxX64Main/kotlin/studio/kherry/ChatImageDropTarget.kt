package studio.kherry

import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import io.github.vinceglb.filekit.PlatformFile

@Composable
internal actual fun Modifier.chatImageDropTarget(
    enabled: Boolean,
    onHint: (ChatImageDropHint?) -> Unit,
    onFiles: (List<PlatformFile>) -> Boolean,
): Modifier = this
