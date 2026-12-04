package studio.kherry

import androidx.compose.ui.geometry.Rect
import io.github.vinceglb.filekit.FileKit
import io.github.vinceglb.filekit.cacheDir
import io.github.vinceglb.filekit.path
import kotlinx.cinterop.*
import okio.Path.Companion.toPath
import platform.windows.*
import kotlin.math.roundToInt

private val bridge by lazy { WebViewBridge() }

internal class Win32WebView(window: HWND, url: String) : AutoCloseable {
    private val handle = bridge.open(window, url)

    val status: Int get() = bridge.status(handle)

    fun resize(bounds: Rect) {
        bridge.bounds(
            handle, bounds.left.roundToInt(), bounds.top.roundToInt(),
            bounds.width.roundToInt(), bounds.height.roundToInt(),
        )
    }

    override fun close() = bridge.destroy(handle)
}

private typealias AllowUrl = CPointer<CFunction<(CPointer<WCHARVar>?) -> Int>>

private class WebViewBridge {
    private val module = checkNotNull(
        LoadLibraryExW(
            (windowsApplicationDirectory() / "KherryWebView.dll").toString(), null,
            (LOAD_LIBRARY_SEARCH_DLL_LOAD_DIR or LOAD_LIBRARY_SEARCH_SYSTEM32).toUInt(),
        ),
    ) { "无法加载 Windows 网页预览。" }

    private val create = symbol<CFunction<(
        HWND, CPointer<WCHARVar>, CPointer<WCHARVar>, AllowUrl,
    ) -> COpaquePointer?>>("kherry_webview_create")

    val status = symbol<CFunction<(COpaquePointer) -> Int>>("kherry_webview_status")
    val bounds = symbol<CFunction<(COpaquePointer, Int, Int, Int, Int) -> Unit>>("kherry_webview_bounds")
    val destroy = symbol<CFunction<(COpaquePointer) -> Unit>>("kherry_webview_destroy")

    fun open(owner: HWND, url: String): COpaquePointer = memScoped {
        val data = FileKit.cacheDir.path.toPath() / "webview2"
        checkNotNull(create(owner, url.wcstr.ptr, data.toString().wcstr.ptr, staticCFunction(::allowWebViewUrl))) {
            "无法初始化 Windows 网页预览。"
        }
    }

    private fun <T : CPointed> symbol(name: String): CPointer<T> =
        checkNotNull(GetProcAddress(module, name)) { "Windows 网页预览缺少入口 $name。" }.reinterpret()
}

private fun allowWebViewUrl(url: CPointer<WCHARVar>?): Int = runCatching {
    if (url?.toKString()?.let(::isEmbeddedPageAllowed) == true) 1 else 0
}.getOrDefault(0)
