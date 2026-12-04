package androidx.compose.ui.input.pointer

internal data class Win32PointerIcon(val resourceId: Int) : PointerIcon

internal actual val pointerIconDefault: PointerIcon = Win32PointerIcon(32512) // IDC_ARROW
internal actual val pointerIconCrosshair: PointerIcon = Win32PointerIcon(32515) // IDC_CROSS
internal actual val pointerIconText: PointerIcon = Win32PointerIcon(32513) // IDC_IBEAM
internal actual val pointerIconHand: PointerIcon = Win32PointerIcon(32649) // IDC_HAND
