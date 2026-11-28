package studio.kherry

import android.webkit.WebResourceError
import android.webkit.WebResourceRequest
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Modifier
import androidx.compose.ui.viewinterop.AndroidView

@Composable
internal actual fun EmbeddedPage(url: String, modifier: Modifier, failed: (String) -> Unit) {
    val report by rememberUpdatedState(failed)
    AndroidView(
        factory = { context ->
            WebView(context).apply {
                settings.javaScriptEnabled = true
                settings.domStorageEnabled = true
                settings.allowFileAccess = false
                settings.allowContentAccess = false
                settings.mixedContentMode = WebSettings.MIXED_CONTENT_NEVER_ALLOW
                webViewClient = object : WebViewClient() {
                    override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest): Boolean {
                        val allowed = isEmbeddedPageAllowed(request.url.toString())
                        if (!allowed && request.isForMainFrame) report("此导航地址不受支持，可使用外部浏览器打开。")
                        return !allowed
                    }

                    override fun onReceivedError(view: WebView, request: WebResourceRequest, error: WebResourceError) {
                        if (request.isForMainFrame) report(error.description.toString())
                    }
                }
                loadUrl(url)
            }
        },
        modifier = modifier,
        onRelease = {
            it.stopLoading()
            it.destroy()
        },
    )
}
