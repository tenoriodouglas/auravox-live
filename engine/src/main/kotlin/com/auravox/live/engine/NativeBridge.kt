package com.auravox.live.engine

/** Raw JNI surface of libauravoxlive. Keep it thin; [LiveEngine] is the public API. */
internal object NativeBridge {
    init {
        System.loadLibrary("auravoxlive")
    }

    external fun nativeStart(inputDeviceId: Int): Boolean

    external fun nativeStop()

    external fun nativeRestart(): Boolean

    external fun nativeIsRunning(): Boolean

    external fun nativeSetParam(id: Int, value: Float)

    external fun nativeEchoBackend(): Int

    external fun nativeSnapshot(out: FloatArray)

    external fun nativeCalibrate(start: Boolean)

    external fun nativeClearCalibration()

    external fun nativeRecordStart(): Boolean

    external fun nativeRecordStop()

    external fun nativeRecordRead(stereo: FloatArray, maxFrames: Int): Int

    external fun nativeMusicFlush(): Boolean

    external fun nativeMusicSetSource(sampleRate: Int, totalFrames: Long)

    external fun nativeMusicPush(stereo: FloatArray, frames: Int): Int

    external fun nativeMusicSpace(): Int

    external fun nativeMusicBuffered(): Int

    external fun nativeMusicConsumed(): Long

    external fun nativeMusicSetPlaying(playing: Boolean)

    external fun nativeMusicSetEndOfStream(endOfStream: Boolean)

    external fun nativeMusicSetPosition(frame: Long)
}
