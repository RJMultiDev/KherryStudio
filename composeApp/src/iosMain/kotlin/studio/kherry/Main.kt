@file:OptIn(kotlinx.cinterop.ExperimentalForeignApi::class, kotlinx.cinterop.BetaInteropApi::class)

package studio.kherry

import androidx.compose.ui.window.ComposeUIViewController
import kotlinx.coroutines.suspendCancellableCoroutine
import platform.Foundation.*
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

fun makeMainViewController() = ComposeUIViewController { Studio() }

internal actual suspend fun postJson(url: String, key: String, body: String): Pair<Int, String> =
    suspendCancellableCoroutine { continuation ->
        val address = NSURL.URLWithString(url)
        requireNotNull(address) { "服务地址无效。" }
        val request = NSMutableURLRequest.requestWithURL(address).apply {
            HTTPMethod = "POST"
            timeoutInterval = 120.0
            setValue("application/json", forHTTPHeaderField = "Content-Type")
            if (key.isNotBlank()) setValue("Bearer $key", forHTTPHeaderField = "Authorization")
            HTTPBody = NSString.create(string = body).dataUsingEncoding(NSUTF8StringEncoding)
        }
        val task = NSURLSession.sharedSession.dataTaskWithRequest(request) { data, response, error ->
            val status = (response as? NSHTTPURLResponse)?.statusCode?.toInt()
            if (error != null || status == null || data == null) {
                continuation.resumeWithException(IllegalStateException(error?.localizedDescription ?: "服务无响应。"))
            } else {
                val content = NSString.create(data = data, encoding = NSUTF8StringEncoding)?.toString().orEmpty()
                continuation.resume(status to content)
            }
        }
        continuation.invokeOnCancellation { task.cancel() }
        task.resume()
    }
