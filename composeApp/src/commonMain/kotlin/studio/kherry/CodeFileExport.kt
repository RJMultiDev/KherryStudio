package studio.kherry

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import io.github.vinceglb.filekit.dialogs.FileKitDialogSettings
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch

internal val LocalCodeFileExporter = compositionLocalOf<CodeFileExporter?> { null }
internal val LocalCodeFileFeedback = compositionLocalOf<SnackbarHostState?> { null }
internal val LocalCodeFileDialogSettings = compositionLocalOf { FileKitDialogSettings.createDefault() }

@Composable
internal fun WorkspaceFeedbackSurface(
    feedback: SnackbarHostState,
    color: Color = MaterialTheme.colorScheme.surface,
    content: @Composable () -> Unit,
) {
    CompositionLocalProvider(LocalCodeFileFeedback provides feedback) {
        Surface(Modifier.fillMaxSize(), color = color) {
            Box(Modifier.fillMaxSize()) {
                content()
                SnackbarHost(
                    feedback,
                    Modifier.align(Alignment.BottomCenter).safeDrawingPadding().imePadding().padding(12.dp),
                )
            }
        }
    }
}

internal class CodeFileExporter(private val scope: CoroutineScope) {
    var saving by mutableStateOf(false)
        private set

    fun save(code: String, language: String?, settings: FileKitDialogSettings, feedback: SnackbarHostState) {
        if (saving || code.isEmpty()) return
        val extension = codeFileExtension(language)
        saving = true
        scope.launch {
            val notice = try {
                if (exportText("kherry-code", extension, code, settings)) "代码已保存。" else null
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                "无法保存代码。请检查保存位置后重试。"
            } finally {
                saving = false
            }
            if (notice != null) feedback.showSnackbar(notice)
        }
    }
}

internal fun codeFileExtension(language: String?): String {
    val tag = language.orEmpty().trimStart().takeWhile { !it.isWhitespace() }.lowercase()
    return when (tag) {
        "bash", "sh", "shell", "shellscript", "zsh" -> "sh"
        "c" -> "c"
        "c++", "cpp", "cxx" -> "cpp"
        "c#", "csharp", "cs" -> "cs"
        "css", "dart", "go", "java", "json", "lua", "php", "sql", "swift", "toml", "xml" -> tag
        "dockerfile", "docker" -> "dockerfile"
        "html", "htm" -> "html"
        "javascript", "js" -> "js"
        "jsx" -> "jsx"
        "kotlin", "kt" -> "kt"
        "kts" -> "kts"
        "markdown", "md" -> "md"
        "powershell", "pwsh", "ps1" -> "ps1"
        "python", "py" -> "py"
        "ruby", "rb" -> "rb"
        "rust", "rs" -> "rs"
        "typescript", "ts" -> "ts"
        "tsx" -> "tsx"
        "yaml", "yml" -> "yaml"
        else -> "txt"
    }
}
