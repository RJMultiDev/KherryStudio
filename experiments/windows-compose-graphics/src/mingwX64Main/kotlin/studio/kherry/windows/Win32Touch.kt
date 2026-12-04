package studio.kherry.windows

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.PointerId
import androidx.compose.ui.input.pointer.PointerType
import androidx.compose.ui.scene.ComposeScenePointer
import kotlinx.cinterop.*
import platform.windows.*

/** Tracks an entire digitizer contact set while Win32 reports changes one contact at a time. */
internal class Win32Touch(private val window: HWND) : AutoCloseable {
    val registered: Boolean = RegisterTouchWindow(window, 0u) != 0
    private val contacts = linkedMapOf<UInt, ComposeScenePointer>()

    fun receive(count: Int, input: HTOUCHINPUT, send: (PointerEventType, List<ComposeScenePointer>) -> Unit) {
        try {
            if (count <= 0) return
            memScoped {
                val packet = allocArray<TOUCHINPUT>(count)
                if (GetTouchInputInfo(input, count.toUInt(), packet, sizeOf<TOUCHINPUT>().toInt()) == 0) return
                val origin = alloc<POINT>()
                origin.x = 0
                origin.y = 0
                if (ClientToScreen(window, origin.ptr) == 0) return
                repeat(count) { index ->
                    val contact = packet[index]
                    val id = contact.dwID
                    val flags = contact.dwFlags.toInt()
                    val released = flags and TOUCHEVENTF_UP != 0
                    val started = flags and TOUCHEVENTF_DOWN != 0 || id !in contacts
                    if (released && id !in contacts) return@repeat
                    contacts[id] = ComposeScenePointer(
                        id = PointerId(id.toLong() + 1),
                        position = Offset(contact.x / 100f - origin.x, contact.y / 100f - origin.y),
                        pressed = !released,
                        type = PointerType.Touch,
                    )
                    val type = when {
                        released -> PointerEventType.Release
                        started -> PointerEventType.Press
                        else -> PointerEventType.Move
                    }
                    send(type, contacts.values.toList())
                    if (released) contacts.remove(id)
                }
            }
        } finally {
            CloseTouchInputHandle(input)
        }
    }

    fun clear() {
        contacts.clear()
    }

    override fun close() {
        clear()
        if (registered && IsWindow(window) != 0) UnregisterTouchWindow(window)
    }
}
