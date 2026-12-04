package androidx.compose.ui.platform

import kotlinx.cinterop.rawValue
import platform.windows.GetActiveWindow
import platform.windows.SW_SHOWNORMAL
import platform.windows.ShellExecuteW

internal actual fun createPlatformUriHandler(): UriHandler = object : UriHandler {
    override fun openUri(uri: String) {
        require(uri.isNotBlank() && '\u0000' !in uri) { "Invalid URI" }
        val result = ShellExecuteW(GetActiveWindow(), "open", uri, null, null, SW_SHOWNORMAL)
        require(result.rawValue.toLong() > 32) { "Windows could not open the URI" }
    }
}
