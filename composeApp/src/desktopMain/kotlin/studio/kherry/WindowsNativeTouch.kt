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
import com.sun.jna.CallbackReference
import com.sun.jna.Native
import com.sun.jna.Pointer
import com.sun.jna.Structure
import com.sun.jna.platform.win32.BaseTSD.LONG_PTR
import com.sun.jna.platform.win32.WinDef.HWND
import com.sun.jna.platform.win32.WinDef.LPARAM
import com.sun.jna.platform.win32.WinDef.LRESULT
import com.sun.jna.platform.win32.WinDef.POINT
import com.sun.jna.platform.win32.WinDef.WPARAM
import com.sun.jna.platform.win32.WinNT.HANDLE
import com.sun.jna.platform.win32.WinUser.WindowProc
import com.sun.jna.win32.StdCallLibrary
import java.awt.EventQueue
import java.awt.Window
import java.awt.event.HierarchyEvent
import java.awt.event.HierarchyListener
import javax.swing.JComponent
import javax.swing.SwingUtilities

private const val WM_POINTERUPDATE = 0x0245
private const val WM_POINTERDOWN = 0x0246
private const val WM_POINTERUP = 0x0247
private const val WM_POINTERCAPTURECHANGED = 0x024c
private const val PT_TOUCH = 2
private const val POINTER_FLAG_CANCELED = 0x8000
private const val GW_CHILD = 5
private const val GWLP_WNDPROC = -4

@Composable
internal fun WindowsNativeTouch(window: Window) {
    if (!System.getProperty("os.name").startsWith("Windows", ignoreCase = true) || window !is ComposeWindow) return
    DisposableEffect(window) {
        var bridge: WindowsTouchBridge? = null
        fun update() {
            if (window.isShowing && bridge == null) {
                bridge = runCatching { WindowsTouchBridge(window) }.getOrElse {
                    System.err.println("Windows native touch is unavailable: ${it.message}")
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
private class WindowTouchScene(private val window: ComposeWindow) {
    private val panel = window.javaClass.getDeclaredField("composePanel").apply { isAccessible = true }.get(window)
    private val container = panel.javaClass.getDeclaredMethod("getComposeContainer").apply { isAccessible = true }.invoke(panel)
    private val mediator = container.javaClass.getDeclaredField("mediator").apply { isAccessible = true }.get(container)
    private val scene = mediator.javaClass.getDeclaredMethod("getScene").apply { isAccessible = true }.invoke(mediator) as ComposeScene
    private val content = mediator.javaClass.getMethod("getContentComponent").invoke(mediator) as JComponent
    private val sceneBounds = mediator.javaClass.getMethod("getSceneBoundsInPx")
    private val contacts = NativeTouchContacts()

    fun dispatch(id: Int, type: PointerEventType, clientX: Int, clientY: Int) {
        if (!content.isShowing) return
        val origin = SwingUtilities.convertPoint(content, 0, 0, window)
        val scale = content.graphicsConfiguration.defaultTransform
        val bounds = sceneBounds.invoke(mediator) as? Rect
        val position = Offset(
            (clientX - (origin.x - window.insets.left) * scale.scaleX).toFloat() - (bounds?.left ?: 0f),
            (clientY - (origin.y - window.insets.top) * scale.scaleY).toFloat() - (bounds?.top ?: 0f),
        )
        val pointers = contacts.update(id, type, position) ?: return
        scene.sendPointerEvent(eventType = type, pointers = pointers)
    }

    fun cancel() {
        if (contacts.clear()) scene.cancelPointerInput()
    }
}

internal class NativeTouchContacts {
    private val pointers = linkedMapOf<Int, ComposeScenePointer>()

    fun update(id: Int, type: PointerEventType, position: Offset): List<ComposeScenePointer>? {
        if (type != PointerEventType.Press && id !in pointers) return null
        pointers[id] = ComposeScenePointer(
            id = PointerId(id.toLong()), position = position,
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

private class WindowsTouchBridge(window: ComposeWindow) : AutoCloseable {
    private val scene = WindowTouchScene(window)
    private val native = Native.load("user32", TouchUser32::class.java)
    private val root = HWND(Native.getWindowPointer(window))
    private val active = mutableSetOf<Int>() // Accessed by the native window procedure.
    @Volatile private var closed = false
    private val hooks = mutableListOf<WindowHook>()

    init {
        try {
            hooks += WindowHook(root)
            // AWT may route input to its heavyweight rendering child.
            val rendering = window.windowHandle.takeIf { it != 0L }?.let { HWND(Pointer.createConstant(it)) }
            val child = native.GetWindow(root, GW_CHILD)
            listOfNotNull(child, rendering).distinctBy { Pointer.nativeValue(it.pointer) }
                .filter { it.pointer != null && it != root }.forEach { hooks += WindowHook(it) }
        } catch (failure: Throwable) {
            close()
            throw failure
        }
    }

    override fun close() {
        closed = true
        hooks.asReversed().forEach(WindowHook::detach)
        scene.cancel()
    }

    private inner class WindowHook(private val hwnd: HWND) {
        private val callback = WindowProc { target, message, wParam, lParam ->
            if (!closed && runCatching { handle(message, wParam) }.getOrDefault(false)) LRESULT(0)
            else native.CallWindowProcW(original, target, message, wParam, lParam)
        }
        private val callbackAddress = LONG_PTR(Pointer.nativeValue(CallbackReference.getFunctionPointer(callback)))
        private var original = native.GetWindowLongPtrW(hwnd, GWLP_WNDPROC)

        init {
            check(original.toLong() != 0L)
            val previous = native.SetWindowLongPtrW(hwnd, GWLP_WNDPROC, callbackAddress)
            check(previous.toLong() != 0L)
            original = previous
        }

        fun detach() {
            if (native.GetWindowLongPtrW(hwnd, GWLP_WNDPROC).toLong() == callbackAddress.toLong()) {
                native.SetWindowLongPtrW(hwnd, GWLP_WNDPROC, original)
            }
        }
    }

    private fun handle(message: Int, wParam: WPARAM): Boolean {
        if (message !in WM_POINTERUPDATE..WM_POINTERUP && message != WM_POINTERCAPTURECHANGED) return false
        val id = (wParam.toLong() and 0xffff).toInt()
        if (message == WM_POINTERCAPTURECHANGED) {
            if (id in active) cancelContacts()
            return false
        }
        val info = WindowsPointerInfo()
        if (!native.GetPointerInfo(id, info) || info.pointerType != PT_TOUCH) return false
        if ((info.pointerFlags and POINTER_FLAG_CANCELED) != 0) {
            if (id in active) cancelContacts()
            return true
        }
        val event = when (message) {
            WM_POINTERDOWN -> PointerEventType.Press
            WM_POINTERUP -> PointerEventType.Release
            else -> PointerEventType.Move
        }
        if (event != PointerEventType.Press && id !in active) return false
        val point = info.pixelLocation
        if (!native.ScreenToClient(root, point)) {
            if (id in active) cancelContacts()
            return false
        }
        when (event) {
            PointerEventType.Press -> active.add(id)
            PointerEventType.Release -> active.remove(id)
        }
        val x = point.x
        val y = point.y
        EventQueue.invokeLater { if (!closed) scene.dispatch(id, event, x, y) }
        return true
    }

    private fun cancelContacts() {
        active.clear()
        EventQueue.invokeLater { if (!closed) scene.cancel() }
    }
}

internal interface TouchUser32 : StdCallLibrary {
    fun GetWindow(hwnd: HWND, command: Int): HWND?
    fun GetWindowLongPtrW(hwnd: HWND, index: Int): LONG_PTR
    fun SetWindowLongPtrW(hwnd: HWND, index: Int, value: LONG_PTR): LONG_PTR
    fun CallWindowProcW(previous: LONG_PTR, hwnd: HWND, message: Int, wParam: WPARAM, lParam: LPARAM): LRESULT
    fun GetPointerInfo(id: Int, info: WindowsPointerInfo): Boolean
    fun ScreenToClient(hwnd: HWND, point: POINT): Boolean
}

@Structure.FieldOrder(
    "pointerType", "pointerId", "frameId", "pointerFlags", "sourceDevice", "targetWindow",
    "pixelLocation", "himetricLocation", "pixelLocationRaw", "himetricLocationRaw", "time",
    "historyCount", "inputData", "keyStates", "performanceCount", "buttonChangeType",
)
internal class WindowsPointerInfo : Structure() {
    @JvmField var pointerType = 0
    @JvmField var pointerId = 0
    @JvmField var frameId = 0
    @JvmField var pointerFlags = 0
    @JvmField var sourceDevice = HANDLE()
    @JvmField var targetWindow = HWND()
    @JvmField var pixelLocation = POINT()
    @JvmField var himetricLocation = POINT()
    @JvmField var pixelLocationRaw = POINT()
    @JvmField var himetricLocationRaw = POINT()
    @JvmField var time = 0
    @JvmField var historyCount = 0
    @JvmField var inputData = 0
    @JvmField var keyStates = 0
    @JvmField var performanceCount = 0L
    @JvmField var buttonChangeType = 0
}
