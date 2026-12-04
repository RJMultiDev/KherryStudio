package studio.kherry

import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.awt.awtEventOrNull
import androidx.compose.ui.unit.dp
import androidx.room.Room
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.painter.Painter
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.window.Tray
import androidx.compose.ui.window.Window
import androidx.compose.ui.window.application
import androidx.compose.ui.window.rememberWindowState
import io.github.vinceglb.filekit.dialogs.FileKitDialogParent
import io.github.vinceglb.filekit.dialogs.FileKitDialogSettings
import io.ktor.client.HttpClient
import io.ktor.client.engine.java.Java
import java.awt.KeyEventDispatcher
import java.awt.KeyboardFocusManager
import java.awt.event.KeyEvent as AwtKeyEvent
import java.nio.file.Files
import java.nio.file.NoSuchFileException
import java.nio.file.Path

fun main() = application {
    var closeRequested by remember { mutableStateOf(false) }
    var quickRequests by remember { mutableStateOf(0) }
    var focusRequests by remember { mutableStateOf(0) }
    val windowState = rememberWindowState(width = 1100.dp, height = 760.dp)
    if (java.awt.SystemTray.isSupported()) {
        Tray(
            icon = WorkspaceTrayIcon,
            tooltip = "Kherry Studio",
            onAction = {
                windowState.isMinimized = false
                focusRequests++
                quickRequests++
            },
            menu = {
                Item("打开工作区", onClick = { windowState.isMinimized = false; focusRequests++ })
                Item("快速问答", onClick = { windowState.isMinimized = false; focusRequests++; quickRequests++ })
                Item("退出", onClick = { closeRequested = true })
            },
        )
    }
    Window(
        onCloseRequest = { closeRequested = true },
        title = "Kherry Studio",
        state = windowState,
    ) {
        LaunchedEffect(focusRequests) {
            if (focusRequests > 0) {
                window.toFront()
                window.requestFocus()
            }
        }
        val numberKeys = remember(window) { NumberedTabKeys() }
        DisposableEffect(numberKeys) {
            val manager = KeyboardFocusManager.getCurrentKeyboardFocusManager()
            manager.addKeyEventDispatcher(numberKeys)
            window.addWindowFocusListener(numberKeys)
            onDispose {
                window.removeWindowFocusListener(numberKeys)
                manager.removeKeyEventDispatcher(numberKeys)
            }
        }
        WithCodeFileDialogParent(window) {
            Studio(closeRequested, quickRequests, numberedTabShortcut = { event, select ->
                numberKeys.handle(event.awtEventOrNull, select)
            }) { saved ->
                if (saved) {
                    stopEmbeddedWebEngine()
                    closeCodexService()
                    exitApplication()
                } else closeRequested = false
            }
        }
    }
}

// AWT delivers a separate KEY_TYPED even after Compose consumes the shortcut press.
internal class NumberedTabKeys : java.awt.event.WindowAdapter(), KeyEventDispatcher {
    private val systemKeys = mutableSetOf<Int>()
    private var handledPress: AwtKeyEvent? = null

    fun handle(key: AwtKeyEvent?, select: (Int) -> Boolean): Boolean {
        if (key == null || systemKeys.isNotEmpty() || !key.isAltDown || key.isAltGraphDown || key.isControlDown || key.isShiftDown ||
            key.isMetaDown || key.keyLocation != AwtKeyEvent.KEY_LOCATION_STANDARD ||
            key.keyCode !in AwtKeyEvent.VK_1..AwtKeyEvent.VK_9) return false
        if (!select(key.keyCode - AwtKeyEvent.VK_1)) return false
        handledPress = key
        key.consume()
        return true
    }

    override fun dispatchKeyEvent(event: AwtKeyEvent): Boolean {
        // X11 reports Super as VK_WINDOWS without setting META_DOWN_MASK on the digit.
        if (event.keyCode == AwtKeyEvent.VK_WINDOWS) {
            when (event.id) {
                AwtKeyEvent.KEY_PRESSED -> systemKeys.add(event.keyLocation)
                AwtKeyEvent.KEY_RELEASED -> systemKeys.remove(event.keyLocation)
            }
        }
        val press = handledPress ?: return false
        handledPress = null
        if (event.id != AwtKeyEvent.KEY_TYPED || event.component !== press.component ||
            event.keyChar != press.keyChar) return false
        event.consume()
        return true
    }

    override fun windowLostFocus(event: java.awt.event.WindowEvent) {
        systemKeys.clear()
        handledPress = null
    }
}

internal actual fun createHttpClient() = HttpClient(Java) { configureChatHttp() }

internal val studioDirectory: Path by lazy {
    val home = Path.of(System.getProperty("user.home"))
    val root = if (System.getProperty("os.name").startsWith("Windows", ignoreCase = true)) {
        System.getenv("LOCALAPPDATA")?.takeIf { it.isNotBlank() }?.let(Path::of)
            ?: home.resolve("AppData/Local")
    } else {
        System.getenv("XDG_DATA_HOME")?.takeIf { it.isNotBlank() }?.let(Path::of)
            ?.takeIf { it.isAbsolute } ?: home.resolve(".local/share")
    }
    root.resolve("KherryStudio")
}

internal actual fun readStudioFile(): String? = try {
    Files.readString(studioDirectory.resolve("studio.json"))
} catch (_: NoSuchFileException) {
    null
}

internal actual fun studioDatabaseBuilder(): androidx.room.RoomDatabase.Builder<StudioDatabase> {
    Files.createDirectories(studioDirectory)
    return Room.databaseBuilder<StudioDatabase>(studioDirectory.resolve("studio.db").toString())
}

internal actual fun copyText(text: String) {
    val clipboard = java.awt.Toolkit.getDefaultToolkit().systemClipboard
    clipboard.setContents(java.awt.datatransfer.StringSelection(text), null)
}

private var speechClip: javax.sound.sampled.Clip? = null

internal actual fun playSpeech(bytes: ByteArray) {
    stopSpeech()
    val clip = javax.sound.sampled.AudioSystem.getClip()
    try {
        val input = java.io.ByteArrayInputStream(bytes)
        javax.sound.sampled.AudioSystem.getAudioInputStream(input).use { clip.open(it) }
        speechClip = clip
        clip.start()
    } catch (failure: Exception) {
        clip.close()
        throw failure
    }
}

internal actual fun stopSpeech() {
    speechClip?.close()
    speechClip = null
}

internal actual val canDetachWorkspaceWindow: Boolean = true
internal actual val supportsDesktopScale: Boolean = true

@androidx.compose.runtime.Composable
internal actual fun DetachedWorkspaceWindow(
    title: String,
    pinned: Boolean,
    close: () -> Unit,
    content: @androidx.compose.runtime.Composable () -> Unit,
) {
    Window(
        onCloseRequest = close, title = title, alwaysOnTop = pinned,
        state = rememberWindowState(width = 700.dp, height = 580.dp),
    ) { WithCodeFileDialogParent(window, content) }
}

@Composable
private fun WithCodeFileDialogParent(window: java.awt.Window, content: @Composable () -> Unit) {
    DesktopNativeTouch(window)
    val settings = remember(window) {
        FileKitDialogSettings(title = "保存代码", parent = FileKitDialogParent.awt(window))
    }
    CompositionLocalProvider(LocalCodeFileDialogSettings provides settings, content = content)
}

internal actual fun chatImageSaveDialogSettings(): FileKitDialogSettings {
    val focus = KeyboardFocusManager.getCurrentKeyboardFocusManager()
    val owner = focus.focusedWindow ?: focus.activeWindow
    return if (owner == null) FileKitDialogSettings(title = "保存原图")
    else FileKitDialogSettings(title = "保存原图", parent = FileKitDialogParent.awt(owner))
}

internal actual fun clipboardText(): String? = runCatching {
    java.awt.Toolkit.getDefaultToolkit().systemClipboard
        .getData(java.awt.datatransfer.DataFlavor.stringFlavor) as? String
}.getOrNull()

private object WorkspaceTrayIcon : Painter() {
    override val intrinsicSize = Size(32f, 32f)

    override fun DrawScope.onDraw() {
        drawRoundRect(Color(0xFF30674B), cornerRadius = CornerRadius(size.minDimension * 0.23f))
        val x = size.width * 0.31f
        val y = size.height * 0.5f
        val spacing = size.width * 0.19f
        repeat(3) { index ->
            drawCircle(Color.White, radius = size.minDimension * 0.07f, center = Offset(x + index * spacing, y))
        }
    }
}
