@file:OptIn(kotlin.experimental.ExperimentalNativeApi::class)

package androidx.compose.animation.core

import kotlin.native.concurrent.ThreadLocal

@ThreadLocal
private val threadIdentity = Any()

internal actual fun getCurrentThread(): Any = threadIdentity
