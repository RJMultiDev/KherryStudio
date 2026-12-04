package androidx.compose.foundation.internal

import androidx.compose.ui.platform.ClipEntry
import androidx.compose.ui.platform.Clipboard
import androidx.compose.ui.text.AnnotatedString

internal actual suspend fun ClipEntry.readText(): String? = getPlainText()

internal actual suspend fun ClipEntry.readAnnotatedString(): AnnotatedString? =
    AnnotatedString(getPlainText())

internal actual fun AnnotatedString?.toClipEntry(): ClipEntry? =
    this?.text?.let(ClipEntry::withPlainText)

internal actual fun ClipEntry?.hasText(): Boolean = this != null

internal actual fun Clipboard.isReadSupported(): Boolean = true

internal actual fun Clipboard.isWriteSupported(): Boolean = true
