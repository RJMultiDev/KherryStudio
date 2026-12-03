package studio.kherry

import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier

@Composable
internal actual fun ChatScrollbar(state: LazyListState, modifier: Modifier, onUserScroll: (Boolean) -> Unit) = Unit
