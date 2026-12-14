package com.auravox.live.audio

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class DuckHoldTest {
    @Test
    fun ducksOnVoiceAndHoldsThroughShortGaps() {
        val hold = DuckHold(holdMs = 1_000)
        assertFalse(hold.update(false, 0))
        assertTrue(hold.update(true, 100))
        assertTrue(hold.update(false, 900)) // gap between words
        assertTrue(hold.update(true, 1_000))
        assertTrue(hold.update(false, 1_999))
        assertFalse(hold.update(false, 2_000))
    }

    @Test
    fun resetReleasesImmediately() {
        val hold = DuckHold(holdMs = 5_000)
        hold.update(true, 0)
        hold.reset()
        assertFalse(hold.update(false, 1))
    }
}
