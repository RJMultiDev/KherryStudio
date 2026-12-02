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
