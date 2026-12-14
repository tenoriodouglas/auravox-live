package com.auravox.live.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class PresetTest {
    private val mine = LiveSettings(
        voiceGainDb = 4f,
        musicGainDb = -12f,
        antiFeedback = false,
        feedbackSensitivity = 0.9f,
        echoCancel = false,
        crossfadeSeconds = 6f,
        repeat = RepeatMode.ONE,
        micChoice = MicChoice.EXTERNAL
    )

    @Test
    fun presetsShapeTheVoiceOnly() {
        Preset.entries.forEach { preset ->
            val s = preset.applyTo(mine)
            assertEquals(preset.name, mine.voiceGainDb, s.voiceGainDb)
            assertEquals(mine.musicGainDb, s.musicGainDb)
            assertEquals(mine.antiFeedback, s.antiFeedback)
            assertEquals(mine.feedbackSensitivity, s.feedbackSensitivity)
            assertEquals(mine.echoCancel, s.echoCancel)
            assertEquals(mine.repeat, s.repeat)
            assertEquals(mine.micChoice, s.micChoice)
            assertEquals(s, s.sanitized())
        }
        assertTrue(Preset.KARAOKE.applyTo(mine).tuneEnabled)
    }

    @Test
    fun profilesKeepSessionVolumesAndRoundTrip() {
        val saved = LiveSettings(voiceGainDb = -6f, voiceBody = 0.8f, tuneEnabled = true, tuneScale = TuneScale.BLUES, tuneKey = 9)
        val applied = mine.withSoundOf(saved)
        assertEquals(mine.voiceGainDb, applied.voiceGainDb)
        assertEquals(0.8f, applied.voiceBody)
        assertEquals(TuneScale.BLUES, applied.tuneScale)

        val list = listOf(SoundProfile("Igreja", saved), SoundProfile("Bar", LiveSettings(doubler = 0.4f)))
        assertEquals(list, ProfilesCodec.decode(ProfilesCodec.encode(list)))
        assertEquals(emptyList<SoundProfile>(), ProfilesCodec.decode("broken"))
    }
}
