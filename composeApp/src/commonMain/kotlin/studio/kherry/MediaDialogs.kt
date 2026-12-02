package studio.kherry

import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch

private enum class ImageActivity(val label: String) {
    CHOOSING_FILE("正在选择原图…"),
    GENERATING("正在生成图片…"),
    EDITING("正在编辑图片…"),
    EXPORTING("正在保存图片…"),
}

private data class MediaNotice(val text: String, val failed: Boolean = false)

private fun mediaRequestIssue(provider: ProviderProfile): String? = when {
    provider.protocol != ProviderProtocol.OPENAI -> "请切换到提供此媒体接口的 OpenAI 兼容供应商。"
    apiEndpoint(provider.endpoint) == null -> "请在模型供应商设置中填写有效的 API 根地址。"
    else -> null
}

@Composable
private fun MediaProviderSummary(provider: ProviderProfile, issue: String?) {
    Text(provider.name, style = MaterialTheme.typography.bodySmall)
    if (issue != null) Text(issue, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall)
}

@Composable
private fun MediaFeedback(notice: MediaNotice) {
    val colors = MaterialTheme.colorScheme
    Surface(
        Modifier.fillMaxWidth().semantics { liveRegion = LiveRegionMode.Polite },
        shape = MaterialTheme.shapes.medium,
        color = if (notice.failed) colors.errorContainer else colors.secondaryContainer,
        contentColor = if (notice.failed) colors.onErrorContainer else colors.onSecondaryContainer,
    ) {
        SelectionContainer(Modifier.heightIn(max = 80.dp).settingsVerticalScroll()) {
            Text(notice.text, Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
                style = MaterialTheme.typography.bodySmall)
        }
    }
}

@Composable
internal fun ImageStudioSettings(
    provider: ProviderProfile,
    key: String,
    requestMode: ModelRequestMode,
    store: (MediaFile) -> Unit,
) {
    var model by remember { mutableStateOf("gpt-image-1") }
    var editing by remember { mutableStateOf(false) }
    var generationPrompt by remember { mutableStateOf("") }
    var editPrompt by remember { mutableStateOf("") }
    val prompt = if (editing) editPrompt else generationPrompt
    var source by remember { mutableStateOf<MediaFile?>(null) }
    var result by remember { mutableStateOf<MediaFile?>(null) }
    var showResult by remember { mutableStateOf(false) }
    var activity by remember { mutableStateOf<ImageActivity?>(null) }
    var status by remember { mutableStateOf<MediaNotice?>(null) }
    val busy = activity != null
    val requestIssue = mediaRequestIssue(provider)
    val scope = rememberCoroutineScope()
    fun run(next: ImageActivity, action: suspend () -> Unit) {
        if (activity != null) return
        activity = next
        status = null
        scope.launch {
            try {
                action()
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Exception) {
                status = MediaNotice(error.message ?: "图片操作失败。", failed = true)
            } finally {
                activity = null
            }
        }
    }
    val generated = result
    if (showResult && generated != null) {
        GeneratedImageResult(
            generated,
            activity = activity,
            status = status,
            createAgain = { showResult = false; status = null },
            export = { run(ImageActivity.EXPORTING) {
                if (exportMedia(generated)) status = MediaNotice("已下载图片。")
            } },
            edit = {
                source = generated
                editing = true
                showResult = false
                status = null
            },
            store = {
                store(generated)
                status = MediaNotice("已存入文件库。")
            },
        )
        return
    }
    Column(Modifier.fillMaxSize(), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        MediaProviderSummary(provider, requestIssue)
        SingleChoiceSegmentedButtonRow(Modifier.widthIn(max = 300.dp).fillMaxWidth()) {
            SegmentedButton(
                selected = !editing, enabled = !busy, onClick = { editing = false; status = null },
                shape = SegmentedButtonDefaults.itemShape(0, 2),
            ) { Text("生成图片") }
            SegmentedButton(
                selected = editing, enabled = !busy, onClick = { editing = true; status = null },
                shape = SegmentedButtonDefaults.itemShape(1, 2),
            ) { Text("编辑图片") }
        }
        BoxWithConstraints(Modifier.weight(1f).fillMaxWidth()) {
            val promptLines = if (maxHeight >= 360.dp) 3 else 1
            key(editing) {
                Column(
                    Modifier.fillMaxWidth().settingsVerticalScroll(),
                    verticalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    OutlinedTextField(
                        model, { model = it }, Modifier.fillMaxWidth(), label = { Text("图像模型 ID") },
                        singleLine = true, enabled = !busy,
                    )
                    if (editing) {
                        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                            TextButton(
                                enabled = !busy,
                                modifier = Modifier.weight(1f, fill = false),
                                onClick = {
                                    run(ImageActivity.CHOOSING_FILE) {
                                        pickMediaFile(16_000_000, "png", "jpg", "jpeg", "webp")?.let { source = it }
                                    }
                                },
                            ) {
                                StudioGlyph(StudioIcon.IMAGE, modifier = Modifier.size(16.dp))
                                Spacer(Modifier.width(8.dp))
                                Text(source?.name ?: "选取原图", maxLines = 1, overflow = TextOverflow.Ellipsis)
                            }
                            if (source != null) TextButton(enabled = !busy, onClick = { source = null }) { Text("移除原图") }
                        }
                    }
                    OutlinedTextField(
                        prompt, { if (editing) editPrompt = it else generationPrompt = it },
                        Modifier.fillMaxWidth(), label = { Text(if (editing) "修改要求" else "图像提示词") },
                        minLines = promptLines, maxLines = 7, enabled = !busy,
                    )
                }
            }
        }
        HorizontalDivider()
        activity?.let { stage ->
            if (stage != ImageActivity.CHOOSING_FILE) LinearProgressIndicator(Modifier.fillMaxWidth())
            Text(stage.label, Modifier.semantics { liveRegion = LiveRegionMode.Polite },
                style = MaterialTheme.typography.labelMedium)
        }
        status?.let { MediaFeedback(it) }
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            if (generated != null) {
                TextButton(enabled = !busy, onClick = { showResult = true }) { Text("查看上次结果") }
            }
            Spacer(Modifier.weight(1f))
            Button(
                enabled = requestIssue == null && !busy && model.isNotBlank() && prompt.isNotBlank() && (!editing || source != null),
                onClick = {
                    val imageToEdit = if (editing) source else null
                    run(if (editing) ImageActivity.EDITING else ImageActivity.GENERATING) {
                        result = generateImage(provider, key, model.trim(), prompt.trim(), imageToEdit, requestMode)
                        showResult = true
                    }
                },
            ) { Text(if (editing) "编辑图片" else "生成图片") }
        }
    }
}

@Composable
private fun GeneratedImageResult(
    file: MediaFile,
    activity: ImageActivity?,
    status: MediaNotice?,
    createAgain: () -> Unit,
    export: () -> Unit,
    edit: () -> Unit,
    store: () -> Unit,
) {
    val busy = activity != null
    val bitmap = remember(file.bytes) { runCatching { decodeMediaImage(file.bytes) }.getOrNull() }
    Column(Modifier.fillMaxSize(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Text("图像结果", Modifier.weight(1f), style = MaterialTheme.typography.titleMedium)
            TextButton(enabled = !busy, onClick = createAgain) { Text("返回创作") }
        }
        if (bitmap != null) {
            BoxWithConstraints(Modifier.weight(1f, fill = false).fillMaxWidth(), contentAlignment = Alignment.Center) {
                val ratio = bitmap.width.toFloat() / bitmap.height
                val width = minOf(maxWidth, maxHeight * ratio, 720.dp)
                if (width > 0.dp) {
                    Image(
                        bitmap, "生成图片",
                        modifier = Modifier.width(width).aspectRatio(ratio),
                        contentScale = ContentScale.Fit,
                    )
                }
            }
        } else Text("无法预览此图片。")
        FlowRow(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
            TextButton(enabled = !busy, onClick = export, contentPadding = PaddingValues(horizontal = 8.dp)) { Text("下载图片") }
            TextButton(enabled = !busy, onClick = edit, contentPadding = PaddingValues(horizontal = 8.dp)) { Text("继续编辑") }
            TextButton(enabled = !busy, onClick = store, contentPadding = PaddingValues(horizontal = 8.dp)) { Text("存入文件库") }
        }
        activity?.let { Text(it.label, Modifier.semantics { liveRegion = LiveRegionMode.Polite },
            style = MaterialTheme.typography.labelMedium) }
        status?.let { MediaFeedback(it) }
    }
}

@Composable
internal fun ImagePreview(bytes: ByteArray) {
    val image = remember(bytes) { runCatching { decodeMediaImage(bytes) }.getOrNull() }
    if (image != null) Image(image, "图片预览", Modifier.fillMaxWidth().heightIn(max = 300.dp))
    else Text("无法预览此图片。")
}

private enum class VoiceActivity(val label: String, val isRequest: Boolean = false) {
    CHOOSING_FILE("正在选择音频文件"),
    STARTING_RECORDING("正在启动麦克风…"),
    FINISHING_RECORDING("正在保存录音…"),
    TRANSCRIBING("转写中…", isRequest = true),
    SYNTHESIZING("生成语音中…", isRequest = true),
}

@Composable
internal fun VoiceStudioSettings(
    provider: ProviderProfile,
    key: String,
    requestMode: ModelRequestMode,
    initialText: String,
    insert: (String) -> Unit,
    store: (MediaFile) -> Unit,
) {
    var mode by remember { mutableStateOf(false) }
    var recording by remember { mutableStateOf(false) }
    var text by remember { mutableStateOf(initialText) }
    var speechModel by remember { mutableStateOf("gpt-4o-mini-tts") }
    var voice by remember { mutableStateOf("alloy") }
    var transcribeModel by remember { mutableStateOf("gpt-4o-mini-transcribe") }
    var selectedAudio by remember { mutableStateOf<MediaFile?>(null) }
    var fromRecording by remember { mutableStateOf(false) }
    var resultAudio by remember { mutableStateOf<MediaFile?>(null) }
    var transcript by remember { mutableStateOf("") }
    var transcriptSource by remember { mutableStateOf("") }
    var showTranscript by remember { mutableStateOf(false) }
    var busy by remember { mutableStateOf(false) }
    var activity by remember { mutableStateOf<VoiceActivity?>(null) }
    var status by remember { mutableStateOf<MediaNotice?>(null) }
    val requestIssue = mediaRequestIssue(provider)
    val scope = rememberCoroutineScope()
    DisposableEffect(Unit) {
        onDispose {
            stopSpeech()
            discardMicrophone()
        }
    }
    fun run(next: VoiceActivity? = null, action: suspend () -> Unit) {
        if (busy) return
        busy = true
        activity = next
        status = null
        scope.launch {
            try {
                action()
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Exception) {
                status = MediaNotice(error.message ?: "语音操作失败。", failed = true)
            } finally {
                activity = null
                busy = false
            }
        }
    }

    fun chooseAudio() {
        run(VoiceActivity.CHOOSING_FILE) {
            pickMediaFile(24_000_000, "wav", "mp3", "m4a", "flac", "ogg", "webm")?.let {
                selectedAudio = it
                fromRecording = false
            }
        }
    }

    if (mode && showTranscript && transcript.isNotBlank()) {
        VoiceTranscriptResult(
            transcript, transcriptSource,
            back = { showTranscript = false },
            insert = { insert(transcript) },
        )
        return
    }

    Column(Modifier.fillMaxSize(), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        MediaProviderSummary(provider, requestIssue)
        SingleChoiceSegmentedButtonRow(Modifier.widthIn(max = 300.dp).fillMaxWidth()) {
            SegmentedButton(
                selected = !mode, enabled = !busy && !recording, onClick = { mode = false; status = null },
                shape = SegmentedButtonDefaults.itemShape(0, 2),
            ) { Text("朗读") }
            SegmentedButton(
                selected = mode, enabled = !busy && !recording, onClick = { mode = true; status = null },
                shape = SegmentedButtonDefaults.itemShape(1, 2),
            ) { Text("转写") }
        }
        BoxWithConstraints(Modifier.weight(1f).fillMaxWidth()) {
            val readingHeight = if (maxHeight >= 350.dp) 172.dp else 88.dp
            key(mode) {
                Column(
                    Modifier.fillMaxWidth().settingsVerticalScroll(),
                    verticalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    if (mode) {
                        if (recording) {
                            Surface(shape = MaterialTheme.shapes.large, color = MaterialTheme.colorScheme.primaryContainer) {
                                Column(Modifier.fillMaxWidth().padding(10.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                                    Text("正在录音", Modifier.semantics { liveRegion = LiveRegionMode.Polite },
                                        style = MaterialTheme.typography.titleSmall)
                                    Text("录音最长 2 分钟。", style = MaterialTheme.typography.bodySmall)
                                    FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                        FilledTonalButton(enabled = !busy, onClick = {
                                            run(VoiceActivity.FINISHING_RECORDING) {
                                                try {
                                                    selectedAudio = finishMicrophone()
                                                    fromRecording = true
                                                } finally {
                                                    recording = false
                                                }
                                            }
                                        }) { Text("停止并保留") }
                                        TextButton(enabled = !busy, onClick = {
                                            run {
                                                try {
                                                    discardMicrophone()
                                                } finally {
                                                    recording = false
                                                }
                                            }
                                        }) { Text("放弃录音") }
                                    }
                                }
                            }
                        } else {
                            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                                val audio = selectedAudio
                                if (audio != null) {
                                    Surface(
                                        onClick = ::chooseAudio, enabled = !busy,
                                        modifier = Modifier.weight(1f),
                                        shape = MaterialTheme.shapes.medium,
                                        color = MaterialTheme.colorScheme.surfaceContainerHigh,
                                    ) {
                                        Row(
                                            Modifier.heightIn(min = 48.dp).padding(horizontal = 10.dp, vertical = 5.dp),
                                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                                            verticalAlignment = Alignment.CenterVertically,
                                        ) {
                                            StudioGlyph(StudioIcon.LIBRARY, modifier = Modifier.size(18.dp))
                                            Column(Modifier.weight(1f)) {
                                                Text(if (fromRecording) "已录制音频" else "已选文件",
                                                    style = MaterialTheme.typography.labelMedium)
                                                Text(audio.name, maxLines = 2, overflow = TextOverflow.Ellipsis,
                                                    style = MaterialTheme.typography.bodySmall)
                                            }
                                        }
                                    }
                                } else {
                                    TextButton(
                                        enabled = !busy,
                                        modifier = Modifier.weight(1f, fill = false),
                                        onClick = ::chooseAudio,
                                    ) { Text("选取音频文件") }
                                }
                                TextButton(enabled = !busy, onClick = {
                                    run(VoiceActivity.STARTING_RECORDING) {
                                        stopSpeech()
                                        startMicrophone()
                                        recording = true
                                    }
                                }) { Text("麦克风录音") }
                            }
                        }
                        OutlinedTextField(
                            transcribeModel, { transcribeModel = it }, Modifier.fillMaxWidth(),
                            label = { Text("转写模型 ID") }, enabled = !busy && !recording, singleLine = true,
                        )
                    } else {
                        OutlinedTextField(
                            text, { text = it }, Modifier.fillMaxWidth().heightIn(min = readingHeight),
                            label = { Text("要朗读的文本") }, enabled = !busy, minLines = 2, maxLines = 7,
                        )
                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            OutlinedTextField(
                                speechModel, { speechModel = it }, Modifier.weight(2f),
                                label = { Text("朗读模型 ID") }, enabled = !busy, singleLine = true,
                            )
                            OutlinedTextField(
                                voice, { voice = it }, Modifier.weight(1f),
                                label = { Text("音色") }, enabled = !busy, singleLine = true,
                            )
                        }
                        resultAudio?.let { audio ->
                            FlowRow {
                                TextButton(enabled = !busy, onClick = { run { playSpeech(audio.bytes) } }) { Text("播放") }
                                TextButton(onClick = ::stopSpeech) { Text("停止") }
                                TextButton(enabled = !busy, onClick = { run {
                                    if (exportMedia(audio)) status = MediaNotice("已下载音频。")
                                } }) { Text("下载") }
                                TextButton(enabled = !busy, onClick = {
                                    store(audio)
                                    status = MediaNotice("已存入文件库。")
                                }) { Text("存入文件库") }
                            }
                        }
                    }
                }
            }
        }
        HorizontalDivider()
        val canRun = if (mode) selectedAudio != null && transcribeModel.isNotBlank()
            else text.isNotBlank() && voice.isNotBlank() && speechModel.isNotBlank()
        if (activity?.isRequest == true) LinearProgressIndicator(Modifier.fillMaxWidth())
        status?.let { MediaFeedback(it) }
        Row(
            Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            val currentActivity = activity
            if (currentActivity == null) {
                if (mode && transcript.isNotBlank()) {
                    TextButton(enabled = !busy && !recording, onClick = { showTranscript = true }) { Text("查看转写结果") }
                }
                Spacer(Modifier.weight(1f))
            } else {
                Text(
                    currentActivity.label,
                    Modifier.weight(1f).semantics { liveRegion = LiveRegionMode.Polite },
                    style = MaterialTheme.typography.labelLarge,
                )
            }
            Button(enabled = requestIssue == null && !busy && !recording && canRun, onClick = {
                run(if (mode) VoiceActivity.TRANSCRIBING else VoiceActivity.SYNTHESIZING) {
                    if (mode) {
                        val audio = checkNotNull(selectedAudio)
                        transcript = transcribeAudio(provider, key, transcribeModel.trim(), audio, requestMode)
                        transcriptSource = audio.name
                        showTranscript = true
                    } else {
                        val audio = speechAudio(provider, key, speechModel.trim(), voice.trim(), text, requestMode)
                        resultAudio = audio
                        playSpeech(audio.bytes)
                    }
                }
            }) { Text(if (mode) "转写" else "生成语音") }
        }
    }
}

@Composable
private fun VoiceTranscriptResult(
    text: String,
    sourceName: String,
    back: () -> Unit,
    insert: () -> Unit,
) {
    Column(Modifier.fillMaxSize(), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Text("转写结果", Modifier.weight(1f), style = MaterialTheme.typography.titleMedium)
            TextButton(onClick = insert) { Text("插入对话") }
        }
        Text(sourceName, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        HorizontalDivider()
        Column(Modifier.weight(1f).fillMaxWidth().settingsVerticalScroll()) {
            SelectionContainer { Text(text, style = MaterialTheme.typography.bodyLarge) }
        }
        TextButton(onClick = back) { Text("返回转写设置") }
    }
}

internal expect fun decodeMediaImage(bytes: ByteArray): ImageBitmap?
