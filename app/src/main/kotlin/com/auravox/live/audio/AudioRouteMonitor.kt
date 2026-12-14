package com.auravox.live.audio

import android.content.Context
import android.media.AudioDeviceCallback
import android.media.AudioDeviceInfo
import android.media.AudioManager
import android.os.Handler
import android.os.Looper
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * Watches output and input devices. When the speaker route or the set of microphones changes
 * it notifies [onDevicesChanged] once the platform has settled, so the engine can reopen its
 * streams on the right devices.
 */
class AudioRouteMonitor(context: Context) {
    private val audioManager = context.getSystemService(AudioManager::class.java)
    private val handler = Handler(Looper.getMainLooper())
    private val _route = MutableStateFlow(currentRoute())
    val route: StateFlow<AudioRoute> = _route.asStateFlow()
    private val _microphones = MutableStateFlow(currentMicrophones())
    val microphones: StateFlow<List<Microphone>> = _microphones.asStateFlow()

    private var listener: (() -> Unit)? = null
    private val settle = Runnable { publish() }

    private val callback = object : AudioDeviceCallback() {
        override fun onAudioDevicesAdded(added: Array<out AudioDeviceInfo>) = schedule()

        override fun onAudioDevicesRemoved(removed: Array<out AudioDeviceInfo>) = schedule()
    }

    fun start(onDevicesChanged: () -> Unit) {
        listener = onDevicesChanged
        refresh()
        audioManager.registerAudioDeviceCallback(callback, handler)
    }

    fun stop() {
        audioManager.unregisterAudioDeviceCallback(callback)
        handler.removeCallbacks(settle)
        listener = null
    }

    fun refresh() {
        _route.value = currentRoute()
        _microphones.value = currentMicrophones()
    }

    private fun schedule() {
        handler.removeCallbacks(settle)
        handler.postDelayed(settle, SETTLE_MS)
    }

    private fun publish() {
        val route = currentRoute()
        val mics = currentMicrophones()
        if (route == _route.value && mics == _microphones.value) return
        _route.value = route
        _microphones.value = mics
        listener?.invoke()
    }

    private fun currentRoute(): AudioRoute {
        val outputs = audioManager.getDevices(AudioManager.GET_DEVICES_OUTPUTS)
            .map { it.type to it.productName?.toString().orEmpty() }
        return AudioRoute.pick(outputs)
    }

    private fun currentMicrophones(): List<Microphone> = Microphone.fromDevices(
        audioManager.getDevices(AudioManager.GET_DEVICES_INPUTS).map { Triple(it.type, it.id, it.productName?.toString().orEmpty()) }
    )

    private companion object {
        // A2DP needs a moment after the callback before media actually moves to it.
        const val SETTLE_MS = 600L
    }
}
