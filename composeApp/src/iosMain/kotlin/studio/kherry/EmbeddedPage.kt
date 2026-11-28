@file:OptIn(kotlinx.cinterop.ExperimentalForeignApi::class)

package studio.kherry

import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.viewinterop.UIKitView
import platform.Foundation.NSError
import platform.darwin.NSObject
import platform.Foundation.NSURL
import platform.Foundation.NSURLRequest
import platform.WebKit.*

@Composable
internal actual fun EmbeddedPage(url: String, modifier: Modifier, failed: (String) -> Unit) {
    val report by rememberUpdatedState(failed)
    val delegate = remember {
        object : NSObject(), WKNavigationDelegateProtocol {
            override fun webView(
                webView: WKWebView,
                decidePolicyForNavigationAction: WKNavigationAction,
                decisionHandler: (WKNavigationActionPolicy) -> Unit,
            ) {
                val address = decidePolicyForNavigationAction.request.URL?.absoluteString.orEmpty()
                val allowed = address == "about:blank" || isEmbeddedPageAllowed(address)
                if (!allowed) report("此导航地址不受支持，可使用外部浏览器打开。")
                decisionHandler(
                    if (allowed) WKNavigationActionPolicy.WKNavigationActionPolicyAllow
                    else WKNavigationActionPolicy.WKNavigationActionPolicyCancel,
                )
            }

            override fun webView(webView: WKWebView, didFailProvisionalNavigation: WKNavigation?, withError: NSError) {
                if (withError.code != -999L) report(withError.localizedDescription)
            }
        }
    }
    UIKitView(
        factory = {
            WKWebView().apply {
                navigationDelegate = delegate
                loadRequest(NSURLRequest(uRL = NSURL(string = url)))
            }
        },
        modifier = modifier,
        onRelease = { view ->
            view.navigationDelegate = null
            view.stopLoading()
        },
    )
}
