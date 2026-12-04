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
    skia skia_ganesh_ext skcms libpng libjpeg libwebp libwebp_sse41 zlib wuffs
    dwrite gdi32 ole32 user32 usp10
)

# The Kotlin/Native Skiko sources use undecorated SymbolName imports. Export
# the bridge objects' symbols and keep the linked C++ Skia archives private.
set(SKIKO_SOURCE "${CMAKE_CURRENT_SOURCE_DIR}/../../../vendor/skiko/skiko/src")
set(SKIKO_CPP "${SKIKO_SOURCE}/commonMain/cpp/common")
set(SKIKO_NATIVE_CPP "${SKIKO_SOURCE}/nativeJsMain/cpp")

file(GLOB_RECURSE SKIKO_BRIDGE_SOURCES CONFIGURE_DEPENDS
    "${SKIKO_CPP}/*.cc" "${SKIKO_CPP}/*.cpp"
    "${SKIKO_NATIVE_CPP}/*.cc" "${SKIKO_NATIVE_CPP}/*.cpp"
)

add_library(KherrySkikoNative SHARED EXCLUDE_FROM_ALL ${SKIKO_BRIDGE_SOURCES})
set_target_properties(KherrySkikoNative PROPERTIES
    MSVC_RUNTIME_LIBRARY MultiThreaded
    WINDOWS_EXPORT_ALL_SYMBOLS ON
)
target_compile_features(KherrySkikoNative PRIVATE cxx_std_20)
target_compile_definitions(KherrySkikoNative PRIVATE
    NDEBUG WIN32_LEAN_AND_MEAN NOMINMAX _CRT_SECURE_NO_WARNINGS
    SK_BUILD_FOR_WIN SK_ALLOW_STATIC_GLOBAL_INITIALIZERS=1
    SK_FORCE_DISTANCE_FIELD_TEXT=0 SK_GAMMA_APPLY_TO_A8 SK_GAMMA_SRGB
    SK_SCALAR_TO_FLOAT_EXCLUDED SK_SUPPORT_GPU=1 SK_GANESH SK_GL
    SK_SHAPER_HARFBUZZ_AVAILABLE SK_UNICODE_AVAILABLE SK_SHAPER_UNICODE_AVAILABLE
    SK_SUPPORT_OPENCL=0 SK_USING_THIRD_PARTY_ICU
    U_DISABLE_RENAMING=0 U_DISABLE_VERSION_SUFFIX=1 U_HAVE_LIB_SUFFIX=1 U_LIB_SUFFIX_C_NAME=_skiko
)
target_include_directories(KherrySkikoNative PRIVATE
    "${SKIKO_CPP}/include" "${SKIKO_NATIVE_CPP}"
    "${SKIA_ROOT}" "${SKIA_ROOT}/include"
    "${SKIA_ROOT}/include/core" "${SKIA_ROOT}/include/gpu"
    "${SKIA_ROOT}/include/effects" "${SKIA_ROOT}/include/pathops"
    "${SKIA_ROOT}/include/utils" "${SKIA_ROOT}/include/codec" "${SKIA_ROOT}/include/svg"
    "${SKIA_ROOT}/modules/jsonreader" "${SKIA_ROOT}/modules/skottie/include"
    "${SKIA_ROOT}/modules/skparagraph/include" "${SKIA_ROOT}/modules/skshaper/include"
    "${SKIA_ROOT}/modules/skunicode/include" "${SKIA_ROOT}/modules/sksg/include"
    "${SKIA_ROOT}/modules/svg/include" "${SKIA_ROOT}/third_party/externals/harfbuzz/src"
    "${SKIA_ROOT}/third_party/icu" "${SKIA_ROOT}/third_party/externals/icu/source/common"
    "${CMAKE_CURRENT_SOURCE_DIR}/../../../vendor/icu/source/i18n"
)
target_link_directories(KherrySkikoNative PRIVATE "${SKIA_LIB_DIR}")
target_link_libraries(KherrySkikoNative PRIVATE
    skia skia_ganesh_ext skcms svg skparagraph skshaper skunicode_core skunicode_icu
    icu harfbuzz skresources skottie sksg jsonreader libpng libjpeg libwebp libwebp_sse41
    zlib expat wuffs d3d12allocator
    advapi32 dwrite dwmapi dxgi d3d12 gdi32 ole32 opengl32 propsys shcore shlwapi user32 usp10
)
# These ICU calls are imported directly by the vendored Kotlin locale helper.
# CMake's object export scan does not include symbols defined in ICU's archive.
target_link_options(KherrySkikoNative PRIVATE
    /EXPORT:uloc_getDefault_skiko
    /EXPORT:uloc_toLanguageTag_skiko
)
target_sources(KherrySkikoNative PRIVATE windows_icu.cpp windows_dates.cpp)
add_custom_command(TARGET KherrySkikoNative POST_BUILD
    COMMAND ${CMAKE_COMMAND} -E copy_if_different
        "${SKIA_LIB_DIR}/icudtl.dat" "$<TARGET_FILE_DIR:KherrySkikoNative>/icudtl.dat"
)

enable_language(C)
add_library(KherrySQLite SHARED EXCLUDE_FROM_ALL "../../../vendor/sqlite/sqlite3.c")
set_property(TARGET KherrySQLite PROPERTY MSVC_RUNTIME_LIBRARY MultiThreaded)
target_compile_definitions(KherrySQLite PRIVATE
    NDEBUG _CRT_SECURE_NO_WARNINGS "SQLITE_API=__declspec(dllexport)"
    SQLITE_THREADSAFE=2 SQLITE_ENABLE_COLUMN_METADATA SQLITE_ENABLE_FTS3
    SQLITE_ENABLE_FTS3_PARENTHESIS SQLITE_ENABLE_FTS4 SQLITE_ENABLE_FTS5
    SQLITE_ENABLE_MATH_FUNCTIONS SQLITE_ENABLE_NORMALIZE SQLITE_ENABLE_RTREE SQLITE_ENABLE_STAT4
    SQLITE_OMIT_DEPRECATED SQLITE_OMIT_PROGRESS_CALLBACK SQLITE_OMIT_SHARED_CACHE
)
