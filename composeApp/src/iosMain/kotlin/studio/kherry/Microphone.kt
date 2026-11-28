@file:OptIn(kotlinx.cinterop.ExperimentalForeignApi::class, kotlinx.cinterop.BetaInteropApi::class)

package studio.kherry

import io.github.vinceglb.filekit.PlatformFile
import io.github.vinceglb.filekit.readBytes
import kotlinx.coroutines.suspendCancellableCoroutine
import platform.AVFAudio.*
import platform.Foundation.*
import kotlin.coroutines.resume
import kotlin.uuid.Uuid

private var recorder: AVAudioRecorder? = null
private var path: String? = null

internal actual suspend fun startMicrophone() {
    discardMicrophone()
    val session = AVAudioSession.sharedInstance()
    val granted = suspendCancellableCoroutine { continuation ->
        session.requestRecordPermission { allowed -> continuation.resume(allowed) }
    }
    check(granted) { "请在系统设置中允许 Kherry Studio 使用麦克风。" }
    val file = NSTemporaryDirectory() + "kherry-${Uuid.random()}.wav"
    try {
        check(session.setCategory(AVAudioSessionCategoryPlayAndRecord, error = null)) { "无法配置录音会话。" }
        check(session.setActive(true, error = null)) { "无法启动录音会话。" }
        val settings = mapOf<Any?, Any>(
            AVFormatIDKey to 0x6c70636d, // kAudioFormatLinearPCM
            AVSampleRateKey to 16_000,
            AVNumberOfChannelsKey to 1,
            AVLinearPCMBitDepthKey to 16,
            AVLinearPCMIsBigEndianKey to false,
            AVLinearPCMIsFloatKey to false,
        )
        val audio = AVAudioRecorder(uRL = NSURL.fileURLWithPath(file), settings = settings, error = null)
        check(audio.recordForDuration(120.0)) { "无法开始录音。" }
        path = file
        recorder = audio
    } catch (failure: Exception) {
        NSFileManager.defaultManager.removeItemAtPath(file, error = null)
        session.setActive(false, error = null)
        throw failure
    }
}

internal actual suspend fun finishMicrophone(): MediaFile {
    val file = checkNotNull(path) { "没有正在进行的录音。" }
    recorder?.stop()
    recorder = null
    path = null
    AVAudioSession.sharedInstance().setActive(false, error = null)
    try {
        return MediaFile("kherry-recording.wav", PlatformFile(file).readBytes())
    } finally {
        NSFileManager.defaultManager.removeItemAtPath(file, error = null)
    }
}

internal actual fun discardMicrophone() {
    recorder?.stop()
    recorder = null
    path?.let {
        NSFileManager.defaultManager.removeItemAtPath(it, error = null)
        AVAudioSession.sharedInstance().setActive(false, error = null)
    }
    path = null
}
