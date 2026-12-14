package com.auravox.live.audio

import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin

/** One decoder in the stream, with its fade state. */
internal class Deck<T>(val track: T, val input: StereoInput, val fadeInFrames: Int) {
    var decoded = 0L
    var fadeOutStart = -1L
    var fadeOutFrames = 0
}

/** Where a track starts in the stream (in source frames since the stream began). */
internal data class Segment<T>(val track: T, val startFrame: Long, val totalFrames: Long)

/**
 * The playlist as one continuous stereo stream at a single sample rate.
 *
 * Near the end of a track the next one is opened and the two are mixed with an equal-power
 * crossfade; with no crossfade the next track follows gaplessly. A next track at a different
 * sample rate cannot share the stream: it is left in [handoff] and the stream ends there, so
 * the player can restart the engine source at the new rate.
 */
internal class PlaylistStream<T>(
    first: Deck<T>,
    private val fadeFrames: () -> Int,
    private val nextTrack: (T) -> T?,
    private val open: (T) -> StereoInput?
) {
    val sampleRate = first.input.sampleRate
    private var current: Deck<T> = first
    private var next: Deck<T>? = null
    private var position = 0L
    private var bufA = FloatArray(0)
    private var bufB = FloatArray(0)

    /** Track start positions, oldest first. Read from other threads. */
    val segments: List<Segment<T>> get() = synchronized(segmentLock) { segmentList.toList() }
    private val segmentList = mutableListOf(Segment(first.track, 0, first.input.totalFrames))
    private val segmentLock = Any()

    /** Next deck when it needs another sample rate; set once the stream has ended. */
    var handoff: Deck<T>? = null
        private set
    var ended = false
        private set
    private var nextUnavailable = false

    /** Fills [out] with up to [frames] stereo frames; fewer only when the playlist ended. */
    fun fill(out: FloatArray, frames: Int): Int {
        if (bufA.size < frames * 2) {
            bufA = FloatArray(frames * 2)
            bufB = FloatArray(frames * 2)
        }
        var produced = 0
        var emptyDecks = 0
        while (produced < frames && !ended) {
            maybeStartCrossfade()
            val want = minOf(frames - produced, framesUntilFade())
            val n = read(current, bufA, want)
            val upcoming = next
            val count = if (upcoming != null) {
                val m = read(upcoming, bufB, want)
                for (i in 0 until maxOf(n, m) * 2) {
                    out[produced * 2 + i] = (if (i < n * 2) bufA[i] else 0f) + (if (i < m * 2) bufB[i] else 0f)
                }
                maxOf(n, m)
            } else {
                System.arraycopy(bufA, 0, out, produced * 2, n * 2)
                n
            }
            produced += count
            position += count
            if (n < want) {
                emptyDecks = if (current.decoded == 0L) emptyDecks + 1 else 0
                current.input.release()
                val following = next ?: if (handoff == null) openNext(fadeIn = 0) else null
                next = null
                if (following == null || emptyDecks > MAX_EMPTY_DECKS) {
                    following?.input?.release()
                    ended = true
                } else {
                    current = following
                    if (following.fadeInFrames == 0) addSegment(following, position)
                }
            }
        }
        return produced
    }

    /** Stops the stream and frees every decoder. */
    fun release() {
        current.input.release()
        next?.input?.release()
        next = null
    }

    /** Stops a read exactly where the crossfade must begin. */
    private fun framesUntilFade(): Int {
        if (next != null || nextUnavailable) return Int.MAX_VALUE
        val fade = fadeFrames()
        val left = current.input.totalFrames - fade - current.decoded
        return if (fade <= 0 || current.input.totalFrames <= 0 || left <= 0) Int.MAX_VALUE else minOf(left, Int.MAX_VALUE.toLong()).toInt()
    }

    private fun maybeStartCrossfade() {
        if (next != null || nextUnavailable) return
        val fade = fadeFrames()
        val total = current.input.totalFrames
        if (fade <= 0 || total <= 0 || total - current.decoded > fade) return
        val deck = openNext(fadeIn = fade) ?: run {
            nextUnavailable = true
            return
        }
        current.fadeOutStart = current.decoded
        current.fadeOutFrames = fade
        next = deck
        addSegment(deck, position)
    }

    /** Opens the track after the current one; null at the end of the playlist or on a rate change. */
    private fun openNext(fadeIn: Int): Deck<T>? {
        var track = nextTrack(current.track) ?: return null
        repeat(MAX_OPEN_ATTEMPTS) {
            val input = open(track)
            if (input != null) {
                val deck = Deck<T>(track, input, fadeIn)
                if (input.sampleRate == sampleRate) return deck
                // Different rate: let the player restart at the new rate once this one drained.
                handoff = Deck<T>(track, input, 0)
                return null
            }
            track = nextTrack(track) ?: return null
        }
        return null
    }

    private fun read(deck: Deck<T>, buf: FloatArray, frames: Int): Int {
        val n = deck.input.read(buf, 0, frames)
        val start = deck.decoded
        if (deck.fadeInFrames > 0 || deck.fadeOutStart >= 0) {
            for (i in 0 until n) {
                val g = gain(deck, start + i)
                buf[i * 2] *= g
                buf[i * 2 + 1] *= g
            }
        }
        deck.decoded += n
        return n
    }

    private fun addSegment(deck: Deck<T>, start: Long) = synchronized(segmentLock) {
        segmentList += Segment(deck.track, start, deck.input.totalFrames)
        if (segmentList.size > MAX_SEGMENTS) segmentList.removeAt(0)
    }

    companion object {
        private const val MAX_OPEN_ATTEMPTS = 8
        private const val MAX_EMPTY_DECKS = 8
        private const val MAX_SEGMENTS = 16

        /** Equal-power fade gains, so the overlap never dips in loudness. */
        internal fun gain(deck: Deck<*>, frame: Long): Float {
            var g = 1f
            if (deck.fadeInFrames > 0 && frame < deck.fadeInFrames) {
                g *= sin(0.5 * PI * frame / deck.fadeInFrames).toFloat()
            }
            if (deck.fadeOutStart >= 0) {
                val x = ((frame - deck.fadeOutStart).toDouble() / deck.fadeOutFrames).coerceIn(0.0, 1.0)
                g *= cos(0.5 * PI * x).toFloat()
            }
            return g
        }

        /** Segment playing at [consumed] frames into the stream. */
        fun <T> segmentAt(segments: List<Segment<T>>, consumed: Long): Segment<T>? =
            segments.lastOrNull { it.startFrame <= consumed } ?: segments.firstOrNull()
    }
}
