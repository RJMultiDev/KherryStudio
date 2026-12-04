package io.github.vinceglb.filekit

import io.github.vinceglb.filekit.mimeType.MimeType
import kotlinx.cinterop.*
import kotlinx.io.IOException
import kotlinx.io.files.Path
import kotlinx.io.files.SystemFileSystem
import kotlinx.serialization.Serializable
import platform.windows.*
import kotlin.time.Instant

internal data class WindowsPath(val path: Path)

@Serializable(with = PlatformFileSerializer::class)
public actual data class PlatformFile internal constructor(private val windowsPath: WindowsPath) {
    internal val filePath: Path get() = windowsPath.path

    public actual override fun toString(): String = filePath.toString()

    public actual companion object
}

public actual fun PlatformFile(path: Path): PlatformFile = PlatformFile(WindowsPath(path))

public actual fun PlatformFile.toKotlinxIoPath(): Path = filePath

@PublishedApi
internal actual fun PlatformFile.withPath(path: Path): PlatformFile = PlatformFile(path)

public actual val PlatformFile.extension: String
    get() = name.substringAfterLast('.', "")

public actual val PlatformFile.nameWithoutExtension: String
    get() = name.substringBeforeLast('.', name)

public actual fun PlatformFile.absolutePath(): String = memScoped {
    val size = GetFullPathNameW(path, 0u, null, null)
    if (size == 0u) return@memScoped path
    val buffer = allocArray<WCHARVar>(size.toInt())
    val length = GetFullPathNameW(path, size, buffer, null)
    if (length in 1u until size) buffer.toKString() else path
}

public actual inline fun PlatformFile.list(block: (List<PlatformFile>) -> Unit) = block(list())

public actual fun PlatformFile.list(): List<PlatformFile> =
    SystemFileSystem.list(filePath).map { PlatformFile(it) }

public actual fun PlatformFile.createdAt(): Instant? = readTime { ftCreationTime }

public actual fun PlatformFile.lastModified(): Instant = readTime { ftLastWriteTime }
    ?: Instant.fromEpochMilliseconds(0)

private fun PlatformFile.readTime(time: WIN32_FILE_ATTRIBUTE_DATA.() -> FILETIME): Instant? = memScoped {
    val data = alloc<WIN32_FILE_ATTRIBUTE_DATA>()
    if (GetFileAttributesExW(path, GET_FILEEX_INFO_LEVELS.GetFileExInfoStandard, data.ptr) == 0) return@memScoped null
    val timestamp = data.time()
    val ticks = (timestamp.dwHighDateTime.toULong() shl 32) or timestamp.dwLowDateTime.toULong()
    if (ticks == 0uL) return@memScoped null
    Instant.fromEpochMilliseconds((ticks / 10_000uL).toLong() - 11_644_473_600_000L)
}

public actual fun PlatformFile.mimeType(): MimeType? {
    val value = when (extension.lowercase()) {
        "png" -> "image/png"
        "jpg", "jpeg" -> "image/jpeg"
        "gif" -> "image/gif"
        "webp" -> "image/webp"
        "svg" -> "image/svg+xml"
        "mp4" -> "video/mp4"
        "pdf" -> "application/pdf"
        "txt" -> "text/plain"
        "md" -> "text/markdown"
        "json" -> "application/json"
        else -> return null
    }
    return MimeType.parse(value)
}

public actual fun PlatformFile.startAccessingSecurityScopedResource(): Boolean = false

public actual fun PlatformFile.stopAccessingSecurityScopedResource() = Unit

public actual suspend fun PlatformFile.bookmarkData(): BookmarkData =
    BookmarkData(absolutePath().encodeToByteArray())

public actual fun PlatformFile.releaseBookmark() = Unit

public actual fun PlatformFile.Companion.fromBookmarkData(bookmarkData: BookmarkData): PlatformFile =
    resolveBookmarkData(bookmarkData).file

public actual fun PlatformFile.Companion.resolveBookmarkData(bookmarkData: BookmarkData): BookmarkResolution =
    BookmarkResolution(PlatformFile(bookmarkData.bytes.decodeToString()), isStale = false, shouldRefresh = false)

internal actual fun PlatformFile.isSymbolicLink(): Boolean {
    val attributes = GetFileAttributesW(path)
    return attributes != INVALID_FILE_ATTRIBUTES && attributes and FILE_ATTRIBUTE_REPARSE_POINT.toUInt() != 0u
}

internal actual fun PlatformFile.deleteIfSymbolicLink(): Boolean {
    if (!isSymbolicLink()) return false
    val attributes = GetFileAttributesW(path)
    val result = if (attributes and FILE_ATTRIBUTE_DIRECTORY.toUInt() != 0u) {
        RemoveDirectoryW(path)
    } else {
        DeleteFileW(path)
    }
    if (result == 0) throw IOException("Could not unlink '$path': ${GetLastError()}")
    return true
}
