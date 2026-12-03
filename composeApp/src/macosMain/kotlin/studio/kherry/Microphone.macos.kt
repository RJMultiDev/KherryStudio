@file:OptIn(kotlinx.cinterop.ExperimentalForeignApi::class, kotlinx.cinterop.BetaInteropApi::class)

package studio.kherry

import io.github.vinceglb.filekit.PlatformFile
import io.github.vinceglb.filekit.readBytes
import kotlinx.coroutines.suspendCancellableCoroutine
import platform.AVFAudio.*
import platform.AVFoundation.AVCaptureDevice
import platform.AVFoundation.AVMediaTypeAudio
import platform.Foundation.NSFileManager
import platform.Foundation.NSTemporaryDirectory
import platform.Foundation.NSURL
import kotlin.coroutines.resume
import kotlin.uuid.Uuid

private var recorder: AVAudioRecorder? = null
private var recordingPath: String? = null

internal actual suspend fun startMicrophone() {
    discardMicrophone()
    val granted = suspendCancellableCoroutine { continuation ->
        AVCaptureDevice.requestAccessForMediaType(AVMediaTypeAudio) { continuation.resume(it) }
    }
    check(granted) { "请在系统设置中允许 Kherry Studio 使用麦克风。" }
    val file = NSTemporaryDirectory() + "kherry-${Uuid.random()}.wav"
    val settings = mapOf<Any?, Any>(
        AVFormatIDKey to 0x6c70636d, // kAudioFormatLinearPCM
        AVSampleRateKey to 16_000,
        AVNumberOfChannelsKey to 1,
        AVLinearPCMBitDepthKey to 16,
    )
    try {
        val audio = AVAudioRecorder(uRL = NSURL.fileURLWithPath(file), settings = settings, error = null)
        check(audio.recordForDuration(120.0)) { "无法开始录音。" }
        recordingPath = file
        recorder = audio
    } catch (failure: Exception) {
        NSFileManager.defaultManager.removeItemAtPath(file, error = null)
        throw failure
    }
}

internal actual suspend fun finishMicrophone(): MediaFile {
    val file = checkNotNull(recordingPath) { "没有正在进行的录音。" }
    recorder?.stop()
    recorder = null
    recordingPath = null
    try {
        return MediaFile("kherry-recording.wav", PlatformFile(file).readBytes())
    } finally {
        NSFileManager.defaultManager.removeItemAtPath(file, error = null)
    }
}

internal actual fun discardMicrophone() {
    recorder?.stop()
    recorder = null
    recordingPath?.let { NSFileManager.defaultManager.removeItemAtPath(it, error = null) }
    recordingPath = null
}
