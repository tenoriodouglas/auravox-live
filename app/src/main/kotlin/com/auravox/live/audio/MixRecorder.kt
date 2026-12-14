package com.auravox.live.audio

import android.content.ContentValues
import android.content.Context
import android.media.MediaCodec
import android.media.MediaCodecInfo
import android.media.MediaFormat
import android.media.MediaMuxer
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.os.ParcelFileDescriptor
import android.provider.MediaStore
import android.util.Log
import com.auravox.live.engine.LiveEngine
import java.io.File
import java.nio.ByteOrder
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Records the final mix (voice + music, exactly what the speaker plays) to an AAC .m4a file in
 * Music/Auravox Live. Frames come from the engine's record tap; encoding runs on its own thread.
 */
class MixRecorder(private val context: Context) {
    private val running = AtomicBoolean(false)
    private var thread: Thread? = null

    /** Called on the recorder thread when a file was finalised (null when it failed). */
    var onFinished: ((Uri?) -> Unit)? = null

    val isRecording: Boolean get() = running.get()

    /** Starts recording at the engine's [sampleRate]. Returns false if it could not start. */
    fun start(sampleRate: Int): Boolean {
        if (running.get() || sampleRate <= 0) return false
        val target = createTarget() ?: return false
        if (!LiveEngine.Recorder.start()) {
            target.discard()
            return false
        }
        running.set(true)
        thread = Thread({ encode(target, sampleRate) }, "live-recorder").apply { start() }
        return true
    }

    /** Stops and finalises the file (asynchronously; see [onFinished]). */
    fun stop() {
        if (!running.getAndSet(false)) return
        LiveEngine.Recorder.stop()
    }

    private fun encode(target: Target, sampleRate: Int) {
        var uri: Uri? = null
        try {
            target.pfd.use { pfd ->
                val muxer = MediaMuxer(pfd.fileDescriptor, MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4)
                val codec = createEncoder(sampleRate)
                try {
                    pumpEncoder(codec, muxer, sampleRate)
                } finally {
                    runCatching { codec.stop() }
                    codec.release()
                    runCatching { muxer.stop() }
                    muxer.release()
                }
            }
            uri = target.publish()
        } catch (e: Exception) {
            // Any codec/muxer failure ends this recording only.
            Log.w(TAG, "recording failed", e)
            target.discard()
        } finally {
            running.set(false)
            LiveEngine.Recorder.stop()
            onFinished?.invoke(uri)
        }
    }

    private fun createEncoder(sampleRate: Int): MediaCodec {
        val format = MediaFormat.createAudioFormat(MediaFormat.MIMETYPE_AUDIO_AAC, sampleRate, 2).apply {
            setInteger(MediaFormat.KEY_AAC_PROFILE, MediaCodecInfo.CodecProfileLevel.AACObjectLC)
            setInteger(MediaFormat.KEY_BIT_RATE, BIT_RATE)
            setInteger(MediaFormat.KEY_MAX_INPUT_SIZE, CHUNK_FRAMES * 4)
        }
        return MediaCodec.createEncoderByType(MediaFormat.MIMETYPE_AUDIO_AAC).apply {
            configure(format, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE)
            start()
        }
    }

    /** Engine float frames -> 16-bit PCM -> encoder -> muxer, until stopped and drained. */
    private fun pumpEncoder(codec: MediaCodec, muxer: MediaMuxer, sampleRate: Int) {
        val floats = FloatArray(CHUNK_FRAMES * 2)
        val info = MediaCodec.BufferInfo()
        var track = -1
        var framesIn = 0L
        var inputDone = false
        var outputDone = false
        while (!outputDone) {
            if (!inputDone) {
                val index = codec.dequeueInputBuffer(TIMEOUT_US)
                if (index >= 0) {
                    val buffer = codec.getInputBuffer(index)!!
                    val frames = readFrames(floats, minOf(CHUNK_FRAMES, buffer.capacity() / 4))
                    val ptsUs = framesIn * 1_000_000L / sampleRate
                    if (frames == 0 && !running.get()) {
                        codec.queueInputBuffer(index, 0, 0, ptsUs, MediaCodec.BUFFER_FLAG_END_OF_STREAM)
                        inputDone = true
                    } else {
                        buffer.clear()
                        buffer.order(ByteOrder.nativeOrder())
                        for (i in 0 until frames * 2) {
                            buffer.putShort((floats[i].coerceIn(-1f, 1f) * Short.MAX_VALUE).toInt().toShort())
                        }
                        codec.queueInputBuffer(index, 0, frames * 4, ptsUs, 0)
                        framesIn += frames
                    }
                }
            }
            when (val out = codec.dequeueOutputBuffer(info, TIMEOUT_US)) {
                MediaCodec.INFO_OUTPUT_FORMAT_CHANGED -> {
                    track = muxer.addTrack(codec.outputFormat)
                    muxer.start()
                }

                in 0..Int.MAX_VALUE -> {
                    val data = codec.getOutputBuffer(out)!!
                    val config = info.flags and MediaCodec.BUFFER_FLAG_CODEC_CONFIG != 0
                    if (!config && info.size > 0 && track >= 0) muxer.writeSampleData(track, data, info)
                    codec.releaseOutputBuffer(out, false)
                    if (info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0) outputDone = true
                }
            }
        }
        check(track >= 0 && framesIn > 0) { "nothing was recorded" }
    }

    /** Waits briefly for engine frames; returns what arrived (0 when idle). */
    private fun readFrames(dst: FloatArray, max: Int): Int {
        var got = LiveEngine.Recorder.read(dst, max)
        if (got == 0 && running.get()) {
            Thread.sleep(POLL_MS)
            got = LiveEngine.Recorder.read(dst, max)
        }
        return got
    }

    // ---- output file ----

    private class Target(val pfd: ParcelFileDescriptor, val publish: () -> Uri?, val discard: () -> Unit)

    private fun createTarget(): Target? = runCatching {
        val name = "Auravox Live ${SimpleDateFormat("yyyy-MM-dd HH.mm.ss", Locale.US).format(Date())}.m4a"
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) mediaStoreTarget(name) else fileTarget(name)
    }.onFailure { Log.w(TAG, "cannot create recording", it) }.getOrNull()

    private fun mediaStoreTarget(name: String): Target {
        val resolver = context.contentResolver
        val values = ContentValues().apply {
            put(MediaStore.Audio.Media.DISPLAY_NAME, name)
            put(MediaStore.Audio.Media.MIME_TYPE, "audio/mp4")
            put(MediaStore.Audio.Media.RELATIVE_PATH, "${Environment.DIRECTORY_MUSIC}/$FOLDER")
            put(MediaStore.Audio.Media.IS_PENDING, 1)
        }
        val uri = resolver.insert(MediaStore.Audio.Media.EXTERNAL_CONTENT_URI, values)!!
        val pfd = resolver.openFileDescriptor(uri, "rw")!!
        return Target(
            pfd,
            publish = {
                resolver.update(uri, ContentValues().apply { put(MediaStore.Audio.Media.IS_PENDING, 0) }, null, null)
                uri
            },
            discard = { runCatching { resolver.delete(uri, null, null) } }
        )
    }

    /** Android 8-9: app-specific music folder, no storage permission needed. */
    private fun fileTarget(name: String): Target {
        val dir = File(context.getExternalFilesDir(Environment.DIRECTORY_MUSIC), FOLDER).apply { mkdirs() }
        val file = File(dir, name)
        val pfd = ParcelFileDescriptor.open(file, ParcelFileDescriptor.MODE_CREATE or ParcelFileDescriptor.MODE_READ_WRITE)
        return Target(pfd, publish = { Uri.fromFile(file) }, discard = { file.delete() })
    }

    private companion object {
        const val TAG = "AuravoxLive"
        const val FOLDER = "Auravox Live"
        const val BIT_RATE = 192_000
        const val CHUNK_FRAMES = 1024
        const val TIMEOUT_US = 10_000L
        const val POLL_MS = 15L
    }
}
