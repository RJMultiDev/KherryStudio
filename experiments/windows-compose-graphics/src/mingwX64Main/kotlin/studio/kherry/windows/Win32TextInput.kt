package studio.kherry.windows

import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.platform.PlatformTextInputMethodRequest
import androidx.compose.ui.text.input.CommitTextCommand
import androidx.compose.ui.text.input.EditCommand
import androidx.compose.ui.text.input.FinishComposingTextCommand
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.ImeOptions
import androidx.compose.ui.text.input.PlatformTextInputService
import androidx.compose.ui.text.input.SetComposingTextCommand
import androidx.compose.ui.text.input.TextFieldValue
import kotlinx.cinterop.*
import kotlinx.coroutines.awaitCancellation
import platform.windows.*
import kotlin.math.roundToInt

internal class Win32TextInput(private val window: HWND) : PlatformTextInputService {
    private var activeRequest: PlatformTextInputMethodRequest? = null
    private var legacyEdit: ((List<EditCommand>) -> Unit)? = null
    private var legacyRect: Rect? = null
    private var composing = false

    val isActive: Boolean get() = activeRequest != null || legacyEdit != null
    var isComposing: Boolean = false
        private set

    suspend fun handleInputMethod(request: PlatformTextInputMethodRequest): Nothing {
        finishComposition()
        activeRequest = request
        try {
            awaitCancellation()
        } finally {
            if (activeRequest === request) {
                finishComposition()
                activeRequest = null
            }
        }
    }

    fun startComposition() {
        isComposing = true
        withImeContext { positionCandidateWindow(it) }
    }

    fun updateComposition(flags: LPARAM) {
        if (!isActive) return
        withImeContext { context ->
            positionCandidateWindow(context)
            if (flags and GCS_RESULTSTR.toLong() != 0L) {
                compositionString(context, GCS_RESULTSTR.toUInt())?.let { text ->
                    applyEdit(CommitTextCommand(text, 1))
                    composing = false
                    isComposing = false
                }
            }
            if (flags and GCS_COMPSTR.toLong() != 0L) {
                compositionString(context, GCS_COMPSTR.toUInt())?.let { text ->
                    if (text.isNotEmpty() || composing) applyEdit(SetComposingTextCommand(text, 1))
                    composing = text.isNotEmpty()
                    isComposing = true
                }
            }
        }
    }

    fun finishComposition() {
        isComposing = false
        if (!composing) return
        composing = false
        applyEdit(SetComposingTextCommand("", 1), FinishComposingTextCommand())
    }

    override fun startInput(
        value: TextFieldValue,
        imeOptions: ImeOptions,
        onEditCommand: (List<EditCommand>) -> Unit,
        onImeActionPerformed: (ImeAction) -> Unit,
    ) {
        finishComposition()
        legacyEdit = onEditCommand
    }

    override fun stopInput() {
        finishComposition()
        legacyEdit = null
        legacyRect = null
    }

    override fun showSoftwareKeyboard() = Unit

    override fun hideSoftwareKeyboard() = Unit

    override fun updateState(oldValue: TextFieldValue?, newValue: TextFieldValue) = Unit

    override fun notifyFocusedRect(rect: Rect) {
        legacyRect = rect
        withImeContext { positionCandidateWindow(it) }
    }

    private fun applyEdit(vararg commands: EditCommand) {
        (activeRequest?.onEditCommand ?: legacyEdit)?.invoke(commands.toList())
    }

    private inline fun withImeContext(block: (HIMC) -> Unit) {
        val context = ImmGetContext(window) ?: return
        try {
            block(context)
        } finally {
            ImmReleaseContext(window, context)
        }
    }

    private fun compositionString(context: HIMC, item: UInt): String? = memScoped {
        val size = ImmGetCompositionStringW(context, item, null, 0u)
        if (size < 0 || size % 2 != 0 || size > 128 * 1024) return@memScoped null
        if (size == 0) return@memScoped ""
        val buffer = allocArray<WCHARVar>(size / 2)
        val copied = ImmGetCompositionStringW(context, item, buffer, size.toUInt())
        if (copied < 0 || copied % 2 != 0 || copied > size) return@memScoped null
        CharArray(copied / 2) { buffer[it].toInt().toChar() }.concatToString()
    }

    private fun positionCandidateWindow(context: HIMC) {
        val rect = activeRequest?.focusedRectInRoot?.invoke() ?: legacyRect ?: return
        memScoped {
            val candidate = alloc<CANDIDATEFORM>()
            candidate.dwIndex = 0u
            candidate.dwStyle = CFS_CANDIDATEPOS.toUInt()
            candidate.ptCurrentPos.x = rect.left.roundToInt()
            candidate.ptCurrentPos.y = rect.bottom.roundToInt()
            candidate.rcArea.left = rect.left.roundToInt()
            candidate.rcArea.top = rect.top.roundToInt()
            candidate.rcArea.right = rect.right.roundToInt()
            candidate.rcArea.bottom = rect.bottom.roundToInt()
            ImmSetCandidateWindow(context, candidate.ptr)
        }
    }
}
