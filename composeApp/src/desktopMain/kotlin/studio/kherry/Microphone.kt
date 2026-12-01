package studio.kherry

import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.util.concurrent.atomic.AtomicBoolean
import javax.sound.sampled.AudioFileFormat
import javax.sound.sampled.AudioFormat
import javax.sound.sampled.AudioInputStream
import javax.sound.sampled.AudioSystem
import javax.sound.sampled.TargetDataLine
import kotlin.concurrent.thread
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

private val audioFormat = AudioFormat(16_000f, 16, 1, true, false)
private val maxFrames = 16_000 * 120
private var microphone: DesktopRecording? = null

internal class DesktopRecording(private val line: TargetDataLine) {
    private val pcm = ByteArrayOutputStream()
    private val closed = AtomicBoolean()
    private val reader = thread(name = "Kherry microphone", isDaemon = true) {
        val buffer = ByteArray(4096)
        val maxBytes = maxFrames * audioFormat.frameSize
        try {
            while (pcm.size() < maxBytes) {
                val count = line.read(buffer, 0, minOf(buffer.size, maxBytes - pcm.size()))
                if (count <= 0) break
                pcm.write(buffer, 0, count)
            }
        } finally {
            close()
        }
    }

    fun readPcm(): ByteArray {
        reader.join(2000)
        check(!reader.isAlive) { "等待麦克风停止超时。" }
        return pcm.toByteArray()
    }

    fun close() {
        if (closed.compareAndSet(false, true)) line.close()
    }
}

internal actual suspend fun startMicrophone() {
    discardMicrophone()
    val line = AudioSystem.getTargetDataLine(audioFormat)
    try {
        line.open(audioFormat)
        line.start()
        microphone = DesktopRecording(line)
    } catch (failure: Exception) {
        line.close()
        throw failure
    }
}

internal actual suspend fun finishMicrophone(): MediaFile {
    val recording = checkNotNull(microphone) { "没有正在进行的录音。" }
    microphone = null
    recording.close()
    return withContext(Dispatchers.IO) {
        val pcm = recording.readPcm()
        check(pcm.isNotEmpty()) { "没有录到声音。" }
        val wav = ByteArrayOutputStream()
        AudioInputStream(ByteArrayInputStream(pcm), audioFormat, (pcm.size / audioFormat.frameSize).toLong()).use {
            AudioSystem.write(it, AudioFileFormat.Type.WAVE, wav)
        }
        MediaFile("kherry-recording.wav", wav.toByteArray())
    }
}

internal actual fun discardMicrophone() {
    microphone?.close()
    microphone = null
}
