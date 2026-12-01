package studio.kherry

import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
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
    var busy by remember { mutableStateOf(false) }
    var status by remember { mutableStateOf<String?>(null) }
    val scope = rememberCoroutineScope()
    fun run(action: suspend () -> Unit) {
        busy = true
        status = null
        scope.launch {
            try {
                action()
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Exception) {
                status = error.message ?: "图片操作失败。"
            } finally {
                busy = false
            }
        }
    }
    val generated = result
    if (showResult && generated != null) {
        GeneratedImageResult(
            generated,
            busy = busy,
            status = status,
            createAgain = { showResult = false },
            export = { run { exportMedia(generated) } },
            edit = {
                source = generated
                editing = true
                showResult = false
            },
            store = {
                store(generated)
                status = "已存入文件库。"
            },
        )
        return
    }
    Column(Modifier.fillMaxSize(), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Text(provider.name, style = MaterialTheme.typography.bodySmall)
        SingleChoiceSegmentedButtonRow(Modifier.widthIn(max = 300.dp).fillMaxWidth()) {
            SegmentedButton(
                selected = !editing, enabled = !busy, onClick = { editing = false },
                shape = SegmentedButtonDefaults.itemShape(0, 2),
            ) { Text("生成图片") }
            SegmentedButton(
                selected = editing, enabled = !busy, onClick = { editing = true },
                shape = SegmentedButtonDefaults.itemShape(1, 2),
            ) { Text("编辑图片") }
        }
        BoxWithConstraints(Modifier.weight(1f).fillMaxWidth()) {
            val promptLines = if (maxHeight >= 360.dp) 3 else 1
            key(editing) {
                Column(
                    Modifier.fillMaxWidth().verticalScroll(rememberScrollState()),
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
                                    run { pickMediaFile(16_000_000, "png", "jpg", "jpeg", "webp")?.let { source = it } }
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
                    if (busy) LinearProgressIndicator(Modifier.fillMaxWidth())
                    status?.let { Text(it) }
                }
            }
        }
        HorizontalDivider()
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            if (generated != null) {
                TextButton(enabled = !busy, onClick = { showResult = true }) { Text("查看上次结果") }
            }
            Spacer(Modifier.weight(1f))
            Button(
                enabled = !busy && model.isNotBlank() && prompt.isNotBlank() && (!editing || source != null),
                onClick = {
                    val imageToEdit = if (editing) source else null
                    run {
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
    busy: Boolean,
    status: String?,
    createAgain: () -> Unit,
    export: () -> Unit,
    edit: () -> Unit,
    store: () -> Unit,
) {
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
        if (busy) LinearProgressIndicator(Modifier.fillMaxWidth())
        status?.let { Text(it) }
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
    var status by remember { mutableStateOf<String?>(null) }
    val scope = rememberCoroutineScope()
    DisposableEffect(Unit) {
        onDispose {
            stopSpeech()
            discardMicrophone()
        }
    }
    fun run(next: VoiceActivity? = null, action: suspend () -> Unit) {
        busy = true
        activity = next
        status = null
        scope.launch {
            try {
                action()
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Exception) {
                status = error.message ?: "语音操作失败。"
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
        Text(provider.name, style = MaterialTheme.typography.bodySmall)
        SingleChoiceSegmentedButtonRow(Modifier.widthIn(max = 300.dp).fillMaxWidth()) {
            SegmentedButton(
                selected = !mode, enabled = !busy && !recording, onClick = { mode = false },
                shape = SegmentedButtonDefaults.itemShape(0, 2),
            ) { Text("朗读") }
            SegmentedButton(
                selected = mode, enabled = !busy && !recording, onClick = { mode = true },
                shape = SegmentedButtonDefaults.itemShape(1, 2),
            ) { Text("转写") }
        }
        BoxWithConstraints(Modifier.weight(1f).fillMaxWidth()) {
            val readingHeight = if (maxHeight >= 350.dp) 172.dp else 88.dp
            key(mode) {
                Column(
                    Modifier.fillMaxWidth().verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    if (mode) {
                        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                            val audio = selectedAudio
                            if (audio != null && !recording) {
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
                                            Text(audio.name, maxLines = 1, overflow = TextOverflow.Ellipsis,
                                                style = MaterialTheme.typography.bodySmall)
                                        }
                                    }
                                }
                            } else {
                                TextButton(
                                    enabled = !busy && !recording,
                                    modifier = Modifier.weight(1f, fill = false),
                                    onClick = ::chooseAudio,
                                ) { Text("选取音频文件") }
                            }
                            TextButton(enabled = !busy, onClick = {
                                run {
                                    if (recording) {
                                        recording = false
                                        selectedAudio = finishMicrophone()
                                        fromRecording = true
                                    } else {
                                        stopSpeech()
                                        startMicrophone()
                                        recording = true
                                        transcript = ""
                                    }
                                }
                            }) { Text(if (recording) "停止录音" else "麦克风录音") }
                        }
                        if (recording) Text("录音最长 2 分钟。停止后可选择转写。")
                        OutlinedTextField(
                            transcribeModel, { transcribeModel = it }, Modifier.fillMaxWidth(),
                            label = { Text("转写模型 ID") }, enabled = !busy, singleLine = true,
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
                                TextButton(enabled = !busy, onClick = { run { exportMedia(audio) } }) { Text("下载") }
                                TextButton(enabled = !busy, onClick = {
                                    store(audio)
                                    status = "已存入文件库。"
                                }) { Text("存入文件库") }
                            }
                        }
                    }
                    status?.let { Text(it) }
                }
            }
        }
        HorizontalDivider()
        val canRun = if (mode) selectedAudio != null && transcribeModel.isNotBlank()
            else text.isNotBlank() && voice.isNotBlank() && speechModel.isNotBlank()
        if (activity?.isRequest == true) LinearProgressIndicator(Modifier.fillMaxWidth())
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
            Button(enabled = !busy && !recording && canRun, onClick = {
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
        Column(Modifier.weight(1f).fillMaxWidth().verticalScroll(rememberScrollState())) {
            SelectionContainer { Text(text, style = MaterialTheme.typography.bodyLarge) }
        }
        TextButton(onClick = back) { Text("返回转写设置") }
    }
}

internal expect fun decodeMediaImage(bytes: ByteArray): ImageBitmap?
