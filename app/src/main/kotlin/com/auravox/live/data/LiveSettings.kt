package com.auravox.live.data

import com.auravox.live.engine.LiveParam

/** Musical scales of the autotune; ids match dsp/Scale.h. */
enum class TuneScale { CHROMATIC, MAJOR, MINOR, HARMONIC_MINOR, PENTATONIC, BLUES, DORIAN, MIXOLYDIAN }

/** What happens when a song ends. */
enum class RepeatMode { OFF, ALL, ONE }

/** Which microphone the engine pins. A Bluetooth mic is never used (it forces the call profile). */
enum class MicChoice { AUTO, BUILT_IN, EXTERNAL }

/**
 * User-facing controls. Sound fields map to engine parameters ([toEngineParams]); playback
 * and microphone fields are applied by the app.
 */
data class LiveSettings(
    val voiceGainDb: Float = 0f,
    val musicGainDb: Float = -6f,
    val duckDepthDb: Float = 9f,
    val duckAttackMs: Float = 60f,
    val duckReleaseMs: Float = 600f,
    val antiFeedback: Boolean = true,
    val feedbackSensitivity: Float = 0.5f,
    val echoCancel: Boolean = true,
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
    val crossfadeSeconds: Float = 3f,
    val repeat: RepeatMode = RepeatMode.ALL,
    val micChoice: MicChoice = MicChoice.AUTO,
    val micMuted: Boolean = false
) {
    /** Clamps every value into its range, e.g. after reading stale preferences. */
    fun sanitized(): LiveSettings = copy(
        voiceGainDb = voiceGainDb.coerceIn(Ranges.VOICE_GAIN),
        musicGainDb = musicGainDb.coerceIn(Ranges.MUSIC_GAIN),
        duckDepthDb = duckDepthDb.coerceIn(Ranges.DUCK_DEPTH),
        duckAttackMs = duckAttackMs.coerceIn(Ranges.DUCK_ATTACK),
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
        doubler = doubler.coerceIn(Ranges.UNIT),
        crossfadeSeconds = crossfadeSeconds.coerceIn(Ranges.CROSSFADE)
    )

    /** Engine parameters this configuration implies. */
    fun toEngineParams(): List<Pair<Int, Float>> {
        val s = sanitized()
        return listOf(
            LiveParam.VOICE_GAIN_DB to s.voiceGainDb,
            LiveParam.MUSIC_GAIN_DB to s.musicGainDb,
            LiveParam.DUCK_DEPTH_DB to s.duckDepthDb,
            LiveParam.DUCK_ATTACK_MS to s.duckAttackMs,
            LiveParam.DUCK_RELEASE_MS to s.duckReleaseMs,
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
            LiveParam.MIC_MUTED to s.micMuted.asFloat(),
            LiveParam.TUNE_AMOUNT to if (s.tuneEnabled) s.tuneAmount else 0f,
            LiveParam.TUNE_KEY to s.tuneKey.toFloat(),
            LiveParam.TUNE_SCALE to s.tuneScale.ordinal.toFloat(),
            LiveParam.TUNE_SPEED_MS to s.tuneSpeedMs,
            LiveParam.VOICE_BODY to s.voiceBody,
            LiveParam.DOUBLER to s.doubler
        )
    }

    /** Sound of [other] on top of this session's volumes, playback and microphone choices. */
    fun withSoundOf(other: LiveSettings): LiveSettings = other.copy(
        voiceGainDb = voiceGainDb,
        musicGainDb = musicGainDb,
        crossfadeSeconds = crossfadeSeconds,
        repeat = repeat,
        micChoice = micChoice,
        micMuted = micMuted
    )

    object Ranges {
        val VOICE_GAIN = -24f..12f
        val MUSIC_GAIN = -40f..6f
        val DUCK_DEPTH = 0f..24f
        val DUCK_ATTACK = 10f..500f
        val DUCK_RELEASE = 100f..3000f
        val SENSITIVITY = 0f..1f
        val EQ = -12f..12f
        val REVERB = 0f..0.6f
        val GATE = -80f..-20f
        val COMP_THRESHOLD = -40f..0f
        val COMP_RATIO = 1f..10f
        val UNIT = 0f..1f
        val TUNE_SPEED = 5f..200f
        val CROSSFADE = 0f..10f
    }
}

private fun Boolean.asFloat() = if (this) 1f else 0f
