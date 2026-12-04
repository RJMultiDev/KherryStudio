package androidx.compose.ui.focus

import androidx.compose.ui.node.CompositionLocalConsumerModifierNode

// Windows applications accept keyboard focus independent of input modality.
internal actual fun systemDefinedCanFocus(node: CompositionLocalConsumerModifierNode): Boolean = true
