package studio.kherry

import kotlin.uuid.Uuid
import okio.FileSystem
import okio.openZip

internal actual fun extractOffice(bytes: ByteArray, extension: String): String {
    val path = FileSystem.SYSTEM_TEMPORARY_DIRECTORY / "kherry-${Uuid.random()}.zip"
    val files = FileSystem.SYSTEM
    try {
        files.write(path, mustCreate = true) { write(bytes) }
        val archive = files.openZip(path)
        return try {
            readOffice(archive, extension)
        } finally {
            archive.close()
        }
    } finally {
        files.delete(path)
    }
}

internal actual fun extractPdf(bytes: ByteArray): String =
    error("Windows Native 尚未接入 PDF 文本提取。")
