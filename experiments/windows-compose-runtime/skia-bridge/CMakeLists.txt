cmake_minimum_required(VERSION 3.21)
project(KherrySkiaBridge LANGUAGES CXX)

if(NOT MSVC OR NOT CMAKE_SIZEOF_VOID_P EQUAL 8)
    message(FATAL_ERROR "Build with the Windows x64 MSVC toolchain")
endif()

set(SKIA_ROOT "" CACHE PATH "Extracted JetBrains Skia Windows x64 Release archive")
set(SKIA_LIB_DIR "${SKIA_ROOT}/out/Release-windows-x64")
if(NOT EXISTS "${SKIA_LIB_DIR}/skia.lib")
    message(FATAL_ERROR "Set SKIA_ROOT to the extracted Skia archive")
endif()

add_library(KherrySkiaBridge SHARED raster.cpp)
set_property(TARGET KherrySkiaBridge PROPERTY MSVC_RUNTIME_LIBRARY MultiThreaded)
target_compile_features(KherrySkiaBridge PRIVATE cxx_std_20)
target_compile_definitions(KherrySkiaBridge PRIVATE NDEBUG WIN32_LEAN_AND_MEAN NOMINMAX)
target_include_directories(KherrySkiaBridge PRIVATE "${SKIA_ROOT}")
target_link_directories(KherrySkiaBridge PRIVATE "${SKIA_LIB_DIR}")
target_link_libraries(KherrySkiaBridge PRIVATE
    skia skcms libpng libjpeg libwebp libwebp_sse41 zlib wuffs
    dwrite gdi32 ole32 user32 usp10
)
