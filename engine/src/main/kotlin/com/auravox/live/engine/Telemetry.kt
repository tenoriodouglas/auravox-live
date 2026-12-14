package com.auravox.live.engine

/** Snapshot of the engine's meters. Slot order matches core/Telemetry.h. */
data class Telemetry(
    val micPeakDb: Float = SILENCE_DB,
    val micRmsDb: Float = SILENCE_DB,
    val outputPeakDb: Float = SILENCE_DB,
    val duckGainDb: Float = 0f,
    val voiceActive: Boolean = false,
    val gateOpen: Boolean = false,
    val compGainReductionDb: Float = 0f,
    val limiterGainDb: Float = 0f,
    val feedbackNotches: Int = 0,
    val feedbackLastHz: Float = 0f,
    val feedbackEvents: Int = 0,
    /** Measured speaker-to-mic round trip; negative until the estimator has locked. */
    val echoDelayMs: Float = -1f,
    val echoErleDb: Float = -1f,
    val echoBackend: EchoBackend = EchoBackend.NONE,
    val estimatedLatencyMs: Float = 0f,
    val inputLatencyMs: Float = 0f,
    val outputLatencyMs: Float = 0f,
    val xruns: Int = 0,
    val restarts: Int = 0,
    val sampleRate: Int = 0,
    val musicPositionMs: Long = 0,
    val musicDurationMs: Long = 0,
    val musicPlaying: Boolean = false,
    val musicFinished: Boolean = false,
    val musicUnderruns: Int = 0,
    val running: Boolean = false,
    val exclusiveOutput: Boolean = false,
    val lowLatencyInput: Boolean = false,
    /** Sung pitch, 0 when unvoiced. */
    val pitchHz: Float = 0f,
    /** Pitch class of the sung note (0 = C), -1 when unvoiced. */
    val pitchNote: Int = -1,
    val pitchCents: Float = 0f,
    /** Semitones the autotune is moving the voice by. */
    val tuneCorrection: Float = 0f,
    /** Room calibration progress 0..1, negative when idle. */
    val calibration: Float = -1f,
    val pinnedNotches: Int = 0,
    val recording: Boolean = false,
    val recordOverruns: Int = 0,
    val inputDeviceId: Int = 0,
    val deEssDb: Float = 0f
) {
    val calibrating: Boolean get() = calibration >= 0f

    /** What the echo canceller is doing, for the UI. */
    val echoState: EchoState
        get() = when {
            echoBackend == EchoBackend.NONE -> EchoState.UNAVAILABLE
            echoDelayMs < 0f -> EchoState.MEASURING
            echoErleDb < CONVERGED_ERLE_DB -> EchoState.CONVERGING
            else -> EchoState.ACTIVE
        }

    companion object {
        const val SILENCE_DB = -140f

        /** Echo return loss enhancement above which AEC3 is clearly doing its job. */
        const val CONVERGED_ERLE_DB = 6f

        const val MIC_PEAK_DB = 0
        const val MIC_RMS_DB = 1
        const val OUTPUT_PEAK_DB = 2
        const val DUCK_GAIN_DB = 3
        const val VOICE_ACTIVE = 4
        const val GATE_OPEN = 5
        const val COMP_GAIN_REDUCTION_DB = 6
        const val LIMITER_GAIN_DB = 7
        const val FEEDBACK_NOTCHES = 8
        const val FEEDBACK_LAST_HZ = 9
        const val FEEDBACK_EVENTS = 10
        const val ECHO_DELAY_MS = 11
        const val ECHO_ERLE_DB = 12
        const val ECHO_BACKEND = 13
        const val ESTIMATED_LATENCY_MS = 14
        const val INPUT_LATENCY_MS = 15
        const val OUTPUT_LATENCY_MS = 16
        const val XRUNS = 17
        const val RESTARTS = 18
        const val SAMPLE_RATE = 19
        const val MUSIC_POSITION_MS = 20
        const val MUSIC_DURATION_MS = 21
        const val MUSIC_PLAYING = 22
        const val MUSIC_FINISHED = 23
        const val MUSIC_UNDERRUNS = 24
        const val RUNNING = 25
        const val EXCLUSIVE_OUTPUT = 26
        const val LOW_LATENCY_INPUT = 27
        const val PITCH_HZ = 28
        const val PITCH_NOTE = 29
        const val PITCH_CENTS = 30
        const val TUNE_CORRECTION = 31
        const val CALIBRATION = 32
        const val PINNED_NOTCHES = 33
        const val RECORDING = 34
        const val RECORD_OVERRUNS = 35
        const val INPUT_DEVICE_ID = 36
        const val DE_ESS_DB = 37
        const val COUNT = 38

        fun fromSlots(v: FloatArray): Telemetry {
            require(v.size >= COUNT) { "snapshot needs $COUNT slots" }
            return Telemetry(
                micPeakDb = v[MIC_PEAK_DB],
                micRmsDb = v[MIC_RMS_DB],
                outputPeakDb = v[OUTPUT_PEAK_DB],
                duckGainDb = v[DUCK_GAIN_DB],
                voiceActive = v[VOICE_ACTIVE] > 0.5f,
                gateOpen = v[GATE_OPEN] > 0.5f,
                compGainReductionDb = v[COMP_GAIN_REDUCTION_DB],
                limiterGainDb = v[LIMITER_GAIN_DB],
                feedbackNotches = v[FEEDBACK_NOTCHES].toInt(),
                feedbackLastHz = v[FEEDBACK_LAST_HZ],
                feedbackEvents = v[FEEDBACK_EVENTS].toInt(),
                echoDelayMs = v[ECHO_DELAY_MS],
                echoErleDb = v[ECHO_ERLE_DB],
                echoBackend = EchoBackend.fromId(v[ECHO_BACKEND].toInt()),
                estimatedLatencyMs = v[ESTIMATED_LATENCY_MS],
                inputLatencyMs = v[INPUT_LATENCY_MS],
                outputLatencyMs = v[OUTPUT_LATENCY_MS],
                xruns = v[XRUNS].toInt(),
                restarts = v[RESTARTS].toInt(),
                sampleRate = v[SAMPLE_RATE].toInt(),
                musicPositionMs = v[MUSIC_POSITION_MS].toLong(),
                musicDurationMs = v[MUSIC_DURATION_MS].toLong(),
                musicPlaying = v[MUSIC_PLAYING] > 0.5f,
                musicFinished = v[MUSIC_FINISHED] > 0.5f,
                musicUnderruns = v[MUSIC_UNDERRUNS].toInt(),
                running = v[RUNNING] > 0.5f,
                exclusiveOutput = v[EXCLUSIVE_OUTPUT] > 0.5f,
                lowLatencyInput = v[LOW_LATENCY_INPUT] > 0.5f,
                pitchHz = v[PITCH_HZ],
                pitchNote = v[PITCH_NOTE].toInt(),
                pitchCents = v[PITCH_CENTS],
                tuneCorrection = v[TUNE_CORRECTION],
                calibration = v[CALIBRATION],
                pinnedNotches = v[PINNED_NOTCHES].toInt(),
                recording = v[RECORDING] > 0.5f,
                recordOverruns = v[RECORD_OVERRUNS].toInt(),
                inputDeviceId = v[INPUT_DEVICE_ID].toInt(),
                deEssDb = v[DE_ESS_DB]
            )
        }
    }
}

enum class EchoState { UNAVAILABLE, MEASURING, CONVERGING, ACTIVE }

enum class EchoBackend {
    NONE,
    WEBRTC_AEC3
    ;

    companion object {
        fun fromId(id: Int): EchoBackend = entries.getOrElse(id) { NONE }
    }
}
