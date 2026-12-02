package studio.kherry

import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.gestures.ScrollableState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier

internal expect fun Modifier.settingsTouchScroll(state: ScrollableState, onDrag: ((Boolean) -> Unit)? = null): Modifier

@Composable
internal fun Modifier.settingsVerticalScroll(enabled: Boolean = true): Modifier {
    val state = rememberScrollState()
    val viewport = if (enabled) settingsTouchScroll(state) else this
    return viewport.verticalScroll(state)
}
