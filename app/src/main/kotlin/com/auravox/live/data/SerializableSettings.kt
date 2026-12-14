package com.auravox.live.data

import kotlinx.serialization.Serializable

/** Storage shape of [LiveSettings]; missing keys take the current defaults, unknown enum names fall back. */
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
    val gateThresholdDb: Float = DEFAULTS.gateThresholdDb,
    val compThresholdDb: Float = DEFAULTS.compThresholdDb,
    val compRatio: Float = DEFAULTS.compRatio,
    val tuneEnabled: Boolean = DEFAULTS.tuneEnabled,
    val tuneAmount: Float = DEFAULTS.tuneAmount,
    val tuneKey: Int = DEFAULTS.tuneKey,
    val tuneScale: String = DEFAULTS.tuneScale.name,
    val tuneSpeedMs: Float = DEFAULTS.tuneSpeedMs,
    val voiceBody: Float = DEFAULTS.voiceBody,
    val doubler: Float = DEFAULTS.doubler,
    val crossfadeSeconds: Float = DEFAULTS.crossfadeSeconds,
    val repeat: String = DEFAULTS.repeat.name,
    val micChoice: String = DEFAULTS.micChoice.name
) {
    // Mute is deliberately not persisted: a fresh session must never start silent.
    fun toSettings() = LiveSettings(
        voiceGainDb = voiceGainDb,
        musicGainDb = musicGainDb,
        duckDepthDb = duckDepthDb,
        duckAttackMs = duckAttackMs,
        duckReleaseMs = duckReleaseMs,
        antiFeedback = antiFeedback,
        feedbackSensitivity = feedbackSensitivity,
        echoCancel = echoCancel,
        eqLowDb = eqLowDb,
        eqMidDb = eqMidDb,
        eqHighDb = eqHighDb,
        reverbEnabled = reverbEnabled,
        reverbAmount = reverbAmount,
        gateThresholdDb = gateThresholdDb,
        compThresholdDb = compThresholdDb,
        compRatio = compRatio,
        tuneEnabled = tuneEnabled,
        tuneAmount = tuneAmount,
        tuneKey = tuneKey,
        tuneScale = enumOr(tuneScale, DEFAULTS.tuneScale),
        tuneSpeedMs = tuneSpeedMs,
        voiceBody = voiceBody,
        doubler = doubler,
        crossfadeSeconds = crossfadeSeconds,
        repeat = enumOr(repeat, DEFAULTS.repeat),
        micChoice = enumOr(micChoice, DEFAULTS.micChoice)
    )

    companion object {
        private val DEFAULTS = LiveSettings()

        fun from(s: LiveSettings) = SerializableSettings(
            voiceGainDb = s.voiceGainDb,
            musicGainDb = s.musicGainDb,
            duckDepthDb = s.duckDepthDb,
            duckAttackMs = s.duckAttackMs,
            duckReleaseMs = s.duckReleaseMs,
            antiFeedback = s.antiFeedback,
            feedbackSensitivity = s.feedbackSensitivity,
            echoCancel = s.echoCancel,
            eqLowDb = s.eqLowDb,
            eqMidDb = s.eqMidDb,
            eqHighDb = s.eqHighDb,
            reverbEnabled = s.reverbEnabled,
            reverbAmount = s.reverbAmount,
            gateThresholdDb = s.gateThresholdDb,
            compThresholdDb = s.compThresholdDb,
            compRatio = s.compRatio,
            tuneEnabled = s.tuneEnabled,
            tuneAmount = s.tuneAmount,
            tuneKey = s.tuneKey,
            tuneScale = s.tuneScale.name,
            tuneSpeedMs = s.tuneSpeedMs,
            voiceBody = s.voiceBody,
            doubler = s.doubler,
            crossfadeSeconds = s.crossfadeSeconds,
            repeat = s.repeat.name,
            micChoice = s.micChoice.name
        )

        private inline fun <reified T : Enum<T>> enumOr(name: String, fallback: T): T =
            enumValues<T>().firstOrNull { it.name == name } ?: fallback
    }
}
