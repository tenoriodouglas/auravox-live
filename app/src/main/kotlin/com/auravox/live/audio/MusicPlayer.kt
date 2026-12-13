package com.auravox.live.audio

import android.content.Context
import android.util.Log
import com.auravox.live.data.Track
import com.auravox.live.engine.LiveEngine
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Internal player: decodes on its own thread and streams PCM into the engine, which mixes it
 * with the voice. Music must go through the engine so AEC3 sees it as part of the reference.
 */
class MusicPlayer(private val context: Context) {
    private var thread: Thread? = null
    private val running = AtomicBoolean(false)

    @Volatile
    var current: Track? = null
        private set

    /** Starts [track] from the beginning. Returns false when the file cannot be decoded. */
    fun play(track: Track): Boolean {
        stopDecoder()
        LiveEngine.Music.setPlaying(false)
        LiveEngine.Music.flush()
        val source = PcmSource.open(context, track.uri) ?: return false
        val totalFrames = source.durationUs * source.sampleRate / 1_000_000L
        LiveEngine.Music.setSource(source.sampleRate, totalFrames)
        current = track
        running.set(true)
        thread = Thread({ pump(source) }, "live-decoder").apply {
            priority = Thread.NORM_PRIORITY + 1
            start()
        }
        LiveEngine.Music.setPlaying(true)
        return true
    }

    fun pause() = LiveEngine.Music.setPlaying(false)

    fun resume() {
        if (current != null) LiveEngine.Music.setPlaying(true)
    }

    fun stop() {
        stopDecoder()
        LiveEngine.Music.setPlaying(false)
        LiveEngine.Music.flush()
        current = null
    }

    private fun stopDecoder() {
        running.set(false)
        thread?.let {
            it.interrupt()
            it.join(JOIN_TIMEOUT_MS)
        }
        thread = null
    }

    private fun pump(source: PcmSource) {
        val stereo = FloatArray(CHUNK_FRAMES * 2)
        try {
            while (running.get()) {
                // Ring full: the audio thread drains it in real time.
                if (LiveEngine.Music.space() < CHUNK_FRAMES) {
                    Thread.sleep(IDLE_MS)
                    continue
                }
                val more = source.read { data, samples ->
                    val channels = source.channels.coerceAtLeast(1)
                    val frames = samples / channels
                    var offset = 0
                    while (offset < frames && running.get()) {
                        val chunk = minOf(CHUNK_FRAMES, frames - offset)
                        StereoInterleaver.interleave(data, offset, chunk, channels, stereo)
                        pushAll(stereo, chunk)
                        offset += chunk
                    }
                }
                if (!more) {
                    LiveEngine.Music.setEndOfStream(true)
                    break
                }
            }
        } catch (_: InterruptedException) {
            Thread.currentThread().interrupt()
        } catch (e: IllegalStateException) {
            Log.w(TAG, "decoder stopped", e)
            LiveEngine.Music.setEndOfStream(true)
        } finally {
            source.release()
        }
    }

    /** Blocks until the ring took every frame; a partial push is compacted in place. */
    private fun pushAll(stereo: FloatArray, frames: Int) {
        var remaining = frames
        while (remaining > 0 && running.get()) {
            val n = LiveEngine.Music.push(stereo, remaining)
            if (n <= 0) {
                Thread.sleep(PUSH_RETRY_MS)
            } else {
                if (n < remaining) System.arraycopy(stereo, n * 2, stereo, 0, (remaining - n) * 2)
                remaining -= n
            }
        }
    }

    private companion object {
        const val TAG = "AuravoxLive"
        const val CHUNK_FRAMES = 4096
        const val IDLE_MS = 10L
        const val PUSH_RETRY_MS = 4L
        const val JOIN_TIMEOUT_MS = 500L
    }
}
