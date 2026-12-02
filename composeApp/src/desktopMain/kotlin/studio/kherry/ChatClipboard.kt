package studio.kherry

import java.awt.Image
import java.awt.Toolkit
import java.awt.datatransfer.DataFlavor
import java.awt.datatransfer.Transferable
import java.awt.image.BufferedImage
import java.io.ByteArrayOutputStream
import java.io.InputStream
import javax.imageio.ImageIO
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.io.asSource

internal actual fun chatClipboardImageReader(shortcut: Boolean): (suspend () -> ByteArray)? {
    val clipboard = Toolkit.getDefaultToolkit().systemClipboard
    val contents = try {
        clipboard.getContents(null)
    } catch (busy: IllegalStateException) {
        if (shortcut) null else throw busy
    } ?: return null
    return desktopClipboardImageReader(contents, shortcut)
}

internal fun desktopClipboardImageReader(contents: Transferable, shortcut: Boolean): (suspend () -> ByteArray)? {
    val flavors = contents.transferDataFlavors
    if (shortcut && flavors.any { it.isFlavorTextType }) return null
    val encoded = flavors.firstOrNull {
        it.primaryType == "image" && it.subType in setOf("png", "jpeg", "webp") &&
            InputStream::class.java.isAssignableFrom(it.representationClass)
    }
    val flavor = encoded ?: DataFlavor.imageFlavor.takeIf(contents::isDataFlavorSupported) ?: return null
    return {
        withContext(Dispatchers.IO) {
            val data = contents.getTransferData(flavor)
            when (data) {
                is InputStream -> data.asSource().readChatClipboardImage()
                is Image -> data.toClipboardPng()
                else -> error("无法读取剪贴板图片。")
            }
        }
    }
}

private fun Image.toClipboardPng(): ByteArray {
    val width = getWidth(null)
    val height = getHeight(null)
    require(width > 0 && height > 0) { "无法读取剪贴板图片。" }
    require(width.toLong() * height <= MAX_CLIPBOARD_IMAGE_PIXELS) { "剪贴板图片尺寸过大。" }
    val bitmap = this as? BufferedImage ?: BufferedImage(width, height, BufferedImage.TYPE_INT_ARGB).also {
        val graphics = it.createGraphics()
        try {
            check(graphics.drawImage(this, 0, 0, null)) { "无法读取剪贴板图片。" }
        } finally {
            graphics.dispose()
        }
    }
    val bytes = ByteArrayOutputStream()
    check(ImageIO.write(bitmap, "png", bytes)) { "无法编码剪贴板图片。" }
    return bytes.toByteArray()
}
