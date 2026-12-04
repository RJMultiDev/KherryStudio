package studio.kherry.experiment

import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.focusTarget
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.PointerType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.platform.Win32Clipboard
import platform.windows.*
import studio.kherry.windows.runWin32ComposeApplication
import kotlin.time.TimeSource

internal fun verifyComposeWindow() {
    val initialColor = 0xff193753u
    val pressedColor = 0xff239747u
    val touchColor = 0xff801922u
    val color = mutableStateOf(initialColor)
    var ticking = false
    var sentClick = false
    var renderedClick = false
    var injectedTouch = false
    var renderedTouch = false
    var mouseEnters = 0
    var mouseExits = 0
    val navigationFocus = FocusRequester()
    val navigationEvents = mutableListOf<Pair<Key, KeyEventType>>()
    val started = TimeSource.Monotonic.markNow()
    runWin32ComposeApplication(
        title = "Kherry Windows Compose scene smoke",
        width = 400,
        height = 240,
        content = {
            Layout(
                modifier = Modifier
                    .drawBehind { drawRect(Color(color.value.toInt())) }
                    .onPreviewKeyEvent { event ->
                        if (event.key == Key.Back || event.key == Key.Forward) {
                            navigationEvents += event.key to event.type
                            true
                        } else false
                    }
                    .focusRequester(navigationFocus)
                    .focusTarget()
                    .pointerInput(Unit) {
                        awaitPointerEventScope {
                            while (true) {
                                val event = awaitPointerEvent()
                                if (event.type == PointerEventType.Press) {
                                    color.value = if (event.changes.any { it.type == PointerType.Touch }) touchColor else pressedColor
                                }
                                if (event.changes.any { it.type == PointerType.Mouse }) {
                                    if (event.type == PointerEventType.Enter) mouseEnters++
                                    if (event.type == PointerEventType.Exit) mouseExits++
                                }
                            }
                        }
                    },
            ) { _, constraints -> layout(constraints.maxWidth, constraints.maxHeight) {} }
        },
        onFrame = { window, pixels ->
            check(started.elapsedNow().inWholeSeconds < 20) { "Win32 Compose scene did not handle the click" }
            if (!ticking) {
                check(SetTimer(window, 1u, 100u, null) != 0uL)
                ticking = true
            }
            val pixel = pixels.pixelAt(20, 20)
            if (!sentClick && pixel == initialColor) {
                sentClick = true
                SetActiveWindow(window)
                val clipboard = Win32Clipboard { window }
                val previous = clipboard.readText()
                try {
                    clipboard.writeText("Kherry 触控")
                    check(clipboard.readText() == "Kherry 触控")
                } finally {
                    clipboard.writeText(previous)
                }
                val position = (20L shl 16) or 20L
                check(PostMessageW(window, WM_MOUSELEAVE.toUInt(), 0u, 0) != 0)
                check(PostMessageW(window, WM_MOUSEMOVE.toUInt(), 0u, position) != 0)
                check(PostMessageW(window, WM_MOUSELEAVE.toUInt(), 0u, 0) != 0)
                check(PostMessageW(window, WM_MOUSEMOVE.toUInt(), 0u, position) != 0)
                check(PostMessageW(window, WM_LBUTTONDOWN.toUInt(), MK_LBUTTON.toULong(), position) != 0)
                check(PostMessageW(window, WM_LBUTTONUP.toUInt(), 0u, position) != 0)
            } else if (sentClick && !renderedClick && pixel == pressedColor) {
                renderedClick = true
                verifyMouseCaptureCancellation(window)
                check(navigationFocus.requestFocus())
                val position = (20L shl 16) or 20L
                SendMessageW(window, WM_LBUTTONDOWN.toUInt(), MK_LBUTTON.toULong(), position)
                SendMessageW(window, WM_XBUTTONUP.toUInt(), (XBUTTON1.toULong() shl 16) or MK_LBUTTON.toULong(), position)
                check(navigationEvents.isEmpty()) { "Win32 side-button navigation interrupted an active drag" }
                SendMessageW(window, WM_LBUTTONUP.toUInt(), 0u, position)
                SendMessageW(window, WM_XBUTTONUP.toUInt(), XBUTTON1.toULong() shl 16, position)
                SendMessageW(window, WM_XBUTTONUP.toUInt(), XBUTTON2.toULong() shl 16, position)
                check(navigationEvents == listOf(
                    Key.Back to KeyEventType.KeyDown, Key.Back to KeyEventType.KeyUp,
                    Key.Forward to KeyEventType.KeyDown, Key.Forward to KeyEventType.KeyUp,
                )) { "Win32 side-button navigation did not reach Compose: $navigationEvents" }
                println("Win32 mouse side buttons delivered Back and Forward to Compose")
                injectedTouch = injectSmokeTouch(window)
                if (!injectedTouch) {
                    println("Windows session did not permit digitizer injection")
                    KillTimer(window, 1u)
                    check(PostMessageW(window, WM_CLOSE.toUInt(), 0u, 0) != 0)
                }
            } else if (injectedTouch && pixel == touchColor) {
                renderedTouch = true
                KillTimer(window, 1u)
                check(PostMessageW(window, WM_CLOSE.toUInt(), 0u, 0) != 0)
            }
        },
    )
    check(renderedClick)
    check(mouseEnters >= 2 && mouseExits > 0) { "Win32 mouse leave did not reset Compose hover state" }
    check(!injectedTouch || renderedTouch) { "Win32 touch input did not reach Compose" }
    if (renderedTouch) println("Win32 Compose handled injected native touchscreen input")
    println("Win32 Compose scene handled native mouse messages and redrew the window")
}

private fun verifyMouseCaptureCancellation(window: HWND) {
    fun startDrag() {
        val position = (20L shl 16) or 20L
        SendMessageW(window, WM_LBUTTONDOWN.toUInt(), MK_LBUTTON.toULong(), position)
        check(GetCapture() == window) { "Win32 did not acquire mouse capture for the drag" }
    }

    startDrag()
    SendMessageW(window, WM_CANCELMODE.toUInt(), 0u, 0)
    check(GetCapture() != window) { "Win32 retained mouse capture after WM_CANCELMODE" }

    startDrag()
    SetFocus(null)
    check(GetFocus() != window) { "Win32 did not move focus away from the window" }
    check(GetCapture() != window) { "Win32 retained mouse capture after losing focus" }
    SetFocus(window)
    println("Win32 released mouse capture when a drag was cancelled or the window lost focus")
}
