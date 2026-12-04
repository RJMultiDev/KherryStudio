package studio.kherry.windows

import androidx.compose.ui.geometry.Offset
import kotlinx.cinterop.*
import platform.windows.*

internal class Win32FileDrop(private val window: HWND) : AutoCloseable {
    private val targets = mutableListOf<(Offset, List<String>) -> Boolean>()

    fun add(target: (Offset, List<String>) -> Boolean): AutoCloseable {
        if (targets.isEmpty()) DragAcceptFiles(window, 1)
        targets += target
        return AutoCloseable {
            targets.remove(target)
            if (targets.isEmpty() && IsWindow(window) != 0) DragAcceptFiles(window, 0)
        }
    }

    fun receive(drop: HDROP) {
        try {
            if (targets.isEmpty()) return
            memScoped {
                val position = alloc<POINT>()
                if (DragQueryPoint(drop, position.ptr) == 0) return
                val count = DragQueryFileW(drop, UInt.MAX_VALUE, null, 0u).coerceAtMost(100u)
                val paths = buildList {
                    repeat(count.toInt()) { index ->
                        val length = DragQueryFileW(drop, index.toUInt(), null, 0u)
                        val capacity = length + 1u
                        if (length in 1u..32767u) {
                            val buffer = allocArray<WCHARVar>(capacity.toInt())
                            if (DragQueryFileW(drop, index.toUInt(), buffer, capacity) == length) {
                                add(buffer.toKString())
                            }
                        }
                    }
                }
                if (paths.isNotEmpty()) {
                    val point = Offset(position.x.toFloat(), position.y.toFloat())
                    targets.toList().asReversed().any { it(point, paths) }
                }
            }
        } finally {
            DragFinish(drop)
        }
    }

    override fun close() {
        if (IsWindow(window) != 0) DragAcceptFiles(window, 0)
        targets.clear()
    }
}
