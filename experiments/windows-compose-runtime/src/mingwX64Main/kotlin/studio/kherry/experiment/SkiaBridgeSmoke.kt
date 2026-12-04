@file:OptIn(kotlinx.cinterop.ExperimentalForeignApi::class)

package studio.kherry.experiment

import kotlinx.cinterop.*
import platform.windows.*

internal fun verifySkiaBridge(dllPath: String) = withBridge(dllPath) { module ->
    val version = symbol<CFunction<() -> UInt>>(module, "kherry_skia_abi_version")
    val wrap = symbol<CFunction<(COpaquePointer, ULong, Int, Int, ULong) -> COpaquePointer?>>(
        module, "kherry_raster_wrap_bgra",
    )
    val destroy = symbol<CFunction<(COpaquePointer) -> Unit>>(module, "kherry_raster_destroy")
    val clear = symbol<CFunction<(COpaquePointer, UInt) -> Unit>>(module, "kherry_raster_clear")
    val rect = symbol<CFunction<(COpaquePointer, Float, Float, Float, Float, UInt) -> Unit>>(
        module, "kherry_raster_rect",
    )
    check(version() == 1u)
    val pixels = ByteArray(32)
    pixels.usePinned { pinned ->
        val address = pinned.addressOf(0)
        check(wrap(address, 31u, 3, 2, 16u) == null) { "Undersized buffer was accepted" }
        val raster = checkNotNull(wrap(address, 32u, 3, 2, 16u))
        try {
            clear(raster, 0xff112233u)
            rect(raster, 1f, 0f, 3f, 1f, 0xffaabbccu)
        } finally {
            destroy(raster)
        }
    }
    val background = byteArrayOf(0x33, 0x22, 0x11, -1)
    val foreground = byteArrayOf(-52, -69, -86, -1)
    val padding = ByteArray(4)
    val expected = background + foreground + foreground + padding +
        background + background + background + padding
    check(pixels.contentEquals(expected)) { "Unexpected BGRA pixels or row padding" }
    println("Win32 Skia C ABI smoke passed")
}

internal fun verifySkikoExports(dllPath: String) = withBridge(dllPath) { module ->
    val wrap = symbol<CFunction<(
        Int, Int, Int, Int, COpaquePointer?, COpaquePointer, Int, COpaquePointer?,
    ) -> COpaquePointer?>>(module, "org_jetbrains_skia_Surface__1nMakeRasterDirect")
    val canvas = symbol<CFunction<(COpaquePointer) -> COpaquePointer?>>(
        module, "org_jetbrains_skia_Surface__1nGetCanvas",
    )
    val clear = symbol<CFunction<(COpaquePointer, Int) -> Unit>>(module, "org_jetbrains_skia_Canvas__1nClear")
    val finalizer = symbol<CFunction<() -> COpaquePointer?>>(
        module, "org_jetbrains_skia_impl_RefCnt__getFinalizer",
    )
    val unref = checkNotNull(finalizer()).reinterpret<CFunction<(COpaquePointer) -> Unit>>()
    val pixels = ByteArray(8)
    pixels.usePinned { pinned ->
        // Values from the pinned Skia headers: BGRA_8888 = 6 and Premul = 2.
        val surface = checkNotNull(wrap(2, 1, 6, 2, null, pinned.addressOf(0), 8, null))
        try {
            clear(checkNotNull(canvas(surface)), 0xff112233u.toInt())
        } finally {
            unref(surface)
        }
    }
    check(pixels.contentEquals(byteArrayOf(0x33, 0x22, 0x11, -1, 0x33, 0x22, 0x11, -1)))
    println("Win32 vendored Skiko C ABI smoke passed")
}

private inline fun withBridge(dllPath: String, call: (HMODULE) -> Unit) {
    val module = checkNotNull(
        LoadLibraryExW(dllPath, null, (LOAD_LIBRARY_SEARCH_DLL_LOAD_DIR or LOAD_LIBRARY_SEARCH_SYSTEM32).toUInt()),
    ) { "LoadLibraryExW failed: ${GetLastError()}" }
    try {
        call(module)
    } finally {
        FreeLibrary(module)
    }
}

private fun <T : CPointed> symbol(module: HMODULE, name: String): CPointer<T> =
    checkNotNull(GetProcAddress(module, name)) { "Missing bridge export $name" }.reinterpret()
