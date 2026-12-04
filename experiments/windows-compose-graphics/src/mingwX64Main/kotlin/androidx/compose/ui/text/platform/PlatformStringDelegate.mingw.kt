package androidx.compose.ui.text.platform

import androidx.compose.ui.text.PlatformStringDelegate
import androidx.compose.ui.text.intl.Locale
import kotlinx.cinterop.*
import platform.windows.*

internal actual fun ActualStringDelegate(): PlatformStringDelegate =
    object : PlatformStringDelegate {
        override fun toUpperCase(string: String, locale: Locale): String =
            mapCase(string, locale, LCMAP_UPPERCASE.toUInt()) ?: string.uppercase()

        override fun toLowerCase(string: String, locale: Locale): String =
            mapCase(string, locale, LCMAP_LOWERCASE.toUInt()) ?: string.lowercase()

        override fun capitalize(string: String, locale: Locale): String =
            string.replaceFirstChar { if (it.isLowerCase()) toUpperCase(it.toString(), locale) else it.toString() }

        override fun decapitalize(string: String, locale: Locale): String =
            string.replaceFirstChar { toLowerCase(it.toString(), locale) }
    }

private fun mapCase(string: String, locale: Locale, flags: UInt): String? = memScoped {
    val name = locale.toLanguageTag()
    val options = flags or LCMAP_LINGUISTIC_CASING.toUInt()
    val size = LCMapStringEx(name, options, string, -1, null, 0, null, null, 0L)
    if (size == 0) return@memScoped null
    val buffer = allocArray<WCHARVar>(size)
    if (LCMapStringEx(name, options, string, -1, buffer, size, null, null, 0L) == 0) null else buffer.toKString()
}
