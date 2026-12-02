package studio.kherry

import java.awt.Canvas
import java.awt.event.InputEvent
import java.awt.event.KeyEvent
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class NumberedTabKeysTest {
    @Test
    fun suppressesTypedDigitOnlyForAHandledPressInTheSameComponent() {
        val shortcuts = NumberedTabKeys()
        val field = Canvas()
        fun press() = KeyEvent(field, KeyEvent.KEY_PRESSED, 1L, InputEvent.ALT_DOWN_MASK,
            KeyEvent.VK_2, '2', KeyEvent.KEY_LOCATION_STANDARD)
        fun typed(source: Canvas = field) = KeyEvent(source, KeyEvent.KEY_TYPED, 1L, InputEvent.ALT_DOWN_MASK,
            KeyEvent.VK_UNDEFINED, '2')

        assertTrue(shortcuts.handle(press()) { index -> assertEquals(1, index); true })
        assertTrue(shortcuts.dispatchKeyEvent(typed()))
        assertFalse(shortcuts.dispatchKeyEvent(typed()))

        assertFalse(shortcuts.handle(press()) { false })
        assertFalse(shortcuts.dispatchKeyEvent(typed()))

        assertTrue(shortcuts.handle(press()) { true })
        assertFalse(shortcuts.dispatchKeyEvent(typed(Canvas())))
    }
}
