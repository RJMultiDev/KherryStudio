package androidx.compose.material3.internal

import androidx.compose.material3.CalendarLocale
import kotlinx.cinterop.*
import kotlinx.datetime.TimeZone
import org.jetbrains.skia.impl.Library
import platform.windows.*
import kotlin.native.SymbolName
import kotlin.time.Instant

internal actual class PlatformDateFormat actual constructor(private val locale: CalendarLocale) {
    private val languageTag = locale.toLanguageTag()
    private val gregorianLocale = "$languageTag@calendar=gregorian"

    actual val firstDayOfWeek: Int
        get() = (localeSetting(LOCALE_IFIRSTDAYOFWEEK)?.toIntOrNull() ?: 0) + 1

    actual val weekdayNames: List<Pair<String, String>>
        get() = (0..6).map { day ->
            val full = localeSetting(LOCALE_SDAYNAME1 + day).orEmpty()
            val short = localeSetting(LOCALE_SSHORTESTDAYNAME1 + day) ?: full.take(1)
            full to short
        }

    actual fun formatWithPattern(
        utcTimeMillis: Long,
        pattern: String,
        cache: MutableMap<String, Any>,
    ): String = memScoped {
        Library.staticLoad()
        val name = gregorianLocale.cstr.ptr
        val input = pattern.wcstr.ptr
        icuString { buffer, size -> nativeFormat(name, input, utcTimeMillis, buffer, size) }
    }

    actual fun formatWithSkeleton(
        utcTimeMillis: Long,
        skeleton: String,
        cache: MutableMap<String, Any>,
    ): String {
        val pattern = cache.getOrPut("win32-skeleton:$gregorianLocale:$skeleton") {
            resolvePattern(skeleton)
        } as String
        return formatWithPattern(utcTimeMillis, pattern, cache)
    }

    actual fun parse(
        date: String,
        pattern: String,
        locale: CalendarLocale,
        cache: MutableMap<String, Any>,
    ): CalendarDate? = memScoped {
        Library.staticLoad()
        val result = alloc<LongVar>()
        val name = "${locale.toLanguageTag()}@calendar=gregorian".cstr.ptr
        val parsed = nativeParse(name, pattern.wcstr.ptr, date.wcstr.ptr, date.length, result.ptr)
        if (parsed != 1) null else Instant.fromEpochMilliseconds(result.value).toCalendarDate(TimeZone.UTC)
    }

    actual fun getDateInputFormat(): DateInputFormat =
        datePatternAsInputFormat(resolvePattern("yMd"))

    actual fun is24HourFormat(): Boolean =
        localeSetting(LOCALE_ITIME) == "1"

    private fun resolvePattern(skeleton: String): String = memScoped {
        Library.staticLoad()
        val name = gregorianLocale.cstr.ptr
        val input = skeleton.wcstr.ptr
        icuString { buffer, size -> nativePattern(name, input, buffer, size) }
    }

    private fun localeSetting(setting: Int): String? = memScoped {
        val size = GetLocaleInfoEx(languageTag, setting.toUInt(), null, 0)
        if (size <= 0) return@memScoped null
        val buffer = allocArray<WCHARVar>(size)
        if (GetLocaleInfoEx(languageTag, setting.toUInt(), buffer, size) <= 0) null else buffer.toKString()
    }
}

private inline fun MemScope.icuString(
    read: (CPointer<WCHARVar>?, Int) -> Int,
): String {
    val size = read(null, 0)
    check(size >= 0) { "ICU date formatting failed" }
    val buffer = allocArray<WCHARVar>(size + 1)
    check(read(buffer, size + 1) == size) { "ICU date formatting size changed" }
    return buffer.toKString()
}

@SymbolName("kherry_icu_date_pattern")
private external fun nativePattern(
    locale: CPointer<ByteVar>, skeleton: CPointer<WCHARVar>, output: CPointer<WCHARVar>?, size: Int,
): Int

@SymbolName("kherry_icu_format_date")
private external fun nativeFormat(
    locale: CPointer<ByteVar>, pattern: CPointer<WCHARVar>, millis: Long, output: CPointer<WCHARVar>?, size: Int,
): Int

@SymbolName("kherry_icu_parse_date")
private external fun nativeParse(
    locale: CPointer<ByteVar>, pattern: CPointer<WCHARVar>, text: CPointer<WCHARVar>, length: Int, millis: CPointer<LongVar>,
): Int
