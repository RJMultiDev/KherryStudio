@file:OptIn(androidx.compose.ui.ExperimentalComposeUiApi::class)

package studio.kherry

import androidx.compose.ui.awt.ComposeWindow
import androidx.compose.ui.input.pointer.PointerEventType
import com.sun.jna.Library
import com.sun.jna.Memory
import com.sun.jna.Native
import com.sun.jna.NativeLong
import com.sun.jna.Pointer
import com.sun.jna.Structure
import com.sun.jna.platform.unix.X11
import com.sun.jna.ptr.IntByReference
import java.awt.EventQueue
import kotlin.concurrent.thread

private const val XI_ALL_MASTER_DEVICES = 1
private const val XI_TOUCH_BEGIN = 18
private const val XI_TOUCH_UPDATE = 19
private const val XI_TOUCH_END = 20
private const val GENERIC_EVENT = 35

internal class LinuxTouchBridge private constructor(
    private val x11: X11,
    private val display: X11.Display,
    private val extension: Int,
    private val scene: WindowTouchScene,
) : AutoCloseable {
    @Volatile private var closed = false

    private val events = thread(name = "Kherry XInput2", isDaemon = true) {
        try {
            val connection = Native.load("X11", XConnection::class.java).XConnectionNumber(display)
            val libc = Native.load("c", InputPoll::class.java)
            val descriptor = Memory(8).apply {
                setInt(0, connection)
                setShort(4, 1) // POLLIN
            }
            val event = X11.XEvent()
            while (!closed) {
                while (!closed && x11.XPending(display) > 0) {
                    x11.XNextEvent(display, event)
                    if (event.pointer.getInt(0) != GENERIC_EVENT) continue
                    event.setType(X11.XGenericEventCookie::class.java)
                    event.read()
                    val cookie = event.xcookie
                    if (cookie.extension != extension || cookie.evtype !in XI_TOUCH_BEGIN..XI_TOUCH_END ||
                        !x11.XGetEventData(display, cookie)
                    ) continue
                    try {
                        val touch = LinuxTouchEvent(cookie.data)
                        val type = when (cookie.evtype) {
                            XI_TOUCH_BEGIN -> PointerEventType.Press
                            XI_TOUCH_END -> PointerEventType.Release
                            else -> PointerEventType.Move
                        }
                        val id = (touch.source.toLong() shl 32) or (touch.detail.toLong() and 0xffff_ffffL)
                        val x = touch.rootX
                        val y = touch.rootY
                        EventQueue.invokeLater { if (!closed) scene.dispatchScreen(id, type, x, y) }
                    } finally {
                        x11.XFreeEventData(display, cookie)
                    }
                }
                if (!closed && libc.poll(descriptor, NativeLong(1), 100) > 0 && descriptor.getShort(6).toInt() and 0x38 != 0) {
                    break
                }
            }
        } catch (failure: Exception) {
            System.err.println("XInput2 touch stopped: ${failure.message}")
        } finally {
            x11.XCloseDisplay(display)
            EventQueue.invokeLater { scene.cancel() }
        }
    }

    override fun close() {
        closed = true
        scene.cancel()
        // The event thread owns the X connection and closes it on its next poll.
    }

    companion object {
        fun install(window: ComposeWindow): LinuxTouchBridge? {
            val x11 = X11.INSTANCE
            val xinput = Native.load("Xi", XInput::class.java)
            val display = x11.XOpenDisplay(null) ?: return null
            var started = false
            try {
                val extension = IntByReference()
                if (!x11.XQueryExtension(display, "XInputExtension", extension, IntByReference(), IntByReference())) return null
                val major = IntByReference(2)
                val minor = IntByReference(2)
                if (xinput.XIQueryVersion(display, major, minor) != 0 || major.value < 2 ||
                    (major.value == 2 && minor.value < 2)
                ) return null

                val scene = WindowTouchScene(window)
                val root = Pointer.nativeValue(Native.getWindowPointer(window))
                val rendering = window.windowHandle
                val bits = Memory(3).apply { clear(); setByte(2, 0x1c) } // XI_TouchBegin through XI_TouchEnd.
                val mask = LinuxInputMask().apply { device = XI_ALL_MASTER_DEVICES; length = 3; data = bits }
                // Touch on the deepest application input window wins over the X server's mouse promotion.
                for (handle in listOf(root, rendering).filter { it != 0L }.distinct()) {
                    check(xinput.XISelectEvents(display, X11.Window(handle), mask, 1) == 0) {
                        "Cannot select XInput2 touch events"
                    }
                }
                x11.XFlush(display)
                return LinuxTouchBridge(x11, display, extension.value, scene).also { started = true }
            } finally {
                if (!started) x11.XCloseDisplay(display)
            }
        }
    }
}

internal interface XConnection : Library {
    fun XConnectionNumber(display: X11.Display): Int
}

internal interface InputPoll : Library {
    fun poll(fds: Pointer, count: NativeLong, timeoutMillis: Int): Int
}

internal interface XInput : Library {
    fun XIQueryVersion(display: X11.Display, major: IntByReference, minor: IntByReference): Int
    fun XISelectEvents(display: X11.Display, window: X11.Window, mask: LinuxInputMask, count: Int): Int
}

@Structure.FieldOrder("device", "length", "data")
internal class LinuxInputMask : Structure() {
    @JvmField var device = 0
    @JvmField var length = 0
    @JvmField var data: Pointer? = null
}

// Prefix of XIDeviceEvent through the root coordinates.
@Structure.FieldOrder(
    "type", "serial", "sendEvent", "display", "extension", "eventType", "time", "device", "source", "detail",
    "root", "event", "child", "rootX", "rootY",
)
internal class LinuxTouchEvent(data: Pointer) : Structure(data) {
    @JvmField var type = 0
    @JvmField var serial = NativeLong()
    @JvmField var sendEvent = 0
    @JvmField var display: Pointer? = null
    @JvmField var extension = 0
    @JvmField var eventType = 0
    @JvmField var time = NativeLong()
    @JvmField var device = 0
    @JvmField var source = 0
    @JvmField var detail = 0
    @JvmField var root = NativeLong()
    @JvmField var event = NativeLong()
    @JvmField var child = NativeLong()
    @JvmField var rootX = 0.0
    @JvmField var rootY = 0.0

    init { read() }
}
