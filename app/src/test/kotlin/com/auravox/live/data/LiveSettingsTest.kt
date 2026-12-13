package com.auravox.live.data

import com.auravox.live.engine.LiveParam
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Test

class LiveSettingsTest {
    @Test
    fun everyParamIsSentOnce() {
        val ids = LiveSettings().toEngineParams().map { it.first }
        assertEquals(ids.size, ids.toSet().size)
        val expected = setOf(
            LiveParam.VOICE_GAIN_DB, LiveParam.MUSIC_GAIN_DB, LiveParam.DUCK_DEPTH_DB, LiveParam.DUCK_ATTACK_MS,
            LiveParam.DUCK_RELEASE_MS, LiveParam.ANTI_FEEDBACK, LiveParam.FEEDBACK_SENSITIVITY, LiveParam.EQ_LOW_DB,
            LiveParam.EQ_MID_DB, LiveParam.EQ_HIGH_DB, LiveParam.REVERB_MIX, LiveParam.GATE_THRESHOLD_DB,
            LiveParam.ECHO_CANCEL, LiveParam.MIC_MUTED
        )
        assertEquals(expected, ids.toSet())
    }

    @Test
    fun valuesAreClampedAndTogglesMapped() {
        val params = LiveSettings(voiceGainDb = 99f, eqLowDb = -40f, antiFeedback = false, reverbEnabled = false).toEngineParams().toMap()
        assertEquals(12f, params[LiveParam.VOICE_GAIN_DB])
        assertEquals(-12f, params[LiveParam.EQ_LOW_DB])
        assertEquals(0f, params[LiveParam.ANTI_FEEDBACK])
        assertEquals(0f, params[LiveParam.REVERB_MIX])
        assertEquals(0.4f, LiveSettings(reverbEnabled = true, reverbAmount = 0.4f).toEngineParams().toMap()[LiveParam.REVERB_MIX])
    }

    @Test
    fun codecRoundTripsAndNeverRestoresMute() {
        val original = LiveSettings(voiceGainDb = 3f, duckDepthDb = 15f, reverbEnabled = true, micMuted = true)
        val decoded = SettingsCodec.decode(SettingsCodec.encode(original))!!
        assertEquals(original.copy(micMuted = false), decoded)
        assertFalse(decoded.micMuted)
    }

    @Test
    fun codecToleratesOldAndBrokenData() {
        assertEquals(LiveSettings(musicGainDb = -10f), SettingsCodec.decode("""{"musicGainDb":-10,"removedField":1}"""))
        assertNull(SettingsCodec.decode("not json"))
    }
}
