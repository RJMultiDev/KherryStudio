package studio.kherry.windows

import androidx.compose.ui.unit.IntSize
import kotlinx.cinterop.*
import org.jetbrains.skia.ColorAlphaType
import org.jetbrains.skia.ColorType
import org.jetbrains.skia.ImageInfo
import org.jetbrains.skia.Surface
import platform.windows.*

internal class Win32Raster(val size: IntSize) : AutoCloseable {
    private val rowBytes = size.width * 4
    private val pixels = nativeHeap.allocArray<UByteVar>(rowBytes.toLong() * size.height)
    val surface: Surface

    init {
        try {
            surface = Surface.makeRasterDirect(
                ImageInfo(size.width, size.height, ColorType.BGRA_8888, ColorAlphaType.PREMUL),
                pixels.rawValue,
                rowBytes,
            )
        } catch (failure: Throwable) {
            nativeHeap.free(pixels)
            throw failure
        }
    }

    fun present(dc: HDC) = memScoped {
        val info = alloc<BITMAPINFO>()
        info.bmiHeader.apply {
            biSize = sizeOf<BITMAPINFOHEADER>().toUInt()
            biWidth = size.width
            biHeight = -size.height
            biPlanes = 1u
            biBitCount = 32u
            biCompression = BI_RGB.toUInt()
            biSizeImage = 0u
            biXPelsPerMeter = 0
            biYPelsPerMeter = 0
            biClrUsed = 0u
            biClrImportant = 0u
        }
        check(
            StretchDIBits(
                dc, 0, 0, size.width, size.height, 0, 0, size.width, size.height,
                pixels, info.ptr, DIB_RGB_COLORS.toUInt(), SRCCOPY.toUInt(),
            ) != GDI_ERROR.toInt(),
        ) { "StretchDIBits failed" }
    }

    fun pixelAt(x: Int, y: Int): UInt {
        require(x in 0 until size.width && y in 0 until size.height)
        val offset = y.toLong() * rowBytes + x * 4
        return pixels[offset].toUInt() or
            (pixels[offset + 1].toUInt() shl 8) or
            (pixels[offset + 2].toUInt() shl 16) or
            (pixels[offset + 3].toUInt() shl 24)
    }

    override fun close() {
        surface.close()
        nativeHeap.free(pixels)
    }
}
