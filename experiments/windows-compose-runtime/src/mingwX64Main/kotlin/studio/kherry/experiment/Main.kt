@file:OptIn(kotlinx.cinterop.ExperimentalForeignApi::class)

package studio.kherry.experiment

import androidx.compose.runtime.AbstractApplier
import androidx.compose.runtime.BroadcastFrameClock
import androidx.compose.runtime.Composition
import androidx.compose.runtime.Recomposer
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.snapshots.Snapshot
import kotlinx.cinterop.*
import kotlinx.coroutines.*
import platform.windows.*
import kotlin.time.TimeSource

private const val WindowClass = "KherryComposeRuntime"
private val clickCount = mutableIntStateOf(0)

private class WindowApplier : AbstractApplier<Unit>(Unit) {
    override fun insertTopDown(index: Int, instance: Unit) = Unit
    override fun insertBottomUp(index: Int, instance: Unit) = Unit
    override fun remove(index: Int, count: Int) = Unit
    override fun move(from: Int, to: Int, count: Int) = Unit
    override fun onClear() = Unit
}

private fun windowProc(window: HWND?, message: UINT, wParam: WPARAM, lParam: LPARAM): LRESULT =
    when (message) {
        WM_COMMAND.toUInt() -> {
            clickCount.intValue++
            0
        }
        WM_DESTROY.toUInt() -> {
            PostQuitMessage(0)
            0
        }
        else -> DefWindowProcW(window, message, wParam, lParam)
    }

fun main(args: Array<String>) = runBlocking {
    when (args.firstOrNull()) {
        "--skia-smoke" -> return@runBlocking verifySkiaBridge(args.getOrNull(1) ?: error("Supply the DLL path"))
        "--skiko-smoke" -> return@runBlocking verifySkikoExports(args.getOrNull(1) ?: error("Supply the DLL path"))
    }
    val smoke = "--smoke" in args
    memScoped {
        val instance = checkNotNull(GetModuleHandleW(null))
        val windowClass = alloc<WNDCLASSW>().apply {
            style = 0u
            lpfnWndProc = staticCFunction(::windowProc)
            cbClsExtra = 0
            cbWndExtra = 0
            hInstance = instance
            hIcon = null
            hCursor = null
            hbrBackground = GetSysColorBrush(COLOR_WINDOW)
            lpszMenuName = null
            lpszClassName = WindowClass.wcstr.ptr
        }
        check(RegisterClassW(windowClass.ptr).toInt() != 0) { "RegisterClassW failed: ${GetLastError()}" }
        val window = checkNotNull(
            CreateWindowExW(
                0u, WindowClass, "Kherry Compose Runtime", WS_OVERLAPPEDWINDOW.toUInt(),
                CW_USEDEFAULT, CW_USEDEFAULT, 380, 170, null, null, instance, null,
            ),
        ) { "CreateWindowExW failed: ${GetLastError()}" }
        try {
            val button = checkNotNull(
                CreateWindowExW(
                    0u, "BUTTON", "", (WS_CHILD or WS_VISIBLE or WS_TABSTOP).toUInt(),
                    20, 20, 310, 50, window, null, instance, null,
                ),
            ) { "CreateWindowExW for button failed: ${GetLastError()}" }
            val frames = BroadcastFrameClock()
            val recomposer = Recomposer(coroutineContext + frames)
            val recomposeJob = launch(frames, start = CoroutineStart.UNDISPATCHED) {
                recomposer.runRecomposeAndApplyChanges()
            }
            val composition = Composition(WindowApplier(), recomposer)
            try {
                var renderedCount = -1
                composition.setContent {
                    val count = clickCount.intValue
                    SideEffect {
                        check(SetWindowTextW(button, "Compose Runtime clicks: $count") != 0)
                        renderedCount = count
                    }
                }
                ShowWindow(window, SW_SHOW)
                val started = TimeSource.Monotonic.markNow()
                val message = alloc<MSG>()
                if (smoke) {
                    check(renderedCount == 0)
                    SetActiveWindow(window)
                    SendMessageW(button, BM_CLICK.toUInt(), 0u, 0)
                    check(clickCount.intValue == 1) { "Win32 button did not notify its parent" }
                }
                while (true) {
                    val quit = dispatchMessages(message)
                    if (quit) {
                        check(!smoke) { "Window closed before recomposition" }
                        break
                    }
                    if (smoke && renderedCount == 1) {
                        val text = allocArray<WCHARVar>(64)
                        check(GetWindowTextW(button, text, 64) > 0)
                        check(text.toKString() == "Compose Runtime clicks: 1")
                        println("Win32 Compose Runtime smoke passed")
                        break
                    }
                    check(!smoke || started.elapsedNow().inWholeSeconds < 10) { "Recomposition timed out" }
                    Snapshot.sendApplyNotifications()
                    frames.sendFrame(started.elapsedNow().inWholeNanoseconds)
                    delay(16)
                }
            } finally {
                composition.dispose()
                recomposer.cancel()
                recomposeJob.join()
            }
        } finally {
            if (IsWindow(window) != 0) DestroyWindow(window)
            UnregisterClassW(WindowClass, instance)
        }
    }
}

private fun dispatchMessages(message: MSG): Boolean {
    while (PeekMessageW(message.ptr, null, 0u, 0u, PM_REMOVE.toUInt()) != 0) {
        if (message.message == WM_QUIT.toUInt()) return true
        TranslateMessage(message.ptr)
        DispatchMessageW(message.ptr)
    }
    return false
}
