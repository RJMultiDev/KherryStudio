package androidx.compose.foundation.gestures

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.pointer.PointerEvent
import androidx.compose.ui.node.CompositionLocalConsumerModifierNode
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import kotlinx.cinterop.alloc
import kotlinx.cinterop.memScoped
import kotlinx.cinterop.ptr
import kotlinx.cinterop.value
import platform.windows.*

internal actual fun CompositionLocalConsumerModifierNode.platformScrollConfig(): ScrollConfig =
    Win32ScrollConfig

private object Win32ScrollConfig : ScrollConfig {
    override fun Density.calculateMouseWheelScroll(event: PointerEvent, bounds: IntSize): Offset {
        val delta = event.changes.fold(Offset.Zero) { total, change -> total + change.scrollDelta }
        return Offset(
            x = delta.x * wheelDistance(SPI_GETWHEELSCROLLCHARS, bounds.width),
            y = delta.y * wheelDistance(SPI_GETWHEELSCROLLLINES, bounds.height),
        )
    }

    private fun Density.wheelDistance(setting: Int, viewport: Int): Float = memScoped {
        val units = alloc<UINTVar>()
        val count = if (SystemParametersInfoW(setting.toUInt(), 0u, units.ptr, 0u) != 0) {
            units.value
        } else {
            3u
        }
        if (count == UInt.MAX_VALUE) viewport.toFloat() else count.toFloat() * 16.dp.toPx()
    }
}
