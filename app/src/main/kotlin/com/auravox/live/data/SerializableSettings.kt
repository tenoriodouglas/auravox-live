package com.auravox.live.data

import kotlinx.serialization.Serializable

/** Storage shape of [LiveSettings]; missing keys take the current defaults. */
@Serializable
internal data class SerializableSettings(
    val voiceGainDb: Float = DEFAULTS.voiceGainDb,
    val musicGainDb: Float = DEFAULTS.musicGainDb,
    val duckDepthDb: Float = DEFAULTS.duckDepthDb,
    val duckAttackMs: Float = DEFAULTS.duckAttackMs,
    val duckReleaseMs: Float = DEFAULTS.duckReleaseMs,
    val antiFeedback: Boolean = DEFAULTS.antiFeedback,
    val feedbackSensitivity: Float = DEFAULTS.feedbackSensitivity,
    val echoCancel: Boolean = DEFAULTS.echoCancel,
    val eqLowDb: Float = DEFAULTS.eqLowDb,
    val eqMidDb: Float = DEFAULTS.eqMidDb,
    val eqHighDb: Float = DEFAULTS.eqHighDb,
    val reverbEnabled: Boolean = DEFAULTS.reverbEnabled,
    val reverbAmount: Float = DEFAULTS.reverbAmount,
    val gateThresholdDb: Float = DEFAULTS.gateThresholdDb
) {
    // Mute is deliberately not persisted: a fresh session must never start silent.
    fun toSettings() = LiveSettings(
        voiceGainDb, musicGainDb, duckDepthDb, duckAttackMs, duckReleaseMs, antiFeedback, feedbackSensitivity,
        echoCancel, eqLowDb, eqMidDb, eqHighDb, reverbEnabled, reverbAmount, gateThresholdDb
    )

    companion object {
        private val DEFAULTS = LiveSettings()

        fun from(s: LiveSettings) = SerializableSettings(
            s.voiceGainDb, s.musicGainDb, s.duckDepthDb, s.duckAttackMs, s.duckReleaseMs, s.antiFeedback,
            s.feedbackSensitivity, s.echoCancel, s.eqLowDb, s.eqMidDb, s.eqHighDb, s.reverbEnabled, s.reverbAmount,
            s.gateThresholdDb
        )
    }
}
