package studio.kherry

import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

private val draftTextExtensions = arrayOf("txt", "md", "markdown", "csv", "log")
private const val MAX_DRAFT_TEXT_FILE_BYTES = 2_000_000L
private const val MAX_DRAFT_TEXT_FILE_LENGTH = 100_000

internal data class DraftTextFile(val name: String, val text: String)

internal data class DraftTextFileInsertion(
    val file: DraftTextFile,
    val target: TextFieldValue,
    val previousUserMessage: Message?,
)

internal suspend fun pickDraftTextFile(): DraftTextFile? {
    val file = pickMediaFile(MAX_DRAFT_TEXT_FILE_BYTES, *draftTextExtensions) ?: return null
    return withContext(Dispatchers.Default) { readDraftTextFile(file) }
}

internal fun readDraftTextFile(file: MediaFile): DraftTextFile {
    require(file.name.substringAfterLast('.', "").lowercase() in draftTextExtensions) {
        "请选择 TXT、Markdown、CSV 或日志文件。"
    }
    val text = try {
        file.bytes.decodeToString(throwOnInvalidSequence = true).removePrefix("\uFEFF")
    } catch (_: CharacterCodingException) {
        error("文件不是有效的 UTF-8 文本。")
    }
    require(text.isNotBlank() && '\u0000' !in text) { "文件为空或不含可读取的文本。" }
    require(text.length <= MAX_DRAFT_TEXT_FILE_LENGTH) { "文本文件最多支持 100,000 个字符。" }
    return DraftTextFile(file.name, text)
}

@Composable
internal fun DraftTextFileDialog(file: DraftTextFile, close: () -> Unit, insert: () -> Unit) {
    var preview by remember(file) { mutableStateOf(TextFieldValue(file.text)) }
    AlertDialog(
        onDismissRequest = close,
        title = { Text("插入文本文件") },
        text = {
            OutlinedTextField(
                value = preview,
                onValueChange = { preview = preview.copy(selection = it.selection) },
                readOnly = true,
                modifier = Modifier.fillMaxWidth(),
                label = { Text(file.name, maxLines = 1, overflow = TextOverflow.Ellipsis) },
                textStyle = MaterialTheme.typography.bodyMedium.copy(fontFamily = FontFamily.Monospace),
                minLines = 4,
                maxLines = 8,
            )
        },
        confirmButton = { TextButton(onClick = insert) { Text("插入正文") } },
        dismissButton = { TextButton(onClick = close) { Text("取消") } },
    )
}
