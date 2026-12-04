package studio.kherry

import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.layout.boundsInWindow
import androidx.compose.ui.layout.onGloballyPositioned
import io.github.vinceglb.filekit.PlatformFile
import studio.kherry.windows.currentWin32Window
import studio.kherry.windows.registerWin32FileDropTarget

@Composable
internal actual fun Modifier.chatImageDropTarget(
    enabled: Boolean,
    onHint: (ChatImageDropHint?) -> Unit,
    onFiles: (List<PlatformFile>) -> Boolean,
): Modifier {
    val bounds = remember { mutableStateOf(Rect.Zero) }
    val receive = rememberUpdatedState(onFiles)
    val hint = rememberUpdatedState(onHint)
    val window = currentWin32Window()
    DisposableEffect(enabled, window) {
        if (!enabled) return@DisposableEffect onDispose {}
        val registration = registerWin32FileDropTarget(window) { position, paths ->
            if (!bounds.value.contains(position)) {
                false
            } else {
                hint.value(null)
                receive.value(paths.map(::PlatformFile))
            }
        }
        onDispose { registration.close() }
    }
    return onGloballyPositioned { bounds.value = it.boundsInWindow() }
}
