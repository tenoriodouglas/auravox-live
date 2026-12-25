package com.auravox.live.data

/**
 * Ready-made sound settings. A preset only shapes the voice (dynamics, tone, effects);
 * volume, protection, ducking and microphone choices stay as the user set them.
 */
enum class Preset {
    NATURAL,
    SPEECH,
    KARAOKE,
    LIVE_SINGING;

    fun applyTo(s: LiveSettings): LiveSettings = when (this) {
        // Clean voice with a touch of body and a discreet echo.
        NATURAL -> s.copy(
            noiseReduction = false, gateThresholdDb = -50f, compThresholdDb = -20f, compRatio = 3f,
            eqLowDb = 0f, eqMidDb = 0f, eqHighDb = 0f, voiceBody = 0.3f, reverbEnabled = false,
            echoEnabled = true, echoAmount = 0.2f, echoTimeMs = 280f, echoRepeats = 0.25f
        )

        // Clear, steady and dry speech over background music.
        SPEECH -> s.copy(
            noiseReduction = true, gateThresholdDb = -45f, compThresholdDb = -24f, compRatio = 4f,
            eqLowDb = -2f, eqMidDb = 2f, eqHighDb = 2f, voiceBody = 0.3f, reverbEnabled = false,
            echoEnabled = false
        )

        // Big and forgiving: strong echo over a light room.
        KARAOKE -> s.copy(
            noiseReduction = false, gateThresholdDb = -50f, compThresholdDb = -22f, compRatio = 3.5f,
            eqLowDb = 1f, eqMidDb = 0f, eqHighDb = 2f, voiceBody = 0.5f,
            reverbEnabled = true, reverbAmount = 0.2f,
            echoEnabled = true, echoAmount = 0.5f, echoTimeMs = 280f, echoRepeats = 0.4f
        )

        // Keeps the dynamics of real singing, with a longer, softer echo.
        LIVE_SINGING -> s.copy(
            noiseReduction = false, gateThresholdDb = -55f, compThresholdDb = -18f, compRatio = 2.5f,
            eqLowDb = 0f, eqMidDb = 1f, eqHighDb = 1.5f, voiceBody = 0.4f,
            reverbEnabled = true, reverbAmount = 0.15f,
            echoEnabled = true, echoAmount = 0.3f, echoTimeMs = 380f, echoRepeats = 0.3f
        )
    }
}
