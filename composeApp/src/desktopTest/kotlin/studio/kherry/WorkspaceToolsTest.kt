package studio.kherry

import io.github.vinceglb.filekit.PlatformFile
import io.ktor.client.request.*
import io.ktor.client.statement.*
import io.ktor.http.*
import io.ktor.server.cio.CIO
import io.ktor.server.engine.embeddedServer
import io.ktor.server.request.receiveText
import io.ktor.server.response.*
import io.ktor.server.routing.*
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlinx.io.Buffer
import kotlinx.io.readByteArray
import kotlinx.serialization.json.*
import java.awt.datatransfer.DataFlavor
import java.awt.datatransfer.Transferable
import java.awt.datatransfer.StringSelection
import java.awt.image.BufferedImage
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.lang.reflect.Proxy
import java.nio.file.Files
import java.util.concurrent.atomic.AtomicInteger
import java.util.zip.ZipEntry
import java.util.zip.ZipFile
import java.util.zip.ZipInputStream
import java.util.zip.ZipOutputStream
import javax.sound.sampled.TargetDataLine
import kotlin.io.encoding.Base64
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class WorkspaceToolsTest {
    @Test
    fun questionNavigationKeepsHistoryAcrossContextBreaksAndRevalidatesTheSelectedMessage() {
        val first = Message("user", "duplicate")
        val again = first.copy()
        val picture = Message("user", "", images = listOf(ChatImage("example.png", "image/png", "")))
        val reply = Message("assistant", "reply")
        val history = listOf(reply, first, reply, contextBreak, reply, again, picture)
        val questions = history.questionAnchors()
        assertEquals(listOf(1, 5, 6), questions.map { it.index })
        assertEquals(1, history.questionAt(2))
        assertEquals(null, history.questionAt(4))
        assertEquals(6, history.questionAt(history.size))
        assertEquals(4, questions[1].locateIn(history.drop(1)))
        assertEquals(-1, questions[1].locateIn(history.filter { it !== again }))
    }

    @Test
    fun messageOutlineKeepsDuplicateHeadingAnchorsAcrossMathAndSkipsCode() {
        val math = "$" + "$"
        val text = """
            ## **重复** 标题

            ```text
            # 围栏里的普通文字
            ```

            $math
            # 公式里的普通文字
            $math

            重复 标题
            ---------

            ###### [下一步](https://example.com)
        """.trimIndent()
        val outline = markdownOutline(text)
        assertEquals(listOf("重复 标题", "重复 标题", "下一步"), outline.map { it.label })
        assertEquals(listOf(2, 2, 6), outline.map { it.level })
        assertEquals(MarkdownHeadingAnchor(0, 0), outline[0].anchor)
        assertEquals(2, outline[1].anchor.part)
        assertEquals(2, outline[2].anchor.part)
        assertTrue(outline[2].anchor.offset > outline[1].anchor.offset)
    }

    @Test
    fun codeFileExtensionsUseKnownAliasesAndNeverUseAnUnknownTagAsAPath() {
        assertEquals("kt", codeFileExtension("  Kotlin title=example"))
        assertEquals("js", codeFileExtension("JS"))
        assertEquals("cpp", codeFileExtension("C++"))
        assertEquals("txt", codeFileExtension("../../file"))
        assertEquals("txt", codeFileExtension(null))
    }

    @Test
    fun singleMessageMarkdownKeepsOriginalTextAndEmbedsAttachment() {
        val text = "    val answer = 42\n"
        val message = Message("user", text)
        fun render(value: Message, embedImages: Boolean = true) =
            buildString { writeMessageMarkdown(value, embedImages) { append(it) } }
        assertEquals(text, render(message))

        val bytes = byteArrayOf(0x89.toByte(), 0x50, 0x4E, 0x47, 0x0D, 0x0A, 0x1A, 0x0A)
        val image = ChatImage("a[b].png", "image/png", Base64.Default.encode(bytes))
        val imageMarkdown = "![a\\[b\\].png](data:image/png;base64,${image.data})\n"
        assertEquals("$imageMarkdown\n$text", render(message.copy(images = listOf(image))))
        val imageOnly = message.copy(content = "", images = listOf(image))
        assertEquals(imageMarkdown, render(imageOnly))
        assertEquals("图片附件：a[b].png\n", render(imageOnly, embedImages = false))

        val buffer = Buffer()
        assertEquals(0, writeMessageMarkdownZip(imageOnly, buffer) {})
        ZipInputStream(ByteArrayInputStream(buffer.readByteArray())).use { zip ->
            assertEquals("assets/image-1.png", zip.nextEntry.name)
            assertContentEquals(bytes, zip.readBytes())
            assertEquals("message.md", zip.nextEntry.name)
            assertEquals("![a\\[b\\].png](assets/image-1.png)\n", zip.readBytes().decodeToString())
            assertNull(zip.nextEntry)
        }
    }

    @Test
    fun replyNoteDraftPreservesMarkdownAndExcludesPartialOrImageMessages() {
        val markdown = "## 结论\n\n    val answer = 42\n"
        val reply = Message("assistant", markdown)
        assertEquals(LibraryItem("note", LibraryKind.NOTE, "对话标题", markdown),
            reply.replyLibraryDraft("note", "对话标题", LibraryKind.NOTE))
        assertFalse(reply.copy(role = "user").canSaveReplyText)
        assertFalse(reply.copy(incomplete = true).canSaveReplyText)
        assertFalse(reply.copy(content = "  ").canSaveReplyText)
        assertFalse(reply.copy(images = listOf(ChatImage("图.png", "image/png", ""))).canSaveReplyText)
    }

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
                val profile = ProviderProfile(8, "Fixture", "http://127.0.0.1:$upstreamPort/v1", "example", models = emptyList())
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
    fun restoredDesktopProviderKeepsItsPreferenceAndUsesAnAvailableModelOnMobile() {
        val codex = ProviderPreset.CODEX.profile(7)
        val openAi = ProviderPreset.OPENAI.profile(2)
        val anthropic = ProviderPreset.ANTHROPIC.profile(3)
        val profiles = listOf(codex, openAi, anthropic)
        assertEquals(codex, defaultProviderForPlatform(profiles, codex.id, supportsCodex = true))
        assertEquals(openAi, defaultProviderForPlatform(profiles, codex.id, supportsCodex = false))
        assertEquals(anthropic, defaultProviderForPlatform(profiles, anthropic.id, supportsCodex = false))
    }

    @Test
    fun markdownLinkHandlerAllowsWebLinksAndLeavesLocalFilesAndOtherSchemesClosed() {
        assertTrue(isMarkdownWebLink("https://example.com/notes?q=1#section"))
        assertTrue(isMarkdownWebLink("http://127.0.0.1:7070/notes"))
        assertFalse(isMarkdownWebLink("file:///tmp/notes.txt"))
        assertFalse(isMarkdownWebLink("mailto:user@example.com"))
        assertFalse(isMarkdownWebLink("https://user@example.com/notes"))
    }

    @Test
    fun keepsDisplayMathMarkersInIndentedCode() {
        val marker = "$$"
        val code = "    ${marker}x^2${marker}\n \t${marker}y^2${marker}"
        assertEquals(listOf(MarkdownPart(code)), splitDisplayMath(code))
        assertEquals(listOf(MarkdownPart("x^2", true)), splitDisplayMath("   ${marker}x^2${marker}"))
    }

    @Test
    fun rejectsInvalidEmbeddingCoordinatesAndChangesAcrossBatches() = runBlocking {
        val server = embeddedServer(CIO, host = "127.0.0.1", port = 0) {
            routing {
                post("/embeddings") {
                    val request = checkNotNull(parseObject(call.receiveText()))
                    val count = request.getValue("input").jsonArray.size
                    val values = when {
                        request.text("model") == "invalid" -> listOf(JsonPrimitive(1), JsonPrimitive("bad"), JsonPrimitive(2))
                        count == 16 -> listOf(JsonPrimitive(1), JsonPrimitive(2))
                        else -> listOf(JsonPrimitive(1), JsonPrimitive(2), JsonPrimitive(3))
                    }
                    call.respondText(buildJsonObject {
                        putJsonArray("data") {
                            repeat(count) { index ->
                                addJsonObject {
                                    put("index", index)
                                    put("embedding", JsonArray(values))
                                }
                            }
                        }
                    }.toString(), ContentType.Application.Json)
                }
            }
        }.startSuspend(wait = false)
        try {
            val port = server.engine.resolvedConnectors().first().port
            val provider = ProviderProfile(0, "Fixture", "http://127.0.0.1:$port", "test")
            val mode = ModelRequestMode.NATIVE
            withTimeout(10_000) {
                assertFailsWith<IllegalStateException> { fetchEmbeddings(provider, "", "invalid", listOf("text"), mode) }
                val sources = (1..17).map { LibraryItem(it.toString(), LibraryKind.SOURCE, "Source $it", "text") }
                val error = assertFailsWith<IllegalStateException> {
                    buildKnowledgeIndex("", sources, provider, "changes", "", mode) { _, _ -> }
                }
                assertEquals("向量服务在构建期间改变了维数。", error.message)
            }
        } finally {
            server.stopSuspend(0, 500)
        }
    }

    @Test
    fun validatesGeneratedImageAndSpeechSignatures() = runBlocking {
        val invalidPng = byteArrayOf(0x89.toByte(), 0x50, 0, 0, 0, 0, 0, 0, 0)
        val validPngHeader = byteArrayOf(0x89.toByte(), 0x50, 0x4E, 0x47, 0x0D, 0x0A, 0x1A, 0x0A)
        assertEquals("image/png", supportedImageMimeType(validPngHeader))
        assertNull(supportedImageMimeType(invalidPng))
        val server = embeddedServer(CIO, host = "127.0.0.1", port = 0) {
            routing {
                post("/images/generations") {
                    val data = Base64.Default.encode(invalidPng)
                    call.respondText("""{"data":[{"b64_json":"$data"}]}""", ContentType.Application.Json)
                }
                post("/audio/speech") {
                    call.respondText("""{"result":"not an audio file"}""", ContentType.Application.Json)
                }
            }
        }.startSuspend(wait = false)
        try {
            val port = server.engine.resolvedConnectors().first().port
            val provider = ProviderProfile(0, "Fixture", "http://127.0.0.1:$port", "test")
            withTimeout(10_000) {
                val imageError = assertFailsWith<IllegalStateException> {
                    generateImage(provider, "", "image", "test", null, ModelRequestMode.NATIVE)
                }
                assertEquals("服务返回的图片编码不受支持。", imageError.message)
                val audioError = assertFailsWith<IllegalStateException> {
                    speechAudio(provider, "", "audio", "voice", "test", ModelRequestMode.NATIVE)
                }
                assertEquals("服务未返回 WAV 音频。", audioError.message)
            }
        } finally {
            server.stopSuspend(0, 500)
        }
    }

    @Test
    fun microphoneClosesAtItsRecordingLimitEvenWithoutAStopClick() {
        val closes = AtomicInteger()
        val line = Proxy.newProxyInstance(
            TargetDataLine::class.java.classLoader, arrayOf(TargetDataLine::class.java),
        ) { _, method, arguments ->
            when (method.name) {
                "read" -> arguments[2]
                "close" -> {
                    closes.incrementAndGet()
                    null
                }
                else -> error("Unexpected audio call: ${method.name}")
            }
        } as TargetDataLine
        val recording = DesktopRecording(line)
        try {
            assertEquals(16_000 * 120 * 2, recording.readPcm().size)
            assertEquals(1, closes.get())
        } finally {
            recording.close()
        }
        assertEquals(1, closes.get())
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
    fun encodesOrderedImagesForBothChatProtocols() {
        val images = listOf(ChatImage("photo.png", "image/png", "YQ=="), ChatImage("second.jpg", "image/jpeg", "Yg=="))
        val message = Message("user", "Compare these", images = images)
        val openAi = buildJsonObject { putMessageContent(message, anthropic = false) }.getValue("content").jsonArray
        assertEquals("Compare these", openAi.first().jsonObject.getValue("text").jsonPrimitive.content)
        assertEquals(listOf("data:image/png;base64,YQ==", "data:image/jpeg;base64,Yg=="), openAi.drop(1).map {
            it.jsonObject.getValue("image_url").jsonObject.getValue("url").jsonPrimitive.content
        })
        val claude = buildJsonObject { putMessageContent(message.copy(content = ""), anthropic = true) }.getValue("content").jsonArray
        assertEquals(listOf("YQ==", "Yg=="), claude.map {
            it.jsonObject.getValue("source").jsonObject.getValue("data").jsonPrimitive.content
        })
        assertEquals(images, Conversation(SavedConversation(1, draftImages = images)).draftMessage()?.images)
    }

    @Test
    fun clipboardImageOnlyTakesOverPasteWithoutTextAndAppendsToTheOriginalDraft() = runBlocking {
        val bitmap = BufferedImage(2, 2, BufferedImage.TYPE_INT_ARGB)
        fun clipboard(vararg entries: Pair<DataFlavor, Any>): Transferable = object : Transferable {
            private val values = entries.toMap()
            override fun getTransferDataFlavors() = values.keys.toTypedArray()
            override fun isDataFlavorSupported(flavor: DataFlavor) = flavor in values
            override fun getTransferData(flavor: DataFlavor): Any = values.getValue(flavor)
        }
        val imageOnly = clipboard(DataFlavor.imageFlavor to bitmap)
        val mixed = clipboard(DataFlavor.imageFlavor to bitmap, DataFlavor.stringFlavor to "Leave this to the editor")
        val rich = clipboard(DataFlavor.imageFlavor to bitmap, DataFlavor.fragmentHtmlFlavor to "<strong>Text</strong>")
        assertNull(desktopClipboardImageReader(mixed, shortcut = true))
        assertNull(desktopClipboardImageReader(rich, shortcut = true))
        assertNull(desktopClipboardImageReader(clipboard(DataFlavor.stringFlavor to "text"), shortcut = false))

        val image = clipboardChatImage(checkNotNull(desktopClipboardImageReader(imageOnly, shortcut = true))())
        assertEquals("image/png", image.mimeType)
        assertEquals(image, clipboardChatImage(checkNotNull(desktopClipboardImageReader(mixed, shortcut = false))()))
        assertFailsWith<IllegalStateException> { clipboardChatImage("text".encodeToByteArray()) }

        val initial = ChatImage("first.png", "image/png", "YQ==")
        val chat = Conversation(SavedConversation(1, draft = "original", draftImages = listOf(initial),
            messages = listOf(Message("user", "earlier input"))))
        assertTrue(chat.navigateInputHistory(older = true))
        chat.addDraftImages(listOf(image))
        assertEquals("original", chat.draft)
        assertEquals(listOf(initial, image), chat.draftImages)

        val full = Conversation(SavedConversation(2, draft = "keep", draftImages = List(MAX_CHAT_IMAGES) { initial },
            messages = listOf(Message("user", "preview"))))
        assertTrue(full.navigateInputHistory(older = true))
        assertFailsWith<IllegalArgumentException> { full.addDraftImages(listOf(image)) }
        assertEquals("preview", full.draft)
        assertEquals("keep", full.snapshot().draft)
    }

    @Test
    fun selectedImagesAreValidatedAsABatchBeforeLeavingInputHistory() = runBlocking {
        val directory = Files.createTempDirectory("kherry-images")
        try {
            fun selected(name: String, bytes: ByteArray): PlatformFile =
                PlatformFile(Files.write(directory.resolve(name), bytes).toFile())

            val png = byteArrayOf(0x89.toByte(), 0x50, 0x4E, 0x47, 0x0D, 0x0A, 0x1A, 0x0A)
            val first = selected("second-alphabetically.png", png)
            val second = selected("first-alphabetically.png", png + byteArrayOf(1))
            val invalid = selected("broken.png", byteArrayOf(1))
            val existing = ChatImage("existing.png", "image/png", "YQ==")
            val chat = Conversation(SavedConversation(1, draft = "draft", draftImages = listOf(existing),
                messages = listOf(Message("user", "history"))))

            assertTrue(chat.navigateInputHistory(older = true))
            chat.addDraftImages(readPickedChatImages(emptyList(), chat.draftImagesForAppend))
            assertFailsWith<IllegalArgumentException> {
                readPickedChatImages(List(MAX_CHAT_IMAGES) { invalid }, chat.draftImagesForAppend)
            }
            assertFailsWith<IllegalStateException> {
                readPickedChatImages(listOf(first, invalid), chat.draftImagesForAppend)
            }
            val largePng = png.copyOf(8_000_000)
            val large = selected("large.png", largePng)
            assertFailsWith<IllegalArgumentException> {
                readPickedChatImages(listOf(large, large), chat.draftImagesForAppend)
            }
            assertEquals("history", chat.draft)
            assertEquals(listOf(existing), chat.snapshot().draftImages)

            chat.addDraftImages(readPickedChatImages(listOf(first, second), chat.draftImagesForAppend))
            assertEquals("draft", chat.draft)
            assertEquals(listOf("existing.png", "second-alphabetically.png", "first-alphabetically.png"),
                chat.snapshot().draftImages.map { it.name })
        } finally {
            directory.toFile().deleteRecursively()
        }
    }

    @Test
    fun originalImageExportPreservesBytesAndUsesTheActualFormat() {
        val png = byteArrayOf(0x89.toByte(), 0x50, 0x4E, 0x47, 0x0D, 0x0A, 0x1A, 0x0A, 1, 2, 3)
        val jpeg = byteArrayOf(0xFF.toByte(), 0xD8.toByte(), 0xFF.toByte(), 2, 3, 4)
        val webp = "RIFF0000WEBPbytes".encodeToByteArray()

        fun assertExport(name: String, declaredType: String, bytes: ByteArray, expected: String) {
            val media = ChatImage(name, declaredType, Base64.Default.encode(bytes)).originalMediaFile()
            assertEquals(expected, media.name)
            assertContentEquals(bytes, media.bytes)
        }

        assertExport("../screen.webp", "image/webp", png, "screen.png")
        assertExport("C:\\temp\\picture.JPEG", "image/jpeg", jpeg, "picture.jpeg")
        assertExport("no suffix", "image/webp", webp, "no suffix.webp")
        assertExport("CON.png", "image/png", png, "图片.png")
        assertFailsWith<IllegalStateException> { ChatImage("broken.png", "image/png", "YQ==").originalMediaFile() }
    }

    @Test
    fun onlyNativeFileListsCanBecomeDroppedImages() = runBlocking {
        fun transfer(files: List<Any>): Transferable = object : Transferable {
            override fun getTransferDataFlavors() = arrayOf(DataFlavor.javaFileListFlavor)
            override fun isDataFlavorSupported(flavor: DataFlavor) = flavor == DataFlavor.javaFileListFlavor
            override fun getTransferData(flavor: DataFlavor): Any = files
        }
        val directory = Files.createTempDirectory("kherry-image-drop")
        try {
            val png = byteArrayOf(0x89.toByte(), 0x50, 0x4E, 0x47, 0x0D, 0x0A, 0x1A, 0x0A)
            val image = Files.write(directory.resolve("drop image.png"), png).toFile()
            assertNull(droppedLocalFiles(StringSelection(image.toURI().toString())))
            assertNull(droppedLocalFiles(transfer(listOf(image, image.toURI().toString()))))
            assertNull(droppedLocalFiles(transfer(listOf(File("relative.png")))))
            val files = checkNotNull(droppedLocalFiles(transfer(listOf(image, image))))
            assertEquals(List(2) { "drop image.png" }, readDroppedChatImages(files, emptyList()).map { it.name })
            val mixed = checkNotNull(droppedLocalFiles(transfer(listOf(image, directory.toFile()))))
            assertFailsWith<IllegalArgumentException> { readDroppedChatImages(mixed, emptyList()) }
            assertContentEquals(png, Files.readAllBytes(image.toPath()))
        } finally {
            directory.toFile().deleteRecursively()
        }
    }

    @Test
    fun draftTextFilePreservesSourceTextAndRejectsInvalidInput() {
        val body = "行一\r\n  line two\n"
        assertEquals(DraftTextFile("sample.MD", body), readDraftTextFile(MediaFile("sample.MD", ("\uFEFF" + body).encodeToByteArray())))
        assertFailsWith<IllegalStateException> {
            readDraftTextFile(MediaFile("broken.txt", byteArrayOf(0xC3.toByte(), 0x28)))
        }
        assertFailsWith<IllegalArgumentException> {
            readDraftTextFile(MediaFile("binary.txt", byteArrayOf(0, 20, 30)))
        }
        assertFailsWith<IllegalArgumentException> {
            readDraftTextFile(MediaFile("long.log", "x".repeat(100_001).encodeToByteArray()))
        }
        assertFailsWith<IllegalArgumentException> {
            readDraftTextFile(MediaFile("not-text.docx", body.encodeToByteArray()))
        }
    }

    @Test
    fun conversationMarkdownCanEmbedOrderedImagesBeforeRawMessages() {
        val firstBytes = byteArrayOf(0x89.toByte(), 0x50, 0x4E, 0x47, 0x0D, 0x0A, 0x1A, 0x0A, 1)
        val secondBytes = firstBytes.copyOf().apply { this[lastIndex] = 2 }
        val images = listOf(firstBytes, secondBytes).map { ChatImage("same[name].png", "image/png", Base64.Default.encode(it)) }
        val damaged = ChatImage("broken.webp", "image/webp", "?")
        val history = listOf(
            Message("assistant", "```unfinished", incomplete = true),
            contextBreak,
            Message("user", "", images = images + damaged),
        )
        val markdown = buildString {
            assertEquals(1, writeConversationMarkdown("Offline", history, embedImages = true) { append(it) })
        }
        assertTrue(markdown.contains("第 2 条消息"))
        assertTrue(markdown.contains("![same\\[name\\].png]"))
        assertTrue(markdown.indexOf("## 内嵌图片") < markdown.indexOf("```unfinished"))
        assertTrue(markdown.contains("无法读取图片：broken.webp"))
        val encoded = Regex("data:image/png;base64,([A-Za-z0-9+/=]+)").findAll(markdown).toList()
        assertEquals(2, encoded.size)
        assertContentEquals(firstBytes, Base64.Default.decode(encoded[0].groupValues[1]))
        assertContentEquals(secondBytes, Base64.Default.decode(encoded[1].groupValues[1]))
        val namesOnly = conversationMarkdown("Offline", history)
        assertFalse(namesOnly.contains("data:image"))
        assertTrue(namesOnly.contains("图片附件：same[name].png"))
        val plainHistory = listOf(Message("user", "ordinary text"))
        assertEquals(conversationMarkdown("Offline", plainHistory), buildString {
            writeConversationMarkdown("Offline", plainHistory, embedImages = true) { append(it) }
        })
    }

    @Test
    fun zippedConversationStoresOriginalImagesUnderUniqueRelativePaths() {
        val png = byteArrayOf(0x89.toByte(), 0x50, 0x4E, 0x47, 0x0D, 0x0A, 0x1A, 0x0A)
        val first = png + byteArrayOf(1)
        val second = png + byteArrayOf(2)
        val images = listOf(first, second).map {
            ChatImage("../../same[图片].png", "image/png", Base64.Default.encode(it))
        }
        val broken = ChatImage("broken.png", "image/png", "Zg==")
        val snapshot = SavedConversation(1, "离线记录", draft = "private draft",
            messages = listOf(Message("user", "中文正文", images = images + broken)), draftImages = images)
        val buffer = Buffer()
        assertEquals(1, writeConversationMarkdownZip(snapshot, buffer) {})
        val archive = buffer.readByteArray()
        val paths = listOf("assets/image-1.png", "assets/image-2.png", "conversation.md")
        val entries = linkedMapOf<String, ByteArray>()
        ZipInputStream(ByteArrayInputStream(archive)).use { zip ->
            while (true) {
                val entry = zip.nextEntry ?: break
                assertEquals(ZipEntry.STORED, entry.method)
                entries[entry.name] = zip.readBytes()
            }
        }
        assertEquals(paths, entries.keys.toList())
        assertContentEquals(first, entries.getValue(paths[0]))
        assertContentEquals(second, entries.getValue(paths[1]))
        val markdown = entries.getValue("conversation.md").decodeToString()
        assertTrue(markdown.contains("中文正文"))
        assertTrue(markdown.contains("](assets/image-1.png)"))
        assertTrue(markdown.contains("](assets/image-2.png)"))
        assertTrue(markdown.contains("无法读取图片：broken.png"))
        assertFalse(markdown.contains("data:image"))
        assertFalse(markdown.contains("private draft"))

        val file = Files.createTempFile("kherry-export", ".zip")
        try {
            Files.write(file, archive)
            ZipFile(file.toFile()).use { zip ->
                assertEquals(paths, zip.entries().toList().map { it.name })
                for (path in paths) {
                    assertContentEquals(entries.getValue(path), zip.getInputStream(zip.getEntry(path)).use { it.readBytes() })
                }
            }
        } finally {
            Files.deleteIfExists(file)
        }
    }

    @Test
    fun messageExportSelectionKeepsTimelineOrderAndNeverSubstitutesEquivalentMessages() {
        val first = Message("user", "same text")
        val duplicate = first.copy()
        val partial = Message("assistant", "streaming", incomplete = true)
        val unselected = Message("assistant", "leave this out")
        val messages = listOf(first, unselected, contextBreak, partial, duplicate)
        val selected = linkedMapOf(4 to duplicate, 3 to partial, 2 to contextBreak, 0 to first)
        assertEquals(listOf(0, 4), selectedMessageIndices(messages, selected, streaming = partial))
        assertEquals(listOf(0, 3, 4), selectedMessageIndices(messages, selected))
        val moved = listOf(duplicate, unselected, first)
        assertEquals(listOf(0, 2), selectedMessageIndices(moved, selected))
        val modified = listOf(first, unselected, duplicate.copy())
        assertEquals(listOf(0), selectedMessageIndices(modified, selected))
    }

    @Test
    fun incompleteReplyExportsItsStatusAndPreservesTheRawMarkdown() {
        val partial = Message("assistant", "```kotlin\nval interrupted =", incomplete = true)
        val single = buildString { writeMessageMarkdown(partial, embedImages = false) { append(it) } }
        assertEquals("> 此回复未完成。\n\n${partial.content}", single)
        val multiple = conversationMarkdown("所选消息", listOf(partial))
        assertTrue(multiple.contains("## 助手（未完成）\n\n${partial.content}\n"))
    }

    @Test
    fun conversationMarkdownClosesAnOpenFenceBeforeTheNextMessage() {
        val parser = org.intellij.markdown.parser.MarkdownParser(org.intellij.markdown.flavours.gfm.GFMFlavourDescriptor())
        for (fence in listOf("```", "~~~~")) {
            val partial = Message("assistant", "${fence}kotlin\nval interrupted =", incomplete = true)
            val next = Message("user", "next question")
            val exported = conversationMarkdown("Export", listOf(partial, next))
            assertTrue(exported.contains("${partial.content}\n$fence\n\n## 用户\n\n${next.content}"), exported)
            val parsed = parser.buildMarkdownTreeFromString(exported)
            val code = parsed.children.single { it.type == org.intellij.markdown.MarkdownElementTypes.CODE_FENCE }
            assertTrue(code.endOffset < exported.indexOf("## 用户"), exported)

            val closed = partial.copy(content = "${partial.content}\n$fence")
            assertEquals(exported, conversationMarkdown("Export", listOf(closed, next)))
        }
    }

    @Test
    fun inlineMathPreservesMarkdownOffsetsAndSkipsLiteralDollarSigns() {
        val dollar = '$'
        val formula = "${dollar}x^2 + \\frac{1}{2}$dollar"
        val text = "A **$formula** and \\( y_1 \\). Cost ${dollar}5 and ${dollar}10. `$formula`\nEscaped \\${dollar}x^2$dollar.\n" +
            "[link](https://example.test/${dollar}x$dollar)\n\n```text\n$formula\n```\n# Heading"
        val prepared = prepareInlineMath(text)
        assertEquals(listOf("x^2 + \\frac{1}{2}", " y_1 "), prepared.formulas.values.map { it.latex })
        assertEquals(text.length, prepared.markdown.length)
        assertEquals(text.indexOf("# Heading"), prepared.markdown.indexOf("# Heading"))
        assertTrue(prepared.markdown.contains("`$formula`"))
        assertEquals(listOf(MarkdownPart("\\frac{1}{2}", true)), splitDisplayMath("\\[\\frac{1}{2}\\]"))
        assertEquals(listOf(MarkdownPart("a +\nb", true)),
            splitDisplayMath("${dollar}${dollar}a +\nb${dollar}${dollar}"))
        val tree = org.intellij.markdown.parser.MarkdownParser(org.intellij.markdown.flavours.gfm.GFMFlavourDescriptor())
            .buildMarkdownTreeFromString(prepared.markdown)
        fun textTokens(node: org.intellij.markdown.ast.ASTNode): String =
            if (node.type == org.intellij.markdown.MarkdownTokenTypes.TEXT) prepared.markdown.substring(node.startOffset, node.endOffset)
            else node.children.joinToString("") { textTokens(it) }
        assertTrue(prepared.formulas.keys.all { it in textTokens(tree) })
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
