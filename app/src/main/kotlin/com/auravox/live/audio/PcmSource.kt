package com.auravox.live.audio

import android.content.Context
import android.media.AudioFormat
import android.media.MediaCodec
import android.media.MediaExtractor
import android.media.MediaFormat
import android.net.Uri
import java.nio.ByteBuffer
import java.nio.ByteOrder

/**
 * Decodes any audio file the platform supports (MP3, AAC, FLAC, WAV, ...) to float PCM with
 * MediaExtractor + MediaCodec. Same decoder the Auravox player uses.
 */
class PcmSource private constructor(
    private val extractor: MediaExtractor,
    private val codec: MediaCodec,
    sampleRate: Int,
    channels: Int,
    val durationUs: Long
) {
    var sampleRate: Int = sampleRate
        private set
    var channels: Int = channels
        private set

    private val info = MediaCodec.BufferInfo()
    private var inputDone = false
    private var outputDone = false
    private var pcmEncoding = AudioFormat.ENCODING_PCM_16BIT
    private var scratch = FloatArray(8192)

    /**
     * Hands one decoded chunk to [sink] as interleaved floats plus the sample count. The array is
     * reused, so the sink must consume it before returning. Returns false at end of stream.
     */
    fun read(sink: (FloatArray, Int) -> Unit): Boolean {
        if (outputDone) return false
        while (true) {
            if (!inputDone) queueInput()
            val index = codec.dequeueOutputBuffer(info, TIMEOUT_US)
            when {
                index >= 0 -> {
                    val produced = convert(codec.getOutputBuffer(index))
                    codec.releaseOutputBuffer(index, false)
                    if (info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0) outputDone = true
                    if (produced > 0) {
                        sink(scratch, produced)
                        return true
                    }
                    if (outputDone) return false
                }

                index == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED -> {
                    val f = codec.outputFormat
                    sampleRate = f.getInteger(MediaFormat.KEY_SAMPLE_RATE)
                    channels = f.getInteger(MediaFormat.KEY_CHANNEL_COUNT)
                    if (f.containsKey(MediaFormat.KEY_PCM_ENCODING)) pcmEncoding = f.getInteger(MediaFormat.KEY_PCM_ENCODING)
                }

                outputDone -> return false
            }
        }
    }

    fun release() {
        runCatching { codec.stop() }
        codec.release()
        extractor.release()
    }

    private fun queueInput() {
        val index = codec.dequeueInputBuffer(TIMEOUT_US)
        if (index < 0) return
        val buffer = codec.getInputBuffer(index)
        val size = if (buffer != null) extractor.readSampleData(buffer, 0) else -1
        if (size < 0) {
            codec.queueInputBuffer(index, 0, 0, 0, MediaCodec.BUFFER_FLAG_END_OF_STREAM)
            inputDone = true
        } else {
            codec.queueInputBuffer(index, 0, size, extractor.sampleTime, 0)
            extractor.advance()
        }
    }

    /** Converts the codec output into [scratch]; returns the sample count. */
    private fun convert(buffer: ByteBuffer?): Int {
        if (buffer == null || info.size <= 0) return 0
        buffer.position(info.offset)
        buffer.limit(info.offset + info.size)
        buffer.order(ByteOrder.nativeOrder())
        return when (pcmEncoding) {
            AudioFormat.ENCODING_PCM_FLOAT -> buffer.asFloatBuffer().let { src ->
                val n = src.remaining()
                ensure(n)
                src.get(scratch, 0, n)
                n
            }

            AudioFormat.ENCODING_PCM_24BIT_PACKED -> {
                val n = info.size / 3
                ensure(n)
                for (i in 0 until n) {
                    val b0 = buffer.get().toInt() and 0xFF
                    val b1 = buffer.get().toInt() and 0xFF
                    val b2 = buffer.get().toInt()
                    scratch[i] = ((b2 shl 16) or (b1 shl 8) or b0) / 8_388_608f
                }
                n
            }

            AudioFormat.ENCODING_PCM_32BIT -> buffer.asIntBuffer().let { src ->
                val n = src.remaining()
                ensure(n)
                for (i in 0 until n) scratch[i] = src.get() / 2_147_483_648f
                n
            }

            else -> buffer.asShortBuffer().let { src ->
                val n = src.remaining()
                ensure(n)
                for (i in 0 until n) scratch[i] = src.get() / 32_768f
                n
            }
        }
    }

    private fun ensure(samples: Int) {
        if (scratch.size < samples) scratch = FloatArray(samples)
    }

    companion object {
        private const val TIMEOUT_US = 10_000L

        /** Null when the file has no audio track this device can decode. */
        fun open(context: Context, uri: Uri): PcmSource? {
            val extractor = MediaExtractor()
            if (runCatching { extractor.setDataSource(context, uri, null) }.isFailure) {
                extractor.release()
                return null
            }
            val track = (0 until extractor.trackCount).firstOrNull {
                extractor.getTrackFormat(it).getString(MediaFormat.KEY_MIME)?.startsWith("audio/") == true
            }
            if (track == null) {
                extractor.release()
                return null
            }
            extractor.selectTrack(track)
            val format = extractor.getTrackFormat(track)
            val codec = runCatching { MediaCodec.createDecoderByType(format.getString(MediaFormat.KEY_MIME)!!) }.getOrElse {
                extractor.release()
                return null
            }
            return runCatching {
                codec.configure(format, null, null, 0)
                codec.start()
                PcmSource(
                    extractor,
                    codec,
                    format.getInteger(MediaFormat.KEY_SAMPLE_RATE),
                    format.getInteger(MediaFormat.KEY_CHANNEL_COUNT),
                    if (format.containsKey(MediaFormat.KEY_DURATION)) format.getLong(MediaFormat.KEY_DURATION) else 0L
                )
            }.getOrElse {
                codec.release()
                extractor.release()
                null
            }
        }
    }
}
