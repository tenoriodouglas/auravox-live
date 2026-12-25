package com.auravox.live.data

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

/** Storage shape of [LiveSettings]; missing keys take the current defaults, unknown enum names fall back. */
@Serializable
internal data class SerializableSettings(
    val voiceGainDb: Float = DEFAULTS.voiceGainDb,
    val duckMusic: Boolean = DEFAULTS.duckMusic,
    val duckReleaseMs: Float = DEFAULTS.duckReleaseMs,
    val antiFeedback: Boolean = DEFAULTS.antiFeedback,
    val feedbackSensitivity: Float = DEFAULTS.feedbackSensitivity,
    // New key on purpose: the old one was saved as "on" for everybody and damaged the voice.
    @SerialName("echoCancelOptIn")
    val echoCancel: Boolean = DEFAULTS.echoCancel,
    val noiseReduction: Boolean = DEFAULTS.noiseReduction,
    val eqLowDb: Float = DEFAULTS.eqLowDb,
    val eqMidDb: Float = DEFAULTS.eqMidDb,
    val eqHighDb: Float = DEFAULTS.eqHighDb,
    val reverbEnabled: Boolean = DEFAULTS.reverbEnabled,
    val reverbAmount: Float = DEFAULTS.reverbAmount,
    val gateThresholdDb: Float = DEFAULTS.gateThresholdDb,
    val compThresholdDb: Float = DEFAULTS.compThresholdDb,
    val compRatio: Float = DEFAULTS.compRatio,
    val voiceBody: Float = DEFAULTS.voiceBody,
    val echoEnabled: Boolean = DEFAULTS.echoEnabled,
    val echoAmount: Float = DEFAULTS.echoAmount,
    val echoTimeMs: Float = DEFAULTS.echoTimeMs,
    val echoRepeats: Float = DEFAULTS.echoRepeats,
    val micChoice: String = DEFAULTS.micChoice.name
) {
    // Mute is deliberately not persisted: a fresh session must never start silent.
    fun toSettings() = LiveSettings(
        voiceGainDb = voiceGainDb,
        duckMusic = duckMusic,
        duckReleaseMs = duckReleaseMs,
        antiFeedback = antiFeedback,
        feedbackSensitivity = feedbackSensitivity,
        echoCancel = echoCancel,
        noiseReduction = noiseReduction,
        eqLowDb = eqLowDb,
        eqMidDb = eqMidDb,
        eqHighDb = eqHighDb,
        reverbEnabled = reverbEnabled,
        reverbAmount = reverbAmount,
        gateThresholdDb = gateThresholdDb,
        compThresholdDb = compThresholdDb,
        compRatio = compRatio,
        voiceBody = voiceBody,
        echoEnabled = echoEnabled,
        echoAmount = echoAmount,
        echoTimeMs = echoTimeMs,
        echoRepeats = echoRepeats,
        micChoice = enumOr(micChoice, DEFAULTS.micChoice)
    )

    companion object {
        private val DEFAULTS = LiveSettings()

        fun from(s: LiveSettings) = SerializableSettings(
            voiceGainDb = s.voiceGainDb,
            duckMusic = s.duckMusic,
            duckReleaseMs = s.duckReleaseMs,
            antiFeedback = s.antiFeedback,
            feedbackSensitivity = s.feedbackSensitivity,
            echoCancel = s.echoCancel,
            noiseReduction = s.noiseReduction,
            eqLowDb = s.eqLowDb,
            eqMidDb = s.eqMidDb,
            eqHighDb = s.eqHighDb,
            reverbEnabled = s.reverbEnabled,
            reverbAmount = s.reverbAmount,
            gateThresholdDb = s.gateThresholdDb,
            compThresholdDb = s.compThresholdDb,
            compRatio = s.compRatio,
            voiceBody = s.voiceBody,
            echoEnabled = s.echoEnabled,
            echoAmount = s.echoAmount,
            echoTimeMs = s.echoTimeMs,
            echoRepeats = s.echoRepeats,
            micChoice = s.micChoice.name
        )

        private inline fun <reified T : Enum<T>> enumOr(name: String, fallback: T): T =
            enumValues<T>().firstOrNull { it.name == name } ?: fallback
    }
}
