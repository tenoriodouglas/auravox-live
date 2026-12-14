package com.auravox.live.engine

import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Ids are the whole contract between Kotlin and C++, and neither compiler notices drift.
 * These tests parse the native headers and compare them with the Kotlin constants.
 */
class NativeContractTest {
    private val cppRoot = File("src/main/cpp")

    private fun cppEnum(file: String, prefix: String): Map<String, Int> {
        val text = File(cppRoot, file).readText()
        return Regex("""\b$prefix(\w+)\s*=\s*(\d+)""").findAll(text).associate { it.groupValues[1] to it.groupValues[2].toInt() }
    }

    private fun kotlinConsts(owner: Class<*>): Map<String, Int> = owner.declaredFields
        .filter { java.lang.reflect.Modifier.isStatic(it.modifiers) && it.type == Int::class.javaPrimitiveType }
        .associate { it.name to it.getInt(null) }

    /** kVoiceGainDb -> VOICE_GAIN_DB */
    private fun toConstName(camel: String) = camel.replace(Regex("([a-z0-9])([A-Z])"), "$1_$2").uppercase()

    @Test
    fun paramIdsMatchHeader() {
        val native = cppEnum("core/LiveParams.h", "k").filterKeys { it != "ParamCount" }
        val kotlin = kotlinConsts(LiveParam::class.java)
        assertEquals(native.mapKeys { toConstName(it.key) }.toSortedMap(), kotlin.toSortedMap())
        val count = cppEnum("core/LiveParams.h", "k")["ParamCount"]!!
        assertTrue(kotlin.values.all { it in 0 until count })
    }

    @Test
    fun telemetrySlotsMatchHeader() {
        val native = cppEnum("core/Telemetry.h", "kTel").mapKeys { toConstName(it.key) }
        val kotlin = kotlinConsts(Telemetry::class.java)
        assertEquals(native.toSortedMap(), kotlin.toSortedMap())
    }

    @Test
    fun snapshotParsesEverySlot() {
        val slots = FloatArray(Telemetry.COUNT) { it.toFloat() }
        val t = Telemetry.fromSlots(slots)
        assertEquals(Telemetry.FEEDBACK_EVENTS, t.feedbackEvents)
        assertEquals(EchoBackend.NONE, EchoBackend.fromId(99))
        assertEquals(Telemetry.SAMPLE_RATE, t.sampleRate)
    }
}

class TelemetryTest {
    @Test
    fun echoStateFollowsDelayAndErle() {
        val aec = Telemetry(echoBackend = EchoBackend.WEBRTC_AEC3)
        assertEquals(EchoState.UNAVAILABLE, Telemetry().echoState)
        assertEquals(EchoState.MEASURING, aec.echoState)
        assertEquals(EchoState.CONVERGING, aec.copy(echoDelayMs = 220f, echoErleDb = 2f).echoState)
        assertEquals(EchoState.ACTIVE, aec.copy(echoDelayMs = 220f, echoErleDb = 25f).echoState)
    }
}
