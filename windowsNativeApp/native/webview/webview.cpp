#include <windows.h>
#include <objbase.h>
#include <WebView2.h>
#include <wrl.h>
#include <memory>
#include <new>
#include <string>

using Microsoft::WRL::Callback;
using Microsoft::WRL::ComPtr;

namespace {
using AllowUrl = int (*)(const wchar_t*);

struct View {
    HWND window = nullptr;
    ComPtr<ICoreWebView2Controller> controller;
    int status = 0;
    bool closed = false;

    void resize() const {
        if (!controller || !window) return;
        RECT bounds{};
        GetClientRect(window, &bounds);
        controller->put_Bounds(bounds);
    }

    void close() {
        closed = true;
        if (controller) {
            controller->Close();
            controller.Reset();
        }
        if (window) {
            DestroyWindow(window);
            window = nullptr;
        }
    }

    ~View() { close(); }
};

HRESULT attach(const std::shared_ptr<View>& view, ICoreWebView2Controller* controller,
               const std::wstring& url, AllowUrl allowUrl) {
    if (view->closed) {
        controller->Close();
        return S_OK;
    }
    view->controller = controller;
    ComPtr<ICoreWebView2> browser;
    HRESULT result = controller->get_CoreWebView2(&browser);
    if (FAILED(result)) return result;

    EventRegistrationToken token{};
    result = browser->add_NavigationStarting(
        Callback<ICoreWebView2NavigationStartingEventHandler>(
            [allowUrl](ICoreWebView2*, ICoreWebView2NavigationStartingEventArgs* args) -> HRESULT {
                LPWSTR uri = nullptr;
                const HRESULT read = args->get_Uri(&uri);
                const bool allowed = SUCCEEDED(read) && uri && allowUrl(uri) != 0;
                CoTaskMemFree(uri);
                return allowed ? S_OK : args->put_Cancel(TRUE);
            }).Get(), &token);
    if (FAILED(result)) return result;

    result = browser->add_NewWindowRequested(
        Callback<ICoreWebView2NewWindowRequestedEventHandler>(
            [](ICoreWebView2*, ICoreWebView2NewWindowRequestedEventArgs* args) -> HRESULT {
                return args->put_Handled(TRUE);
            }).Get(), &token);
    if (FAILED(result)) return result;

    result = browser->add_NavigationCompleted(
        Callback<ICoreWebView2NavigationCompletedEventHandler>(
            [weak = std::weak_ptr<View>(view)](ICoreWebView2*, ICoreWebView2NavigationCompletedEventArgs* args) -> HRESULT {
                if (auto active = weak.lock(); active && !active->closed) {
                    BOOL success = FALSE;
                    args->get_IsSuccess(&success);
                    active->status = success ? 1 : -1;
                }
                return S_OK;
            }).Get(), &token);
    if (FAILED(result)) return result;

    view->resize();
    return browser->Navigate(url.c_str());
}
}

extern "C" __declspec(dllexport) void* kherry_webview_create(
    HWND owner, const wchar_t* url, const wchar_t* dataDirectory, AllowUrl allowUrl
) {
    if (!owner || !url || !dataDirectory || !allowUrl || !allowUrl(url)) return nullptr;
    try {
        auto view = std::make_shared<View>();
        view->window = CreateWindowExW(
            0, L"STATIC", L"", WS_CHILD | WS_CLIPCHILDREN | WS_CLIPSIBLINGS,
            0, 0, 1, 1, owner, nullptr, GetModuleHandleW(nullptr), nullptr);
        if (!view->window) return nullptr;
        auto handle = std::make_unique<std::shared_ptr<View>>(view);
        auto handler = Callback<ICoreWebView2CreateCoreWebView2EnvironmentCompletedHandler>(
            [view, url = std::wstring(url), allowUrl](HRESULT error, ICoreWebView2Environment* env) -> HRESULT {
                if (view->closed) return S_OK;
                if (FAILED(error) || !env) {
                    view->status = -1;
                    return S_OK;
                }
                const HRESULT result = env->CreateCoreWebView2Controller(
                    view->window,
                    Callback<ICoreWebView2CreateCoreWebView2ControllerCompletedHandler>(
                        [view, url, allowUrl](HRESULT error, ICoreWebView2Controller* controller) -> HRESULT {
                            if (FAILED(error) || !controller || FAILED(attach(view, controller, url, allowUrl))) {
                                view->status = -1;
                            }
                            return S_OK;
                        }).Get());
                if (FAILED(result)) view->status = -1;
                return S_OK;
            });
        if (FAILED(CreateCoreWebView2EnvironmentWithOptions(nullptr, dataDirectory, nullptr, handler.Get()))) {
            view->status = -1;
        }
        return handle.release();
    } catch (...) {
        return nullptr;
    }
}

extern "C" __declspec(dllexport) void kherry_webview_bounds(
    void* handle, int x, int y, int width, int height
) {
    auto& view = **static_cast<std::shared_ptr<View>*>(handle);
    if (view.closed) return;
    if (width <= 0 || height <= 0) {
        ShowWindow(view.window, SW_HIDE);
        return;
    }
    SetWindowPos(view.window, nullptr, x, y, width, height, SWP_NOZORDER | SWP_NOACTIVATE | SWP_SHOWWINDOW);
    view.resize();
}

extern "C" __declspec(dllexport) int kherry_webview_status(void* handle) {
    return (*static_cast<std::shared_ptr<View>*>(handle))->status;
}

extern "C" __declspec(dllexport) void kherry_webview_destroy(void* handle) {
    std::unique_ptr<std::shared_ptr<View>> view(static_cast<std::shared_ptr<View>*>(handle));
    if (view) (*view)->close();
}
