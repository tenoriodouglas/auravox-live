package com.auravox.live.data

/**
 * Ready-made sound settings. A preset only shapes the voice (dynamics, tone, effects);
 * volumes, protection, playback and microphone choices stay as the user set them.
 */
enum class Preset {
    NATURAL,
    SPEECH,
    KARAOKE,
    LIVE_SINGING;

    fun applyTo(s: LiveSettings): LiveSettings = when (this) {
        NATURAL -> s.copy(
            gateThresholdDb = -50f, compThresholdDb = -20f, compRatio = 3f,
            eqLowDb = 0f, eqMidDb = 0f, eqHighDb = 0f,
            reverbEnabled = false, tuneEnabled = false, voiceBody = 0f, doubler = 0f,
            duckDepthDb = 9f
        )

        // Clear, steady speech over background music.
        SPEECH -> s.copy(
            gateThresholdDb = -45f, compThresholdDb = -24f, compRatio = 4f,
            eqLowDb = -3f, eqMidDb = 2f, eqHighDb = 2f,
            reverbEnabled = false, tuneEnabled = false, voiceBody = 0.3f, doubler = 0f,
            duckDepthDb = 12f, duckAttackMs = 40f, duckReleaseMs = 900f
        )

        // Forgiving and big: firm pitch correction, doubled voice, reverb.
        KARAOKE -> s.copy(
            gateThresholdDb = -50f, compThresholdDb = -22f, compRatio = 3.5f,
            eqLowDb = 1f, eqMidDb = 0f, eqHighDb = 2f,
            reverbEnabled = true, reverbAmount = 0.3f,
            tuneEnabled = true, tuneAmount = 0.7f, tuneSpeedMs = 30f, tuneScale = TuneScale.CHROMATIC,
            voiceBody = 0.6f, doubler = 0.35f,
            duckDepthDb = 6f
        )

        // Natural sound for real singing: gentle correction that keeps expression.
        LIVE_SINGING -> s.copy(
            gateThresholdDb = -55f, compThresholdDb = -18f, compRatio = 2.5f,
            eqLowDb = 0f, eqMidDb = 1f, eqHighDb = 1.5f,
            reverbEnabled = true, reverbAmount = 0.2f,
            tuneEnabled = true, tuneAmount = 0.35f, tuneSpeedMs = 80f,
            voiceBody = 0.45f, doubler = 0.1f,
            duckDepthDb = 4f
        )
    }
}
