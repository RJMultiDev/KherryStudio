@file:OptIn(kotlinx.cinterop.ExperimentalForeignApi::class, kotlinx.cinterop.BetaInteropApi::class)

package studio.kherry

import platform.Foundation.NSString
import platform.Foundation.create
import platform.Foundation.localizedStandardCompare

internal actual fun conversationTitleComparator(): Comparator<String> =
    Comparator { first, second -> NSString.create(string = first).localizedStandardCompare(second).toInt() }
