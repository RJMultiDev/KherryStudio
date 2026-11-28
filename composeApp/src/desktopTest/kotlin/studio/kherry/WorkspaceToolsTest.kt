package studio.kherry

import io.ktor.client.request.*
import io.ktor.client.statement.*
import io.ktor.http.*
import io.ktor.server.cio.CIO
import io.ktor.server.engine.embeddedServer
import io.ktor.server.response.*
import io.ktor.server.routing.*
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.json.*
import java.io.ByteArrayOutputStream
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class WorkspaceToolsTest {
    @Test
    fun gatewayAuthenticatesAndForwardsStreamingChat() = runBlocking {
        withTimeout(20_000) {
            val upstream = embeddedServer(CIO, host = "127.0.0.1", port = 0) {
                routing {
                    post("/v1/chat/completions") {
                        val headers = call.request.headers
                        assertEquals("Bearer upstream-secret", headers[HttpHeaders.Authorization])
                        call.respondText(
                            """{"choices":[{"message":{"content":"hello from upstream"}}]}""",
                            ContentType.Application.Json,
                        )
                    }
                }
            }.startSuspend(wait = false)
            try {
                val upstreamPort = upstream.engine.resolvedConnectors().first().port
                val profile = ProviderProfile(8, "Fixture", "http://127.0.0.1:$upstreamPort/v1", "example")
                val sampleApp = "<!doctype html><h1>Local app</h1>"
                val config = GatewayConfiguration(listOf(profile), mapOf(8 to "upstream-secret"), mapOf("sample" to sampleApp))
                val gateway = startGateway(MutableStateFlow(config))
                try {
                    val app = workspaceHttp.get(gateway.baseUrl.removeSuffix("/v1") + "/mini/sample")
                    assertEquals(sampleApp, app.bodyAsText())
                    assertTrue("connect-src 'self'" in app.headers["Content-Security-Policy"].orEmpty())
                    val anonymous = workspaceHttp.get(gateway.baseUrl + "/models")
                    assertEquals(HttpStatusCode.Unauthorized, anonymous.status)
                    val modelResponse = workspaceHttp.get(gateway.baseUrl + "/models") { bearerAuth(gateway.key) }
                    assertEquals(HttpStatusCode.OK, modelResponse.status)
                    val models = Json.parseToJsonElement(modelResponse.bodyAsText()).jsonObject.getValue("data").jsonArray
                    assertEquals("8/example", models.single().jsonObject.getValue("id").jsonPrimitive.content)
                    val request = """{"model":"8/example","stream":true,"messages":[{"role":"user","content":"hello"}]}"""
                    val response = workspaceHttp.post(gateway.baseUrl + "/chat/completions") {
                        bearerAuth(gateway.key)
                        contentType(ContentType.Application.Json)
                        setBody(request)
                    }
                    val body = response.bodyAsText()
                    assertEquals(HttpStatusCode.OK, response.status)
                    assertTrue("hello from upstream" in body)
                    assertTrue("data: [DONE]" in body)
                    assertFalse("upstream-secret" in body)
                } finally {
                    gateway.stop()
                }
            } finally {
                upstream.stopSuspend(100, 500)
            }
        }
    }

    @Test
    fun extractsOfficeTextFromWordSpreadsheetAndSlides() {
        val docx = zip(
            "word/document.xml" to """<w:document xmlns:w="urn:test"><w:p><w:r><w:t>Hello</w:t></w:r></w:p></w:document>""",
        )
        assertEquals("Hello", extractOffice(docx, "docx"))
        val xlsx = zip(
            "xl/sharedStrings.xml" to """<sst><si><t>Shared</t></si></sst>""",
            "xl/worksheets/sheet1.xml" to """<worksheet><row><c t="s"><v>0</v></c><c><v>12</v></c></row></worksheet>""",
        )
        assertTrue("Shared\t12" in extractOffice(xlsx, "xlsx"))
        val pptx = zip("ppt/slides/slide1.xml" to """<p:sld xmlns:p="urn:p" xmlns:a="urn:a"><a:p><a:r><a:t>Slide</a:t></a:r></a:p></p:sld>""")
        assertTrue("Slide" in extractOffice(pptx, "pptx"))
    }

    @Test
    fun allowsLocalHttpWithoutOpeningPublicPlaintextEndpoints() {
        assertEquals("127.0.0.1", apiEndpoint("http://127.0.0.1:11434/v1")?.host)
        assertEquals("192.168.1.9", apiEndpoint("http://192.168.1.9:1234/v1")?.host)
        assertNull(apiEndpoint("http://example.com/v1"))
        assertNull(apiEndpoint("https://name:secret@example.com/v1"))
        assertNull(publicWebUrl("https://127.0.0.1/a"))
        assertTrue(isEmbeddedPageAllowed("http://127.0.0.1:9876/mini/example?view=all#history"))
        assertFalse(isEmbeddedPageAllowed("file:///tmp/something.html"))
    }

    @Test
    fun ranksSemanticKnowledgeAndKeepsMathInsideCodeAsLiteral() {
        val passages = listOf(
            IndexedPassage("Other", "Second text", listOf(0f, 1f)),
            IndexedPassage("Relevant", "First text", listOf(1f, 0f)),
        )
        assertTrue(semanticPassages(listOf(1f, 0f), passages).startsWith("资料：Relevant"))
        val marker = "$$"
        val parts = splitDisplayMath("before\n$marker a^2 $marker\n```txt\n$marker b^2 $marker\n```")
        assertEquals(listOf(MarkdownPart("before"), MarkdownPart("a^2", true), MarkdownPart("```txt\n$marker b^2 $marker\n```")), parts)
    }

    @Test
    fun encodesTextAndImageForBothChatProtocols() {
        val message = Message("user", "What is in the photo?", image = ChatImage("photo.png", "image/png", "aW1hZ2U="))
        val openAi = buildJsonObject { putMessageContent(message, anthropic = false) }.getValue("content").jsonArray
        val claude = buildJsonObject { putMessageContent(message, anthropic = true) }.getValue("content").jsonArray
        assertEquals("What is in the photo?", openAi[0].jsonObject.getValue("text").jsonPrimitive.content)
        assertEquals("data:image/png;base64,aW1hZ2U=", openAi[1].jsonObject.getValue("image_url").jsonObject
            .getValue("url").jsonPrimitive.content)
        assertEquals("aW1hZ2U=", claude[1].jsonObject.getValue("source").jsonObject.getValue("data").jsonPrimitive.content)
    }

    private fun zip(vararg entries: Pair<String, String>): ByteArray {
        val bytes = ByteArrayOutputStream()
        ZipOutputStream(bytes).use { zip ->
            entries.forEach { (name, text) ->
                zip.putNextEntry(ZipEntry(name))
                zip.write(text.encodeToByteArray())
                zip.closeEntry()
            }
        }
        return bytes.toByteArray()
    }
}
