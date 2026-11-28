package studio.kherry

import com.tom_roush.pdfbox.pdmodel.PDDocument
import com.tom_roush.pdfbox.text.PDFTextStripper
import okio.FileSystem
import okio.Path.Companion.toOkioPath
import okio.openZip
import java.io.File

internal actual fun extractOffice(bytes: ByteArray, extension: String): String {
    val file = File.createTempFile("kherry-office-", ".zip", androidAppContext.cacheDir)
    try {
        file.writeBytes(bytes)
        val archive = FileSystem.SYSTEM.openZip(file.toOkioPath())
        return try {
            readOffice(archive, extension)
        } finally {
            archive.close()
        }
    } finally {
        file.delete()
    }
}

internal actual fun extractPdf(bytes: ByteArray): String = PDDocument.load(bytes).use { document ->
    require(document.numberOfPages <= 250) { "PDF 超过 250 页，请拆分文档。" }
    PDFTextStripper().getText(document)
}
