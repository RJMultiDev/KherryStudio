package studio.kherry

import android.os.Build
import io.ktor.client.plugins.api.createClientPlugin
import java.net.InetAddress

internal val LocalNetworkPermission = createClientPlugin("KherryLocalNetworkPermission") {
    onRequest { request, _ ->
        if (Build.VERSION.SDK_INT >= 37 && isPrivateNetworkHost(request.url.host)) {
            check(mayAccessLocalNetwork()) { "请在 Android 设置中允许 Kherry Studio 访问本地网络，再重试。" }
        }
    }
}

private fun isPrivateNetworkHost(host: String): Boolean {
    val address = host.removeSurrounding("[", "]").trimEnd('.').lowercase()
    if (address == "localhost" || address.isEmpty()) return false
    if (address.endsWith(".local")) return true
    if (address.none { it == '.' || it == ':' }) return true
    if (':' !in address && !address.all { it.isDigit() || it == '.' }) return false

    val numeric = runCatching { InetAddress.getByName(address) }.getOrNull() ?: return false
    if (numeric.isLoopbackAddress) return false
    if (numeric.isSiteLocalAddress || numeric.isLinkLocalAddress) return true
    return numeric.address.size == 16 && (numeric.address[0].toInt() and 0xfe) == 0xfc
}
