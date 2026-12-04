package studio.kherry.experiment

import platform.windows.HWND
import studio.kherry.touchsmoke.kherry_inject_touch

internal fun injectSmokeTouch(window: HWND): Boolean {
    val result = kherry_inject_touch(window, 20, 20)
    check(result >= 0) { "Windows injected a touch press but could not release it" }
    return result == 1
}
