package studio.kherry

import kotlinx.atomicfu.locks.SynchronizedObject
import kotlinx.atomicfu.locks.synchronized
import kotlinx.cinterop.*
import okio.IOException
import okio.Path
import okio.Path.Companion.toPath
import platform.posix.memset
import platform.windows.*

internal class Win32Process private constructor(
    private val process: HANDLE,
    private val stdin: HANDLE,
    private val stdout: HANDLE,
    private val job: HANDLE?,
) : AutoCloseable {
    private val processLock = SynchronizedObject()
    private var closed = false
    private var inputClosed = false

    val isAlive: Boolean
        get() = synchronized(processLock) { !closed && WaitForSingleObject(process, 0u) == WAIT_TIMEOUT.toUInt() }

    fun write(bytes: ByteArray, size: Int = bytes.size) {
        if (size == 0) return
        bytes.usePinned { data ->
            memScoped {
                val count = alloc<DWORDVar>()
                var written = 0
                while (written < size) {
                    if (WriteFile(stdin, data.addressOf(written), (size - written).toUInt(), count.ptr, null) == 0 ||
                        count.value == 0u
                    ) throw IOException("Windows process pipe write failed: ${GetLastError()}")
                    written += count.value.toInt()
                }
            }
        }
    }

    fun finishInput() {
        if (inputClosed) return
        inputClosed = true
        CloseHandle(stdin)
    }

    fun read(bytes: ByteArray): Int = bytes.usePinned { data ->
        memScoped {
            val count = alloc<DWORDVar>()
            val ok = ReadFile(stdout, data.addressOf(0), bytes.size.toUInt(), count.ptr, null)
            if (ok != 0 && count.value > 0u) return@memScoped count.value.toInt()
            val error = GetLastError()
            if (ok == 0 && error != ERROR_BROKEN_PIPE.toUInt()) {
                throw IOException("Windows process pipe read failed: $error")
            }
            -1
        }
    }

    fun waitFor(milliseconds: UInt): Int? {
        if (WaitForSingleObject(process, milliseconds) != WAIT_OBJECT_0.toUInt()) return null
        return memScoped {
            val exit = alloc<DWORDVar>()
            if (GetExitCodeProcess(process, exit.ptr) != 0) exit.value.toInt() else null
        }
    }

    fun terminate() = synchronized(processLock) {
        if (closed) return@synchronized
        if (job != null) {
            TerminateJobObject(job, 1u)
        } else if (WaitForSingleObject(process, 0u) == WAIT_TIMEOUT.toUInt()) {
            TerminateProcess(process, 1u)
        }
    }

    override fun close() {
        synchronized(processLock) {
            if (closed) return
            terminate()
            closed = true
            job?.let(::CloseHandle)
            CloseHandle(process)
        }
        finishInput()
        CloseHandle(stdout)
    }

    companion object {
        private val startLock = SynchronizedObject()

        fun start(
            executable: String,
            arguments: List<String>,
            directory: String? = null,
            environment: (MutableMap<String, String>) -> Unit,
        ): Win32Process =
            synchronized(startLock) { startSerialized(executable, arguments, directory, environment) }

        private fun startSerialized(
            executable: String,
            arguments: List<String>,
            directory: String?,
            environment: (MutableMap<String, String>) -> Unit,
        ): Win32Process = memScoped {
            val environmentBlock = processEnvironment(environment)
            val binary = findExecutable(executable, environmentBlock.first)
            val command = (listOf(binary) + arguments).joinToString(" ", transform = ::quoteArgument).wcstr.ptr
            val input = createPipe()
            try {
                val output = createPipe()
                try {
                    check(SetHandleInformation(input.writer, HANDLE_FLAG_INHERIT.toUInt(), 0u) != 0)
                    check(SetHandleInformation(output.reader, HANDLE_FLAG_INHERIT.toUInt(), 0u) != 0)
                    val security = inheritableSecurity()
                    val discard = checkNotNull(
                        CreateFileW(
                            "NUL", GENERIC_WRITE.toUInt(), FILE_SHARE_WRITE.toUInt(), security.ptr,
                            OPEN_EXISTING.toUInt(), FILE_ATTRIBUTE_NORMAL.toUInt(), null,
                        ),
                    )
                    try {
                        check(discard != INVALID_HANDLE_VALUE)
                        val startup = alloc<STARTUPINFOW>()
                        memset(startup.ptr, 0, sizeOf<STARTUPINFOW>().toULong())
                        startup.cb = sizeOf<STARTUPINFOW>().toUInt()
                        startup.dwFlags = STARTF_USESTDHANDLES.toUInt()
                        startup.hStdInput = input.reader
                        startup.hStdOutput = output.writer
                        startup.hStdError = discard
                        val child = alloc<PROCESS_INFORMATION>()
                        val ok = CreateProcessW(
                            binary.wcstr.ptr, command, null, null, 1,
                            (CREATE_NO_WINDOW or CREATE_UNICODE_ENVIRONMENT or CREATE_SUSPENDED).toUInt(),
                            environmentBlock.second.wcstr.ptr, directory?.wcstr?.ptr, startup.ptr, child.ptr,
                        )
                        if (ok == 0) throw IOException("Windows could not start '$executable': ${GetLastError()}")
                        val process = checkNotNull(child.hProcess)
                        val childJob = tryAssignJob(process)
                        val resumed = ResumeThread(child.hThread) != UInt.MAX_VALUE
                        CloseHandle(child.hThread)
                        if (!resumed) {
                            childJob?.let(::CloseHandle)
                            TerminateProcess(process, 1u)
                            CloseHandle(process)
                            throw IOException("Windows could not resume '$executable'")
                        }
                        CloseHandle(input.reader)
                        CloseHandle(output.writer)
                        Win32Process(process, input.writer, output.reader, childJob)
                    } finally {
                        if (discard != INVALID_HANDLE_VALUE) CloseHandle(discard)
                    }
                } catch (failure: Throwable) {
                    CloseHandle(output.reader)
                    CloseHandle(output.writer)
                    throw failure
                }
            } catch (failure: Throwable) {
                CloseHandle(input.reader)
                CloseHandle(input.writer)
                throw failure
            }
        }
    }
}

private data class Pipe(val reader: HANDLE, val writer: HANDLE)

private fun MemScope.createPipe(): Pipe {
    val reader = alloc<HANDLEVar>()
    val writer = alloc<HANDLEVar>()
    check(CreatePipe(reader.ptr, writer.ptr, inheritableSecurity().ptr, 0u) != 0) {
        "Windows could not create a process pipe: ${GetLastError()}"
    }
    return Pipe(checkNotNull(reader.value), checkNotNull(writer.value))
}

private fun MemScope.inheritableSecurity(): SECURITY_ATTRIBUTES = alloc<SECURITY_ATTRIBUTES>().apply {
    nLength = sizeOf<SECURITY_ATTRIBUTES>().toUInt()
    lpSecurityDescriptor = null
    bInheritHandle = 1
}

private fun processEnvironment(change: (MutableMap<String, String>) -> Unit): Pair<String, String> {
    val strings = checkNotNull(GetEnvironmentStringsW())
    val environment = linkedMapOf<String, String>()
    try {
        var cursor = strings
        while (cursor[0] != 0.toUShort()) {
            val value = cursor.toKString()
            val delimiter = value.indexOf('=', startIndex = 1)
            if (delimiter > 0) environment[value.substring(0, delimiter).uppercase()] = value.substring(delimiter + 1)
            cursor = checkNotNull(cursor + value.length + 1)
        }
    } finally {
        FreeEnvironmentStringsW(strings)
    }
    change(environment)
    val block = environment.entries.sortedBy { it.key }
        .joinToString(separator = "\u0000", postfix = "\u0000") { "${it.key}=${it.value}" }
    return environment["PATH"].orEmpty() to block
}

private fun findExecutable(name: String, path: String): String = memScoped {
    if (name.contains('\\') || name.contains('/')) {
        val attributes = GetFileAttributesW(name)
        if (attributes != INVALID_FILE_ATTRIBUTES && attributes and FILE_ATTRIBUTE_DIRECTORY.toUInt() == 0u) {
            return@memScoped name
        }
        throw IOException("无法找到 $name。")
    }
    require(path.isNotBlank()) { "Windows PATH is empty" }
    val size = SearchPathW(path, name, null, 0u, null, null)
    if (size == 0u) throw IOException("无法在 PATH 中找到 $name。")
    val result = allocArray<WCHARVar>(size.toInt())
    val length = SearchPathW(path, name, null, size, result, null)
    if (length !in 1u until size) throw IOException("无法在 PATH 中解析 $name。")
    result.toKString()
}

private fun quoteArgument(value: String): String = buildString {
    require('\u0000' !in value)
    append('"')
    var slashes = 0
    value.forEach { char ->
        if (char == '\\') {
            slashes++
        } else {
            repeat(slashes) { append('\\') }
            if (char == '"') repeat(slashes + 1) { append('\\') }
            append(char)
            slashes = 0
        }
    }
    repeat(slashes * 2) { append('\\') }
    append('"')
}


private fun MemScope.tryAssignJob(process: HANDLE): HANDLE? {
    val job = CreateJobObjectW(null, null) ?: return null
    val limits = alloc<JOBOBJECT_EXTENDED_LIMIT_INFORMATION>()
    memset(limits.ptr, 0, sizeOf<JOBOBJECT_EXTENDED_LIMIT_INFORMATION>().toULong())
    limits.BasicLimitInformation.LimitFlags = JOB_OBJECT_LIMIT_KILL_ON_JOB_CLOSE.toUInt()
    val configured = SetInformationJobObject(
        job, JobObjectExtendedLimitInformation, limits.ptr,
        sizeOf<JOBOBJECT_EXTENDED_LIMIT_INFORMATION>().toUInt(),
    ) != 0
    if (configured && AssignProcessToJobObject(job, process) != 0) return job
    CloseHandle(job)
    return null
}


internal fun windowsApplicationDirectory(): Path = memScoped {
    val buffer = allocArray<WCHARVar>(32_768)
    val length = GetModuleFileNameW(null, buffer, 32_768u)
    check(length in 1u..32767u) { "无法找到 KherryStudio 安装目录。" }
    checkNotNull(buffer.toKString().toPath().parent)
}
