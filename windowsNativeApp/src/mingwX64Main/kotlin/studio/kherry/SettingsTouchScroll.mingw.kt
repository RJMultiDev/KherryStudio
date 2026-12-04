package studio.kherry

import androidx.compose.foundation.gestures.ScrollableState
import androidx.compose.ui.Modifier

internal actual fun Modifier.settingsTouchScroll(state: ScrollableState, onDrag: ((Boolean) -> Unit)?): Modifier = this
