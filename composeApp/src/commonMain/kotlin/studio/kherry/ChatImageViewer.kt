package studio.kherry

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.focusable
import androidx.compose.foundation.gestures.detectTransformGestures
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.key.*
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import io.github.vinceglb.filekit.dialogs.FileKitDialogSettings
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.withContext
import kotlin.math.roundToInt

private val chatImageSaveMutex = Mutex()

internal expect fun chatImageSaveDialogSettings(): FileKitDialogSettings

@Composable
internal fun ChatImageViewer(images: List<ChatImage>, initialIndex: Int, close: () -> Unit) {
    var index by remember(images, initialIndex) { mutableIntStateOf(initialIndex) }
    val attachment = images.getOrNull(index) ?: return
    val focus = remember { FocusRequester() }
    val colors = MaterialTheme.colorScheme

    var saving by remember { mutableStateOf(false) }
    Dialog(
        onDismissRequest = { if (!saving) close() },
        properties = DialogProperties(usePlatformDefaultWidth = false),
    ) {
        val scope = rememberCoroutineScope()
        val feedback = remember { SnackbarHostState() }
        fun saveOriginal() {
            if (saving) return
            if (!chatImageSaveMutex.tryLock()) {
                scope.launch { feedback.showSnackbar("已有图片保存窗口打开。") }
                return
            }
            saving = true
            scope.launch(start = CoroutineStart.UNDISPATCHED) {
                val notice = try {
                    val settings = chatImageSaveDialogSettings()
                    val file = withContext(Dispatchers.Default) { attachment.originalMediaFile() }
                    if (exportMedia(file, settings)) "已保存原图。" else null
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (_: Exception) {
                    "无法保存原图。请检查图片和保存位置后重试。"
                } finally {
                    saving = false
                    chatImageSaveMutex.unlock()
                }
                if (notice != null) feedback.showSnackbar(notice)
            }
        }
        Box(Modifier.fillMaxSize().safeDrawingPadding().padding(8.dp), contentAlignment = Alignment.Center) {
            Surface(
                Modifier.widthIn(max = 1040.dp).fillMaxWidth().heightIn(max = 780.dp).fillMaxHeight()
                    .onPreviewKeyEvent { event ->
                        if (event.type != KeyEventType.KeyDown) return@onPreviewKeyEvent false
                        when (event.key) {
                            Key.DirectionLeft -> { if (index > 0) index--; true }
                            Key.DirectionRight -> { if (index < images.lastIndex) index++; true }
                            Key.Escape -> { if (!saving) close(); true }
                            else -> false
                        }
                    }.focusRequester(focus).focusable(),
                shape = MaterialTheme.shapes.extraLarge,
                color = colors.surfaceContainerHigh,
            ) {
                Column(Modifier.fillMaxSize()) {
                    Row(
                        Modifier.fillMaxWidth().heightIn(min = 56.dp).padding(start = 16.dp, end = 4.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(4.dp),
                    ) {
                        Text(
                            attachment.name, Modifier.weight(1f).semantics { heading() },
                            style = MaterialTheme.typography.titleMedium, maxLines = 1, overflow = TextOverflow.Ellipsis,
                        )
                        if (images.size > 1) {
                            IconButton(enabled = index > 0, onClick = {
                                index--
                                if (index == 0) focus.requestFocus()
                            }) {
                                StudioGlyph(StudioIcon.BACK, "上一张图片")
                            }
                            Text("${index + 1} / ${images.size}", style = MaterialTheme.typography.labelMedium)
                            IconButton(enabled = index < images.lastIndex, onClick = {
                                index++
                                if (index == images.lastIndex) focus.requestFocus()
                            }) {
                                StudioGlyph(StudioIcon.NEXT, "下一张图片")
                            }
                        }
                        IconButton(enabled = !saving, onClick = ::saveOriginal) {
                            StudioGlyph(StudioIcon.DOWNLOAD, "保存原图")
                        }
                        IconButton(enabled = !saving, onClick = close) {
                            StudioGlyph(StudioIcon.CLOSE, "关闭图片预览")
                        }
                    }
                    key(index) {
                        ChatImageViewport(attachment, Modifier.weight(1f))
                    }
                }
            }
            SnackbarHost(
                feedback,
                Modifier.align(Alignment.BottomCenter).widthIn(max = 500.dp).padding(start = 12.dp, end = 12.dp, bottom = 56.dp),
            )
        }
        LaunchedEffect(focus) { focus.requestFocus() }
    }
}

@Composable
private fun ChatImageViewport(attachment: ChatImage, modifier: Modifier) {
    val decoded by produceState<Result<ImageBitmap?>?>(null, attachment) {
        value = withContext(Dispatchers.Default) {
            runCatching { decodeMediaImage(attachment.bytes()) }
        }
    }
    val bitmap = decoded?.getOrNull()
    var viewport by remember { mutableStateOf(IntSize.Zero) }
    var scale by remember { mutableFloatStateOf(1f) }
    var pan by remember { mutableStateOf(Offset.Zero) }

    fun setTransform(target: Float, pivot: Offset, delta: Offset, size: IntSize) {
        val image = bitmap ?: return
        val next = target.coerceIn(1f, 4f)
        val center = Offset(size.width / 2f, size.height / 2f)
        val translated = (pan - pivot + center) * (next / scale) + pivot - center + delta
        val fit = minOf(size.width.toFloat() / image.width, size.height.toFloat() / image.height)
        val limitX = ((image.width * fit * next - size.width) / 2f).coerceAtLeast(0f)
        val limitY = ((image.height * fit * next - size.height) / 2f).coerceAtLeast(0f)
        pan = Offset(translated.x.coerceIn(-limitX, limitX), translated.y.coerceIn(-limitY, limitY))
        scale = next
    }

    val center = { Offset(viewport.width / 2f, viewport.height / 2f) }
    Box(
        modifier.fillMaxWidth().padding(horizontal = 8.dp).clipToBounds()
            .background(MaterialTheme.colorScheme.surfaceContainerLowest, RoundedCornerShape(12.dp))
            .onSizeChanged { size ->
                viewport = size
                setTransform(scale, Offset.Zero, Offset.Zero, size)
            }.pointerInput(bitmap) {
                if (bitmap != null) {
                    detectTransformGestures { centroid, drag, zoom, _ ->
                        setTransform(scale * zoom, centroid, drag, size)
                    }
                }
            },
        contentAlignment = Alignment.Center,
    ) {
        when {
            bitmap != null -> Image(
                bitmap, attachment.name,
                Modifier.fillMaxSize().graphicsLayer {
                    scaleX = scale
                    scaleY = scale
                    translationX = pan.x
                    translationY = pan.y
                },
                contentScale = ContentScale.Fit,
            )
            decoded == null -> CircularProgressIndicator(Modifier.semantics { contentDescription = "加载图片" })
            else -> Text("无法预览此图片。", Modifier.padding(16.dp), style = MaterialTheme.typography.bodyMedium)
        }
    }
    if (bitmap != null) {
        Row(
            Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.Center,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            IconButton(enabled = scale > 1f, onClick = {
                setTransform(scale / 1.5f, center(), Offset.Zero, viewport)
            }) {
                Text("−", Modifier.semantics { contentDescription = "缩小图片" },
                    style = MaterialTheme.typography.titleLarge)
            }
            TextButton(enabled = scale > 1f, onClick = {
                setTransform(1f, center(), Offset.Zero, viewport)
            }) {
                Text("适应窗口 · ${(scale * 100).roundToInt()}%")
            }
            IconButton(enabled = scale < 4f, onClick = {
                setTransform(scale * 1.5f, center(), Offset.Zero, viewport)
            }) {
                Text("+", Modifier.semantics { contentDescription = "放大图片" },
                    style = MaterialTheme.typography.titleLarge)
            }
        }
    } else {
        Spacer(Modifier.height(48.dp))
    }
}
