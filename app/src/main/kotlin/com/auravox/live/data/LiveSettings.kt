package com.auravox.live.data

import com.auravox.live.engine.LiveParam

/** Musical scales of the autotune; ids match dsp/Scale.h. */
enum class TuneScale { CHROMATIC, MAJOR, MINOR, HARMONIC_MINOR, PENTATONIC, BLUES, DORIAN, MIXOLYDIAN }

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
    val tuneEnabled: Boolean = false,
    val tuneAmount: Float = 0.6f,
    val tuneKey: Int = 0,
    val tuneScale: TuneScale = TuneScale.CHROMATIC,
    val tuneSpeedMs: Float = 40f,
    val voiceBody: Float = 0f,
    val doubler: Float = 0f,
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
        tuneAmount = tuneAmount.coerceIn(Ranges.UNIT),
        tuneKey = tuneKey.coerceIn(0, 11),
        tuneSpeedMs = tuneSpeedMs.coerceIn(Ranges.TUNE_SPEED),
        voiceBody = voiceBody.coerceIn(Ranges.UNIT),
        doubler = doubler.coerceIn(Ranges.UNIT)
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
            LiveParam.TUNE_AMOUNT to if (s.tuneEnabled) s.tuneAmount else 0f,
            LiveParam.TUNE_KEY to s.tuneKey.toFloat(),
            LiveParam.TUNE_SCALE to s.tuneScale.ordinal.toFloat(),
            LiveParam.TUNE_SPEED_MS to s.tuneSpeedMs,
            LiveParam.VOICE_BODY to s.voiceBody,
            LiveParam.DOUBLER to s.doubler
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
        val TUNE_SPEED = 5f..200f
    }
}

private fun Boolean.asFloat() = if (this) 1f else 0f
