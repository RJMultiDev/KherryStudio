@file:OptIn(kotlinx.cinterop.ExperimentalForeignApi::class, kotlinx.cinterop.BetaInteropApi::class)

package studio.kherry

import kotlinx.cinterop.addressOf
import kotlinx.cinterop.usePinned
import platform.Foundation.NSData
import platform.Foundation.create
import platform.PDFKit.PDFDocument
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

internal actual fun extractPdf(bytes: ByteArray): String {
    val data = bytes.usePinned { NSData.create(bytes = it.addressOf(0), length = bytes.size.toULong()) }
    val document = PDFDocument(data = data)
    require(document.pageCount <= 250u) { "PDF 超过 250 页，请拆分文档。" }
    return document.string.orEmpty()
}
