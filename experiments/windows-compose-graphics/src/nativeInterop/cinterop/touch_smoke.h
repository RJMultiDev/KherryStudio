#pragma once

#include <windows.h>

static inline int kherry_inject_touch(void* owner, int x, int y) {
    HMODULE user32 = GetModuleHandleW(L"user32.dll");
    if (!user32) return 0;
    typedef BOOL (WINAPI *Initialize)(UINT32, DWORD);
    typedef BOOL (WINAPI *Inject)(UINT32, const POINTER_TOUCH_INFO*);
    Initialize initialize = (Initialize)GetProcAddress(user32, "InitializeTouchInjection");
    Inject inject = (Inject)GetProcAddress(user32, "InjectTouchInput");
    if (!initialize || !inject || !initialize(1, TOUCH_FEEDBACK_NONE)) return 0;

    HWND window = (HWND)owner;
    POINT point = {x, y};
    if (!ClientToScreen(window, &point)) return 0;
    SetForegroundWindow(window);

    POINTER_TOUCH_INFO contact = {0};
    contact.pointerInfo.pointerType = PT_TOUCH;
    contact.pointerInfo.pointerId = 7;
    contact.pointerInfo.ptPixelLocation = point;
    contact.pointerInfo.pointerFlags = POINTER_FLAG_DOWN | POINTER_FLAG_INRANGE | POINTER_FLAG_INCONTACT;
    contact.touchMask = TOUCH_MASK_CONTACTAREA;
    contact.rcContact.left = point.x - 2;
    contact.rcContact.right = point.x + 2;
    contact.rcContact.top = point.y - 2;
    contact.rcContact.bottom = point.y + 2;
    if (!inject(1, &contact)) return 0;

    Sleep(12);
    contact.pointerInfo.pointerFlags = POINTER_FLAG_UP;
    return inject(1, &contact) ? 1 : -1;
}
