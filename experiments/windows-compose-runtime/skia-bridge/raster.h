#pragma once

#include <stdint.h>

#ifdef __cplusplus
extern "C" {
#endif

typedef struct KherryRaster KherryRaster;

__declspec(dllexport) uint32_t kherry_skia_abi_version(void);

// The caller owns the BGRA pixel buffer and keeps it alive until destroy.
// Colors use unpremultiplied 0xAARRGGBB, pixels use premultiplied BGRA.
__declspec(dllexport) KherryRaster* kherry_raster_wrap_bgra(
    void* pixels, uint64_t size, int32_t width, int32_t height, uint64_t row_bytes);
__declspec(dllexport) void kherry_raster_destroy(KherryRaster* raster);
__declspec(dllexport) void kherry_raster_clear(KherryRaster* raster, uint32_t argb);
__declspec(dllexport) void kherry_raster_rect(
    KherryRaster* raster, float left, float top, float right, float bottom, uint32_t argb);

#ifdef __cplusplus
}
#endif
