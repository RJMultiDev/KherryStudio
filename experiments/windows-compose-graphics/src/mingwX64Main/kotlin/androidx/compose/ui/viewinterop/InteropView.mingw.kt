package androidx.compose.ui.viewinterop

import platform.windows.HWND

/** A child Win32 window hosted by the Compose scene. */
actual class InteropView(val handle: HWND)

internal actual class InteropViewGroup(val parent: HWND)
