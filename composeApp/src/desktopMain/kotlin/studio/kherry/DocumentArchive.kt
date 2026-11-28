package studio.kherry

import okio.FileSystem
import okio.openZip
import kotlin.uuid.Uuid

internal actual fun extractOffice(bytes: ByteArray, extension: String): String {
    val path = FileSystem.SYSTEM_TEMPORARY_DIRECTORY / "kherry-${Uuid.random()}.zip"
    val fs = FileSystem.SYSTEM
    try {
        fs.write(path, mustCreate = true) { write(bytes) }
        val archive = fs.openZip(path)
        return try {
            readOffice(archive, extension)
        } finally {
            archive.close()
        }
    } finally {
        fs.delete(path)
    }
}

internal actual fun extractPdf(bytes: ByteArray): String = org.apache.pdfbox.Loader.loadPDF(bytes).use { document ->
    require(document.numberOfPages <= 250) { "PDF 超过 250 页，请拆分文档。" }
    org.apache.pdfbox.text.PDFTextStripper().getText(document)
}
