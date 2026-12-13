package com.auravox.live.engine

/**
 * Public facade of the native live engine. Thread-safe: every call maps to lock-free
 * atomics on the native side, except start/stop/restart, which are serialised there.
 */
object LiveEngine {
    private val snapshot = FloatArray(Telemetry.COUNT)

    val echoBackend: EchoBackend get() = EchoBackend.fromId(NativeBridge.nativeEchoBackend())

    val isRunning: Boolean get() = NativeBridge.nativeIsRunning()

    fun start(): Boolean = NativeBridge.nativeStart()

    fun stop() = NativeBridge.nativeStop()

    /** Reopens the streams on the current route (e.g. after a Bluetooth speaker connected). */
    fun restart(): Boolean = NativeBridge.nativeRestart()

    fun setParam(id: Int, value: Float) = NativeBridge.nativeSetParam(id, value)

    fun setParam(id: Int, enabled: Boolean) = setParam(id, if (enabled) 1f else 0f)

    @Synchronized
    fun telemetry(): Telemetry {
        NativeBridge.nativeSnapshot(snapshot)
        return Telemetry.fromSlots(snapshot)
    }

    /** PCM sink for the internal player; used by the decoder thread only. */
    object Music {
        /** Drops buffered audio. Returns false if the audio thread did not acknowledge in time. */
        fun flush(): Boolean = NativeBridge.nativeMusicFlush()

        fun setSource(sampleRate: Int, totalFrames: Long) = NativeBridge.nativeMusicSetSource(sampleRate, totalFrames)

        /** Interleaved stereo; returns frames accepted. */
        fun push(stereo: FloatArray, frames: Int): Int = NativeBridge.nativeMusicPush(stereo, frames)

        fun space(): Int = NativeBridge.nativeMusicSpace()

        fun setPlaying(playing: Boolean) = NativeBridge.nativeMusicSetPlaying(playing)

        fun setEndOfStream(endOfStream: Boolean) = NativeBridge.nativeMusicSetEndOfStream(endOfStream)

        fun setPosition(frame: Long) = NativeBridge.nativeMusicSetPosition(frame)
    }
}
