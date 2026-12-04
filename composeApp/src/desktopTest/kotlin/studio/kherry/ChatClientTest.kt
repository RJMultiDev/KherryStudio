package studio.kherry

import io.ktor.server.request.receiveText
import io.ktor.http.ContentType
import io.ktor.server.cio.CIO
import io.ktor.server.engine.embeddedServer
import io.ktor.server.response.respondBytesWriter
import io.ktor.server.response.respondText
import io.ktor.server.routing.get
import io.ktor.server.routing.post
import io.ktor.server.routing.routing
import io.ktor.utils.io.writeStringUtf8
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.cancel
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue

class ChatClientTest {
    @Test
    fun modelPinsSortThePickerAndKeepAPreviouslySelectedCustomModelAvailable() {
        val provider = ProviderPreset.OPENAI.profile(1).copy(model = "custom", models = listOf("listed", "vision"))
        val pinned = provider.toggleModelPin("custom").toggleModelPin("vision").copy(model = "listed")

        assertEquals(listOf("vision", "custom", "listed"), pinned.modelPickerIds())
        assertEquals(listOf("vision", "custom"), pinned.modelPickerIds(pinnedOnly = true))
        assertEquals(pinned, pinned.toggleModelPin("missing"))
        assertEquals(listOf("custom"), pinned.toggleModelPin("vision").modelPickerIds(pinnedOnly = true))
        assertEquals(setOf("vision"), pinned.copy(models = listOf("vision")).withValidModelPins().pinnedModels)
    }

    @Test
    fun catalogRefreshRemovesOnlyUnprotectedDiscoveredModels() {
        val current = listOf("manual", "legacy", "default", "pinned", "preset", "still-listed", "retired")
        val discovered = setOf("default", "pinned", "preset", "still-listed", "retired")
        val protected = setOf("default", "pinned", "preset")
        val empty = refreshModelCatalog(current, discovered, emptyList(), protected)
        assertEquals(ModelCatalogRefresh(current, discovered, 0), empty)

        val refreshed = refreshModelCatalog(current, discovered, listOf("manual", "still-listed", " new ", "new"), protected)
        assertEquals(listOf("manual", "legacy", "default", "pinned", "preset", "still-listed", "new"), refreshed.models)
        assertEquals(setOf("default", "pinned", "preset", "still-listed", "new"), refreshed.discovered)
        assertEquals(1, refreshed.removedCount)

        val next = refreshModelCatalog(refreshed.models, refreshed.discovered, listOf("still-listed", "new"), emptySet())
        assertEquals(listOf("manual", "legacy", "still-listed", "new"), next.models)
        assertEquals(3, next.removedCount)
    }

    @Test
    fun conversationActivityUpdatesOnceTheStreamCompletes() = runBlocking {
        val chat = Conversation(SavedConversation(
            1, messages = listOf(Message("user", "hello")), createdAt = 100, lastActivityAt = 200,
        ))
        chat.receiveReply("fixture", replaceLast = false) { receive ->
            receive("one")
            assertEquals(200L, chat.snapshot().lastActivityAt)
            receive(" two")
            assertEquals(200L, chat.snapshot().lastActivityAt)
        }
        assertTrue(checkNotNull(chat.snapshot().lastActivityAt) > 200L)
    }

    @Test
    fun quoteToDraftPreservesMarkdownAndRestoresTheOriginalInputWithItsImage() {
        val image = ChatImage("draft.png", "image/png", "")
        val excerpt = "  **原文**\n\n```kt\n  val x = 1\n```"
        val reply = Message("assistant", "前言\n$excerpt\n尾声")
        val chat = Conversation(SavedConversation(1, draft = "原草稿\n", draftImages = listOf(image),
            messages = listOf(Message("user", "历史提问"), reply)))
        assertTrue(chat.navigateInputHistory(true))
        assertTrue(!chat.quoteMessage(1, reply.copy(), excerpt))
        assertTrue(!chat.quoteMessage(1, reply, "missing text"))
        assertTrue(chat.browsingInputs)
        assertTrue(chat.quoteMessage(1, reply, excerpt))

        val expected = "原草稿\n\n>   **原文**\n>\n> ```kt\n>   val x = 1\n> ```\n\n"
        assertEquals(expected, chat.snapshot().draft)
        assertEquals(expected.length, chat.draftField.selection.end)
        assertEquals(Message("user", expected, images = listOf(image)), chat.draftMessage())
        assertEquals(reply, chat.messages.last())
    }

    @Test
    fun editingPastQuestionRestoresDraftAndPreservesFollowingAnswer() {
        val attachment = ChatImage("a.png", "image/png", "")
        val ask = Message("user", "before", images = listOf(attachment))
        val reply = Message("assistant", "original answer")
        val recent = Message("user", "recent")
        val chat = Conversation(SavedConversation(1, draft = "draft", draftImages = listOf(attachment), messages = listOf(ask, reply, recent)))
        assertTrue(chat.navigateInputHistory(true))
        assertTrue(chat.editMessage(0, ask, "  revised\n"))
        val expected = ask.copy(content = "  revised\n", edited = true)
        assertEquals(listOf(expected, reply, recent), chat.snapshot().messages)
        assertEquals(expected.content, requestHistory(chat.messages, "", "", null).first().content)
        assertEquals("draft", chat.draft)
        assertEquals(listOf(attachment), chat.draftImages)
        assertTrue(chat.editMessage(2, recent, "newest"))
        assertTrue(chat.navigateInputHistory(true))
        assertEquals("newest", chat.draft)
    }

    @Test
    fun editedReplyKeepsItsMetadataAndBecomesRequestContext() {
        val reply = Message("assistant", "before", modelLabel = "fixture", images = listOf(ChatImage("a.png", "image/png", "")))
        val chat = Conversation(SavedConversation(1, draft = "draft", messages = listOf(Message("user", "hello"), reply)))
        val revised = "  **after**\n"
        assertTrue(!chat.editMessage(1, reply.copy(), revised))
        assertTrue(chat.editMessage(1, reply, revised))
        assertTrue(!chat.editMessage(1, reply, "stale"))
        val expected = reply.copy(content = revised, edited = true)
        assertEquals(expected, requestHistory(chat.messages, "", "", null).last())
        assertEquals("draft", chat.snapshot().draft)
        assertTrue(conversationMarkdown(chat.snapshot()).contains("fixture（已编辑）"))
    }

    @Test
    fun singleDeletionKeepsNeighborsAndRejectsStaleConfirmation() {
        val ask = Message("user", "repeat")
        val again = ask.copy()
        val reply = Message("assistant", "answer")
        val chat = Conversation(SavedConversation(1, draft = "draft", messages = listOf(ask, again, reply)))
        assertTrue(!chat.deleteMessage(0, again))
        assertTrue(chat.deleteMessage(0, ask))
        assertTrue(!chat.deleteMessage(0, ask))
        assertTrue(chat.canRetryLast)
        assertTrue(chat.deleteMessage(0, again))
        assertEquals(listOf(reply), chat.snapshot().messages)
        assertEquals("draft", chat.snapshot().draft)
        assertTrue(!chat.canRetryLast)
    }

    @Test
    fun inputHistoryKeepsDraftAndImageUntilEditedOrSent() {
        val image = ChatImage("fixture.png", "image/png", "")
        val entries = listOf(Message("user", "first"), Message("user", "second"), Message("assistant", "reply"),
            contextBreak, Message("user", "image question", images = listOf(image)), Message("user", "second"))
        val chat = Conversation(SavedConversation(1, draft = "original", draftImages = listOf(image), messages = entries))
        val original = chat.draftField.copy(selection = androidx.compose.ui.text.TextRange(5, 2))
        chat.draftField = original
        assertTrue(!chat.handleHistoryArrow(true))
        assertTrue(chat.navigateInputHistory(true))
        assertEquals("second", chat.draft)
        assertEquals(emptyList(), chat.draftImages)
        assertEquals("original", chat.snapshot().draft)
        assertEquals(listOf(image), chat.snapshot().draftImages)
        assertTrue(chat.handleHistoryArrow(true))
        assertEquals("first", chat.draft)
        assertTrue(!chat.hasOlderInput)
        assertTrue(chat.handleHistoryArrow(false))
        assertTrue(chat.handleHistoryArrow(false))
        assertEquals(original, chat.draftField)
        assertEquals(listOf(image), chat.draftImages)
        chat.navigateInputHistory(true)
        chat.draft = "edited"
        assertTrue(!chat.browsingInputs)
        assertEquals("edited", chat.snapshot().draft)
        assertEquals(emptyList(), chat.snapshot().draftImages)
        chat.navigateInputHistory(true)
        chat.useHistoryAsDraft()
        assertEquals("second", chat.snapshot().draft)
        assertTrue(!chat.browsingInputs)
    }

    @Test
    fun quickPhraseReplacesSelectedTextWithoutSendingOrDroppingTheAttachment() {
        val image = ChatImage("a.png", "image/png", "")
        val chat = Conversation(SavedConversation(1, draft = "abcde", draftImages = listOf(image)))
        chat.request = kotlinx.coroutines.Job()
        val target = chat.draftField.copy(selection = androidx.compose.ui.text.TextRange(4, 1))
        assertTrue(chat.insertDraftText(target, "\n{{name}}\n"))
        assertEquals("a\n{{name}}\ne", chat.snapshot().draft)
        assertEquals(chat.draft.length - 1, chat.draftField.selection.start)
        assertEquals(listOf(image), chat.draftImages)
        assertTrue(chat.messages.isEmpty())
        assertTrue(!chat.insertDraftText(target, "stale"))
        chat.draftField = chat.draftField.copy(composition = androidx.compose.ui.text.TextRange(1, 2))
        assertTrue(!chat.insertDraftText(chat.draftField, "composing"))
    }

    @Test
    fun physicalEnterRespectsShortcutImeAndSelectedMultilineText() {
        val chat = Conversation(SavedConversation(1, draft = "第一行"))
        var sends = 0
        fun enter(mode: SendShortcut, ctrl: Boolean = false, meta: Boolean = false,
            shift: Boolean = false, alt: Boolean = false) =
            chat.handleComposerEnter(mode, ctrl, meta, shift, alt) { sends++ }
        assertTrue(enter(SendShortcut.ENTER))
        assertTrue(enter(SendShortcut.SHIFT_ENTER, shift = true))
        assertTrue(enter(SendShortcut.ALT_ENTER, alt = true))
        assertTrue(enter(SendShortcut.PRIMARY_ENTER, ctrl = true))
        assertTrue(enter(SendShortcut.PRIMARY_ENTER, meta = true))
        assertTrue(!enter(SendShortcut.PRIMARY_ENTER, ctrl = true, meta = true))
        chat.draftField = chat.draftField.copy(composition = androidx.compose.ui.text.TextRange(0, 2))
        assertTrue(!enter(SendShortcut.ENTER))
        chat.draftField = chat.draftField.copy(selection = androidx.compose.ui.text.TextRange(2, 1), composition = null)
        assertTrue(enter(SendShortcut.ENTER, shift = true))
        assertEquals("第\n行", chat.snapshot().draft)
        chat.request = kotlinx.coroutines.Job()
        assertTrue(!enter(SendShortcut.ENTER))
        assertEquals(5, sends)
    }

    @Test
    fun chatSearchNavigatesByMessageAndIgnoresOnlyTheActivePartialReply() {
        val messages = listOf(Message("user", "A match and another MATCH"),
            Message("user", "", images = listOf(ChatImage("Match.png", "image/png", ""))),
            Message("assistant", "partial match", incomplete = true))
        assertEquals(listOf(0, 1), findChatMessages(messages, " MATCH ", true).map { it.index })
        assertEquals("Match.png", findChatMessages(messages, ".png", true).single().excerpt)
        assertEquals(listOf(0, 1, 2), findChatMessages(messages, "match", false).map { it.index })
        assertTrue(findChatMessages(messages, " ", false).isEmpty())
        assertTrue(findChatMessages(messages, "missing", false).isEmpty())
    }

    @Test
    fun chatSearchFiltersByRoleWithoutChangingTimelineIndices() {
        val messages = listOf(
            Message("system", "match"),
            Message("user", "", images = listOf(ChatImage("Match.png", "image/png", ""))),
            Message("assistant", "match in reply"),
            Message("assistant", "match in partial reply", incomplete = true),
        )
        assertEquals(listOf(0, 1, 2, 3), findChatMessages(messages, "match", false).map { it.index })
        val userHit = findChatMessages(messages, " MATCH ", true, ChatSearchScope.USER).single()
        assertEquals(ChatSearchHit(1, "Match.png"), userHit)
        assertEquals(listOf(2), findChatMessages(messages, "match", true, ChatSearchScope.ASSISTANT).map { it.index })
        assertEquals(listOf(2, 3), findChatMessages(messages, "match", false, ChatSearchScope.ASSISTANT).map { it.index })
    }

    @Test
    fun draftCommitKeepsFormattingAndExplicitTitles() {
        val text = "    val example = 1\n"
        val renamed = Conversation(SavedConversation(1, title = "代码", draft = text))
        val message = requireNotNull(renamed.draftMessage())
        renamed.commitDraft(message)
        assertEquals(text, renamed.messages.single().content)
        assertEquals("代码", renamed.title)
        assertEquals("", renamed.draft)

        val firstLine = "x".repeat(31) + "😀"
        val unnamed = Conversation(SavedConversation(2, draft = "  \n$firstLine\nsecond line"))
        unnamed.commitDraft(requireNotNull(unnamed.draftMessage()))
        assertEquals("x".repeat(31), unnamed.title)
        unnamed.draft = "  "
        assertEquals(null, unnamed.draftMessage())
        unnamed.draftImages = listOf(ChatImage("test.png", "image/png", ""))
        assertEquals("请分析这张图片。", unnamed.draftMessage()?.content)
    }

    @Test
    fun searchFindsDraftAttachmentAndLatestMatchingMessage() {
        val image = ChatImage("设计图.png", "image/png", "")
        val draftImage = ChatImage("草稿附件.png", "image/png", "")
        val chat = Conversation(SavedConversation(1, title = "接口", draft = "本周草稿", draftImages = listOf(draftImage), messages = listOf(
            Message("user", "first ANSWER", images = listOf(image)),
            Message("assistant", "latest answer"),
        )))
        assertEquals(ConversationSearchMatch(""), chat.searchMatch(" 接口 "))
        assertEquals(ConversationSearchMatch("本周草稿"), chat.searchMatch("本周"))
        assertEquals(ConversationSearchMatch("草稿附件.png"), chat.searchMatch("附件"))
        assertEquals(ConversationSearchMatch("设计图.png", 0), chat.searchMatch("计图"))
        assertEquals(ConversationSearchMatch("latest answer", 1), chat.searchMatch(" ANSWER "))
        assertEquals(null, chat.searchMatch("找不到"))
    }

    @Test
    fun searchResultPositionsChatAtAnEarlierMessageAndStopsFollowingLatest() {
        val chat = Conversation(SavedConversation(1, title = "主题", messages = listOf(
            Message("user", "question"), Message("assistant", "target"),
            Message("user", "later question"), Message("assistant", "later reply"),
        )))
        val position = chat.readingPosition
        position.selectedQuestion = QuestionAnchor(2, chat.messages[2])
        position.locateSearchMatch(requireNotNull(chat.searchMatch("target")).messageIndex)

        assertEquals(1, position.list.firstVisibleItemIndex)
        assertEquals(1, position.searchMatchIndex)
        assertEquals(null, position.selectedQuestion)
        assertTrue(!position.following)

        position.locateSearchMatch(null)
        assertEquals(null, position.searchMatchIndex)
        assertEquals(1, position.list.firstVisibleItemIndex)
    }

    @Test
    fun nextDraftSurvivesStreamingAndSaving() = runBlocking {
        val chat = Conversation(SavedConversation(1, draft = "first"))
        chat.commitDraft(requireNotNull(chat.draftMessage()))
        chat.receiveReply("model", replaceLast = false) { receive ->
            receive("hel")
            chat.draft = "next"
            assertEquals("next", chat.snapshot().draft)
            receive("lo")
        }
        assertEquals("next", chat.snapshot().draft)
        assertEquals("hello", chat.messages.last().content)
    }

    @Test
    fun stoppedRegenerationKeepsThePreviousCompleteReplyAndSavesItWhileStreaming() = runBlocking {
        val question = Message("user", "original question")
        val oldReply = Message("assistant", "saved answer", modelLabel = "previous")
        val chat = Conversation(SavedConversation(1, messages = listOf(question, oldReply)))
        assertFailsWith<CancellationException> {
            chat.receiveReply("new model", replaceLast = true) { receive ->
                receive("unfinished replacement")
                assertEquals("unfinished replacement", chat.messages.last().content)
                assertTrue(chat.messages.last().incomplete)
                assertEquals(listOf(question, oldReply), chat.snapshot().messages)
                throw CancellationException("stop")
            }
        }
        assertEquals(listOf(question, oldReply), chat.messages.toList())
        chat.receiveReply("new model", replaceLast = true) { receive ->
            receive("replacement ")
            receive("answer")
        }
        assertEquals(listOf(question, Message("assistant", "replacement answer", modelLabel = "new model")), chat.snapshot().messages)
    }

    @Test
    fun incompleteReplySurvivesFailedOrStoppedRetryUntilAReplacementCompletes() = runBlocking {
        val question = Message("user", "question")
        val previous = Message("assistant", "previous partial", incomplete = true, modelLabel = "old model")
        val original = listOf(question, previous)
        val chat = Conversation(SavedConversation(1, messages = original))

        assertFailsWith<IllegalStateException> {
            chat.receiveReply("new model", replaceLast = true) { receive ->
                receive("failed retry")
                assertEquals("failed retry", chat.messages.last().content)
                assertEquals(original, chat.snapshot().messages)
                error("stream disconnected")
            }
        }
        assertEquals(original, chat.messages.toList())
        val stopped = launch {
            chat.receiveReply("new model", replaceLast = true) { receive ->
                receive("cancelled retry")
                currentCoroutineContext().cancel()
            }
        }
        stopped.join()
        assertTrue(stopped.isCancelled)
        assertEquals(original, chat.messages.toList())
        assertEquals(original, chat.snapshot().messages)

        chat.receiveReply("new model", replaceLast = true) { receive -> receive("complete retry") }
        assertEquals(listOf(question, Message("assistant", "complete retry", modelLabel = "new model")), chat.snapshot().messages)
    }

    @Test
    fun replyBranchCopiesTheSelectedQuestionAndItsImagesWithoutChangingTheSource() = runBlocking {
        val earlier = Message("user", "before the context reset")
        val question = Message("user", "", images = listOf(ChatImage("diagram.png", "image/png", "")))
        val reply = Message("assistant", "original reply")
        val later = Message("user", "later question")
        val original = listOf(earlier, contextBreak, question, reply, later)
        val source = Conversation(SavedConversation(1, draft = "separate draft", messages = original))

        val branchHistory = requireNotNull(source.replyBranchHistory(2, question))
        assertEquals(listOf(earlier, contextBreak, question), branchHistory)
        assertEquals(listOf(question), requestHistory(branchHistory, "", "", null))
        assertEquals(null, source.replyBranchHistory(2, question.copy()))
        assertEquals(null, source.replyBranchHistory(3, reply))
        assertEquals(null, source.replyBranchHistory(4, later))

        val branch = Conversation(SavedConversation(2, messages = branchHistory))
        branch.receiveReply("model", replaceLast = false) { receive -> receive("alternative reply") }
        assertEquals("alternative reply", branch.messages.last().content)
        assertEquals(original, source.snapshot().messages)
        assertEquals("separate draft", source.snapshot().draft)
    }

    @Test
    fun presetHistoryCountsCompleteMessagesAndIgnoresAnInvalidImportedLimit() {
        val first = Message("user", "first")
        val answer = Message("assistant", "complete answer")
        val unfinished = Message("assistant", "unfinished", incomplete = true)
        val latest = Message("user", "latest")
        val raw = listOf(first, answer, unfinished, latest)
        assertEquals(listOf(answer, latest), requestHistory(raw, "", "", 2))
        assertEquals(listOf(first, answer, latest), requestHistory(raw, "", "", -1))
        val withContext = requestHistory(raw, "my prompt", "my source", 2)
        assertEquals(listOf(answer, latest), withContext.drop(1))
        assertTrue(withContext.first().content.endsWith("my source"))
    }

    @Test
    fun resetHistoryOnlySendsTheNewTopicAcrossBothTransports() = runBlocking {
        val payloads = java.util.concurrent.ConcurrentLinkedQueue<String>()
        val server = embeddedServer(CIO, host = "127.0.0.1", port = 0) {
            routing {
                post("/chat/completions") {
                    payloads.add(call.receiveText())
                    call.respondText("""{"choices":[{"message":{"content":"ok"}}]}""", ContentType.Application.Json)
                }
            }
        }.startSuspend(wait = false)
        try {
            val provider = ProviderProfile(0, "fixture", "http://127.0.0.1:${server.engine.resolvedConnectors().first().port}", "test")
            val timeline = listOf(Message("user", "old-topic"), contextBreak, Message("user", "new-topic"))
            val history = requestHistory(timeline, "fixture-policy", "", null)
            for (mode in ModelRequestMode.entries) {
                streamReply(provider, "", history, requestMode = mode) {}
                val payload = payloads.remove()
                assertTrue("new-topic" in payload && "fixture-policy" in payload)
                assertTrue("old-topic" !in payload && contextBreak.role !in payload)
            }
        } finally {
            server.stopSuspend(0, 500)
        }
    }

    @Test
    fun explicitEndEventsCompleteWithoutWaitingForTheSocketToClose() = runBlocking {
        val server = embeddedServer(CIO, host = "127.0.0.1", port = 0) {
            routing {
                post("/chat/completions") {
                    call.respondBytesWriter(ContentType.Text.EventStream) {
                        writeStringUtf8("\uFEFFdata: {\"choices\":[{\"delta\":{\"content\":\"hello\"},\"finish_reason\":\"stop\"}]}\r\n\r\n")
                        flush()
                        awaitCancellation()
                    }
                }
                post("/messages") {
                    call.respondBytesWriter(ContentType.Text.EventStream) {
                        writeStringUtf8("data:\n\ndata: {\"delta\":{\"type\":\"text_delta\",\"text\":\"world\"}}\n\n")
                        writeStringUtf8("data: {\"type\":\"message_stop\"}\n\n")
                        flush()
                        awaitCancellation()
                    }
                }
            }
        }.startSuspend(wait = false)
        try {
            val port = server.engine.resolvedConnectors().first().port
            val provider = ProviderProfile(0, "fixture", "http://127.0.0.1:$port", "test")
            val input = listOf(Message("user", "hi"))
            for ((protocol, expected) in listOf(ProviderProtocol.OPENAI to "hello", ProviderProtocol.ANTHROPIC to "world")) {
                val parts = mutableListOf<String>()
                withTimeout(5_000) { streamReply(provider.copy(protocol = protocol), "", input) { parts.add(it) } }
                assertEquals(listOf(expected), parts)
            }
        } finally {
            server.stopSuspend(0, 500)
        }
    }

    @Test
    fun providerTruncationRetainsPartialTextAndReportsTheStopReason() = runBlocking {
        val server = embeddedServer(CIO, host = "127.0.0.1", port = 0) {
            routing {
                post("/chat/completions") {
                    call.respondText(
                        "data: " + """{"choices":[{"delta":{"content":"partial"},"finish_reason":"length"}]}""" + "\n\n",
                        ContentType.Text.EventStream,
                    )
                }
                post("/messages") {
                    call.respondText(
                        "data: " + """{"delta":{"type":"text_delta","text":"partial"}}""" + "\n\n" +
                            "data: " + """{"type":"message_delta","delta":{"stop_reason":"model_context_window_exceeded"}}""" + "\n\n" +
                            "data: " + """{"type":"message_stop"}""" + "\n\n",
                        ContentType.Text.EventStream,
                    )
                }
                post("/json/chat/completions") {
                    call.respondText(
                        """{"choices":[{"message":{"content":"partial"},"finish_reason":"content_filter"}]}""",
                        ContentType.Application.Json,
                    )
                }
            }
        }.startSuspend(wait = false)
        try {
            val port = server.engine.resolvedConnectors().first().port
            val base = ProviderProfile(0, "fixture", "http://127.0.0.1:$port", "test")
            val fixtures = listOf(
                base to "输出长度上限",
                base.copy(protocol = ProviderProtocol.ANTHROPIC) to "上下文窗口上限",
                base.copy(endpoint = base.endpoint + "/json") to "内容限制",
            )
            for ((provider, reason) in fixtures) {
                val question = Message("user", "hi")
                val chat = Conversation(SavedConversation(0, messages = listOf(question)))
                val failure = assertFailsWith<IllegalStateException> {
                    withTimeout(5_000) {
                        chat.receiveReply("fixture", replaceLast = false) { receive ->
                            streamReply(provider, "", listOf(question)) { receive(it) }
                        }
                    }
                }
                assertTrue(reason in failure.message.orEmpty(), failure.message)
                assertEquals(Message("assistant", "partial", incomplete = true, modelLabel = "fixture"),
                    chat.snapshot().messages.last())
                assertEquals(listOf(question), requestHistory(chat.messages, "", "", null))
            }
        } finally {
            server.stopSuspend(0, 500)
        }
    }

    @Test
    fun chatFallbackAndModelCatalogRejectOversizedJson() = runBlocking {
        val large = "x".repeat(4_000_000)
        val server = embeddedServer(CIO, host = "127.0.0.1", port = 0) {
            routing {
                post("/chat/completions") {
                    call.respondText("""{"choices":[{"message":{"content":"$large"}}]}""", ContentType.Application.Json)
                }
                get("/models") {
                    call.respondText("""{"data":[{"id":"$large"}]}""", ContentType.Application.Json)
                }
            }
        }.startSuspend(wait = false)
        try {
            val port = server.engine.resolvedConnectors().first().port
            val provider = ProviderProfile(0, "fixture", "http://127.0.0.1:$port", "test")
            withTimeout(10_000) {
                val chatError = assertFailsWith<IllegalStateException> {
                    streamReply(provider, "", listOf(Message("user", "hi"))) { error("Oversized reply was emitted") }
                }
                val modelsError = assertFailsWith<IllegalStateException> { fetchAvailableModels(provider, "") }
                assertEquals("服务返回的内容超过大小限制。", chatError.message)
                assertEquals(chatError.message, modelsError.message)
            }
        } finally {
            server.stopSuspend(0, 500)
        }
    }
}
