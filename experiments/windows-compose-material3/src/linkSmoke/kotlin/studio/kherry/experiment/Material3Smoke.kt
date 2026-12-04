package studio.kherry.experiment

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.Button
import androidx.compose.material3.CalendarLocale
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.internal.PlatformDateFormat
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import kotlinx.cinterop.alloc
import kotlinx.cinterop.memScoped
import kotlinx.cinterop.ptr
import kotlinx.coroutines.delay
import kotlinx.coroutines.withTimeout
import platform.windows.*
import studio.kherry.windows.closeWin32ComposeApplication
import studio.kherry.windows.currentWin32Window
import studio.kherry.windows.win32ComposeApplication

fun material3SmokeMain() {
    val formatter = PlatformDateFormat(CalendarLocale("en-US"))
    val cache = mutableMapOf<String, Any>()
    val date = formatter.parse("2026-12-04", "yyyy-MM-dd", CalendarLocale("en-US"), cache)
        ?: error("Could not parse Material3 date")
    check(formatter.formatWithPattern(date.utcTimeMillis, "yyyy-MM-dd", cache) == "2026-12-04")
    check(formatter.formatWithSkeleton(date.utcTimeMillis, "yMMMd", cache).contains("Dec"))
    check(formatter.parse("2026-02-30", "yyyy-MM-dd", CalendarLocale("en-US"), cache) == null)

    val title = "Kherry Windows Material3 smoke"
    var clicked = false
    win32ComposeApplication(title, width = 400, height = 260) {
        MaterialTheme {
            Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                Button(onClick = {
                    clicked = true
                    FindWindowW(null, title)?.let { PostMessageW(it, WM_CLOSE.toUInt(), 0u, 0) }
                }) {
                    Text("Windows Native")
                }
            }
        }
        LaunchedEffect(Unit) {
            delay(250)
            val window = checkNotNull(FindWindowW(null, title))
            memScoped {
                val rect = alloc<RECT>()
                check(GetClientRect(window, rect.ptr) != 0)
                val position = ((rect.bottom / 2).toLong() shl 16) or (rect.right / 2).toLong()
                check(PostMessageW(window, WM_LBUTTONDOWN.toUInt(), MK_LBUTTON.toULong(), position) != 0)
                check(PostMessageW(window, WM_LBUTTONUP.toUInt(), 0u, position) != 0)
            }
            delay(10_000)
            error("Material3 Button did not receive the Win32 click")
        }
    }
    check(clicked)
    verifyUnicodeTyping()
    println("Win32 Material3 DatePicker locale and Button smoke passed")
}


private fun verifyUnicodeTyping() {
    val text = mutableStateOf("")
    val observedKeys = mutableListOf<Pair<Key, KeyEventType>>()
    win32ComposeApplication("Kherry Windows text input smoke", width = 400, height = 260) {
        val requester = remember { FocusRequester() }
        val window = currentWin32Window()
        MaterialTheme {
            Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                OutlinedTextField(
                    value = text.value,
                    onValueChange = { text.value = it },
                    modifier = Modifier
                        .onPreviewKeyEvent { event ->
                            observedKeys.add(event.key to event.type)
                            false
                        }
                        .focusRequester(requester),
                )
            }
        }
        LaunchedEffect(Unit) {
            delay(150)
            SetActiveWindow(window)
            check(requester.requestFocus())
            "你🌏".forEach { unit ->
                check(PostMessageW(window, WM_CHAR.toUInt(), unit.code.toULong(), 0) != 0)
            }
            withTimeout(10_000) {
                while (text.value != "你🌏") delay(50)
            }
            observedKeys.clear()

            val held = (1L shl 30) or 1L
            val released = (3L shl 30) or 1L
            SendMessageW(window, WM_IME_STARTCOMPOSITION.toUInt(), 0u, 0)
            SendMessageW(window, WM_KEYDOWN.toUInt(), VK_PROCESSKEY.toULong(), 1)
            SendMessageW(window, WM_KEYDOWN.toUInt(), VK_RETURN.toULong(), 1)
            SendMessageW(window, WM_IME_ENDCOMPOSITION.toUInt(), 0u, 0)
            SendMessageW(window, WM_KEYDOWN.toUInt(), VK_RETURN.toULong(), held)
            SendMessageW(window, WM_KEYUP.toUInt(), VK_RETURN.toULong(), released)
            check(observedKeys.isEmpty()) { "IME confirmation leaked to Compose: $observedKeys" }

            val extended = 1L shl 24
            SendMessageW(window, WM_KEYDOWN.toUInt(), VK_RETURN.toULong(), 1)
            SendMessageW(window, WM_KEYUP.toUInt(), VK_RETURN.toULong(), released)
            SendMessageW(window, WM_KEYDOWN.toUInt(), VK_RETURN.toULong(), extended or 1L)
            SendMessageW(window, WM_KEYUP.toUInt(), VK_RETURN.toULong(), extended or released)
            check(observedKeys == listOf(
                Key.Enter to KeyEventType.KeyDown,
                Key.Enter to KeyEventType.KeyUp,
                Key.NumPadEnter to KeyEventType.KeyDown,
                Key.NumPadEnter to KeyEventType.KeyUp,
            )) { "Ordinary Enter did not reach Compose: $observedKeys" }
            closeWin32ComposeApplication()
        }
    }
    println("Win32 Compose text input received Unicode and isolated IME confirmation from ordinary Enter")
}
