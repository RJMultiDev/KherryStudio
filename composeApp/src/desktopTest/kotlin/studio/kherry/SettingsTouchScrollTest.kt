package studio.kherry

import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.verticalScroll
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.pointer.PointerButton
import androidx.compose.ui.input.pointer.PointerButtons
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.PointerType
import androidx.compose.ui.unit.dp
import java.awt.Canvas
import java.awt.event.InputEvent
import java.awt.event.MouseEvent
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

@OptIn(ExperimentalComposeUiApi::class)
class SettingsTouchScrollTest {
    @Test
    fun promotedTouchSwipesScrollAndCancelTheRowClick() {
        val settings = ScrollScene()
        try {
            settings.press(Offset(60f, 100f), fromTouch = true)
            settings.move(Offset(60f, 60f))
            settings.move(Offset(60f, 30f))
            settings.release(Offset(60f, 30f))

            assertTrue(settings.scroll.value > 0, "A touch-marked press followed by unmarked AWT moves should scroll")
            assertEquals(listOf(true, false), settings.dragging)
            assertEquals(0, settings.clicks, "A vertical swipe must not open a row")
        } finally {
            settings.scene.close()
        }
    }

    @Test
    fun ordinaryMouseDragsAndTouchTapsKeepTheirBehaviour() {
        val settings = ScrollScene()
        try {
            settings.press(Offset(60f, 100f), fromTouch = false)
            settings.move(Offset(60f, 35f))
            settings.release(Offset(60f, 35f))
            assertEquals(0, settings.scroll.value)

            settings.press(Offset(60f, 100f), fromTouch = true)
            settings.move(Offset(145f, 75f))
            settings.move(Offset(145f, 30f))
            settings.release(Offset(145f, 30f))
            assertEquals(0, settings.scroll.value, "A touch gesture locked horizontally must not scroll vertically")

            val beforeTap = settings.clicks
            settings.press(Offset(60f, 120f), fromTouch = true)
            settings.move(Offset(60f, 117f))
            settings.release(Offset(60f, 117f))
            assertEquals(0, settings.scroll.value, "Sub-slop touch jitter must not start a scroll")
            assertEquals(beforeTap + 1, settings.clicks)
            assertTrue(settings.dragging.isEmpty())
        } finally {
            settings.scene.close()
        }
    }

    @OptIn(androidx.compose.ui.InternalComposeUiApi::class)
    @Test
    fun nativeContactsCarryTouchTypeAndRetainOtherFingersAcrossRelease() {
        val contacts = NativeTouchContacts()
        assertNull(contacts.update(1, PointerEventType.Move, Offset.Zero))
        val first = contacts.update(1, PointerEventType.Press, Offset(10f, 10f))!!.single()
        assertEquals(PointerType.Touch, first.type)
        assertTrue(first.pressed)
        val second = contacts.update(2, PointerEventType.Press, Offset(20f, 30f))!!
        assertEquals(listOf(1L, 2L), second.map { it.id.value })
        val release = contacts.update(1, PointerEventType.Release, Offset(12f, 13f))!!
        assertFalse(release[0].pressed)
        assertTrue(release[1].pressed)
        assertEquals(2L, contacts.update(2, PointerEventType.Move, Offset.Zero)!!.single().id.value)
        assertTrue(contacts.clear())
        assertFalse(contacts.clear())
        assertNull(contacts.update(2, PointerEventType.Release, Offset.Zero))
    }

    @OptIn(androidx.compose.ui.InternalComposeUiApi::class)
    @Test
    fun nativeFingerSwipeUsesComposeScrollingAndCancelsTheTap() {
        val scroll = ScrollState(0)
        var clicks = 0
        val scene = ImageComposeScene(width = 180, height = 150) {
            Column(Modifier.fillMaxSize().verticalScroll(scroll)) {
                repeat(10) { Box(Modifier.fillMaxWidth().height(50.dp).clickable { clicks++ }) }
            }
        }
        val contacts = NativeTouchContacts()
        var millis = 1L
        fun send(type: PointerEventType, y: Float) {
            val pointers = contacts.update(1, type, Offset(60f, y))!!
            scene.sendPointerEvent(eventType = type, pointers = pointers, timeMillis = millis)
            millis += 16
            scene.render(millis * 1_000_000).close()
        }
        try {
            scene.render().close()
            send(PointerEventType.Press, 120f)
            send(PointerEventType.Move, 80f)
            send(PointerEventType.Move, 42f)
            send(PointerEventType.Release, 42f)
            assertTrue(scroll.value > 0)
            assertEquals(0, clicks)
        } finally {
            scene.close()
        }
    }

    @Test
    fun xinput2UsesThe64BitNativeTouchEventLayout() {
        if (com.sun.jna.NativeLong.SIZE != 8 || com.sun.jna.Native.POINTER_SIZE != 8) return
        com.sun.jna.Memory(104).use { memory ->
            memory.clear()
            memory.setInt(52, 17)
            memory.setInt(56, 83)
            memory.setDouble(88, 114.5)
            memory.setDouble(96, 269.25)
            val touch = LinuxTouchEvent(memory)
            assertEquals(17, touch.source)
            assertEquals(83, touch.detail)
            assertEquals(114.5, touch.rootX)
            assertEquals(269.25, touch.rootY)
            assertEquals(16, LinuxInputMask().size())
        }
    }

    private class ScrollScene {
        val scroll = ScrollState(0)
        val dragging = mutableListOf<Boolean>()
        var clicks = 0
        private val source = Canvas()
        private val touchMarker = MouseEvent::class.java.getDeclaredField("causedByTouchEvent").apply {
            isAccessible = true
        }
        private var eventTime = 1L
        val scene = ImageComposeScene(width = 180, height = 150) {
            Column(Modifier.fillMaxSize().promotedTouchDragScroll(scroll) { dragging.add(it) }.verticalScroll(scroll)) {
                repeat(10) {
                    Box(Modifier.fillMaxWidth().height(50.dp).clickable { clicks++ })
                }
            }
        }.also { it.render().close() }

        fun press(position: Offset, fromTouch: Boolean) =
            send(position, PointerEventType.Press, MouseEvent.MOUSE_PRESSED, MouseEvent.BUTTON1, fromTouch)

        fun move(position: Offset) =
            send(position, PointerEventType.Move, MouseEvent.MOUSE_DRAGGED, MouseEvent.NOBUTTON)

        fun release(position: Offset) =
            send(position, PointerEventType.Release, MouseEvent.MOUSE_RELEASED, MouseEvent.BUTTON1)

        private fun send(position: Offset, type: PointerEventType, id: Int, button: Int, fromTouch: Boolean = false) {
            val primary = type != PointerEventType.Release
            val event = MouseEvent(
                source, id, eventTime, if (primary) InputEvent.BUTTON1_DOWN_MASK else 0,
                position.x.toInt(), position.y.toInt(), position.x.toInt(), position.y.toInt(),
                1, false, button,
            )
            if (fromTouch) touchMarker.setBoolean(event, true)
            scene.sendPointerEvent(
                eventType = type,
                position = position,
                timeMillis = eventTime++,
                type = PointerType.Mouse,
                buttons = PointerButtons(isPrimaryPressed = primary),
                nativeEvent = event,
                button = PointerButton.Primary.takeIf { type != PointerEventType.Move },
            )
            scene.render(eventTime * 1_000_000).close()
        }
    }
}
