package com.auravox.live.audio

import kotlin.math.sqrt
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class PlaylistStreamTest {
    /** Constant-valued track: makes every gain directly readable in the output. */
    private class FakeInput(override val sampleRate: Int, override val totalFrames: Long, private val value: Float) : StereoInput {
        private var pos = 0L
        var released = false

        override fun read(dst: FloatArray, offset: Int, frames: Int): Int {
            val n = minOf(frames.toLong(), totalFrames - pos).toInt()
            for (i in 0 until n * 2) dst[offset * 2 + i] = value
            pos += n
            return n
        }

        override fun release() {
            released = true
        }
    }

    private val inputs = mutableMapOf<String, FakeInput>()

    private fun stream(fade: Int, order: Map<String, String?>, spec: Map<String, Triple<Int, Long, Float>>): PlaylistStream<String> {
        fun open(name: String): StereoInput? =
            spec[name]?.let { (rate, frames, v) -> FakeInput(rate, frames, v).also { inputs[name] = it } }
        return PlaylistStream(Deck("A", open("A")!!, 0), { fade }, { order[it] }, ::open)
    }

    private fun drain(s: PlaylistStream<String>): FloatArray {
        val out = FloatArray(20_000)
        val n = s.fill(out, 10_000)
        return out.copyOf(n * 2)
    }

    @Test
    fun gaplessPlaybackFollowsImmediately() {
        val s = stream(0, mapOf("A" to "B", "B" to null), mapOf("A" to Triple(48000, 1000L, 1f), "B" to Triple(48000, 1000L, 0.5f)))
        val out = drain(s)
        assertEquals(4000, out.size)
        assertEquals(1f, out[999 * 2])
        assertEquals(0.5f, out[1000 * 2])
        assertEquals(listOf(0L, 1000L), s.segments.map { it.startFrame })
        assertTrue(s.ended)
        assertNull(s.handoff)
        assertTrue(inputs.values.all { it.released })
    }

    @Test
    fun crossfadeOverlapsWithEqualPower() {
        val s = stream(400, mapOf("A" to "B", "B" to null), mapOf("A" to Triple(48000, 1000L, 1f), "B" to Triple(48000, 1000L, 1f)))
        val out = drain(s)
        assertEquals((1000 + 1000 - 400) * 2, out.size)
        assertEquals(1f, out[599 * 2], 1e-4f) // before the fade
        assertEquals(sqrt(2f), out[800 * 2], 0.01f) // midpoint: cos + sin of 45 degrees
        assertEquals(1f, out[1000 * 2], 1e-4f) // A gone, B at full level
        assertEquals("B", PlaylistStream.segmentAt(s.segments, 700)!!.track)
        assertEquals(600L, s.segments[1].startFrame)
    }

    @Test
    fun otherSampleRateEndsTheStreamWithAHandoff() {
        val s = stream(400, mapOf("A" to "B", "B" to null), mapOf("A" to Triple(48000, 1000L, 1f), "B" to Triple(44100, 1000L, 1f)))
        val out = drain(s)
        assertEquals(2000, out.size)
        assertTrue(s.ended)
        assertEquals("B", s.handoff!!.track)
        assertEquals(1, s.segments.size)
    }

    @Test
    fun unreadableTrackIsSkipped() {
        val s = stream(
            0,
            mapOf("A" to "B", "B" to "C", "C" to null),
            mapOf(
                "A" to Triple(48000, 100L, 1f),
                "C" to Triple(48000, 100L, 0.25f)
            )
        )
        val out = drain(s)
        assertEquals(400, out.size)
        assertEquals(0.25f, out[150 * 2])
        assertEquals(listOf("A", "C"), s.segments.map { it.track })
    }

    @Test
    fun endOfPlaylistStops() {
        val s = stream(400, mapOf("A" to null), mapOf("A" to Triple(48000, 1000L, 1f)))
        assertEquals(2000, drain(s).size)
        assertTrue(s.ended)
        assertNull(s.handoff)
    }
}
