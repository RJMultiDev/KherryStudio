package studio.kherry

import kotlinx.cinterop.allocArray
import kotlinx.cinterop.memScoped
import kotlinx.cinterop.toKString
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okio.FileSystem
import okio.Path
import platform.windows.WCHARVar
import platform.windows.mciGetErrorStringW
import platform.windows.mciSendStringW
import kotlin.uuid.Uuid

private const val speechAlias = "kherry_speech"
private const val microphoneAlias = "kherry_microphone"
private var speechFile: Path? = null
private var recording = false

internal actual fun playSpeech(bytes: ByteArray) {
    stopSpeech()
    val extension = if (bytes.size >= 4 && bytes.decodeToString(0, 4) == "RIFF") "wav" else "mp3"
    val path = temporaryAudio(extension)
    try {
        FileSystem.SYSTEM.write(path, mustCreate = true) { write(bytes) }
        mediaCommand("open \"$path\" alias $speechAlias")
        mediaCommand("play $speechAlias")
        speechFile = path
    } catch (failure: Throwable) {
        closeMedia(speechAlias)
        FileSystem.SYSTEM.delete(path, mustExist = false)
        throw failure
    }
}

internal actual fun stopSpeech() {
    val file = speechFile ?: return
    speechFile = null
    closeMedia(speechAlias)
    FileSystem.SYSTEM.delete(file, mustExist = false)
}

internal actual suspend fun startMicrophone() = withContext(Dispatchers.Main.immediate) {
    discardMicrophone()
    mediaCommand("open new type waveaudio alias $microphoneAlias")
    try {
        mediaCommand("set $microphoneAlias bitspersample 16 channels 1 samplespersec 16000 alignment 2 bytespersec 32000")
        mediaCommand("record $microphoneAlias")
        recording = true
    } catch (failure: Throwable) {
        closeMedia(microphoneAlias)
        throw failure
    }
}

internal actual suspend fun finishMicrophone(): MediaFile = withContext(Dispatchers.Main.immediate) {
    check(recording) { "没有正在进行的录音。" }
    val path = temporaryAudio("wav")
    try {
        mediaCommand("stop $microphoneAlias")
        mediaCommand("save $microphoneAlias \"$path\"")
        withContext(Dispatchers.Default) {
            MediaFile("voice.wav", FileSystem.SYSTEM.read(path) { readByteArray() })
        }
    } finally {
        discardMicrophone()
        FileSystem.SYSTEM.delete(path, mustExist = false)
    }
}

internal actual fun discardMicrophone() {
    if (!recording) return
    recording = false
    closeMedia(microphoneAlias)
}

private fun temporaryAudio(extension: String): Path =
    FileSystem.SYSTEM_TEMPORARY_DIRECTORY / "kherry-${Uuid.random()}.$extension"

private fun closeMedia(alias: String) {
    mciSendStringW("close $alias", null, 0u, null)
}

private fun mediaCommand(command: String) {
    val result = mciSendStringW(command, null, 0u, null)
    check(result == 0u) {
        memScoped {
            val message = allocArray<WCHARVar>(256)
            if (mciGetErrorStringW(result, message, 256u) != 0) message.toKString() else "Windows audio error $result"
        }
    }
}
