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
            LiveParam.VOICE_GAIN_DB, LiveParam.ANTI_FEEDBACK, LiveParam.FEEDBACK_SENSITIVITY, LiveParam.EQ_LOW_DB,
            LiveParam.EQ_MID_DB, LiveParam.EQ_HIGH_DB, LiveParam.REVERB_MIX, LiveParam.GATE_THRESHOLD_DB,
            LiveParam.ECHO_CANCEL, LiveParam.NOISE_REDUCTION,
            LiveParam.MIC_MUTED, LiveParam.COMP_THRESHOLD_DB, LiveParam.COMP_RATIO, LiveParam.VOICE_BODY,
            LiveParam.REVERB_DECAY_S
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
        val original = LiveSettings(voiceGainDb = 3f, duckMusic = false, duckReleaseMs = 2500f, reverbEnabled = true, micMuted = true)
        val decoded = SettingsCodec.decode(SettingsCodec.encode(original))!!
        assertEquals(original.copy(micMuted = false), decoded)
        assertFalse(decoded.micMuted)
    }

    @Test
    fun reverbIsSilentWhenDisabledAndRoomsKeepTheAmount() {
        assertEquals(0f, LiveSettings(reverbEnabled = false, reverbAmount = 0.9f).toEngineParams().toMap()[LiveParam.REVERB_MIX])
        val hall = ReverbRoom.CATHEDRAL.applyTo(LiveSettings(reverbEnabled = false, reverbAmount = 0.9f))
        val params = hall.toEngineParams().toMap()
        assertEquals(0.9f, params[LiveParam.REVERB_MIX])
        assertEquals(3.5f, params[LiveParam.REVERB_DECAY_S])
        assertEquals(listOf(ReverbRoom.CATHEDRAL), ReverbRoom.entries.filter { it.matches(hall) })
        // The old reverb was saved as off for most users; the new one starts on.
        assertEquals(LiveSettings(), SettingsCodec.decode("""{"reverbEnabled":false,"reverbAmount":0.1,"echoEnabled":true}"""))
    }

    @Test
    fun codecRoundTripsNewFieldsAndFallsBackOnUnknownEnums() {
        val original =
            LiveSettings(
                reverbAmount = 0.7f,
                reverbDecay = 4f,
                micChoice = MicChoice.BUILT_IN,
                voiceBody = 0.1f
            )
        assertEquals(original, SettingsCodec.decode(SettingsCodec.encode(original)))
        assertEquals(LiveSettings(), SettingsCodec.decode("""{"tuneEnabled":true,"doubler":1,"micChoice":"BLUETOOTH"}"""))
    }

    @Test
    fun echoCancellationSavedByOldVersionsIsTurnedOff() {
        assertFalse(SettingsCodec.decode("""{"echoCancel":true}""")!!.echoCancel)
        val chosen = LiveSettings(echoCancel = true)
        assertEquals(chosen, SettingsCodec.decode(SettingsCodec.encode(chosen)))
    }

    @Test
    fun codecToleratesOldAndBrokenData() {
        // Fields of the removed local player are ignored.
        assertEquals(LiveSettings(voiceGainDb = 2f), SettingsCodec.decode("""{"voiceGainDb":2,"musicGainDb":-10,"repeat":"ONE"}"""))
        assertNull(SettingsCodec.decode("not json"))
    }
}
