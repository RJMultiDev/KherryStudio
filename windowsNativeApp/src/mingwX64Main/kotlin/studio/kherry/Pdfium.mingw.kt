package studio.kherry

import kotlinx.atomicfu.locks.SynchronizedObject
import kotlinx.atomicfu.locks.synchronized
import kotlinx.cinterop.*
import platform.windows.*

private val pdfium by lazy { Pdfium() }

internal actual fun extractPdf(bytes: ByteArray): String = pdfium.extract(bytes)

private class Pdfium {
    private val lock = SynchronizedObject()
    private val module = checkNotNull(
        LoadLibraryExW(
            (windowsApplicationDirectory() / "pdfium.dll").toString(), null,
            (LOAD_LIBRARY_SEARCH_DLL_LOAD_DIR or LOAD_LIBRARY_SEARCH_SYSTEM32).toUInt(),
        ),
    ) { "无法加载 PDFium：${GetLastError()}" }

    private val open = symbol<CFunction<(COpaquePointer, ULong, COpaquePointer?) -> COpaquePointer?>>("FPDF_LoadMemDocument64")
    private val count = symbol<CFunction<(COpaquePointer) -> Int>>("FPDF_GetPageCount")
    private val closeDocument = symbol<CFunction<(COpaquePointer) -> Unit>>("FPDF_CloseDocument")
    private val openPage = symbol<CFunction<(COpaquePointer, Int) -> COpaquePointer?>>("FPDF_LoadPage")
    private val closePage = symbol<CFunction<(COpaquePointer) -> Unit>>("FPDF_ClosePage")
    private val openText = symbol<CFunction<(COpaquePointer) -> COpaquePointer?>>("FPDFText_LoadPage")
    private val countCharacters = symbol<CFunction<(COpaquePointer) -> Int>>("FPDFText_CountChars")
    private val getText = symbol<CFunction<(COpaquePointer, Int, Int, CPointer<UShortVar>) -> Int>>("FPDFText_GetText")
    private val closeText = symbol<CFunction<(COpaquePointer) -> Unit>>("FPDFText_ClosePage")

    init {
        symbol<CFunction<() -> Unit>>("FPDF_InitLibrary")()
    }

    fun extract(bytes: ByteArray): String = synchronized(lock) {
        require(bytes.isNotEmpty()) { "PDF 文件为空。" }
        bytes.usePinned { data ->
            val document = checkNotNull(open(data.addressOf(0), bytes.size.toULong(), null)) {
                "无法读取 PDF，文件可能已加密或损坏。"
            }
            try {
                val pages = count(document)
                require(pages in 0..250) { "PDF 超过 250 页，请拆分文档。" }
                buildString {
                    repeat(pages) { index ->
                        if (isNotEmpty()) append('\n')
                        append(readPage(document, index, MAX_DOCUMENT_TEXT - length))
                        check(length <= MAX_DOCUMENT_TEXT) { "提取结果超过 100,000 个字符，请拆分文档。" }
                    }
                }
            } finally {
                closeDocument(document)
            }
        }
    }

    private fun readPage(document: COpaquePointer, index: Int, remaining: Int): String {
        val page = checkNotNull(openPage(document, index)) { "无法读取 PDF 第 ${index + 1} 页。" }
        try {
            val text = checkNotNull(openText(page)) { "无法读取 PDF 第 ${index + 1} 页的文本。" }
            try {
                val characters = countCharacters(text)
                if (characters <= 0) return ""
                require(characters <= remaining) { "提取结果超过 100,000 个字符，请拆分文档。" }
                return memScoped {
                    val buffer = allocArray<UShortVar>(characters * 2 + 1)
                    val copied = getText(text, 0, characters, buffer)
                    if (copied <= 1) "" else buffer.toKString()
                }
            } finally {
                closeText(text)
            }
        } finally {
            closePage(page)
        }
    }

    private fun <T : CPointed> symbol(name: String): CPointer<T> =
        checkNotNull(GetProcAddress(module, name)) { "PDFium 缺少入口 $name。" }.reinterpret()
}
