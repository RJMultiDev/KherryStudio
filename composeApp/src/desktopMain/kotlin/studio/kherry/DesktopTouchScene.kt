@file:OptIn(androidx.compose.ui.ExperimentalComposeUiApi::class, androidx.compose.ui.InternalComposeUiApi::class)

package studio.kherry

import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.ui.awt.ComposeWindow
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.PointerId
import androidx.compose.ui.input.pointer.PointerType
import androidx.compose.ui.scene.ComposeScene
import androidx.compose.ui.scene.ComposeScenePointer
import java.awt.Window
import java.awt.event.HierarchyEvent
import java.awt.event.HierarchyListener
import javax.swing.JComponent
import javax.swing.SwingUtilities

@Composable
internal fun DesktopNativeTouch(window: Window) {
    if (window !is ComposeWindow) return
    val operatingSystem = System.getProperty("os.name").lowercase()
    val install: (ComposeWindow) -> AutoCloseable? = when {
        operatingSystem.startsWith("windows") -> ::WindowsTouchBridge
        operatingSystem.startsWith("linux") && !System.getenv("DISPLAY").isNullOrBlank() -> LinuxTouchBridge::install
        else -> return
    }
    DisposableEffect(window) {
        var bridge: AutoCloseable? = null
        fun update() {
            if (window.isShowing && bridge == null) {
                bridge = runCatching { install(window) }.getOrElse {
                    System.err.println("Desktop native touch is unavailable: ${it.message}")
                    null
                }
            } else if (!window.isShowing) {
                bridge?.close()
                bridge = null
            }
        }
        val visibility = HierarchyListener { event ->
            if (event.changeFlags and HierarchyEvent.SHOWING_CHANGED.toLong() != 0L) update()
        }
        window.addHierarchyListener(visibility)
        update()
        onDispose {
            window.removeHierarchyListener(visibility)
            bridge?.close()
        }
    }
}

/** Compose Desktop 1.13 does not expose the window's input scene. Keep the compatibility seam here. */
internal class WindowTouchScene(private val window: ComposeWindow) {
    private val panel = window.javaClass.getDeclaredField("composePanel").apply { isAccessible = true }.get(window)
    private val container = panel.javaClass.getDeclaredMethod("getComposeContainer").apply { isAccessible = true }.invoke(panel)
    private val mediator = container.javaClass.getDeclaredField("mediator").apply { isAccessible = true }.get(container)
    private val scene = mediator.javaClass.getDeclaredMethod("getScene").apply { isAccessible = true }.invoke(mediator) as ComposeScene
    private val content = mediator.javaClass.getMethod("getContentComponent").invoke(mediator) as JComponent
    private val sceneBounds = mediator.javaClass.getMethod("getSceneBoundsInPx")
    private val contacts = NativeTouchContacts()

    fun dispatchClient(id: Long, type: PointerEventType, clientX: Int, clientY: Int) {
        if (!content.isShowing) return
        val origin = SwingUtilities.convertPoint(content, 0, 0, window)
        val scale = content.graphicsConfiguration.defaultTransform
        dispatch(
            id, type, Offset(
                (clientX - (origin.x - window.insets.left) * scale.scaleX).toFloat(),
                (clientY - (origin.y - window.insets.top) * scale.scaleY).toFloat(),
            ),
        )
    }

    fun dispatchScreen(id: Long, type: PointerEventType, screenX: Double, screenY: Double) {
        if (!content.isShowing) return
        val origin = content.locationOnScreen
        val scale = content.graphicsConfiguration.defaultTransform
        dispatch(id, type, Offset((screenX - origin.x * scale.scaleX).toFloat(), (screenY - origin.y * scale.scaleY).toFloat()))
    }

    private fun dispatch(id: Long, type: PointerEventType, position: Offset) {
        val bounds = sceneBounds.invoke(mediator) as? Rect
        val pointer = position - (bounds?.topLeft ?: Offset.Zero)
        val pointers = contacts.update(id, type, pointer) ?: return
        scene.sendPointerEvent(eventType = type, pointers = pointers)
    }

    fun cancel() {
        if (contacts.clear()) scene.cancelPointerInput()
    }
}

internal class NativeTouchContacts {
    private val pointers = linkedMapOf<Long, ComposeScenePointer>()

    fun update(id: Long, type: PointerEventType, position: Offset): List<ComposeScenePointer>? {
        if (type != PointerEventType.Press && id !in pointers) return null
        pointers[id] = ComposeScenePointer(
            id = PointerId(id), position = position,
            pressed = type != PointerEventType.Release, type = PointerType.Touch,
        )
        val event = pointers.values.toList()
        if (type == PointerEventType.Release) pointers.remove(id)
        return event
    }

    fun clear(): Boolean {
        val hadPointers = pointers.isNotEmpty()
        pointers.clear()
        return hadPointers
    }
}
