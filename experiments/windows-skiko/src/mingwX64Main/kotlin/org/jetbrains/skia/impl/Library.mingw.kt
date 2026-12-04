package org.jetbrains.skia.impl

import org.jetbrains.skia.ExternalSymbolName

actual class Library {
    actual companion object {
        private val icuReady by lazy {
            check(loadIcu() == 1) { "Skiko could not load icudtl.dat from the Windows DLL or application directory" }
        }

        actual fun staticLoad() {
            icuReady
        }
    }
}

@ExternalSymbolName("kherry_skiko_load_icu")
private external fun loadIcu(): Int
