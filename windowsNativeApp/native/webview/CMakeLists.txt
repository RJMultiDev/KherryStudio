cmake_minimum_required(VERSION 3.21)
project(KherryWebView LANGUAGES CXX)

set(WEBVIEW2_SDK "" CACHE PATH "Extracted Microsoft.Web.WebView2 package")
if(NOT EXISTS "${WEBVIEW2_SDK}/build/native/include/WebView2.h")
    message(FATAL_ERROR "Set WEBVIEW2_SDK to the extracted Microsoft WebView2 SDK")
endif()

add_library(KherryWebView SHARED webview.cpp)
set_property(TARGET KherryWebView PROPERTY MSVC_RUNTIME_LIBRARY MultiThreaded)
target_compile_features(KherryWebView PRIVATE cxx_std_17)
target_compile_definitions(KherryWebView PRIVATE WIN32_LEAN_AND_MEAN NOMINMAX)
target_include_directories(KherryWebView PRIVATE "${WEBVIEW2_SDK}/build/native/include")
target_link_libraries(KherryWebView PRIVATE
    "${WEBVIEW2_SDK}/build/native/x64/WebView2LoaderStatic.lib"
    ole32 oleaut32 user32 shlwapi version
)
