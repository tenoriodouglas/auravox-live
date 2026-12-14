package com.auravox.live.audio

import android.annotation.SuppressLint
import android.media.AudioDeviceInfo

/** Where the mix is heard. */
data class AudioRoute(val kind: Kind, val name: String) {
    enum class Kind { BLUETOOTH, WIRED, USB, SPEAKER }

    /** The phone's own speaker sits next to the mic: worst case for feedback. */
    val feedbackRisk: Boolean get() = kind == Kind.SPEAKER

    companion object {
        val SPEAKER = AudioRoute(Kind.SPEAKER, "")

        /**
         * Media follows the most recently preferred external sink; mirror Android's priority.
         * The BLE types are plain ints compared against reported devices; older releases never report them.
         */
        @SuppressLint("InlinedApi")
        fun pick(devices: List<Pair<Int, String>>): AudioRoute {
            fun first(vararg types: Int) = devices.firstOrNull { it.first in types }
            first(AudioDeviceInfo.TYPE_BLUETOOTH_A2DP, AudioDeviceInfo.TYPE_BLE_SPEAKER, AudioDeviceInfo.TYPE_BLE_HEADSET)
                ?.let { return AudioRoute(Kind.BLUETOOTH, it.second) }
            first(AudioDeviceInfo.TYPE_USB_DEVICE, AudioDeviceInfo.TYPE_USB_HEADSET)?.let { return AudioRoute(Kind.USB, it.second) }
            first(AudioDeviceInfo.TYPE_WIRED_HEADPHONES, AudioDeviceInfo.TYPE_WIRED_HEADSET, AudioDeviceInfo.TYPE_LINE_ANALOG)
                ?.let { return AudioRoute(Kind.WIRED, it.second) }
            return SPEAKER
        }
    }
}
