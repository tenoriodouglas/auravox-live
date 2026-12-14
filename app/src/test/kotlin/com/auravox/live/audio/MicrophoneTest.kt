package com.auravox.live.audio

import android.media.AudioDeviceInfo
import com.auravox.live.data.MicChoice
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class MicrophoneTest {
    private val devices = listOf(
        Triple(AudioDeviceInfo.TYPE_BUILTIN_MIC, 10, "Phone"),
        Triple(AudioDeviceInfo.TYPE_BLUETOOTH_SCO, 11, "Headset"),
        Triple(AudioDeviceInfo.TYPE_WIRED_HEADSET, 12, "Lapel"),
        Triple(AudioDeviceInfo.TYPE_USB_DEVICE, 13, "USB mic")
    )

    @Test
    fun bluetoothMicsAreNeverOffered() {
        val mics = Microphone.fromDevices(devices)
        assertEquals(listOf(10, 12, 13), mics.map { it.id })
    }

    @Test
    fun choiceSelectsTheRightMic() {
        val mics = Microphone.fromDevices(devices)
        assertEquals(13, Microphone.pick(mics, MicChoice.AUTO)!!.id) // USB beats wired
        assertEquals(10, Microphone.pick(mics, MicChoice.BUILT_IN)!!.id)
        val phoneOnly = Microphone.fromDevices(devices.take(2))
        assertEquals(10, Microphone.pick(phoneOnly, MicChoice.EXTERNAL)!!.id) // falls back
        assertNull(Microphone.pick(emptyList(), MicChoice.AUTO))
    }
}
