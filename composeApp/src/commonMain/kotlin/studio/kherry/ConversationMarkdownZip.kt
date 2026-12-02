package studio.kherry

import kotlinx.io.Sink
import kotlinx.io.writeIntLe
import kotlinx.io.writeShortLe

internal fun writeConversationMarkdownZip(snapshot: SavedConversation, output: Sink, checkActive: () -> Unit): Int =
    writeMarkdownZip("conversation.md", output, checkActive) { saveImage, write ->
        writeConversationMarkdown(snapshot.title, snapshot.messages, embedImages = true, saveImage, write)
    }

internal fun writeMessageMarkdownZip(message: Message, output: Sink, checkActive: () -> Unit): Int =
    writeMarkdownZip("message.md", output, checkActive) { saveImage, write ->
        writeMessageMarkdown(message, embedImages = true, saveImage, write)
    }

private fun writeMarkdownZip(
    filename: String,
    output: Sink,
    checkActive: () -> Unit,
    writeMarkdown: (((ByteArray, String) -> String), (String) -> Unit) -> Int,
): Int {
    val zip = ConversationStoredZip(output)
    var nextImage = 0
    val markdown = StringBuilder()
    val skipped = writeMarkdown(
        { bytes, format ->
            checkActive()
            val extension = if (format == "image/jpeg") "jpg" else format.substringAfter('/')
            val path = "assets/image-${++nextImage}.$extension"
            zip.entry(path, bytes)
            path
        },
        { part ->
            checkActive()
            markdown.append(part)
        },
    )
    zip.entry(filename, markdown.toString().encodeToByteArray())
    checkActive()
    zip.finish()
    return skipped
}

// The export uses classic ZIP with stored entries. Original images are already compressed.
private class ConversationStoredZip(private val output: Sink) {
    private data class Entry(val name: ByteArray, val size: Int, val crc: Int, val offset: Long)

    private val entries = mutableListOf<Entry>()
    private var offset = 0L
    private var directorySize = 0L

    fun entry(path: String, bytes: ByteArray) {
        val name = path.encodeToByteArray()
        val newOffset = offset + 30 + name.size + bytes.size
        val newDirectorySize = directorySize + 46 + name.size
        require(entries.size < 65_534 && newOffset + newDirectorySize + 22 < 0xffff_ffffL) {
            "导出超出 ZIP 文件的大小或条目限制。"
        }
        val entry = Entry(name, bytes.size, zipCrc32(bytes), offset)
        with(output) {
            writeIntLe(0x04034b50)
            writeEntryHeader(entry)
            write(name)
            write(bytes)
        }
        entries += entry
        offset = newOffset
        directorySize = newDirectorySize
    }

    fun finish() = with(output) {
        for (entry in entries) {
            writeIntLe(0x02014b50)
            writeShortLe(20) // Version made by.
            writeEntryHeader(entry)
            writeShortLe(0) // Comment length.
            writeShortLe(0) // Disk number.
            writeShortLe(0) // Internal attributes.
            writeIntLe(0) // External attributes.
            writeIntLe(entry.offset.toInt())
            write(entry.name)
        }
        writeIntLe(0x06054b50)
        writeShortLe(0)
        writeShortLe(0)
        writeShortLe(entries.size.toShort())
        writeShortLe(entries.size.toShort())
        writeIntLe(directorySize.toInt())
        writeIntLe(offset.toInt())
        writeShortLe(0)
    }

    private fun Sink.writeEntryHeader(entry: Entry) {
        writeShortLe(10) // Version needed for STORE.
        writeShortLe(0) // Flags.
        writeShortLe(0) // STORE.
        writeShortLe(0) // DOS time.
        writeShortLe(0x21) // 1980-01-01.
        writeIntLe(entry.crc)
        writeIntLe(entry.size)
        writeIntLe(entry.size)
        writeShortLe(entry.name.size.toShort())
        writeShortLe(0) // Extra field length.
    }
}

private val zipCrcTable = IntArray(256) { index ->
    var crc = index
    repeat(8) {
        crc = (crc ushr 1) xor if ((crc and 1) == 0) 0 else 0xedb88320.toInt()
    }
    crc
}

private fun zipCrc32(bytes: ByteArray): Int {
    var crc = -1
    for (byte in bytes) crc = (crc ushr 8) xor zipCrcTable[(crc xor byte.toInt()) and 0xff]
    return crc.inv()
}
