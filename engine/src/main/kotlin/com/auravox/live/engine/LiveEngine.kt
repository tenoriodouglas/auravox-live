package com.auravox.live.engine

/**
 * Public facade of the native live engine. Thread-safe: every call maps to lock-free
 * atomics on the native side, except start/stop/restart, which are serialised there.
 */
object LiveEngine {
    private val snapshot = FloatArray(Telemetry.COUNT)

    val echoBackend: EchoBackend get() = EchoBackend.fromId(NativeBridge.nativeEchoBackend())

    val isRunning: Boolean get() = NativeBridge.nativeIsRunning()

    /** [inputDeviceId] pins the microphone (an AudioDeviceInfo id); 0 lets the platform choose. */
    fun start(inputDeviceId: Int = 0): Boolean = NativeBridge.nativeStart(inputDeviceId)

    fun stop() = NativeBridge.nativeStop()

    /** Reopens the streams on the current route (e.g. after a Bluetooth speaker connected). */
    fun restart(): Boolean = NativeBridge.nativeRestart()

    fun setParam(id: Int, value: Float) = NativeBridge.nativeSetParam(id, value)

    fun setParam(id: Int, enabled: Boolean) = setParam(id, if (enabled) 1f else 0f)

    /** Room ring-out: raises the gain for a few seconds and pins the notches it needs. */
    fun calibrate(start: Boolean) = NativeBridge.nativeCalibrate(start)

    /** Releases the notches the calibration pinned. */
    fun clearCalibration() = NativeBridge.nativeClearCalibration()

    @Synchronized
    fun telemetry(): Telemetry {
        NativeBridge.nativeSnapshot(snapshot)
        return Telemetry.fromSlots(snapshot)
    }

    /** Tap of the final stereo mix; read by the recorder thread only. */
    object Recorder {
        fun start(): Boolean = NativeBridge.nativeRecordStart()

        fun stop() = NativeBridge.nativeRecordStop()

        /** Pops up to [maxFrames] interleaved stereo frames; returns frames read. */
        fun read(stereo: FloatArray, maxFrames: Int): Int = NativeBridge.nativeRecordRead(stereo, maxFrames)
    }

    /** PCM sink for the internal player; used by the decoder thread only. */
    object Music {
        /** Drops buffered audio. Returns false if the audio thread did not acknowledge in time. */
        fun flush(): Boolean = NativeBridge.nativeMusicFlush()

        fun setSource(sampleRate: Int, totalFrames: Long) = NativeBridge.nativeMusicSetSource(sampleRate, totalFrames)

        /** Interleaved stereo; returns frames accepted. */
        fun push(stereo: FloatArray, frames: Int): Int = NativeBridge.nativeMusicPush(stereo, frames)

        fun space(): Int = NativeBridge.nativeMusicSpace()

        /** Frames pushed but not played yet. */
        fun buffered(): Int = NativeBridge.nativeMusicBuffered()

        /** Source frames played since the last [setSource]. */
        fun consumed(): Long = NativeBridge.nativeMusicConsumed()

        fun setPlaying(playing: Boolean) = NativeBridge.nativeMusicSetPlaying(playing)

        fun setEndOfStream(endOfStream: Boolean) = NativeBridge.nativeMusicSetEndOfStream(endOfStream)

        fun setPosition(frame: Long) = NativeBridge.nativeMusicSetPosition(frame)
    }
}
