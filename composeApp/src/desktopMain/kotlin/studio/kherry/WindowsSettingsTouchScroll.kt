package studio.kherry

import androidx.compose.foundation.MutatePriority
import androidx.compose.foundation.gestures.ScrollableState
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.awaitTouchSlopOrCancellation
import androidx.compose.foundation.gestures.verticalDrag
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.pointer.PointerType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.positionChange
import java.awt.event.MouseEvent
import kotlin.math.abs
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch

private val windows = System.getProperty("os.name").startsWith("Windows", ignoreCase = true)

private val touchOrigin by lazy {
    // OpenJDK sets this only on the promoted press and release, so classify the gesture at down.
    runCatching {
        MouseEvent::class.java.getDeclaredField("causedByTouchEvent").takeIf { it.trySetAccessible() }
    }.getOrNull()
}

internal actual fun Modifier.settingsTouchScroll(state: ScrollableState): Modifier =
    if (windows) promotedTouchDragScroll(state) else this

internal fun Modifier.promotedTouchDragScroll(state: ScrollableState): Modifier = pointerInput(state) {
    coroutineScope {
        awaitEachGesture {
            val down = awaitFirstDown(requireUnconsumed = false)
            val nativeDown = currentEvent.nativeEvent as? MouseEvent
            if (down.type != PointerType.Mouse || nativeDown?.id != MouseEvent.MOUSE_PRESSED ||
                nativeDown.button != MouseEvent.BUTTON1 ||
                runCatching { touchOrigin?.getBoolean(nativeDown) }.getOrNull() != true ||
                !(state.canScrollBackward || state.canScrollForward)
            ) return@awaitEachGesture

            var initialDelta = 0f
            var horizontal = false
            // This detector uses touch slop even though the promoted press is a Mouse pointer.
            val start = awaitTouchSlopOrCancellation(down.id) { change, overSlop ->
                horizontal = horizontal || abs(overSlop.x) >= abs(overSlop.y)
                if (!horizontal) {
                    initialDelta = -overSlop.y
                    change.consume()
                }
            } ?: return@awaitEachGesture

            val deltas = Channel<Float>(Channel.UNLIMITED)
            val scroll = launch(start = CoroutineStart.UNDISPATCHED) {
                state.scroll(MutatePriority.UserInput) {
                    scrollBy(initialDelta)
                    for (delta in deltas) scrollBy(delta)
                }
            }
            scroll.invokeOnCompletion { deltas.cancel() }
            try {
                verticalDrag(start.id) { change ->
                    if (deltas.trySend(-change.positionChange().y).isSuccess) change.consume()
                }
            } finally {
                deltas.close()
            }
        }
    }
}
