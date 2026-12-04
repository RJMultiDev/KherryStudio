package studio.kherry.windows

import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.LocalSystemTheme
import androidx.compose.ui.SystemTheme
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.isSpecified
import androidx.compose.ui.graphics.asComposeCanvas
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEvent
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.pointer.*
import androidx.compose.ui.platform.FrameRecomposer
import androidx.compose.ui.platform.PlatformContext
import androidx.compose.ui.platform.PlatformTextInputMethodRequest
import androidx.compose.ui.platform.WindowInfoImpl
import androidx.compose.ui.scene.CanvasLayersComposeScene
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.toDpSize
import kotlinx.cinterop.*
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import platform.windows.*
import kotlin.coroutines.CoroutineContext
import kotlin.time.TimeSource

private const val composeWindowClass = "KherryComposeNativeWindow"
private val windowHosts = mutableMapOf<HWND, Win32WindowHost>()
private var mainWindow: HWND? = null
private var windowDispatcher: CoroutineContext? = null
private val LocalWin32Window = staticCompositionLocalOf<HWND> { error("No Win32 Compose window") }

@Composable
fun currentWin32Window(): HWND = LocalWin32Window.current

/** Registers a file-drop destination for one Win32 scene. */
fun registerWin32FileDropTarget(window: HWND, target: (Offset, List<String>) -> Boolean): AutoCloseable =
    checkNotNull(windowHosts[window]) { "A Win32 Compose window must be active" }.fileDrop.add(target)

fun attachWin32Tray(window: HWND, title: String, onQuickAsk: () -> Unit, onExit: () -> Unit): AutoCloseable {
    val host = checkNotNull(windowHosts[window])
    check(host.tray == null) { "The Win32 window already owns a notification icon" }
    val tray = Win32Tray(window, title, onQuickAsk, onExit)
    host.tray = tray
    return AutoCloseable {
        if (host.tray === tray) host.tray = null
        tray.close()
    }
}

class Win32OwnedComposeWindow internal constructor(private val handle: HWND) : AutoCloseable {
    fun update(title: String, pinned: Boolean) {
        if (IsWindow(handle) == 0) return
        SetWindowTextW(handle, title)
        SetWindowPos(
            handle, (if (pinned) -1L else -2L).toCPointer<HWND__>(),
            0, 0, 0, 0, (SWP_NOMOVE or SWP_NOSIZE or SWP_NOACTIVATE).toUInt(),
        )
    }

    override fun close() = closeHost(handle)
}

fun openWin32OwnedComposeWindow(
    owner: HWND,
    title: String,
    pinned: Boolean,
    onCloseRequest: () -> Boolean,
    content: @Composable () -> Unit,
): Win32OwnedComposeWindow {
    val dispatcher = checkNotNull(windowDispatcher) { "No Win32 Compose message loop" }
    val instance = checkNotNull(GetModuleHandleW(null))
    val window = checkNotNull(
        CreateWindowExW(
            0u, composeWindowClass, title, (WS_OVERLAPPEDWINDOW or WS_CLIPCHILDREN).toUInt(),
            CW_USEDEFAULT, CW_USEDEFAULT, 940, 720, owner, null, instance, null,
        ),
    ) { "CreateWindowExW for owned window failed: ${GetLastError()}" }
    try {
        val host = Win32WindowHost(window, dispatcher, onFrame = null, onCloseRequest = onCloseRequest)
        windowHosts[window] = host
        host.setContent(content)
        val owned = Win32OwnedComposeWindow(window)
        owned.update(title, pinned)
        ShowWindow(window, SW_SHOW)
        InvalidateRect(window, null, 0)
        return owned
    } catch (failure: Throwable) {
        closeHost(window)
        throw failure
    }
}

private fun closeHost(window: HWND) {
    val host = windowHosts.remove(window)
    try {
        host?.close()
    } finally {
        if (IsWindow(window) != 0) DestroyWindow(window)
    }
}

/** Runs a Windows window and its Compose scene on the caller's thread. */
fun win32ComposeApplication(
    title: String,
    width: Int = 1100,
    height: Int = 750,
    onCloseRequest: (() -> Boolean)? = null,
    content: @Composable () -> Unit,
) = runWin32ComposeApplication(title, width, height, content, onFrame = null, onCloseRequest = onCloseRequest)

/** Closes the window after its close-request handler has finished saving. */
fun closeWin32ComposeApplication() {
    val window = mainWindow ?: return
    check(DestroyWindow(window) != 0) { "Could not close the Win32 window" }
}

internal fun runWin32ComposeApplication(
    title: String,
    width: Int,
    height: Int,
    content: @Composable () -> Unit,
    onFrame: ((HWND, Win32Raster) -> Unit)?,
    onCloseRequest: (() -> Boolean)? = null,
) = runBlocking {
    check(mainWindow == null) { "A Win32 Compose window loop is already running" }
    memScoped {
        val instance = checkNotNull(GetModuleHandleW(null))
        enablePerMonitorDpi()
        val windowClass = alloc<WNDCLASSW>().apply {
            style = 0u
            lpfnWndProc = staticCFunction(::composeWindowProc)
            cbClsExtra = 0
            cbWndExtra = 0
            hInstance = instance
            hIcon = null
            hCursor = null
            hbrBackground = null
            lpszMenuName = null
            lpszClassName = composeWindowClass.wcstr.ptr
        }
        check(RegisterClassW(windowClass.ptr).toInt() != 0) { "RegisterClassW failed: ${GetLastError()}" }
        try {
            val window = checkNotNull(
                CreateWindowExW(
                    0u, composeWindowClass, title, (WS_OVERLAPPEDWINDOW or WS_CLIPCHILDREN).toUInt(),
                    CW_USEDEFAULT, CW_USEDEFAULT, width, height, null, null, instance, null,
                ),
            ) { "CreateWindowExW failed: ${GetLastError()}" }
            try {
                installWin32MainDispatcher(coroutineContext).use {
                    runWindowHost(window, coroutineContext, content, onFrame, onCloseRequest)
                }
            } finally {
                if (IsWindow(window) != 0) DestroyWindow(window)
            }
        } finally {
            UnregisterClassW(composeWindowClass, instance)
        }
    }
}

private suspend fun MemScope.runWindowHost(
    window: HWND,
    coroutineContext: CoroutineContext,
    content: @Composable () -> Unit,
    onFrame: ((HWND, Win32Raster) -> Unit)?,
    onCloseRequest: (() -> Boolean)?,
) {
    val host = Win32WindowHost(window, coroutineContext, onFrame, onCloseRequest)
    windowHosts[window] = host
    mainWindow = window
    windowDispatcher = coroutineContext
    try {
        host.setContent(content)
        ShowWindow(window, SW_SHOW)
        InvalidateRect(window, null, 0)
        val message = alloc<MSG>()
        while (true) {
            val done = dispatchMessages(message)
            windowHosts.values.firstNotNullOfOrNull(Win32WindowHost::failure)?.let { throw it }
            if (done) break
            delay(4)
        }
    } finally {
        try {
            closeHost(window)
            windowHosts.keys.toList().forEach(::closeHost)
        } finally {
            mainWindow = null
            windowDispatcher = null
        }
    }
}

private fun composeWindowProc(window: HWND?, message: UINT, wParam: WPARAM, lParam: LPARAM): LRESULT {
    val host = windowHosts[window]
    if (host == null) return DefWindowProcW(window, message, wParam, lParam)
    return try {
        host.dispatch(message.toInt(), wParam, lParam) ?: DefWindowProcW(window, message, wParam, lParam)
    } catch (failure: Throwable) {
        host.failure = failure
        PostQuitMessage(1)
        0
    }
}

private fun dispatchMessages(message: MSG): Boolean {
    // Yield to Compose effects even when the system is sending a continuous stream of input.
    repeat(128) {
        if (PeekMessageW(message.ptr, null, 0u, 0u, PM_REMOVE.toUInt()) == 0) return false
        if (message.message == WM_QUIT.toUInt()) return true
        if (message.message == WM_KEYDOWN.toUInt() && message.wParam == VK_PROCESSKEY.toULong()) {
            windowHosts[message.hwnd]?.observeImeProcessedKey()
        }
        if (message.message != WM_SYSKEYDOWN.toUInt() || message.wParam !in 0x31uL..0x39uL) {
            TranslateMessage(message.ptr)
        }
        DispatchMessageW(message.ptr)
    }
    return false
}

private class Win32WindowHost(
    val window: HWND,
    coroutineContext: CoroutineContext,
    private val onFrame: ((HWND, Win32Raster) -> Unit)?,
    private val onCloseRequest: (() -> Boolean)?,
) : AutoCloseable {
    private val clock = TimeSource.Monotonic.markNow()
    private val touch = Win32Touch(window)
    val fileDrop = Win32FileDrop(window)
    private val context = Win32PlatformContext(window)
    private val systemTheme = mutableStateOf(readSystemTheme())
    private val recomposer = FrameRecomposer(coroutineContext, ::invalidate)
    private val scene = CanvasLayersComposeScene(
        frameRecomposer = recomposer,
        density = windowDensity(window),
        platformContext = context,
        invalidateLayout = ::invalidate,
        invalidateDraw = ::invalidate,
    )
    private var mouseCaptured = false
    private var trackingMouseLeave = false
    private var lastMousePosition = Offset.Zero
    private var highSurrogate: Char? = null
    private var imeReturnPressed = false
    private var raster: Win32Raster? = null
    var tray: Win32Tray? = null
    var failure: Throwable? = null

    private fun invalidate() {
        InvalidateRect(window, null, 0)
    }

    fun setContent(content: @Composable () -> Unit) = scene.setContent {
        CompositionLocalProvider(
            LocalWin32Window provides window,
            LocalSystemTheme provides systemTheme.value,
            content = content,
        )
    }

    fun dispatch(message: Int, wParam: WPARAM, lParam: LPARAM): LRESULT? {
        tray?.takeIf { it.handles(message) }?.let {
            it.receive(message, lParam)
            return 0
        }
        when (message) {
            WM_CLOSE -> return if (onCloseRequest?.invoke() == false) 0 else null
            WM_DESTROY -> if (window == mainWindow) PostQuitMessage(0)
            WM_ERASEBKGND -> return 1
            WM_PAINT -> paint()
            WM_SIZE, WM_TIMER -> invalidate()
            WM_SETTINGCHANGE, WM_THEMECHANGED -> {
                systemTheme.value = readSystemTheme()
                return null
            }
            WM_DPICHANGED -> resizeForDpi(lParam)
            WM_SETFOCUS -> context.windowInfo.isWindowFocused = true
            WM_KILLFOCUS -> {
                context.windowInfo.isWindowFocused = false
                context.textInputService.finishComposition()
                highSurrogate = null
                imeReturnPressed = false
                cancelPointers()
                if (GetCapture() == window) ReleaseCapture()
            }
            WM_CANCELMODE -> {
                cancelPointers()
                return null // DefWindowProc releases capture and cancels native menu and scrollbar tracking.
            }
            WM_CAPTURECHANGED -> if (mouseCaptured) cancelPointers()
            WM_DROPFILES -> wParam.toLong().toCPointer<HDROP__>()?.let(fileDrop::receive)
            WM_IME_SETCONTEXT -> {
                if (!context.textInputService.isActive) return null
                return DefWindowProcW(window, message.toUInt(), wParam, lParam and ISC_SHOWUICOMPOSITIONWINDOW.toLong().inv())
            }
            WM_IME_STARTCOMPOSITION -> {
                if (!context.textInputService.isActive) return null
                context.textInputService.startComposition()
            }
            WM_IME_COMPOSITION -> {
                if (!context.textInputService.isActive) return null
                context.textInputService.updateComposition(lParam)
            }
            WM_IME_ENDCOMPOSITION -> {
                if (!context.textInputService.isActive) return null
                context.textInputService.finishComposition()
            }
            WM_TOUCH -> {
                if (!touch.registered) return null
                val input: HTOUCHINPUT = lParam.toCPointer() ?: return 0
                touch.receive(wParam.toInt() and 0xffff, input) { event, active ->
                    scene.sendPointerEvent(event, active, keyboardModifiers = context.refreshModifiers())
                }
            }
            WM_SETCURSOR -> return if (lParam.toInt() and 0xffff == HTCLIENT) {
                context.updateCursor()
                1
            } else {
                null
            }
            WM_MOUSELEAVE -> {
                trackingMouseLeave = false
                if (!mouseCaptured) {
                    scene.sendPointerEvent(
                        PointerEventType.Exit, lastMousePosition, buttons = PointerButtons(),
                        keyboardModifiers = context.refreshModifiers(),
                    )
                }
            }
            WM_MOUSEMOVE, WM_LBUTTONDOWN, WM_LBUTTONUP, WM_RBUTTONDOWN, WM_RBUTTONUP,
            WM_MBUTTONDOWN, WM_MBUTTONUP, WM_MOUSEWHEEL, WM_MOUSEHWHEEL -> mouse(message, wParam, lParam)
            WM_APPCOMMAND -> {
                val source = wParam.toLong().toCPointer<HWND__>()
                return if (!mouseCaptured && source == window && appCommand(lParam)) 1 else null
            }
            WM_KEYDOWN, WM_SYSKEYDOWN, WM_KEYUP, WM_SYSKEYUP, WM_CHAR, WM_UNICHAR -> {
                if (message == WM_UNICHAR && wParam.toInt() == UNICODE_NOCHAR) return 1
                if (!key(message, wParam, lParam)) return null
            }
            else -> return null
        }
        return 0
    }

    private fun paint() = memScoped {
        val paint = alloc<PAINTSTRUCT>()
        val dc = BeginPaint(window, paint.ptr) ?: return@memScoped
        try {
            val rect = alloc<RECT>()
            check(GetClientRect(window, rect.ptr) != 0)
            val size = IntSize(rect.right - rect.left, rect.bottom - rect.top)
            if (size.width <= 0 || size.height <= 0) return@memScoped
            val density = windowDensity(window)
            scene.size = size
            scene.density = density
            context.windowInfo.containerSize = size
            context.windowInfo.containerDpSize = size.toDpSize(density)
            val buffer = raster?.takeIf { it.size == size } ?: Win32Raster(size).also {
                raster?.close()
                raster = it
            }
            recomposer.performFrame(clock.elapsedNow().inWholeNanoseconds)
            scene.measureAndLayout()
            buffer.surface.canvas.clear(0xffffffffu.toInt())
            scene.draw(buffer.surface.canvas.asComposeCanvas())
            buffer.present(dc)
            onFrame?.invoke(window, buffer)
        } finally {
            EndPaint(window, paint.ptr)
        }
        if (recomposer.hasPendingWork() || scene.hasPendingDraw || scene.hasPendingMeasureOrLayout) invalidate()
    }

    private fun resizeForDpi(lParam: LPARAM) {
        val rect = lParam.toCPointer<RECT>()?.pointed ?: return
        SetWindowPos(
            window, null, rect.left, rect.top, rect.right - rect.left, rect.bottom - rect.top,
            (SWP_NOZORDER or SWP_NOACTIVATE).toUInt(),
        )
        invalidate()
    }

    private fun mouse(message: Int, wParam: WPARAM, lParam: LPARAM) {
        // Digitizer messages also generate compatibility mouse events. Forward only the touch event.
        if (touch.registered && touchMouseEvent()) return
        val flags = wParam.toInt() and 0xffff
        val buttons = PointerButtons(
            isPrimaryPressed = flags and MK_LBUTTON != 0,
            isSecondaryPressed = flags and MK_RBUTTON != 0,
            isTertiaryPressed = flags and MK_MBUTTON != 0,
        )
        val button = when (message) {
            WM_LBUTTONDOWN, WM_LBUTTONUP -> PointerButton.Primary
            WM_RBUTTONDOWN, WM_RBUTTONUP -> PointerButton.Secondary
            WM_MBUTTONDOWN, WM_MBUTTONUP -> PointerButton.Tertiary
            else -> null
        }
        val scrolling = message == WM_MOUSEWHEEL || message == WM_MOUSEHWHEEL
        val event = when (message) {
            WM_LBUTTONDOWN, WM_RBUTTONDOWN, WM_MBUTTONDOWN -> PointerEventType.Press
            WM_LBUTTONUP, WM_RBUTTONUP, WM_MBUTTONUP -> PointerEventType.Release
            WM_MOUSEWHEEL, WM_MOUSEHWHEEL -> PointerEventType.Scroll
            else -> PointerEventType.Move
        }
        if (event == PointerEventType.Press) {
            SetFocus(window)
            SetCapture(window)
            mouseCaptured = GetCapture() == window
        }
        val position = positionFromMessage(lParam, fromScreen = scrolling)
        lastMousePosition = position
        if (message == WM_MOUSEMOVE && !mouseCaptured) trackMouseLeave()
        val scroll = if (scrolling) {
            val steps = (wParam.toLong() shr 16).toShort().toFloat() / WHEEL_DELTA
            if (message == WM_MOUSEHWHEEL) Offset(steps, 0f) else Offset(0f, -steps)
        } else {
            Offset.Zero
        }
        scene.sendPointerEvent(
            event, position, scroll,
            buttons = buttons, button = button, keyboardModifiers = context.refreshModifiers(),
        )
        if (event == PointerEventType.Release &&
            flags and (MK_LBUTTON or MK_RBUTTON or MK_MBUTTON) == 0 &&
            GetCapture() == window
        ) {
            mouseCaptured = false
            ReleaseCapture()
            trackMouseLeave()
        }
    }

    private fun trackMouseLeave() {
        if (trackingMouseLeave) return
        trackingMouseLeave = memScoped {
            val tracker = alloc<TRACKMOUSEEVENT>()
            tracker.cbSize = sizeOf<TRACKMOUSEEVENT>().toUInt()
            tracker.dwFlags = TME_LEAVE.toUInt()
            tracker.hwndTrack = window
            tracker.dwHoverTime = 0u
            TrackMouseEvent(tracker.ptr) != 0
        }
    }

    private fun positionFromMessage(lParam: LPARAM, fromScreen: Boolean): Offset = memScoped {
        val point = alloc<POINT>()
        point.x = lParam.toShort().toInt()
        point.y = (lParam shr 16).toShort().toInt()
        if (fromScreen) ScreenToClient(window, point.ptr)
        Offset(point.x.toFloat(), point.y.toFloat())
    }

    private fun appCommand(lParam: LPARAM): Boolean {
        // DefWindowProc turns a side-button release into a browser navigation command.
        val command = (lParam ushr 16).toUShort().toInt() and FAPPCOMMAND_MASK.toInt().inv()
        val key = when (command) {
            APPCOMMAND_BROWSER_BACKWARD -> Key.Back
            APPCOMMAND_BROWSER_FORWARD -> Key.Forward
            else -> return false
        }
        val modifiers = context.refreshModifiers()
        val handled = sendKey(key, KeyEventType.KeyDown, modifiers)
        sendKey(key, KeyEventType.KeyUp, modifiers)
        return handled
    }

    private fun key(message: Int, wParam: WPARAM, lParam: LPARAM): Boolean {
        val virtualKey = wParam.toInt()
        val character = message == WM_CHAR || message == WM_UNICHAR
        if (character && virtualKey < 32) return false
        val keyUp = message == WM_KEYUP || message == WM_SYSKEYUP
        if (!character && virtualKey == VK_PROCESSKEY) return false
        if (!character && virtualKey == VK_RETURN && imeHandlesReturn(keyUp, lParam)) return false
        val codePoint = when (message) {
            WM_CHAR -> utf16CodePoint(virtualKey.toChar()) ?: return true
            WM_UNICHAR -> virtualKey
            else -> 0
        }
        val extended = lParam and (1L shl 24) != 0L
        val key = when (virtualKey) {
            VK_SHIFT -> MapVirtualKeyW(((lParam shr 16) and 0xff).toUInt(), 3u).toLong()
            VK_CONTROL -> if (extended) VK_RCONTROL.toLong() else VK_LCONTROL.toLong()
            VK_MENU -> if (extended) VK_RMENU.toLong() else VK_LMENU.toLong()
            VK_RETURN -> if (extended) 0x10dL else VK_RETURN.toLong()
            else -> virtualKey.toLong()
        }
        val type = if (keyUp) KeyEventType.KeyUp else KeyEventType.KeyDown
        return sendKey(if (character) Key.Unknown else Key(key), type, context.refreshModifiers(), codePoint)
    }

    fun observeImeProcessedKey() {
        // TranslateMessage replaces the original key, so inspect it before translation.
        if (ImmGetVirtualKey(window) == VK_RETURN.toUInt()) imeReturnPressed = true
    }

    private fun imeHandlesReturn(keyUp: Boolean, lParam: LPARAM): Boolean {
        if (keyUp) {
            val handled = imeReturnPressed
            imeReturnPressed = false
            return handled
        }
        // Keep repeats of a candidate-confirmation key out of Compose after the IME commits it.
        if (context.textInputService.isComposing) imeReturnPressed = true
        else if (lParam and (1L shl 30) == 0L) imeReturnPressed = false
        return imeReturnPressed
    }

    private fun sendKey(key: Key, type: KeyEventType, input: PointerKeyboardModifiers, codePoint: Int = 0): Boolean =
        scene.sendKeyEvent(
            KeyEvent(
                key = key,
                type = type,
                codePoint = codePoint,
                isShiftPressed = input.isShiftPressed,
                isAltPressed = input.isAltPressed,
                isCtrlPressed = input.isCtrlPressed,
                isMetaPressed = input.isMetaPressed,
            ),
        )

    private fun utf16CodePoint(unit: Char): Int? {
        val pending = highSurrogate
        highSurrogate = null
        if (unit.isHighSurrogate()) {
            highSurrogate = unit
            return null
        }
        if (unit.isLowSurrogate()) {
            if (pending == null) return 0xfffd
            return ((pending.code - 0xd800) shl 10) + unit.code - 0xdc00 + 0x10000
        }
        return unit.code
    }

    private fun cancelPointers() {
        touch.clear()
        mouseCaptured = false
        scene.cancelPointerInput()
    }

    private fun touchMouseEvent(): Boolean =
        GetMessageExtraInfo().toLong() and 0xffffff80L == 0xff515780L

    override fun close() {
        tray?.close()
        tray = null
        fileDrop.close()
        touch.close()
        scene.close()
        recomposer.close()
        raster?.close()
    }
}

private class Win32PlatformContext(private val window: HWND) : PlatformContext.Empty() {
    override val windowInfo = WindowInfoImpl()
    override val textInputService = Win32TextInput(window)

    override suspend fun startInputMethod(request: PlatformTextInputMethodRequest): Nothing =
        textInputService.handleInputMethod(request)

    private var cursor = 32512

    override fun requestFocus(): Boolean {
        SetFocus(window)
        return GetFocus() == window
    }

    override fun setPointerIcon(pointerIcon: PointerIcon) {
        cursor = (pointerIcon as? Win32PointerIcon)?.resourceId ?: 32512
        updateCursor()
    }

    fun updateCursor() {
        SetCursor(LoadCursorW(null, cursor.toLong().toCPointer<WCHARVar>()))
    }

    override fun convertLocalToScreenPosition(localPosition: Offset): Offset = memScoped {
        convertPosition(localPosition) { ClientToScreen(window, it) }
    }

    override fun convertScreenToLocalPosition(positionOnScreen: Offset): Offset = memScoped {
        convertPosition(positionOnScreen) { ScreenToClient(window, it) }
    }

    private fun MemScope.convertPosition(position: Offset, convert: (CPointer<POINT>) -> Int): Offset {
        if (!position.isSpecified) return Offset.Unspecified
        val point = alloc<POINT>()
        point.x = position.x.toInt()
        point.y = position.y.toInt()
        return if (convert(point.ptr) == 0) Offset.Unspecified else Offset(point.x.toFloat(), point.y.toFloat())
    }

    fun refreshModifiers(): PointerKeyboardModifiers = PointerKeyboardModifiers(
        isCtrlPressed = pressed(VK_CONTROL),
        isAltPressed = pressed(VK_MENU),
        isShiftPressed = pressed(VK_SHIFT),
        isMetaPressed = pressed(VK_LWIN) || pressed(VK_RWIN),
        isCapsLockOn = GetKeyState(VK_CAPITAL).toInt() and 1 != 0,
        isScrollLockOn = GetKeyState(VK_SCROLL).toInt() and 1 != 0,
        isNumLockOn = GetKeyState(VK_NUMLOCK).toInt() and 1 != 0,
    ).also { windowInfo.keyboardModifiers = it }

    private fun pressed(key: Int): Boolean = GetKeyState(key) < 0
}

private fun enablePerMonitorDpi() {
    val user32 = GetModuleHandleW("user32.dll") ?: return
    val enable = GetProcAddress(user32, "SetProcessDpiAwarenessContext")
        ?.reinterpret<CFunction<(COpaquePointer?) -> Int>>() ?: return
    enable((-4L).toCPointer<CPointed>()) // PER_MONITOR_AWARE_V2
}

private val getDpiForWindow by lazy {
    GetModuleHandleW("user32.dll")
        ?.let { GetProcAddress(it, "GetDpiForWindow") }
        ?.reinterpret<CFunction<(HWND) -> UInt>>()
}

private fun windowDensity(window: HWND): Density =
    Density((getDpiForWindow?.invoke(window)?.takeIf { it != 0u } ?: 96u).toFloat() / 96f)


private fun readSystemTheme(): SystemTheme = memScoped {
    val data = alloc<DWORDVar>()
    val size = alloc<DWORDVar>().apply { value = sizeOf<DWORDVar>().toUInt() }
    val status = RegGetValueW(
        HKEY_CURRENT_USER,
        "Software\\Microsoft\\Windows\\CurrentVersion\\Themes\\Personalize",
        "AppsUseLightTheme",
        RRF_RT_REG_DWORD.toUInt(), null, data.ptr, size.ptr,
    )
    if (status == ERROR_SUCCESS && data.value == 0u) SystemTheme.Dark else SystemTheme.Light
}
