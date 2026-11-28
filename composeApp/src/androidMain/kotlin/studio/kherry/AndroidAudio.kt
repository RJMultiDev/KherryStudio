package studio.kherry

import android.media.AudioAttributes
import android.media.MediaPlayer
import android.media.MediaRecorder
import android.os.Build
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File

private var recorder: MediaRecorder? = null
private var recording: File? = null
private var player: MediaPlayer? = null
private var playerFile: File? = null

internal actual suspend fun startMicrophone() {
    discardMicrophone()
    check(mayRecordAudio()) { "请允许 Kherry Studio 使用麦克风。" }
    val file = File.createTempFile("kherry-recording-", ".m4a", androidAppContext.cacheDir)
    @Suppress("DEPRECATION")
    val source = if (Build.VERSION.SDK_INT >= 31) MediaRecorder(androidAppContext) else MediaRecorder()
    try {
        source.setAudioSource(MediaRecorder.AudioSource.MIC)
        source.setOutputFormat(MediaRecorder.OutputFormat.MPEG_4)
        source.setAudioEncoder(MediaRecorder.AudioEncoder.AAC)
        source.setMaxDuration(120_000)
        source.setOutputFile(file.absolutePath)
        source.prepare()
        source.start()
        recording = file
        recorder = source
    } catch (failure: Exception) {
        source.release()
        file.delete()
        throw failure
    }
}

internal actual suspend fun finishMicrophone(): MediaFile {
    val source = checkNotNull(recorder) { "没有正在进行的录音。" }
    val file = checkNotNull(recording)
    recorder = null
    recording = null
    try {
        runCatching { source.stop() }
        return withContext(Dispatchers.IO) {
            check(file.length() > 0) { "没有录到声音。" }
            MediaFile("kherry-recording.m4a", file.readBytes())
        }
    } finally {
        source.release()
        file.delete()
    }
}

internal actual fun discardMicrophone() {
    recorder?.let { source ->
        runCatching { source.stop() }
        source.release()
    }
    recorder = null
    recording?.delete()
    recording = null
}

internal actual fun playSpeech(bytes: ByteArray) {
    stopSpeech()
    val file = File.createTempFile("kherry-playback-", ".wav", androidAppContext.cacheDir)
    val audio = MediaPlayer()
    try {
        file.writeBytes(bytes)
        audio.setAudioAttributes(AudioAttributes.Builder()
            .setUsage(AudioAttributes.USAGE_MEDIA)
            .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
            .build())
        audio.setDataSource(file.absolutePath)
        audio.setOnPreparedListener { it.start() }
        audio.setOnCompletionListener { if (player === it) stopSpeech() }
        audio.setOnErrorListener { failed, _, _ ->
            if (player === failed) stopSpeech()
            true
        }
        player = audio
        playerFile = file
        audio.prepareAsync()
    } catch (failure: Exception) {
        if (player === audio) stopSpeech() else {
            audio.release()
            file.delete()
        }
        throw failure
    }
}

internal actual fun stopSpeech() {
    player?.release()
    player = null
    playerFile?.delete()
    playerFile = null
}
