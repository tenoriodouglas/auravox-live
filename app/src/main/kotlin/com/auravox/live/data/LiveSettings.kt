package com.auravox.live.data

import com.auravox.live.engine.LiveParam

/** User-facing controls. Every field maps to one engine parameter (see [toEngineParams]). */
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
        gateThresholdDb = gateThresholdDb.coerceIn(Ranges.GATE)
    )

    /** Engine parameters this configuration implies, in id order. */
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
            LiveParam.ECHO_CANCEL to s.echoCancel.asFloat(),
            LiveParam.MIC_MUTED to s.micMuted.asFloat()
        )
    }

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
    }
}

private fun Boolean.asFloat() = if (this) 1f else 0f
