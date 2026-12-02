package studio.kherry

import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import io.github.vinceglb.filekit.PlatformFile
import io.github.vinceglb.filekit.isRegularFile
import io.github.vinceglb.filekit.name
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.IO
import kotlinx.coroutines.withContext

internal enum class ChatImageDropHint(val label: String) {
    COPY("松开以添加图片"),
    NEEDS_COPY("按住 Ctrl 拖动以复制图片"),
}

@Composable
internal expect fun Modifier.chatImageDropTarget(
    enabled: Boolean,
    onHint: (ChatImageDropHint?) -> Unit,
    onFiles: (List<PlatformFile>) -> Boolean,
): Modifier

internal suspend fun readDroppedChatImages(
    files: List<PlatformFile>,
    existing: List<ChatImage>,
): List<ChatImage> = withContext(Dispatchers.IO) {
    checkChatImageCount(existing.size + files.size)
    for (file in files) {
        require(file.isRegularFile()) { "「${file.name.take(160)}」不是可添加的图片文件。" }
    }
    readPickedChatImages(files, existing)
}
