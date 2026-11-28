package studio.kherry

import com.fleeksoft.ksoup.Ksoup
import io.ktor.client.request.*
import io.ktor.client.statement.*
import io.ktor.http.*
import io.ktor.utils.io.*
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.io.readByteArray
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject

internal data class WebResult(val title: String, val url: String, val summary: String)

internal suspend fun HttpResponse.readLimitedBody(maxBytes: Long): ByteArray {
    val bytes = bodyAsChannel().readBuffer(maxBytes + 1).readByteArray()
    check(bytes.size.toLong() <= maxBytes) { "服务返回的内容超过大小限制。" }
    return bytes
}

internal fun publicWebUrl(value: String): Url? {
    val raw = value.trim()
    if (!raw.startsWith("https://", ignoreCase = true)) return null
    return runCatching { Url(raw) }.getOrNull()?.takeIf { url ->
        url.protocol == URLProtocol.HTTPS && '.' in url.host && !url.host.endsWith(".local", true) &&
            url.host.any { it.isLetter() } && !url.host.contains(':') && url.user == null && url.password == null
    }
}

internal suspend fun searchWeb(query: String, key: String): List<WebResult> =
    workspaceHttp.prepareGet("https://api.search.brave.com/res/v1/web/search") {
        parameter("q", query)
        parameter("count", 10)
        header("X-Subscription-Token", key)
        accept(ContentType.Application.Json)
    }.execute { response ->
        check(response.status.isSuccess()) { "搜索失败（HTTP ${response.status.value}）。" }
        val payload = parseObject(response.readLimitedBody(1_000_000).decodeToString())
        val results = ((payload?.get("web") as? JsonObject)?.get("results") as? JsonArray).orEmpty()
        results.filterIsInstance<JsonObject>().mapNotNull { item ->
            val url = item.text("url")?.takeIf { publicWebUrl(it) != null } ?: return@mapNotNull null
            val title = plainHtml(item.text("title").orEmpty()).ifBlank { url }
            WebResult(title, url, plainHtml(item.text("description").orEmpty()))
        }
    }

private fun plainHtml(html: String) = Ksoup.parse(html).body().text()

internal suspend fun readWebPage(input: String): WebResult {
    val url = requireNotNull(publicWebUrl(input)) { "请输入公开网页的 HTTPS 地址。" }
    val text = workspaceHttp.prepareGet(url) {
        accept(ContentType.Text.Html)
    }.execute { response ->
        check(response.status.isSuccess()) { "读取网页失败（HTTP ${response.status.value}）。请检查地址是否需要跳转。" }
        val contentType = response.contentType()?.withoutParameters()
        check(contentType == ContentType.Text.Html || contentType == ContentType.Text.Plain) {
            "该地址未返回 HTML 或文本。"
        }
        response.readLimitedBody(2_000_000).decodeToString()
    }
    return withContext(Dispatchers.Default) {
        val document = Ksoup.parse(text)
        document.select("script, style, noscript, nav, footer, aside, form, header").remove()
        val article = document.selectFirst("article, main, [role=main]") ?: document.body()
        val content = article.wholeText().lineSequence().map { it.trim() }.filter { it.isNotEmpty() }
            .joinToString("\n\n").take(100_000)
        check(content.isNotBlank()) { "没有提取到可读文字。" }
        WebResult(document.title().ifBlank { url.host }, url.toString(), content)
    }
}
