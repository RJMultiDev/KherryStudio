package androidx.compose.ui.text.intl

import androidx.compose.runtime.Immutable
import kotlinx.cinterop.*
import platform.windows.*

internal actual fun createPlatformLocaleDelegate(): PlatformLocaleDelegate =
    object : PlatformLocaleDelegate {
        override val current: LocaleList
            get() = memScoped {
                val buffer = allocArray<WCHARVar>(LOCALE_NAME_MAX_LENGTH)
                val tag = if (GetUserDefaultLocaleName(buffer, LOCALE_NAME_MAX_LENGTH) > 0) {
                    buffer.toKString()
                } else {
                    "und"
                }
                LocaleList(Locale(tag))
            }
    }

@Immutable
actual class Locale actual constructor(languageTag: String) {
    private val parts = languageTag.replace('_', '-').split('-')
    actual val language: String = parts.first().lowercase().ifEmpty { "und" }
    actual val script: String = parts.getOrNull(1)?.takeIf { it.length == 4 && it.all(Char::isLetter) }
        ?.lowercase()?.replaceFirstChar { it.uppercase() }.orEmpty()
    private val regionIndex = if (script.isEmpty()) 1 else 2
    actual val region: String = parts.getOrNull(regionIndex)
        ?.takeIf { (it.length == 2 && it.all(Char::isLetter)) || (it.length == 3 && it.all(Char::isDigit)) }
        ?.uppercase().orEmpty()
    private val tag = (listOf(language, script, region).filter(String::isNotEmpty) +
        parts.drop(regionIndex + if (region.isEmpty()) 0 else 1).map(String::lowercase)).joinToString("-")

    actual fun toLanguageTag(): String = tag

    actual override fun equals(other: Any?): Boolean = other is Locale && tag == other.tag

    actual override fun hashCode(): Int = tag.hashCode()

    actual override fun toString(): String = tag

    actual companion object {
        actual val current: Locale
            get() = platformLocaleDelegate.current[0]
    }
}

internal actual fun Locale.isRtl(): Boolean = memScoped {
    val readingLayout = allocArray<WCHARVar>(4)
    GetLocaleInfoEx(toLanguageTag(), LOCALE_IREADINGLAYOUT.toUInt(), readingLayout, 4) > 0 &&
        readingLayout.toKString() == "1"
}
