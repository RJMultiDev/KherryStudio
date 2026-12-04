@file:Suppress("INVISIBLE_MEMBER", "INVISIBLE_REFERENCE")

package studio.kherry.windows

import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.MainCoroutineDispatcher
import kotlinx.coroutines.Runnable
import platform.windows.GetCurrentThreadId
import kotlin.coroutines.ContinuationInterceptor
import kotlin.coroutines.CoroutineContext

/** Supplies Dispatchers.Main on mingwX64, which has no provider in kotlinx.coroutines. */
internal fun installWin32MainDispatcher(context: CoroutineContext): AutoCloseable {
    val previous = Dispatchers.Main
    val loop = context[ContinuationInterceptor] as CoroutineDispatcher
    val threadId = GetCurrentThreadId()
    val main = Win32MainDispatcher(loop, threadId, runImmediately = false)

    // Kotlin/Native exposes this internal hook to kotlinx-coroutines-test. Use the
    // pinned coroutines implementation without adding a testing scheduler at runtime.
    Dispatchers.injectMain(main)
    return AutoCloseable { Dispatchers.injectMain(previous) }
}

private class Win32MainDispatcher(
    private val loop: CoroutineDispatcher,
    private val threadId: UInt,
    private val runImmediately: Boolean,
) : MainCoroutineDispatcher() {
    override val immediate: MainCoroutineDispatcher by lazy {
        if (runImmediately) this else Win32MainDispatcher(loop, threadId, runImmediately = true)
    }

    override fun isDispatchNeeded(context: CoroutineContext): Boolean =
        !runImmediately || GetCurrentThreadId() != threadId

    override fun dispatch(context: CoroutineContext, block: Runnable) {
        loop.dispatch(context, block)
    }
}
