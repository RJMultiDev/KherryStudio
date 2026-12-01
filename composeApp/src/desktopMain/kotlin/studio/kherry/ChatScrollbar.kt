package studio.kherry

import androidx.compose.foundation.VerticalScrollbar
import androidx.compose.foundation.interaction.DragInteraction
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.PressInteraction
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.rememberScrollbarAdapter
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Modifier

@Composable
internal actual fun ChatScrollbar(state: LazyListState, modifier: Modifier, onUserScroll: (Boolean) -> Unit) {
    val source = remember { MutableInteractionSource() }
    val callback = rememberUpdatedState(onUserScroll)
    LaunchedEffect(source) {
        source.interactions.collect { interaction ->
            when (interaction) {
                is DragInteraction.Start, is PressInteraction.Press -> callback.value(true)
                is DragInteraction.Stop, is DragInteraction.Cancel, is PressInteraction.Release,
                is PressInteraction.Cancel -> callback.value(false)
            }
        }
    }
    VerticalScrollbar(rememberScrollbarAdapter(state), modifier, interactionSource = source)
}
