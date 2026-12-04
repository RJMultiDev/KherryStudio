package io.github.vinceglb.filekit.dialogs

import io.github.vinceglb.filekit.FileKit
import io.github.vinceglb.filekit.PlatformFile
import io.github.vinceglb.filekit.path
import kotlinx.cinterop.*
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.withContext
import platform.posix.memset
import platform.windows.*

public actual data class FileKitDialogSettings(public val title: String? = null) {
    public actual companion object {
        public actual fun createDefault(): FileKitDialogSettings = FileKitDialogSettings()
    }
}

public actual class FileKitOpenFileSettings {
    public actual companion object {
        public actual fun createDefault(): FileKitOpenFileSettings = FileKitOpenFileSettings()
    }
}

internal actual suspend fun FileKit.platformOpenFilePicker(
    type: FileKitType,
    mode: PickerMode,
    directory: PlatformFile?,
    dialogSettings: FileKitDialogSettings,
): Flow<FileKitPickerState<List<PlatformFile>>> = withContext(Dispatchers.Main) {
    val extensions = when (type) {
        FileKitType.Image -> imageExtensions
        FileKitType.Video -> videoExtensions
        FileKitType.ImageAndVideo -> imageExtensions + videoExtensions
        is FileKitType.File -> type.extensions
    }
    val multiple = mode as? PickerMode.Multiple
    val results = commonDialog(dialogSettings.title, directory, extensions, multiple != null)
    val limit = multiple?.maxItems
    (if (limit == null) results else results?.take(limit)).toPickerStateFlow()
}

internal actual suspend fun FileKit.platformOpenFileSaver(
    suggestedName: String,
    defaultExtension: String?,
    allowedExtensions: Set<String>?,
    directory: PlatformFile?,
    dialogSettings: FileKitDialogSettings,
): PlatformFile? = withContext(Dispatchers.Main) {
    val extension = normalizeFileSaverExtension(defaultExtension)
    commonDialog(
        dialogSettings.title, directory, normalizeFileSaverExtensions(allowedExtensions),
        multiple = false, saveName = buildFileSaverSuggestedName(suggestedName, extension),
        defaultExtension = extension,
    )?.singleOrNull()
}

public actual fun FileKit.openFileWithDefaultApplication(
    file: PlatformFile,
    openFileSettings: FileKitOpenFileSettings,
) {
    val result = ShellExecuteW(GetActiveWindow(), "open", file.path, null, null, SW_SHOWNORMAL)
    if (result.rawValue.toLong() <= 32) throw FileKitDialogException("Windows could not open '${file.path}'")
}

private fun commonDialog(
    title: String?,
    directory: PlatformFile?,
    extensions: Set<String>?,
    multiple: Boolean,
    saveName: String? = null,
    defaultExtension: String? = null,
): List<PlatformFile>? = memScoped {
    val capacity = 32_768
    val selection = allocArray<WCHARVar>(capacity)
    memset(selection, 0, (capacity * sizeOf<WCHARVar>()).toULong())
    saveName?.take(capacity - 1)?.forEachIndexed { index, char -> selection[index] = char.code.toUShort() }
    val dialog = alloc<OPENFILENAMEW>()
    memset(dialog.ptr, 0, sizeOf<OPENFILENAMEW>().toULong())
    dialog.lStructSize = sizeOf<OPENFILENAMEW>().toUInt()
    dialog.hwndOwner = GetActiveWindow()
    dialog.lpstrTitle = title?.wcstr?.ptr
    dialog.lpstrInitialDir = directory?.path?.wcstr?.ptr
    dialog.lpstrFilter = extensionFilter(extensions).wcstr.ptr
    dialog.nFilterIndex = 1u
    dialog.lpstrFile = selection
    dialog.nMaxFile = capacity.toUInt()
    dialog.lpstrDefExt = defaultExtension?.wcstr?.ptr
    val operation = if (saveName == null) OFN_FILEMUSTEXIST else OFN_OVERWRITEPROMPT
    val selectionMode = if (multiple) OFN_ALLOWMULTISELECT else 0
    dialog.Flags = (OFN_EXPLORER or OFN_NOCHANGEDIR or OFN_PATHMUSTEXIST or operation or selectionMode).toUInt()
    val result = if (saveName == null) GetOpenFileNameW(dialog.ptr) else GetSaveFileNameW(dialog.ptr)
    if (result == 0) {
        val failure = CommDlgExtendedError()
        if (failure != 0u) throw FileKitDialogException("Windows file dialog failed: $failure")
        return@memScoped null
    }
    val first = selection.toKString()
    val next = first.length + 1
    if (!multiple || selection[next] == 0.toUShort()) return@memScoped listOf(PlatformFile(first))
    buildList {
        var cursor = next
        while (cursor < capacity && selection[cursor] != 0.toUShort()) {
            val relative = checkNotNull(selection + cursor).toKString()
            add(PlatformFile(PlatformFile(first), relative))
            cursor += relative.length + 1
        }
    }
}

private fun extensionFilter(extensions: Set<String>?): String {
    val patterns = extensions.orEmpty().map { it.trimStart('.') }
        .filter { it.isNotEmpty() && it.all { char -> char.isLetterOrDigit() || char == '-' } }
        .joinToString(";") { "*.$it" }
    return if (patterns.isEmpty()) "All files\u0000*.*\u0000" else
        "Supported files\u0000$patterns\u0000All files\u0000*.*\u0000"
}

public actual suspend fun FileKit.openDirectoryPicker(
    directory: PlatformFile?,
    dialogSettings: FileKitDialogSettings,
): PlatformFile? = withContext(Dispatchers.Main) {
    memScoped {
        val apartment = CoInitializeEx(null, COINIT_APARTMENTTHREADED.toUInt())
        try {
            val display = allocArray<WCHARVar>(MAX_PATH)
            val info = alloc<BROWSEINFOW>()
            memset(info.ptr, 0, sizeOf<BROWSEINFOW>().toULong())
            info.hwndOwner = GetActiveWindow()
            info.pszDisplayName = display
            info.lpszTitle = dialogSettings.title?.wcstr?.ptr
            info.ulFlags = (BIF_RETURNONLYFSDIRS or BIF_NEWDIALOGSTYLE).toUInt()
            info.lpfn = staticCFunction(::setInitialFolder)
            info.lParam = directory?.path?.wcstr?.ptr?.rawValue?.toLong() ?: 0L
            val selected = SHBrowseForFolderW(info.ptr) ?: return@memScoped null
            try {
                val path = allocArray<WCHARVar>(MAX_PATH)
                if (SHGetPathFromIDListW(selected, path) != 0) PlatformFile(path.toKString()) else null
            } finally {
                CoTaskMemFree(selected)
            }
        } finally {
            if (apartment >= 0) CoUninitialize()
        }
    }
}

private fun setInitialFolder(window: HWND?, message: UINT, unused: LPARAM, directory: LPARAM): Int {
    if (message == BFFM_INITIALIZED.toUInt() && directory != 0L) {
        SendMessageW(window, BFFM_SETSELECTIONW.toUInt(), 1u, directory)
    }
    return 0
}
