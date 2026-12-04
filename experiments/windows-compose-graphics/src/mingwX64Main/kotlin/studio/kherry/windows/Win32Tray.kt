package studio.kherry.windows

import kotlinx.cinterop.*
import platform.posix.memset
import platform.windows.*

internal const val trayMessage = WM_APP + 41
private val taskbarCreated by lazy { RegisterWindowMessageW("TaskbarCreated").toInt() }

internal class Win32Tray(
    private val window: HWND,
    private val title: String,
    private val onQuickAsk: () -> Unit,
    private val onExit: () -> Unit,
) : AutoCloseable {
    private var installed = setIcon(NIM_ADD)

    fun handles(message: Int): Boolean = message == trayMessage || message == taskbarCreated

    fun receive(message: Int, event: LPARAM) {
        if (message == taskbarCreated) {
            installed = setIcon(NIM_ADD)
            return
        }
        when (event.toInt()) {
            WM_LBUTTONUP -> {
                activateWindow()
                onQuickAsk()
            }
            WM_RBUTTONUP, WM_CONTEXTMENU -> openMenu()
        }
    }

    override fun close() {
        if (installed) setIcon(NIM_DELETE)
        installed = false
    }

    private fun setIcon(action: Int): Boolean = memScoped {
        val data = alloc<NOTIFYICONDATAW>()
        memset(data.ptr, 0, sizeOf<NOTIFYICONDATAW>().toULong())
        data.cbSize = sizeOf<NOTIFYICONDATAW>().toUInt()
        data.hWnd = window
        data.uID = 1u
        data.uFlags = (NIF_MESSAGE or NIF_ICON or NIF_TIP).toUInt()
        data.uCallbackMessage = trayMessage.toUInt()
        data.hIcon = LoadIconW(null, 32512L.toCPointer<WCHARVar>())
        title.take(127).forEachIndexed { index, character -> data.szTip[index] = character.code.toUShort() }
        Shell_NotifyIconW(action.toUInt(), data.ptr) != 0
    }

    private fun activateWindow() {
        ShowWindow(window, if (IsIconic(window) != 0) SW_RESTORE else SW_SHOW)
        SetForegroundWindow(window)
    }

    private fun openMenu() = memScoped {
        val menu = CreatePopupMenu() ?: return@memScoped
        try {
            AppendMenuW(menu, MF_STRING.toUInt(), 1u, "打开工作区")
            AppendMenuW(menu, MF_STRING.toUInt(), 2u, "快速问答")
            AppendMenuW(menu, MF_SEPARATOR.toUInt(), 0u, null)
            AppendMenuW(menu, MF_STRING.toUInt(), 3u, "退出")
            val cursor = alloc<POINT>()
            if (GetCursorPos(cursor.ptr) == 0) return@memScoped
            SetForegroundWindow(window)
            val action = TrackPopupMenu(
                menu, (TPM_RETURNCMD or TPM_NONOTIFY or TPM_RIGHTBUTTON).toUInt(),
                cursor.x, cursor.y, 0, window, null,
            )
            PostMessageW(window, WM_NULL.toUInt(), 0u, 0L)
            when (action) {
                1 -> activateWindow()
                2 -> {
                    activateWindow()
                    onQuickAsk()
                }
                3 -> onExit()
            }
        } finally {
            DestroyMenu(menu)
        }
    }
}
