package io.github.vinceglb.filekit

import io.github.vinceglb.filekit.exceptions.FileKitException
import io.github.vinceglb.filekit.utils.runSuspendCatchingFileKit
import io.github.vinceglb.filekit.utils.div
import io.github.vinceglb.filekit.utils.calculateNewDimensions
import kotlinx.cinterop.*
import kotlinx.io.files.Path
import kotlinx.io.files.SystemFileSystem
import org.jetbrains.skia.EncodedImageFormat
import org.jetbrains.skia.Image
import org.jetbrains.skia.Rect
import org.jetbrains.skia.Surface
import org.jetbrains.skia.impl.use
import platform.windows.*

public actual object FileKit {
    private var appId: String? = null

    public fun init(appId: String) {
        require(appId.isNotBlank() && appId.none { it == '/' || it == '\\' || it == ':' })
        this.appId = appId
    }

    internal fun appDirectory(child: String? = null): PlatformFile {
        val id = checkNotNull(appId) { "FileKit.init must run before resolving app directories" }
        val appData = windowsEnvironment("LOCALAPPDATA") ?: error("LOCALAPPDATA is unavailable")
        val root = Path(appData, id)
        val path = if (child == null) root else Path(root, child)
        SystemFileSystem.createDirectories(path)
        return PlatformFile(path)
    }
}

public actual val FileKit.filesDir: PlatformFile
    get() = appDirectory()

public actual val FileKit.cacheDir: PlatformFile
    get() = appDirectory("cache")

public actual val FileKit.databasesDir: PlatformFile
    get() = appDirectory("databases")

public actual val FileKit.projectDir: PlatformFile
    get() = PlatformFile(".")

public actual suspend fun FileKit.saveImageToGallery(bytes: ByteArray, filename: String): Result<Unit> =
    runSuspendCatchingFileKit { userMediaDirectory("Pictures") / filename write bytes }

public actual suspend fun FileKit.saveVideoToGallery(file: PlatformFile, filename: String): Result<Unit> =
    runSuspendCatchingFileKit { userMediaDirectory("Videos") / filename write file }

public actual suspend fun FileKit.compressImage(
    bytes: ByteArray,
    imageFormat: ImageFormat,
    quality: Int,
    maxWidth: Int?,
    maxHeight: Int?,
): ByteArray = Image.makeFromEncoded(bytes).use { image ->
    require(maxWidth == null || maxWidth > 0)
    require(maxHeight == null || maxHeight > 0)
    val (width, height) = calculateNewDimensions(image.width, image.height, maxWidth, maxHeight)
    val format = if (imageFormat == ImageFormat.PNG) EncodedImageFormat.PNG else EncodedImageFormat.JPEG
    val encoderQuality = quality.coerceIn(0, 100)
    if (width == image.width && height == image.height) {
        encode(image, format, encoderQuality)
    } else {
        Surface.makeRasterN32Premul(width.coerceAtLeast(1), height.coerceAtLeast(1)).use { surface ->
            surface.canvas.drawImageRect(image, Rect.makeWH(surface.width.toFloat(), surface.height.toFloat()))
            surface.makeImageSnapshot().use { encode(it, format, encoderQuality) }
        }
    }
}

private fun encode(image: Image, format: EncodedImageFormat, quality: Int): ByteArray {
    val encoded = image.encodeToData(format, quality) ?: throw FileKitException("Could not encode the image")
    return encoded.use { it.bytes }
}

private fun userMediaDirectory(name: String): PlatformFile {
    val home = windowsEnvironment("USERPROFILE") ?: error("USERPROFILE is unavailable")
    val path = Path(home, name)
    SystemFileSystem.createDirectories(path)
    return PlatformFile(path)
}

internal fun windowsEnvironment(name: String): String? = memScoped {
    val size = GetEnvironmentVariableW(name, null, 0u)
    if (size == 0u) return@memScoped null
    val buffer = allocArray<WCHARVar>(size.toInt())
    if (GetEnvironmentVariableW(name, buffer, size) in 1u until size) buffer.toKString() else null
}
