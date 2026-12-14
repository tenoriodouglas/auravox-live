package com.auravox.live.audio

import android.media.AudioDeviceInfo
import com.auravox.live.data.MicChoice

/** A capture device the engine can pin. */
data class Microphone(val id: Int, val kind: Kind, val name: String) {
    enum class Kind { BUILT_IN, USB, WIRED }

    companion object {
        /** Usable microphones from (type, id, name) triples. Bluetooth mics are left out on purpose. */
        fun fromDevices(devices: List<Triple<Int, Int, String>>): List<Microphone> = devices.mapNotNull { (type, id, name) ->
            val kind = when (type) {
                AudioDeviceInfo.TYPE_BUILTIN_MIC -> Kind.BUILT_IN
                AudioDeviceInfo.TYPE_USB_DEVICE, AudioDeviceInfo.TYPE_USB_HEADSET, AudioDeviceInfo.TYPE_USB_ACCESSORY -> Kind.USB
                AudioDeviceInfo.TYPE_WIRED_HEADSET, AudioDeviceInfo.TYPE_LINE_ANALOG -> Kind.WIRED
                else -> null
            }
            kind?.let { Microphone(id, it, name) }
        }.distinctBy { it.id }

        /**
         * The microphone for [choice]: an external one (USB first) when asked or available in
         * auto mode, else the phone's own. Null when nothing usable is present.
         */
        fun pick(mics: List<Microphone>, choice: MicChoice): Microphone? {
            val builtIn = mics.firstOrNull { it.kind == Kind.BUILT_IN }
            val external = mics.firstOrNull { it.kind == Kind.USB } ?: mics.firstOrNull { it.kind == Kind.WIRED }
            return when (choice) {
                MicChoice.BUILT_IN -> builtIn ?: external
                MicChoice.AUTO, MicChoice.EXTERNAL -> external ?: builtIn
            }
        }
    }
}
