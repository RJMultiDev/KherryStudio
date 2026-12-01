package studio.kherry

import com.fleeksoft.ksoup.Ksoup
import com.fleeksoft.ksoup.parser.Parser
import io.github.vinceglb.filekit.FileKit
import io.github.vinceglb.filekit.PlatformFile
import io.github.vinceglb.filekit.dialogs.openDirectoryPicker
import io.github.vinceglb.filekit.isDirectory
import io.github.vinceglb.filekit.isRegularFile
import io.github.vinceglb.filekit.list
import io.github.vinceglb.filekit.name
import io.github.vinceglb.filekit.readBytes
import io.github.vinceglb.filekit.size
import kotlinx.coroutines.CancellationException
import kotlin.uuid.Uuid
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.IO
import kotlinx.coroutines.withContext
import okio.FileSystem
import okio.Path
import okio.Path.Companion.toPath
import okio.buffer

private const val MAX_TEXT = 100_000
private val documentFormats = arrayOf("txt", "md", "markdown", "csv", "log", "pdf", "docx", "xlsx", "pptx", "png", "jpg", "jpeg", "webp")

internal suspend fun pickDocument(provider: ProviderProfile, key: String, requestMode: ModelRequestMode): Pair<String, String>? {
    val file = pickMediaFile(16_000_000, *documentFormats) ?: return null
    return file.name to extractDocument(file, provider, key, requestMode)
}

private suspend fun extractDocument(file: MediaFile, provider: ProviderProfile, key: String, requestMode: ModelRequestMode): String {
    val extension = file.name.substringAfterLast('.').lowercase()
    val extracted = when (extension) {
        "png", "jpg", "jpeg", "webp" -> recognizeImage(provider, key, file, requestMode)
        else -> withContext(Dispatchers.IO) {
            when (extension) {
                "pdf" -> extractPdf(file.bytes)
                "docx", "xlsx", "pptx" -> extractOffice(file.bytes, extension)
                else -> file.bytes.decodeToString().removePrefix("\uFEFF")
            }
        }
    }
    check(extracted.isNotBlank()) { "没有提取到可读文本。扫描件可以先导出为图片再识别。" }
    check(extracted.length <= MAX_TEXT) { "提取结果超过 100,000 个字符，请拆分文档。" }
    return extracted
}

internal data class FolderImport(val files: List<LibraryItem>, val skipped: Int)

internal suspend fun pickKnowledgeFolder(provider: ProviderProfile, key: String, requestMode: ModelRequestMode): FolderImport? {
    val root = FileKit.openDirectoryPicker() ?: return null
    val candidates = withContext(Dispatchers.IO) {
        val files = mutableListOf<PlatformFile>()
        fun collect(folder: PlatformFile, depth: Int) {
            if (depth > 4 || files.size >= 24) return
            for (entry in folder.list().sortedBy { it.name }) {
                if (files.size >= 24) break
                val extension = entry.name.substringAfterLast('.', "").lowercase()
                when {
                    entry.isDirectory() -> collect(entry, depth + 1)
                    entry.isRegularFile() && extension in documentFormats &&
                        extension !in setOf("png", "jpg", "jpeg", "webp") -> files.add(entry)
                }
            }
        }
        collect(root, 0)
        files.toList()
    }
    val imported = mutableListOf<LibraryItem>()
    var skipped = 0
    for (entry in candidates) {
        try {
            val input = withContext(Dispatchers.IO) {
                require(entry.size() in 1..16_000_000) { "文件过大或为空。" }
                MediaFile(entry.name, entry.readBytes())
            }
            val content = extractDocument(input, provider, key, requestMode)
            imported.add(LibraryItem(Uuid.random().toString(), LibraryKind.SOURCE, entry.name, content, root.name))
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            skipped++
        }
    }
    return FolderImport(imported, skipped)
}

internal expect fun extractPdf(bytes: ByteArray): String
internal expect fun extractOffice(bytes: ByteArray, extension: String): String

internal fun readOffice(archive: FileSystem, extension: String): String {
    var remainingBytes = 12_000_000L
    fun xml(path: Path): String {
        val size = archive.metadata(path).size ?: error("无法读取 Office 文档。")
        require(size in 0..remainingBytes) { "Office 文档解包后太大，请拆分文档。" }
        val source = archive.source(path).buffer()
        val data = try {
            require(source.request(size) && !source.request(size + 1)) { "Office 文档内容损坏或过大。" }
            source.readUtf8()
        } finally {
            source.close()
        }
        remainingBytes -= size
        return data
    }

    fun parts(folder: String, prefix: String): List<Path> =
        archive.listOrNull(folder.toPath()).orEmpty()
            .filter { it.name.matches(Regex("${prefix}\\d+\\.xml")) }
            .sortedBy { it.name.removePrefix(prefix).substringBefore('.').toIntOrNull() ?: 0 }
            .also { require(it.size <= 250) { "Office 文档部件过多，请拆分文档。" } }

    fun parse(contents: String) = Ksoup.parse(contents, parser = Parser.xmlParser())

    return when (extension) {
        "docx" -> parse(xml("/word/document.xml".toPath())).getElementsByTag("w:p").joinToString("\n") { paragraph ->
            paragraph.getElementsByTag("w:t").joinToString("") { it.wholeText() }
        }
        "pptx" -> parts("/ppt/slides", "slide").mapIndexed { index, path ->
            val paragraphs = parse(xml(path)).getElementsByTag("a:p").joinToString("\n") { paragraph ->
                paragraph.getElementsByTag("a:t").joinToString("") { it.wholeText() }
            }
            "幻灯片 ${index + 1}\n$paragraphs"
        }.joinToString("\n\n")
        "xlsx" -> {
            val sharedPath = "/xl/sharedStrings.xml".toPath()
            val shared = if (archive.exists(sharedPath)) {
                parse(xml(sharedPath)).getElementsByTag("si").map { item ->
                    item.getElementsByTag("t").joinToString("") { it.wholeText() }
                }
            } else emptyList()
            parts("/xl/worksheets", "sheet").mapIndexed { index, path ->
                val rows = parse(xml(path)).getElementsByTag("row").joinToString("\n") { row ->
                    row.getElementsByTag("c").joinToString("\t") { cell ->
                        val value = cell.getElementsByTag("v").firstOrNull()?.wholeText().orEmpty()
                        when (cell.attr("t")) {
                            "s" -> value.toIntOrNull()?.let(shared::getOrNull).orEmpty()
                            "inlineStr" -> cell.getElementsByTag("t").joinToString("") { it.wholeText() }
                            else -> value
                        }
                    }
                }
                "工作表 ${index + 1}\n$rows"
            }.joinToString("\n\n")
        }
        else -> error("不支持的 Office 文档格式。")
    }
}
