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
 * Watches output devices. When the route changes (Bluetooth speaker connects or drops) it
 * notifies [onRouteChanged] once the platform has settled, so the engine can reopen its streams.
 */
class AudioRouteMonitor(context: Context) {
    private val audioManager = context.getSystemService(AudioManager::class.java)
    private val handler = Handler(Looper.getMainLooper())
    private val _route = MutableStateFlow(currentRoute())
    val route: StateFlow<AudioRoute> = _route.asStateFlow()

    private var listener: ((AudioRoute) -> Unit)? = null
    private val settle = Runnable { publish() }

    private val callback = object : AudioDeviceCallback() {
        override fun onAudioDevicesAdded(added: Array<out AudioDeviceInfo>) = schedule()

        override fun onAudioDevicesRemoved(removed: Array<out AudioDeviceInfo>) = schedule()
    }

    fun start(onRouteChanged: (AudioRoute) -> Unit) {
        listener = onRouteChanged
        _route.value = currentRoute()
        audioManager.registerAudioDeviceCallback(callback, handler)
    }

    fun stop() {
        audioManager.unregisterAudioDeviceCallback(callback)
        handler.removeCallbacks(settle)
        listener = null
    }

    fun refresh() {
        _route.value = currentRoute()
    }

    private fun schedule() {
        handler.removeCallbacks(settle)
        handler.postDelayed(settle, SETTLE_MS)
    }

    private fun publish() {
        val next = currentRoute()
        if (next == _route.value) return
        _route.value = next
        listener?.invoke(next)
    }

    private fun currentRoute(): AudioRoute {
        val outputs = audioManager.getDevices(AudioManager.GET_DEVICES_OUTPUTS)
            .map { it.type to it.productName?.toString().orEmpty() }
        return AudioRoute.pick(outputs)
    }

    private companion object {
        // A2DP needs a moment after the callback before media actually moves to it.
        const val SETTLE_MS = 600L
    }
}
