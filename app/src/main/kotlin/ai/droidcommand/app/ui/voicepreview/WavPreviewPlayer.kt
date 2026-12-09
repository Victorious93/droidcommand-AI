package ai.droidcommand.app.ui.voicepreview

import ai.droidcommand.voice.WavHeader
import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioTrack
import java.util.concurrent.Executors

/**
 * Plays an in-memory PCM WAV (as produced by LocalVoicePreviewBuilder) through the media stream.
 * Local playback only: nothing is written to disk, shared or sent.
 */
class WavPreviewPlayer {
    private val executor = Executors.newSingleThreadExecutor { r -> Thread(r, "voice-preview-player").apply { isDaemon = true } }
    private val lock = Any()
    private var track: AudioTrack? = null

    @Volatile private var generation = 0L

    /** Plays [wav]; [onDone] gets true only if playback finished on its own. Replaces anything already playing. */
    fun play(wav: ByteArray, onDone: (Boolean) -> Unit) {
        val info = WavHeader.parse(wav)
        if (info == null) return onDone(false)
        val mine = synchronized(lock) {
            generation += 1
            releaseLocked()
            generation
        }
        try {
            executor.execute {
                val ok = runCatching { playBlocking(wav, info.sampleRate, mine) }.getOrDefault(false)
                onDone(ok && mine == generation)
            }
        } catch (_: Exception) {
            onDone(false)
        }
    }

    fun stop() {
        synchronized(lock) {
            generation += 1
            releaseLocked()
        }
    }

    fun release() {
        stop()
        executor.shutdownNow()
    }

    private fun playBlocking(wav: ByteArray, sampleRate: Int, mine: Long): Boolean {
        val min = AudioTrack.getMinBufferSize(sampleRate, AudioFormat.CHANNEL_OUT_MONO, AudioFormat.ENCODING_PCM_16BIT)
        if (min <= 0) return false
        val t = AudioTrack.Builder()
            .setAudioAttributes(
                AudioAttributes.Builder()
                    .setUsage(AudioAttributes.USAGE_MEDIA)
                    .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
                    .build(),
            )
            .setAudioFormat(
                AudioFormat.Builder()
                    .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                    .setSampleRate(sampleRate)
                    .setChannelMask(AudioFormat.CHANNEL_OUT_MONO)
                    .build(),
            )
            .setBufferSizeInBytes(maxOf(min, sampleRate))
            .setTransferMode(AudioTrack.MODE_STREAM)
            .build()
        synchronized(lock) {
            if (mine != generation) {
                t.release()
                return false
            }
            track = t
        }
        t.play()
        var offset = 44
        while (offset < wav.size) {
            if (mine != generation) return false
            val n = t.write(wav, offset, minOf(wav.size - offset, maxOf(min, 4096)))
            if (n <= 0) return false
            offset += n
        }
        // Wait for the buffered tail to finish playing.
        val totalFrames = (wav.size - 44) / 2
        while (mine == generation && t.playbackHeadPosition < totalFrames) {
            Thread.sleep(40)
        }
        synchronized(lock) {
            if (track === t) releaseLocked()
        }
        return mine == generation
    }

    private fun releaseLocked() {
        track?.let {
            runCatching { it.pause() }
            runCatching { it.flush() }
            runCatching { it.release() }
        }
        track = null
    }
}
