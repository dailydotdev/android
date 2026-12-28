package dev.daily.watch

import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioTrack
import android.util.Log
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

// Plays what the speech engine makes, as it makes it. If the engine played it,
// the system would take the sound for the engine's: the buttons of headphones
// would not reach this app, and a pause would lose its place.
class SpeechOutput(
    // Which of the speaker's starts this is.
    val run: Int,
    private val scope: CoroutineScope,
    private val attributes: AudioAttributes,
    private val onItem: (position: Int) -> Unit,
    private val onEnd: () -> Unit,
) {
    private sealed interface Sound {
        data class Format(val rate: Int, val encoding: Int, val channels: Int) : Sound

        class Data(val position: Int, val bytes: ByteArray) : Sound

        class End(val position: Int) : Sound
    }

    // The speaker gives the engine one item more than what is heard, so this
    // holds no more than two: a few megabytes.
    private val sounds = Channel<Sound>(Channel.UNLIMITED)
    private val isPlaying = MutableStateFlow(true)

    // The lock is for the track, which one thread fills and another pauses.
    private val lock = Any()
    private var track: AudioTrack? = null

    private val player = scope.launch(Dispatchers.IO) {
        try {
            play()
        } catch (error: CancellationException) {
            throw error
        } catch (error: RuntimeException) {
            // The watch's audio can go away under a track, or not take one.
            Log.w("DailySpeaker", "Not played", error)
        } finally {
            replace(null)
        }
        withContext(Dispatchers.Main) { onEnd() }
    }

    // From the engine's thread, in the order it is to be heard.

    fun begin(rate: Int, encoding: Int, channels: Int) {
        sounds.trySend(Sound.Format(rate, encoding, channels))
    }

    fun add(position: Int, bytes: ByteArray) {
        sounds.trySend(Sound.Data(position, bytes))
    }

    fun endItem(position: Int, isLast: Boolean) {
        sounds.trySend(Sound.End(position))
        if (isLast) sounds.close()
    }

    // From the main thread.

    fun pause() {
        isPlaying.value = false
        synchronized(lock) { track?.pause() }
    }

    fun resume() {
        synchronized(lock) { track?.play() }
        isPlaying.value = true
    }

    fun close() {
        // Silent at once; the thread that fills it lets go of it.
        pause()
        player.cancel()
    }

    private suspend fun play() {
        var format: Sound.Format? = null
        var position = -1
        for (sound in sounds) {
            when (sound) {
                is Sound.Format -> if (sound != format) {
                    format = sound
                    replace(trackFor(sound))
                }
                is Sound.Data -> {
                    position = reach(sound.position, position)
                    write(sound.bytes)
                }
                is Sound.End -> {
                    // Also for one the engine failed at, which has no sound:
                    // the speaker asks for the next once it hears of this.
                    position = reach(sound.position, position)
                    // As long as the track's own buffer, so once this is
                    // written everything before it has been heard.
                    format?.let { write(silence(it)) }
                }
            }
        }
    }

    private suspend fun reach(next: Int, current: Int): Int {
        if (next != current) withContext(Dispatchers.Main) { onItem(next) }
        return next
    }

    private suspend fun write(bytes: ByteArray) {
        var written = 0
        while (written < bytes.size) {
            isPlaying.first { it }
            // Returns early when it is paused.
            val count = track?.write(bytes, written, bytes.size - written, AudioTrack.WRITE_BLOCKING) ?: return
            check(count >= 0) { "The track failed with $count" }
            written += count
        }
    }

    private fun trackFor(format: Sound.Format): AudioTrack {
        val channels = if (format.channels == 1) AudioFormat.CHANNEL_OUT_MONO else AudioFormat.CHANNEL_OUT_STEREO
        return AudioTrack.Builder()
            .setAudioAttributes(attributes)
            .setAudioFormat(
                AudioFormat.Builder()
                    .setSampleRate(format.rate).setEncoding(format.encoding).setChannelMask(channels).build(),
            )
            .setBufferSizeInBytes(
                bytesOf(format).coerceAtLeast(AudioTrack.getMinBufferSize(format.rate, channels, format.encoding)),
            )
            .build()
    }

    private fun replace(new: AudioTrack?) = synchronized(lock) {
        track?.release()
        track = new
        if (isPlaying.value) new?.play()
    }

    private fun silence(format: Sound.Format): ByteArray {
        val size = maxOf(bytesOf(format), track?.let { it.bufferSizeInFrames * frameSize(format) } ?: 0)
        val quiet: Byte = if (format.encoding == AudioFormat.ENCODING_PCM_8BIT) -128 else 0
        return ByteArray(size) { quiet }
    }

    // Half a second.
    private fun bytesOf(format: Sound.Format) = format.rate / 2 * frameSize(format)

    private fun frameSize(format: Sound.Format) = format.channels * when (format.encoding) {
        AudioFormat.ENCODING_PCM_8BIT -> 1
        AudioFormat.ENCODING_PCM_FLOAT -> 4
        else -> 2
    }
}
