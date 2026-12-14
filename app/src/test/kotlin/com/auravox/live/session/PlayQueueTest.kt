package com.auravox.live.session

import com.auravox.live.data.RepeatMode
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class PlayQueueTest {
    private val list = listOf("a", "b", "c")

    @Test
    fun repeatModesDecideWhatFollows() {
        assertEquals("b", PlayQueue.next(list, "a", RepeatMode.OFF))
        assertNull(PlayQueue.next(list, "c", RepeatMode.OFF))
        assertEquals("a", PlayQueue.next(list, "c", RepeatMode.ALL))
        assertEquals("b", PlayQueue.next(list, "b", RepeatMode.ONE))
        assertEquals("a", PlayQueue.next(list, "removed", RepeatMode.ONE))
        assertNull(PlayQueue.next(emptyList(), "a", RepeatMode.ALL))
    }

    @Test
    fun skippingAlwaysWraps() {
        assertEquals("a", PlayQueue.skip(list, "c", 1))
        assertEquals("c", PlayQueue.skip(list, "a", -1))
        assertEquals("b", PlayQueue.skip(list, null, 1))
    }
}
