@file:OptIn(kotlinx.cinterop.ExperimentalForeignApi::class)

package org.jetbrains.skiko

import kotlinx.cinterop.*
import org.jetbrains.skia.Canvas
import org.jetbrains.skia.PixelGeometry
import platform.windows.*

/** Native window that owns the paint message loop. */
class Win32SkiaWindow(val handle: HWND)

actual open class SkiaLayer {
    private var window: Win32SkiaWindow? = null

    actual var renderApi: GraphicsApi
        get() = GraphicsApi.SOFTWARE_COMPAT
        set(value) {
            require(value == GraphicsApi.SOFTWARE_COMPAT) { "The Win32 layer uses software rasterization" }
        }

    actual val contentScale: Float
        get() = window?.handle?.let { getDpiForWindow?.invoke(it)?.takeIf { dpi -> dpi != 0u } }
            ?.toFloat()?.div(96f) ?: 1f

    actual val pixelGeometry: PixelGeometry
        get() = PixelGeometry.UNKNOWN

    actual var fullscreen: Boolean
        get() = false
        set(value) {
            require(!value) { "Fullscreen requires Win32 window host support" }
        }

    actual val component: Any?
        get() = window

    actual var renderDelegate: SkikoRenderDelegate? = null

    actual fun attachTo(container: Any) {
        window = container as? Win32SkiaWindow ?: error("Expected a Win32SkiaWindow")
        needRender()
    }

    actual fun detach() {
        window = null
    }

    actual fun needRender(throttledToVsync: Boolean) {
        window?.handle?.let { InvalidateRect(it, null, 0) }
    }

    @Deprecated("Use needRender() instead", ReplaceWith("needRender()"))
    actual fun needRedraw() = needRender()

    internal actual fun draw(canvas: Canvas) {
        val handle = window?.handle ?: return
        memScoped {
            val rect = alloc<RECT>()
            if (GetClientRect(handle, rect.ptr) != 0) {
                renderDelegate?.onRender(canvas, rect.right - rect.left, rect.bottom - rect.top, currentNanoTime())
            }
        }
    }
}

actual val currentSystemTheme: SystemTheme
    get() = SystemTheme.UNKNOWN

private val getDpiForWindow by lazy {
    GetModuleHandleW("user32.dll")
        ?.let { GetProcAddress(it, "GetDpiForWindow") }
        ?.reinterpret<CFunction<(HWND) -> UInt>>()
}
