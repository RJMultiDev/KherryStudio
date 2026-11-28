package studio.kherry

import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.toComposeImageBitmap
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch
import org.jetbrains.skia.Image as SkiaImage

@Composable
internal fun ImageStudioDialog(
    provider: ProviderProfile,
    key: String,
    store: (MediaFile) -> Unit,
    close: () -> Unit,
) {
    var model by remember { mutableStateOf("gpt-image-1") }
    var prompt by remember { mutableStateOf("") }
    var source by remember { mutableStateOf<MediaFile?>(null) }
    var result by remember { mutableStateOf<MediaFile?>(null) }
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
    AlertDialog(
        onDismissRequest = close,
        title = { Text("图像创作") },
        text = {
            Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState())) {
                Text(provider.name, style = MaterialTheme.typography.bodySmall)
                OutlinedTextField(
                    model, { model = it }, Modifier.fillMaxWidth(), label = { Text("图像模型 ID") },
                    singleLine = true, enabled = !busy,
                )
                OutlinedTextField(
                    prompt, { prompt = it }, Modifier.fillMaxWidth(), label = { Text("图像提示词") },
                    minLines = 3, maxLines = 7, enabled = !busy,
                )
                FlowRow {
                    TextButton(enabled = !busy, onClick = {
                        run { pickMediaFile(16_000_000, "png", "jpg", "jpeg", "webp")?.let { source = it } }
                    }) { Text(source?.name ?: "选取要编辑的图片") }
                    if (source != null) TextButton(enabled = !busy, onClick = { source = null }) { Text("移除原图") }
                }
                if (busy) LinearProgressIndicator(Modifier.fillMaxWidth())
                status?.let { Text(it) }
                result?.let { generated ->
                    ImagePreview(generated.bytes)
                    FlowRow {
                        TextButton(enabled = !busy, onClick = { run { exportMedia(generated) } }) { Text("下载图片") }
                        TextButton(enabled = !busy, onClick = { source = generated }) { Text("继续编辑") }
                        TextButton(enabled = !busy, onClick = {
                            store(generated)
                            status = "已存入文件库。"
                        }) { Text("存入文件库") }
                    }
                }
            }
        },
        confirmButton = {
            TextButton(enabled = !busy && model.isNotBlank() && prompt.isNotBlank(), onClick = {
                run { result = generateImage(provider, key, model.trim(), prompt.trim(), source) }
            }) { Text(if (source == null) "生成" else "编辑") }
        },
        dismissButton = { TextButton(onClick = close) { Text("关闭") } },
    )
}

@Composable
internal fun ImagePreview(bytes: ByteArray) {
    val image = remember(bytes) { runCatching { SkiaImage.makeFromEncoded(bytes).toComposeImageBitmap() }.getOrNull() }
    if (image != null) Image(image, "图片预览", Modifier.fillMaxWidth().heightIn(max = 300.dp))
    else Text("无法预览此图片。")
}

@Composable
internal fun VoiceStudioDialog(
    provider: ProviderProfile,
    key: String,
    initialText: String,
    insert: (String) -> Unit,
    store: (MediaFile) -> Unit,
    close: () -> Unit,
) {
    var mode by remember { mutableStateOf(false) }
    var recording by remember { mutableStateOf(false) }
    var text by remember { mutableStateOf(initialText) }
    var speechModel by remember { mutableStateOf("gpt-4o-mini-tts") }
    var voice by remember { mutableStateOf("alloy") }
    var transcribeModel by remember { mutableStateOf("gpt-4o-mini-transcribe") }
    var selectedAudio by remember { mutableStateOf<MediaFile?>(null) }
    var resultAudio by remember { mutableStateOf<MediaFile?>(null) }
    var transcript by remember { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }
    var status by remember { mutableStateOf<String?>(null) }
    val scope = rememberCoroutineScope()
    DisposableEffect(Unit) {
        onDispose {
            stopSpeech()
            discardMicrophone()
        }
    }
    fun run(action: suspend () -> Unit) {
        busy = true
        status = null
        scope.launch {
            try {
                action()
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Exception) {
                status = error.message ?: "语音操作失败。"
            } finally {
                busy = false
            }
        }
    }

    AlertDialog(
        onDismissRequest = close,
        title = { Text("语音工具") },
        text = {
            Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState())) {
                Text(provider.name, style = MaterialTheme.typography.bodySmall)
                FlowRow {
                    FilterChip(selected = !mode, enabled = !busy && !recording, onClick = { mode = false }, label = { Text("朗读") })
                    Spacer(Modifier.width(8.dp))
                    FilterChip(selected = mode, enabled = !busy && !recording, onClick = { mode = true }, label = { Text("转写") })
                }
                if (mode) {
                    OutlinedTextField(
                        transcribeModel, { transcribeModel = it }, Modifier.fillMaxWidth(), label = { Text("转写模型 ID") },
                        enabled = !busy, singleLine = true,
                    )
                    TextButton(enabled = !busy && !recording, onClick = {
                        run {
                            pickMediaFile(24_000_000, "wav", "mp3", "m4a", "flac", "ogg", "webm")
                                ?.let { selectedAudio = it }
                        }
                    }) { Text(selectedAudio?.name ?: "选取音频文件") }
                    TextButton(enabled = !busy, onClick = {
                        run {
                            if (recording) {
                                recording = false
                                selectedAudio = finishMicrophone()
                            } else {
                                stopSpeech()
                                startMicrophone()
                                recording = true
                                transcript = ""
                            }
                        }
                    }) { Text(if (recording) "停止录音" else "麦克风录音") }
                    if (recording) Text("录音最长 2 分钟。停止后可选择转写。")
                    if (transcript.isNotBlank()) {
                        SelectionContainer { Text(transcript) }
                        TextButton(onClick = { insert(transcript); close() }) { Text("插入对话") }
                    }
                } else {
                    OutlinedTextField(
                        speechModel, { speechModel = it }, Modifier.fillMaxWidth(), label = { Text("朗读模型 ID") },
                        enabled = !busy, singleLine = true,
                    )
                    OutlinedTextField(
                        voice, { voice = it }, Modifier.fillMaxWidth(), label = { Text("音色") },
                        enabled = !busy, singleLine = true,
                    )
                    OutlinedTextField(
                        text, { text = it }, Modifier.fillMaxWidth(), label = { Text("要朗读的文本") },
                        enabled = !busy, minLines = 3, maxLines = 7,
                    )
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
                if (busy) LinearProgressIndicator(Modifier.fillMaxWidth())
                status?.let { Text(it) }
            }
        },
        confirmButton = {
            val canRun = if (mode) selectedAudio != null && transcribeModel.isNotBlank()
                else text.isNotBlank() && voice.isNotBlank() && speechModel.isNotBlank()
            TextButton(enabled = !busy && !recording && canRun, onClick = {
                run {
                    if (mode) {
                        transcript = transcribeAudio(provider, key, transcribeModel.trim(), checkNotNull(selectedAudio))
                    } else {
                        val audio = speechAudio(provider, key, speechModel.trim(), voice.trim(), text)
                        resultAudio = audio
                        playSpeech(audio.bytes)
                    }
                }
            }) { Text(if (mode) "转写" else "生成语音") }
        },
        dismissButton = { TextButton(onClick = close) { Text("关闭") } },
    )
}
