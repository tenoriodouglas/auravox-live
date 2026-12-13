package com.auravox.live.audio

/** Folds any channel layout to interleaved stereo: mono is duplicated, surround keeps the front pair. */
internal object StereoInterleaver {
    fun interleave(src: FloatArray, offsetFrames: Int, frames: Int, channels: Int, dst: FloatArray) {
        val base = offsetFrames * channels
        when (channels) {
            1 -> for (i in 0 until frames) {
                val v = src[base + i]
                dst[i * 2] = v
                dst[i * 2 + 1] = v
            }

            2 -> System.arraycopy(src, base, dst, 0, frames * 2)

            else -> for (i in 0 until frames) {
                dst[i * 2] = src[base + i * channels]
                dst[i * 2 + 1] = src[base + i * channels + 1]
            }
        }
    }
}
