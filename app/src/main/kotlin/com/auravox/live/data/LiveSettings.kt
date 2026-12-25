package com.auravox.live.data

import com.auravox.live.engine.LiveParam

/** One-tap echo characters; the amount stays where the user left it. */
enum class EchoStyle(val timeMs: Float, val repeats: Float) {
    SHORT(130f, 0.15f),
    KARAOKE(280f, 0.35f),
    LONG(480f, 0.5f)
    ;

    fun applyTo(s: LiveSettings) = s.copy(echoEnabled = true, echoTimeMs = timeMs, echoRepeats = repeats)

    fun matches(s: LiveSettings) = s.echoEnabled && s.echoTimeMs == timeMs && s.echoRepeats == repeats
}

/** Which microphone the engine pins. A Bluetooth mic is never used (it forces the call profile). */
enum class MicChoice { AUTO, BUILT_IN, EXTERNAL }

/**
 * User-facing controls. Sound fields map to engine parameters ([toEngineParams]); Spotify
 * ducking and microphone fields are applied by the app.
 */
data class LiveSettings(
    val voiceGainDb: Float = 0f,
    /** Lowers Spotify while the voice is active. */
    val duckMusic: Boolean = true,
    /** Silence needed before Spotify comes back up. */
    val duckReleaseMs: Float = 1200f,
    val antiFeedback: Boolean = true,
    val feedbackSensitivity: Float = 0.5f,
    /** Off by default: with Spotify outside the engine its reference is the voice itself, which it cuts. */
    val echoCancel: Boolean = false,
    /** For speech only: it fades long held notes as if they were noise. */
    val noiseReduction: Boolean = false,
    val eqLowDb: Float = 0f,
    val eqMidDb: Float = 0f,
    val eqHighDb: Float = 0f,
    val reverbEnabled: Boolean = false,
    val reverbAmount: Float = 0.25f,
    val gateThresholdDb: Float = -50f,
    val compThresholdDb: Float = -20f,
    val compRatio: Float = 3f,
    val voiceBody: Float = 0.3f,
    val echoEnabled: Boolean = true,
    val echoAmount: Float = 0.35f,
    val echoTimeMs: Float = 280f,
    val echoRepeats: Float = 0.35f,
    val micChoice: MicChoice = MicChoice.AUTO,
    val micMuted: Boolean = false
) {
    /** Clamps every value into its range, e.g. after reading stale preferences. */
    fun sanitized(): LiveSettings = copy(
        voiceGainDb = voiceGainDb.coerceIn(Ranges.VOICE_GAIN),
        duckReleaseMs = duckReleaseMs.coerceIn(Ranges.DUCK_RELEASE),
        feedbackSensitivity = feedbackSensitivity.coerceIn(Ranges.SENSITIVITY),
        eqLowDb = eqLowDb.coerceIn(Ranges.EQ),
        eqMidDb = eqMidDb.coerceIn(Ranges.EQ),
        eqHighDb = eqHighDb.coerceIn(Ranges.EQ),
        reverbAmount = reverbAmount.coerceIn(Ranges.REVERB),
        gateThresholdDb = gateThresholdDb.coerceIn(Ranges.GATE),
        compThresholdDb = compThresholdDb.coerceIn(Ranges.COMP_THRESHOLD),
        compRatio = compRatio.coerceIn(Ranges.COMP_RATIO),
        voiceBody = voiceBody.coerceIn(Ranges.UNIT),
        echoAmount = echoAmount.coerceIn(Ranges.UNIT),
        echoTimeMs = echoTimeMs.coerceIn(Ranges.ECHO_TIME),
        echoRepeats = echoRepeats.coerceIn(Ranges.ECHO_REPEATS)
    )

    /** Engine parameters this configuration implies. */
    fun toEngineParams(): List<Pair<Int, Float>> {
        val s = sanitized()
        return listOf(
            LiveParam.VOICE_GAIN_DB to s.voiceGainDb,
            LiveParam.ANTI_FEEDBACK to s.antiFeedback.asFloat(),
            LiveParam.FEEDBACK_SENSITIVITY to s.feedbackSensitivity,
            LiveParam.EQ_LOW_DB to s.eqLowDb,
            LiveParam.EQ_MID_DB to s.eqMidDb,
            LiveParam.EQ_HIGH_DB to s.eqHighDb,
            LiveParam.REVERB_MIX to if (s.reverbEnabled) s.reverbAmount else 0f,
            LiveParam.GATE_THRESHOLD_DB to s.gateThresholdDb,
            LiveParam.COMP_THRESHOLD_DB to s.compThresholdDb,
            LiveParam.COMP_RATIO to s.compRatio,
            LiveParam.ECHO_CANCEL to s.echoCancel.asFloat(),
            LiveParam.NOISE_REDUCTION to s.noiseReduction.asFloat(),
            LiveParam.MIC_MUTED to s.micMuted.asFloat(),
            LiveParam.VOICE_BODY to s.voiceBody,
            LiveParam.ECHO_MIX to if (s.echoEnabled) s.echoAmount else 0f,
            LiveParam.ECHO_TIME_MS to s.echoTimeMs,
            LiveParam.ECHO_REPEATS to s.echoRepeats
        )
    }

    /** Factory defaults for every adjustment; the chosen microphone and mute state stay. */
    fun resetToDefaults(): LiveSettings = LiveSettings(micChoice = micChoice, micMuted = micMuted)

    /** Sound of [other] on top of this session's volume, ducking and microphone choices. */
    fun withSoundOf(other: LiveSettings): LiveSettings = other.copy(
        voiceGainDb = voiceGainDb,
        duckMusic = duckMusic,
        duckReleaseMs = duckReleaseMs,
        micChoice = micChoice,
        micMuted = micMuted
    )

    object Ranges {
        val VOICE_GAIN = -24f..12f
        val DUCK_RELEASE = 300f..4000f
        val SENSITIVITY = 0f..1f
        val EQ = -12f..12f
        val REVERB = 0f..0.6f
        val GATE = -80f..-20f
        val COMP_THRESHOLD = -40f..0f
        val COMP_RATIO = 1f..10f
        val UNIT = 0f..1f

        // Same limits as dsp/VocalEcho.h.
        val ECHO_TIME = 80f..800f
        val ECHO_REPEATS = 0f..0.75f
    }
}

private fun Boolean.asFloat() = if (this) 1f else 0f
