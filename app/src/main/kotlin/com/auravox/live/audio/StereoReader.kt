package com.auravox.live.audio

/** Pull interface over a decoder: fills whole stereo frames on demand. */
internal interface StereoInput {
    val sampleRate: Int

    /** Expected length in frames, 0 when unknown. */
    val totalFrames: Long

    /** Fills up to [frames] interleaved stereo frames at [offset] (in frames); fewer only at the end. */
    fun read(dst: FloatArray, offset: Int, frames: Int): Int

    fun release()
}

/** Adapts [PcmSource]'s push-style chunks to [StereoInput]. */
internal class StereoReader(private val source: PcmSource) : StereoInput {
    override val sampleRate: Int get() = source.sampleRate
    override val totalFrames: Long = source.durationUs * source.sampleRate / 1_000_000L

    private var pending = FloatArray(0)
    private var pendingFrames = 0
    private var pendingRead = 0
    private var ended = false

    override fun read(dst: FloatArray, offset: Int, frames: Int): Int {
        var done = 0
        while (done < frames) {
            if (pendingRead >= pendingFrames && !refill()) break
            val n = minOf(frames - done, pendingFrames - pendingRead)
            System.arraycopy(pending, pendingRead * 2, dst, (offset + done) * 2, n * 2)
            pendingRead += n
            done += n
        }
        return done
    }

    private fun refill(): Boolean {
        if (ended) return false
        pendingFrames = 0
        pendingRead = 0
        val more = source.read { data, samples ->
            val channels = source.channels.coerceAtLeast(1)
            val frames = samples / channels
            if (pending.size < frames * 2) pending = FloatArray(frames * 2)
            StereoInterleaver.interleave(data, 0, frames, channels, pending)
            pendingFrames = frames
        }
        if (!more) ended = true
        return pendingFrames > 0 || (more && refill())
    }

    private var released = false

    override fun release() {
        if (released) return
        released = true
        source.release()
    }
}
