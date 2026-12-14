package com.auravox.live.audio

import android.content.Context
import android.util.Log
import com.auravox.live.data.Track
import com.auravox.live.engine.LiveEngine
import java.util.concurrent.atomic.AtomicBoolean

/** What the player is on, for the UI and the media session. */
data class PlaybackProgress(val track: Track, val positionMs: Long, val durationMs: Long)

/**
 * Internal player: decodes the playlist on its own thread and streams PCM into the engine,
 * which mixes it with the voice. Music must go through the engine so AEC3 sees it as part of
 * the reference. Tracks follow each other gaplessly or with a crossfade ([PlaylistStream]).
 *
 * @param nextTrack the track after the given one (repeat mode applied), null to stop.
 */
class MusicPlayer(private val context: Context, private val nextTrack: (Track) -> Track?) {
    private var thread: Thread? = null
    private val running = AtomicBoolean(false)

    @Volatile
    private var stream: PlaylistStream<Track>? = null

    @Volatile
    var crossfadeSeconds: Float = 0f

    /** Starts [track] from the beginning. Returns false when the file cannot be decoded. */
    fun play(track: Track): Boolean {
        stopDecoder()
        LiveEngine.Music.setPlaying(false)
        LiveEngine.Music.flush()
        val input = open(track) ?: return false
        running.set(true)
        startStream(Deck(track, input, 0))
        thread = Thread({ pump() }, "live-decoder").apply {
            priority = Thread.NORM_PRIORITY + 1
            start()
        }
        LiveEngine.Music.setPlaying(true)
        return true
    }

    fun pause() = LiveEngine.Music.setPlaying(false)

    fun resume() {
        if (stream != null) LiveEngine.Music.setPlaying(true)
    }

    fun stop() {
        stopDecoder()
        LiveEngine.Music.setPlaying(false)
        LiveEngine.Music.flush()
        stream = null
    }

    /** Track under the playhead right now (the engine's consumed count, not the decoder's). */
    fun progress(): PlaybackProgress? {
        val s = stream ?: return null
        val segment = PlaylistStream.segmentAt(s.segments, LiveEngine.Music.consumed()) ?: return null
        val rate = s.sampleRate.coerceAtLeast(1)
        val pos = (LiveEngine.Music.consumed() - segment.startFrame).coerceAtLeast(0)
        return PlaybackProgress(segment.track, pos * 1000 / rate, segment.totalFrames * 1000 / rate)
    }

    private fun open(track: Track): StereoInput? = PcmSource.open(context, track.uri)?.let(::StereoReader)

    private fun startStream(first: Deck<Track>) {
        LiveEngine.Music.setSource(first.input.sampleRate, first.input.totalFrames)
        stream = PlaylistStream(
            first,
            fadeFrames = { (crossfadeSeconds * first.input.sampleRate).toInt() },
            nextTrack = nextTrack,
            open = ::open
        )
    }

    private fun stopDecoder() {
        running.set(false)
        thread?.let {
            it.interrupt()
            it.join(JOIN_TIMEOUT_MS)
        }
        thread = null
    }

    private fun pump() {
        val chunk = FloatArray(CHUNK_FRAMES * 2)
        var active: PlaylistStream<Track>? = null
        try {
            while (running.get()) {
                val s = stream ?: break
                active = s
                // Ring full: the audio thread drains it in real time.
                if (LiveEngine.Music.space() < CHUNK_FRAMES) {
                    Thread.sleep(IDLE_MS)
                    continue
                }
                val n = s.fill(chunk, CHUNK_FRAMES)
                if (n > 0) pushAll(chunk, n)
                if (!s.ended) continue

                val handoff = s.handoff
                if (handoff == null) {
                    LiveEngine.Music.setEndOfStream(true)
                    break
                }
                // Next track has another sample rate: let this one finish, then switch the source.
                while (running.get() && LiveEngine.Music.buffered() > 0) Thread.sleep(IDLE_MS)
                if (running.get()) startStream(handoff) else handoff.input.release()
            }
        } catch (_: InterruptedException) {
            Thread.currentThread().interrupt()
        } catch (e: IllegalStateException) {
            Log.w(TAG, "decoder stopped", e)
            LiveEngine.Music.setEndOfStream(true)
        } finally {
            // Only this thread's own stream: a newer play() may already have installed another.
            active?.release()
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
