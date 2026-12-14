package com.auravox.live.audio

import android.media.AudioDeviceInfo
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class AudioRouteTest {
    @Test
    fun bluetoothWinsOverWiredAndSpeaker() {
        val route = AudioRoute.pick(
            listOf(
                AudioDeviceInfo.TYPE_BUILTIN_SPEAKER to "",
                AudioDeviceInfo.TYPE_WIRED_HEADPHONES to "Jack",
                AudioDeviceInfo.TYPE_BLUETOOTH_A2DP to "JBL Flip"
            )
        )
        assertEquals(AudioRoute(AudioRoute.Kind.BLUETOOTH, "JBL Flip"), route)
    }

    @Test
    fun phoneSpeakerIsFlaggedAsFeedbackRisk() {
        val route = AudioRoute.pick(listOf(AudioDeviceInfo.TYPE_BUILTIN_SPEAKER to "", AudioDeviceInfo.TYPE_BUILTIN_EARPIECE to ""))
        assertEquals(AudioRoute.Kind.SPEAKER, route.kind)
        assertTrue(route.feedbackRisk)
    }
}
