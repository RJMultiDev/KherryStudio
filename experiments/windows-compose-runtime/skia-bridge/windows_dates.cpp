#include <stdint.h>
#include <unicode/udat.h>
#include <unicode/udatpg.h>

namespace {
UDateFormat* openDateFormat(const char* locale, const UChar* pattern, UErrorCode& status) {
    const UChar utc[] = {0x55, 0x54, 0x43};
    return udat_open(UDAT_PATTERN, UDAT_PATTERN, locale, utc, 3, pattern, -1, &status);
}
}

extern "C" __declspec(dllexport) int32_t kherry_icu_date_pattern(
    const char* locale, const UChar* skeleton, UChar* output, int32_t capacity
) {
    UErrorCode status = U_ZERO_ERROR;
    UDateTimePatternGenerator* generator = udatpg_open(locale, &status);
    if (U_FAILURE(status)) return -1;
    const int32_t length = udatpg_getBestPattern(generator, skeleton, -1, output, capacity, &status);
    udatpg_close(generator);
    return U_SUCCESS(status) || status == U_BUFFER_OVERFLOW_ERROR ? length : -1;
}

extern "C" __declspec(dllexport) int32_t kherry_icu_format_date(
    const char* locale, const UChar* pattern, int64_t millis, UChar* output, int32_t capacity
) {
    UErrorCode status = U_ZERO_ERROR;
    UDateFormat* format = openDateFormat(locale, pattern, status);
    if (U_FAILURE(status)) return -1;
    const int32_t length = udat_format(format, static_cast<UDate>(millis), output, capacity, nullptr, &status);
    udat_close(format);
    return U_SUCCESS(status) || status == U_BUFFER_OVERFLOW_ERROR ? length : -1;
}

extern "C" __declspec(dllexport) int32_t kherry_icu_parse_date(
    const char* locale, const UChar* pattern, const UChar* text, int32_t length, int64_t* millis
) {
    UErrorCode status = U_ZERO_ERROR;
    UDateFormat* format = openDateFormat(locale, pattern, status);
    if (U_FAILURE(status)) return 0;
    udat_setLenient(format, false);
    int32_t consumed = 0;
    const auto parsed = udat_parse(format, text, length, &consumed, &status);
    udat_close(format);
    if (U_FAILURE(status) || consumed != length || consumed == 0) return 0;
    *millis = static_cast<int64_t>(parsed);
    return 1;
}
