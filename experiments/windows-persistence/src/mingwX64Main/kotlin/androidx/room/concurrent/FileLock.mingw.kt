package androidx.room.concurrent

import kotlinx.cinterop.cValue
import kotlinx.cinterop.memScoped
import kotlinx.cinterop.ptr
import platform.windows.*

/** Cross-process lock on Room's companion .lck file. */
internal actual class FileLock actual constructor(filename: String) {
    private val path = "$filename.lck"
    private var locked: HANDLE? = null

    actual fun lock() {
        if (locked != null) return
        val file = checkNotNull(
            CreateFileW(
                path, GENERIC_READ.toUInt() or GENERIC_WRITE.toUInt(),
                (FILE_SHARE_READ or FILE_SHARE_WRITE).toUInt(), null,
                OPEN_ALWAYS.toUInt(), FILE_ATTRIBUTE_NORMAL.toUInt(), null,
            ),
        )
        check(file != INVALID_HANDLE_VALUE) { "Could not open Room lock '$path': ${GetLastError()}" }
        try {
            val result = memScoped {
                val range = cValue<OVERLAPPED> {}
                LockFileEx(file, LOCKFILE_EXCLUSIVE_LOCK.toUInt(), 0u, 1u, 0u, range.ptr)
            }
            check(result != 0) { "Could not acquire Room lock '$path': ${GetLastError()}" }
            locked = file
        } catch (failure: Throwable) {
            CloseHandle(file)
            throw failure
        }
    }

    actual fun unlock() {
        val file = locked ?: return
        locked = null
        try {
            val result = memScoped {
                val range = cValue<OVERLAPPED> {}
                UnlockFileEx(file, 0u, 1u, 0u, range.ptr)
            }
            check(result != 0) { "Could not release Room lock '$path': ${GetLastError()}" }
        } finally {
            CloseHandle(file)
        }
    }
}
