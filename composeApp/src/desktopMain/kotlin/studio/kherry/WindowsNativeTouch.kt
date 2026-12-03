@file:OptIn(androidx.compose.ui.ExperimentalComposeUiApi::class, androidx.compose.ui.InternalComposeUiApi::class)

package studio.kherry

import androidx.compose.ui.awt.ComposeWindow
import androidx.compose.ui.input.pointer.PointerEventType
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

private const val WM_POINTERUPDATE = 0x0245
private const val WM_POINTERDOWN = 0x0246
private const val WM_POINTERUP = 0x0247
private const val WM_POINTERCAPTURECHANGED = 0x024c
private const val PT_TOUCH = 2
private const val POINTER_FLAG_CANCELED = 0x8000
private const val GW_CHILD = 5
private const val GWLP_WNDPROC = -4

internal class WindowsTouchBridge(window: ComposeWindow) : AutoCloseable {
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
        EventQueue.invokeLater { if (!closed) scene.dispatchClient(id.toLong(), event, x, y) }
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
